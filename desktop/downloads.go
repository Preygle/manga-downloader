package main

// Chapters saved as CBZ files in Documents\MangaBinder\<title>, one at a time.

import (
	"archive/zip"
	"context"
	"errors"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"
)

type download struct {
	ID    string `json:"id"`
	Title string `json:"title"`
	Name  string `json:"name"`
	State string `json:"state"` // queued | downloading | done | failed
	Done  int    `json:"done"`
	Total int    `json:"total"`
	Error string `json:"error,omitempty"`

	dataSaver bool
}

type downloader struct {
	dir string
	dex *mangaDex

	mu      sync.Mutex
	items   []*download
	running bool
}

func newDownloader(dir string) *downloader { return &downloader{dir: dir} }

var (
	notInNames = regexp.MustCompile(`[<>:"/\\|?*\x00-\x1f]`)
	reserved   = regexp.MustCompile(`(?i)^(con|prn|aux|nul|com\d|lpt\d)(\..*)?$`)
)

// safeName makes a title usable as a Windows file name.
func safeName(name string) string {
	name = notInNames.ReplaceAllString(name, "_")
	if runes := []rune(name); len(runes) > 100 {
		name = string(runes[:100])
	}
	name = strings.TrimRight(strings.TrimSpace(name), ". ")
	if name == "" || reserved.MatchString(name) {
		name = "_" + name
	}
	return name
}

func (d *downloader) file(title, name string) string {
	return filepath.Join(d.dir, safeName(title), safeName(name)+".cbz")
}

func exists(file string) bool {
	info, err := os.Stat(file)
	return err == nil && info.Mode().IsRegular()
}

type startRequest struct {
	Title     string `json:"title"`
	DataSaver bool   `json:"dataSaver"`
	Chapters  []struct {
		ID   string `json:"id"`
		Name string `json:"name"`
	} `json:"chapters"`
}

func (d *downloader) serveStart(rw http.ResponseWriter, r *http.Request) {
	var request startRequest
	if err := readJSON(r, &request); err != nil || request.Title == "" {
		writeError(rw, http.StatusBadRequest, "bad request")
		return
	}
	d.mu.Lock()
	active := map[string]bool{}
	kept := d.items[:0]
	for _, item := range d.items {
		if item.State == "queued" || item.State == "downloading" {
			active[item.ID] = true
		} else if item.State == "failed" { // asked for again below, or dropped from the list
			continue
		}
		kept = append(kept, item)
	}
	d.items = kept
	for _, c := range request.Chapters {
		if c.Name == "" || active[c.ID] || exists(d.file(request.Title, c.Name)) {
			continue
		}
		active[c.ID] = true
		d.items = append(d.items, &download{ID: c.ID, Title: request.Title, Name: c.Name, State: "queued", dataSaver: request.DataSaver})
	}
	if !d.running {
		d.running = true
		go d.run()
	}
	d.mu.Unlock()
	d.serveStatus(rw, r)
}

func (d *downloader) run() {
	for {
		d.mu.Lock()
		var item *download
		for _, candidate := range d.items {
			if candidate.State == "queued" {
				item = candidate
				break
			}
		}
		if item == nil {
			d.running = false
			d.mu.Unlock()
			return
		}
		item.State = "downloading"
		d.mu.Unlock()

		err := d.save(item)
		d.mu.Lock()
		if err != nil {
			item.State, item.Error = "failed", err.Error()
		} else {
			item.State = "done"
		}
		d.mu.Unlock()
	}
}

// save writes the chapter to a .part file first, so an interrupted download never looks finished.
func (d *downloader) save(item *download) (err error) {
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Minute)
	defer cancel()
	file := d.file(item.Title, item.Name)
	if err := os.MkdirAll(filepath.Dir(file), 0o755); err != nil {
		return err
	}
	out, err := os.Create(file + ".part")
	if err != nil {
		return err
	}
	defer func() {
		out.Close()
		if err != nil {
			os.Remove(file + ".part")
		}
	}()
	urls, err := d.dex.pageURLs(ctx, item.ID, item.dataSaver)
	if err != nil {
		return err
	}
	if len(urls) == 0 {
		return errors.New("MangaDex has no pages for this chapter")
	}
	d.progress(item, 0, len(urls))
	archive := zip.NewWriter(out)
	for i := range urls {
		body, err := d.page(ctx, item, &urls, i)
		if err != nil {
			return err
		}
		// Page images are already compressed
		page, err := archive.CreateHeader(&zip.FileHeader{Name: fmt.Sprintf("%03d%s", i+1, path.Ext(urls[i])), Method: zip.Store, Modified: time.Now()})
		if err != nil {
			return err
		}
		if _, err := page.Write(body); err != nil {
			return err
		}
		d.progress(item, i+1, len(urls))
	}
	if err := archive.Close(); err != nil {
		return err
	}
	if err := out.Close(); err != nil {
		return err
	}
	return os.Rename(file+".part", file)
}

// page fetches one page, asking MangaDex for another server when one fails.
func (d *downloader) page(ctx context.Context, item *download, urls *[]string, i int) ([]byte, error) {
	var err error
	for attempt := 0; attempt < 4; attempt++ {
		if attempt > 0 {
			select {
			case <-time.After(time.Duration(attempt) * 2 * time.Second):
			case <-ctx.Done():
				return nil, ctx.Err()
			}
			if fresh, e := d.dex.pageURLs(ctx, item.ID, item.dataSaver); e == nil && len(fresh) == len(*urls) {
				*urls = fresh
			}
		}
		var body []byte
		if body, _, err = d.dex.image(ctx, (*urls)[i]); err == nil {
			return body, nil
		}
	}
	return nil, fmt.Errorf("page %d: %w", i+1, err)
}

func (d *downloader) progress(item *download, done, total int) {
	d.mu.Lock()
	item.Done, item.Total = done, total
	d.mu.Unlock()
}

func (d *downloader) serveStatus(rw http.ResponseWriter, r *http.Request) {
	d.mu.Lock()
	items := make([]download, len(d.items))
	for i, item := range d.items {
		items[i] = *item
	}
	d.mu.Unlock()
	writeJSON(rw, map[string]any{"items": items})
}

// serveClear drops everything that isn't downloading right now from the list; files stay.
func (d *downloader) serveClear(rw http.ResponseWriter, r *http.Request) {
	d.mu.Lock()
	kept := d.items[:0]
	for _, item := range d.items {
		if item.State == "downloading" {
			kept = append(kept, item)
		}
	}
	d.items = kept
	d.mu.Unlock()
	d.serveStatus(rw, r)
}

// serveHave tells which of a title's chapters are already saved.
func (d *downloader) serveHave(rw http.ResponseWriter, r *http.Request) {
	var request startRequest
	if err := readJSON(r, &request); err != nil {
		writeError(rw, http.StatusBadRequest, "bad request")
		return
	}
	have := []string{}
	for _, c := range request.Chapters {
		if exists(d.file(request.Title, c.Name)) {
			have = append(have, c.ID)
		}
	}
	writeJSON(rw, map[string]any{"have": have})
}

func (d *downloader) serveOpen(rw http.ResponseWriter, r *http.Request) {
	var request startRequest
	readJSON(r, &request)
	dir := d.dir
	if request.Title != "" {
		if own := filepath.Join(d.dir, safeName(request.Title)); func() bool { i, e := os.Stat(own); return e == nil && i.IsDir() }() {
			dir = own
		}
	}
	os.MkdirAll(d.dir, 0o755)
	exec.Command("explorer.exe", dir).Start()
	writeJSON(rw, map[string]bool{"ok": true})
}
