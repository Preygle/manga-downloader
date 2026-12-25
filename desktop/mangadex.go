package main

// Access to the public MangaDex API and its images for the page. MangaDex doesn't allow other sites'
// pages to call its API, and asks apps to identify themselves and keep to about 5 requests a second.

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"sync"
	"time"
)

const (
	apiBase     = "https://api.mangadex.org/"
	maxAPIBody  = 16 << 20
	maxImage    = 64 << 20
	cacheFor    = 5 * time.Minute
	maxCached   = 200
	apiInterval = 220 * time.Millisecond
)

func userAgent() string {
	return "MangaBinder/" + version + " (Windows; +https://github.com/Preygle/manga-downloader)"
}

// Only what the app uses: titles, tags, one title, its chapters, and a chapter's image server.
var apiPath = regexp.MustCompile(`^(manga|manga/tag|manga/[0-9a-f-]{36}(/feed)?|at-home/server/[0-9a-f-]{36})$`)

type cached struct {
	body []byte
	at   time.Time
}

type mangaDex struct {
	client *http.Client
	base   string // replaced in tests

	mu    sync.Mutex
	next  time.Time
	cache map[string]cached
}

func newMangaDex() *mangaDex {
	return &mangaDex{
		base:  apiBase,
		cache: map[string]cached{},
		client: &http.Client{
			Timeout: 60 * time.Second,
			CheckRedirect: func(req *http.Request, via []*http.Request) error {
				if len(via) > 3 || !(allowedImage(req.URL) || req.URL.Host == "api.mangadex.org") {
					return errors.New("unexpected redirect")
				}
				return nil
			},
		},
	}
}

type statusError int

func (e statusError) Error() string { return fmt.Sprintf("MangaDex returned %d", int(e)) }

// wait spaces API requests out.
func (d *mangaDex) wait(ctx context.Context) error {
	d.mu.Lock()
	now := time.Now()
	if d.next.Before(now) {
		d.next = now
	}
	delay := d.next.Sub(now)
	d.next = d.next.Add(apiInterval)
	d.mu.Unlock()
	select {
	case <-time.After(delay):
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

func (d *mangaDex) get(ctx context.Context, address string, limit int64) ([]byte, http.Header, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, address, nil)
	if err != nil {
		return nil, nil, err
	}
	req.Header.Set("User-Agent", userAgent())
	res, err := d.client.Do(req)
	if err != nil {
		return nil, nil, err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return nil, nil, statusError(res.StatusCode)
	}
	body, err := io.ReadAll(io.LimitReader(res.Body, limit+1))
	if err == nil && int64(len(body)) > limit {
		err = errors.New("the reply is too large")
	}
	return body, res.Header, err
}

// api returns an API reply; everything but image servers (which expire) is cached for a few minutes.
func (d *mangaDex) api(ctx context.Context, path, query string) ([]byte, error) {
	key := path + "?" + query
	d.mu.Lock()
	hit, ok := d.cache[key]
	d.mu.Unlock()
	if ok && time.Since(hit.at) < cacheFor {
		return hit.body, nil
	}
	if err := d.wait(ctx); err != nil {
		return nil, err
	}
	body, _, err := d.get(ctx, d.base+key, maxAPIBody)
	if err != nil {
		return nil, err
	}
	if !strings.HasPrefix(path, "at-home/") {
		d.mu.Lock()
		if len(d.cache) >= maxCached {
			clear(d.cache)
		}
		d.cache[key] = cached{body, time.Now()}
		d.mu.Unlock()
	}
	return body, nil
}

func (d *mangaDex) serveAPI(rw http.ResponseWriter, r *http.Request) {
	path := strings.TrimPrefix(r.URL.Path, "/api/")
	if !apiPath.MatchString(path) {
		writeError(rw, http.StatusNotFound, "not found")
		return
	}
	body, err := d.api(r.Context(), path, r.URL.RawQuery)
	if err != nil {
		relayError(rw, err)
		return
	}
	rw.Header().Set("Content-Type", "application/json")
	rw.Header().Set("Cache-Control", "no-store")
	rw.Write(body)
}

func relayError(rw http.ResponseWriter, err error) {
	var status statusError
	switch {
	case errors.As(err, &status) && status == 429:
		writeError(rw, 429, "MangaDex is rate-limiting requests. Try again in a moment.")
	case errors.As(err, &status) && status == 404:
		writeError(rw, 404, "Not found on MangaDex.")
	case errors.As(err, &status):
		writeError(rw, http.StatusBadGateway, fmt.Sprintf("MangaDex error (%d). Try again later.", int(status)))
	default:
		writeError(rw, http.StatusBadGateway, "Can't reach MangaDex. Check your connection.")
	}
}

// allowedImage reports whether an image is on MangaDex's cover server or one of its page servers.
func allowedImage(u *url.URL) bool {
	host := u.Hostname()
	return u.Scheme == "https" && (host == "uploads.mangadex.org" || strings.HasSuffix(host, ".mangadex.network"))
}

func (d *mangaDex) image(ctx context.Context, address string) ([]byte, string, error) {
	u, err := url.Parse(address)
	if err != nil || !allowedImage(u) {
		return nil, "", errors.New("not a MangaDex image")
	}
	body, header, err := d.get(ctx, address, maxImage)
	if err != nil {
		return nil, "", err
	}
	kind := header.Get("Content-Type")
	if !strings.HasPrefix(kind, "image/") {
		if kind = http.DetectContentType(body); !strings.HasPrefix(kind, "image/") {
			return nil, "", errors.New("not an image")
		}
	}
	return body, kind, nil
}

func (d *mangaDex) serveImage(rw http.ResponseWriter, r *http.Request) {
	body, kind, err := d.image(r.Context(), r.URL.Query().Get("u"))
	if err != nil {
		relayError(rw, err)
		return
	}
	rw.Header().Set("Content-Type", kind)
	rw.Header().Set("X-Content-Type-Options", "nosniff")
	rw.Header().Set("Cache-Control", "private, max-age=604800, immutable")
	rw.Write(body)
}

// pageURLs asks MangaDex for the server holding a chapter's pages.
func (d *mangaDex) pageURLs(ctx context.Context, chapterID string, dataSaver bool) ([]string, error) {
	path := "at-home/server/" + chapterID
	if !apiPath.MatchString(path) {
		return nil, errors.New("not a chapter")
	}
	body, err := d.api(ctx, path, "")
	if err != nil {
		return nil, err
	}
	var home struct {
		BaseURL string `json:"baseUrl"`
		Chapter struct {
			Hash      string   `json:"hash"`
			Data      []string `json:"data"`
			DataSaver []string `json:"dataSaver"`
		} `json:"chapter"`
	}
	if err := json.Unmarshal(body, &home); err != nil {
		return nil, err
	}
	dir, files := "data", home.Chapter.Data
	if dataSaver {
		dir, files = "data-saver", home.Chapter.DataSaver
	}
	urls := make([]string, len(files))
	for i, file := range files {
		urls[i] = home.BaseURL + "/" + dir + "/" + home.Chapter.Hash + "/" + file
	}
	return urls, nil
}
