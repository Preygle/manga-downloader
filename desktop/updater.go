package main

// In-app updates, the same way the Android app does it. The page asks which release is the latest and
// may start the update to it; the new exe is downloaded from this project's GitHub release, checked
// against the release's SHA256SUMS.txt, swapped in for the running one and started.
//
// The page passes a version, never an address. Windows lets a running exe be renamed but not
// overwritten, so the old one becomes <name>.old and the next start deletes it.

import (
	"bufio"
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	repoURL      = "https://github.com/Preygle/manga-downloader"
	updateAsset  = "MangaBinder-Desktop.exe"
	afterUpdate  = "--after-update" // argument of the restarted exe: wait for the old one to exit
	maxUpdateExe = 64 << 20
)

var (
	versionPattern = regexp.MustCompile(`^\d+\.\d+\.\d+$`)
	releaseTag     = regexp.MustCompile(`/releases/tag/v(\d+\.\d+\.\d+)$`)
)

type updater struct {
	mu       sync.Mutex
	state    string // idle | downloading | restarting | error
	progress float64
	err      string

	client  *http.Client
	repo    string                    // replaced in tests
	install func(newExe string) error // replaced in tests
}

func newUpdater() *updater {
	return &updater{state: "idle", client: &http.Client{Timeout: 10 * time.Minute}, repo: repoURL, install: installAndRestart}
}

func (u *updater) set(state string, progress float64, err string) {
	u.mu.Lock()
	u.state, u.progress, u.err = state, progress, err
	u.mu.Unlock()
}

// latest reads the newest version from where GitHub's releases/latest page redirects: unlike GitHub's
// API, that has no hourly limit per address.
func (u *updater) latest(ctx context.Context) (string, error) {
	client := *u.client
	client.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u.repo+"/releases/latest", nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("User-Agent", userAgent())
	res, err := client.Do(req)
	if err != nil {
		return "", err
	}
	res.Body.Close()
	m := releaseTag.FindStringSubmatch(res.Header.Get("Location"))
	if m == nil {
		return "", errors.New("no release found")
	}
	return m[1], nil
}

func (u *updater) get(ctx context.Context, address string) (*http.Response, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, address, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", userAgent())
	res, err := u.client.Do(req)
	if err != nil {
		return nil, err
	}
	if res.StatusCode != http.StatusOK {
		res.Body.Close()
		return nil, fmt.Errorf("HTTP %d", res.StatusCode)
	}
	return res, nil
}

func (u *updater) run(version string) {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Minute)
	defer cancel()
	self, err := os.Executable()
	if err == nil {
		newExe := self + ".new"
		if err = u.download(ctx, version, newExe); err == nil {
			u.set("restarting", 1, "")
			err = u.install(newExe)
		}
		if err != nil {
			os.Remove(newExe)
		}
	}
	if err != nil {
		u.set("error", 0, err.Error())
	}
}

func (u *updater) download(ctx context.Context, version, dest string) error {
	dir := u.repo + "/releases/download/v" + version + "/"
	res, err := u.get(ctx, dir+"SHA256SUMS.txt")
	if err != nil {
		return fmt.Errorf("could not reach the release: %w", err)
	}
	sums, err := io.ReadAll(io.LimitReader(res.Body, 1<<20))
	res.Body.Close()
	if err != nil {
		return fmt.Errorf("could not reach the release: %w", err)
	}
	want := checksumFor(sums, updateAsset)
	if want == "" {
		return errors.New("the release has no checksum for " + updateAsset)
	}
	if res, err = u.get(ctx, dir+updateAsset); err != nil {
		return fmt.Errorf("download failed: %w", err)
	}
	defer res.Body.Close()
	f, err := os.Create(dest)
	if err != nil {
		return fmt.Errorf("could not save the update: %w", err)
	}
	defer f.Close()
	hash := sha256.New()
	counter := &progressWriter{total: res.ContentLength, report: func(p float64) { u.set("downloading", p, "") }}
	n, err := io.Copy(io.MultiWriter(f, hash, counter), io.LimitReader(res.Body, maxUpdateExe+1))
	if err != nil {
		return fmt.Errorf("download failed: %w", err)
	}
	if n > maxUpdateExe {
		return errors.New("the download is larger than expected")
	}
	if hex.EncodeToString(hash.Sum(nil)) != want {
		return errors.New("the download didn't match the release's checksum, so it wasn't installed")
	}
	return f.Close()
}

type progressWriter struct {
	done, total int64
	report      func(float64)
}

func (w *progressWriter) Write(p []byte) (int, error) {
	w.done += int64(len(p))
	if w.total > 0 {
		w.report(float64(w.done) / float64(w.total))
	}
	return len(p), nil
}

// checksumFor finds a file in `sha256sum` output.
func checksumFor(sums []byte, file string) string {
	lines := bufio.NewScanner(bytes.NewReader(sums))
	for lines.Scan() {
		if f := strings.Fields(lines.Text()); len(f) == 2 && strings.TrimPrefix(f[1], "*") == file && len(f[0]) == 64 {
			return strings.ToLower(f[0])
		}
	}
	return ""
}

func installAndRestart(newExe string) error {
	self, err := os.Executable()
	if err != nil {
		return err
	}
	old := self + ".old"
	os.Remove(old)
	if err := os.Rename(self, old); err != nil {
		return fmt.Errorf("could not replace the app: %w", err)
	}
	if err := os.Rename(newExe, self); err != nil {
		os.Rename(old, self)
		return fmt.Errorf("could not replace the app: %w", err)
	}
	cmd := exec.Command(self, afterUpdate, strconv.Itoa(os.Getpid()))
	cmd.Dir = filepath.Dir(self)
	if err := cmd.Start(); err != nil {
		os.Rename(self, newExe)
		os.Rename(old, self)
		return fmt.Errorf("could not start the new version: %w", err)
	}
	// Give the page a moment to show "Restarting", then close.
	time.AfterFunc(700*time.Millisecond, func() {
		windowMu.Lock()
		w := window
		windowMu.Unlock()
		if w != nil {
			w.Dispatch(w.Terminate)
		}
		time.AfterFunc(5*time.Second, func() { os.Exit(0) })
	})
	return nil
}

// waitForPreviousExit retries the address for a while after an update, while the old version closes.
func waitForPreviousExit(listen func() error) {
	if len(os.Args) < 3 || os.Args[1] != afterUpdate {
		return
	}
	deadline := time.Now().Add(15 * time.Second)
	for listen() != nil && time.Now().Before(deadline) {
		time.Sleep(250 * time.Millisecond)
	}
}

func removePreviousExe() {
	self, err := os.Executable()
	if err != nil {
		return
	}
	for range 20 {
		if err := os.Remove(self + ".old"); err == nil || os.IsNotExist(err) {
			return
		}
		time.Sleep(time.Second)
	}
}

func (u *updater) serveLatest(rw http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	latest, err := u.latest(ctx)
	if err != nil {
		writeError(rw, http.StatusBadGateway, "Can't check for updates right now.")
		return
	}
	writeJSON(rw, map[string]string{"version": latest})
}

func (u *updater) serveStart(rw http.ResponseWriter, r *http.Request) {
	var request struct {
		Version string `json:"version"`
	}
	if err := readJSON(r, &request); err != nil || !versionPattern.MatchString(request.Version) {
		writeError(rw, http.StatusBadRequest, "bad version")
		return
	}
	u.mu.Lock()
	if u.state != "downloading" && u.state != "restarting" {
		u.state, u.progress, u.err = "downloading", 0, ""
		go u.run(request.Version)
	}
	u.mu.Unlock()
	u.serveStatus(rw, r)
}

func (u *updater) serveStatus(rw http.ResponseWriter, r *http.Request) {
	u.mu.Lock()
	defer u.mu.Unlock()
	writeJSON(rw, map[string]any{"state": u.state, "progress": u.progress, "error": u.err})
}
