package main

import (
	"archive/zip"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"testing/fstest"
	"time"
)

type rewrite struct{ to *url.URL }

// RoundTrip sends every request to the test server, keeping the path.
func (t rewrite) RoundTrip(r *http.Request) (*http.Response, error) {
	c := r.Clone(r.Context())
	c.URL.Scheme, c.URL.Host = t.to.Scheme, t.to.Host
	return http.DefaultTransport.RoundTrip(c)
}

func testDex(t *testing.T, handler http.HandlerFunc) *mangaDex {
	server := httptest.NewServer(handler)
	t.Cleanup(server.Close)
	to, _ := url.Parse(server.URL)
	dex := newMangaDex()
	dex.client.Transport = rewrite{to}
	return dex
}

func TestOnlyTheAppsOwnPageIsServed(t *testing.T) {
	web := fstest.MapFS{"index.html": {Data: []byte("page")}}
	handler := newHandler("127.0.0.1:1", web, newDownloader(t.TempDir()))
	request := func(method, target string, change func(*http.Request)) int {
		r := httptest.NewRequest(method, "http://127.0.0.1:1"+target, strings.NewReader("{}"))
		if change != nil {
			change(r)
		}
		rec := httptest.NewRecorder()
		handler.ServeHTTP(rec, r)
		return rec.Code
	}
	json := func(r *http.Request) { r.Header.Set("Content-Type", "application/json") }
	for _, c := range []struct {
		name, method, target string
		change               func(*http.Request)
		want                 int
	}{
		{"the page", "GET", "/", nil, 200},
		{"its config", "GET", "/config", nil, 200},
		{"another host name", "GET", "/", func(r *http.Request) { r.Host = "evil.example" }, 403},
		{"another site's request", "GET", "/config", func(r *http.Request) { r.Header.Set("Sec-Fetch-Site", "cross-site") }, 403},
		{"a form post", "POST", "/download/clear", nil, 415},
		{"the page's post", "POST", "/download/clear", json, 200},
		{"an update to an address", "POST", "/update/start", json, 400},
		{"an API path the app doesn't use", "GET", "/api/user/me", nil, 404},
		{"an image from elsewhere", "GET", "/img?u=https://evil.example/a.png", nil, 502},
	} {
		if got := request(c.method, c.target, c.change); got != c.want {
			t.Errorf("%s: got %d, want %d", c.name, got, c.want)
		}
	}
}

func TestAllowedImages(t *testing.T) {
	for address, want := range map[string]bool{
		"https://uploads.mangadex.org/covers/a/b.jpg":       true,
		"https://abc.xyz.mangadex.network:443/data/h/1.png": true,
		"http://uploads.mangadex.org/covers/a/b.jpg":        false,
		"https://uploads.mangadex.org.evil.example/a.jpg":   false,
		"https://evilmangadex.network/a.jpg":                false,
		"https://127.0.0.1/a.jpg":                           false,
	} {
		u, _ := url.Parse(address)
		if allowedImage(u) != want {
			t.Errorf("%s: want %v", address, want)
		}
	}
}

func TestWebLinks(t *testing.T) {
	for address, want := range map[string]bool{
		"https://mangaplus.shueisha.co.jp/viewer/1000486": true,
		"https://global.manga-up.com/manga/1/2?a=b&c=d":   true,
		"http://example.com/":                             false,
		"file:///C:/Windows/System32/calc.exe":            false,
		"https://user@example.com/":                       false,
		"https://example.com/\" & calc":                   false,
		"calc.exe":                                        false,
	} {
		if _, ok := webLink(address); ok != want {
			t.Errorf("%s: want %v", address, want)
		}
	}
}

func TestCatalogIsKeptAndRefreshed(t *testing.T) {
	reply, requests := `{"v":1,"at":"first"}`, 0
	server := httptest.NewServer(http.HandlerFunc(func(rw http.ResponseWriter, r *http.Request) {
		requests++
		if reply == "" {
			rw.WriteHeader(500)
			return
		}
		io.WriteString(rw, reply)
	}))
	defer server.Close()
	c := &catalog{url: server.URL, file: filepath.Join(t.TempDir(), "sub", "catalog.json"), client: server.Client()}
	get := func() string {
		body, err := c.get(context.Background())
		if err != nil {
			return err.Error()
		}
		return string(body)
	}
	if first := reply; get() != first || get() != first || requests != 1 {
		t.Fatalf("expected one download, got %d", requests)
	}
	old := time.Now().Add(-48 * time.Hour)
	os.Chtimes(c.file, old, old)
	reply = `{"v":1,"at":"second"}`
	if get() != reply {
		t.Error("an old catalog wasn't refreshed")
	}
	os.Chtimes(c.file, old, old)
	second := reply
	for _, reply = range []string{"", "<html>not a catalog"} {
		if get() != second {
			t.Error("the kept catalog wasn't used when the download failed")
		}
	}
}

func TestSafeName(t *testing.T) {
	for in, want := range map[string]string{
		`Re:ZERO / "Start"?`: `Re_ZERO _ _Start__`, "..": "_", "Con": "_Con", "Title...": "Title", "進撃の巨人": "進撃の巨人",
	} {
		if got := safeName(in); got != want {
			t.Errorf("%q: got %q, want %q", in, got, want)
		}
	}
}

const chapterID = "11111111-2222-3333-4444-555555555555"

func TestDownloadsAChapterAsCBZ(t *testing.T) {
	d := newDownloader(t.TempDir())
	failed := false
	d.dex = testDex(t, func(rw http.ResponseWriter, r *http.Request) {
		if strings.HasPrefix(r.URL.Path, "/at-home/") {
			io.WriteString(rw, `{"baseUrl":"https://a.mangadex.network","chapter":{"hash":"h","data":["x1.png","x2.png"],"dataSaver":[]}}`)
			return
		}
		if r.URL.Path == "/data/h/x2.png" && !failed { // the first server fails once
			failed = true
			rw.WriteHeader(500)
			return
		}
		rw.Header().Set("Content-Type", "image/png")
		io.WriteString(rw, "image "+r.URL.Path)
	})
	item := &download{ID: chapterID, Title: "A: Title", Name: "Ch. 1"}
	if err := d.save(item); err != nil {
		t.Fatal(err)
	}
	archive, err := zip.OpenReader(filepath.Join(d.dir, "A_ Title", "Ch. 1.cbz"))
	if err != nil {
		t.Fatal(err)
	}
	defer archive.Close()
	if len(archive.File) != 2 || archive.File[0].Name != "001.png" || archive.File[1].Name != "002.png" {
		t.Fatalf("unexpected files %v", archive.File)
	}
	if item.Done != 2 || item.Total != 2 || !failed {
		t.Errorf("progress %d/%d, failed once: %v", item.Done, item.Total, failed)
	}
}

func TestAFailedDownloadLeavesNoFile(t *testing.T) {
	d := newDownloader(t.TempDir())
	d.dex = testDex(t, func(rw http.ResponseWriter, r *http.Request) { rw.WriteHeader(404) })
	if err := d.save(&download{ID: chapterID, Title: "T", Name: "Ch. 1"}); err == nil {
		t.Fatal("expected an error")
	}
	if files, _ := os.ReadDir(filepath.Join(d.dir, "T")); len(files) != 0 {
		t.Errorf("left behind: %v", files)
	}
}

func TestUpdateIsCheckedAgainstTheRelease(t *testing.T) {
	exe := []byte("new version")
	sum := sha256.Sum256(exe)
	sums := hex.EncodeToString(sum[:]) + "  " + updateAsset + "\n"
	server := httptest.NewServer(http.HandlerFunc(func(rw http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/releases/latest":
			http.Redirect(rw, r, "/releases/tag/v1.2.3", http.StatusFound)
		case "/releases/download/v1.2.3/SHA256SUMS.txt":
			io.WriteString(rw, sums)
		case "/releases/download/v1.2.3/" + updateAsset:
			rw.Write(exe)
		default:
			http.NotFound(rw, r)
		}
	}))
	defer server.Close()
	u := newUpdater()
	u.repo = server.URL
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if v, err := u.latest(ctx); err != nil || v != "1.2.3" {
		t.Fatalf("latest: %q %v", v, err)
	}
	dest := filepath.Join(t.TempDir(), "new.exe")
	if err := u.download(ctx, "1.2.3", dest); err != nil {
		t.Fatal(err)
	}
	if got, _ := os.ReadFile(dest); string(got) != string(exe) {
		t.Errorf("saved %q", got)
	}
	sums = strings.Repeat("0", 64) + "  " + updateAsset + "\n"
	if err := u.download(ctx, "1.2.3", dest); err == nil || !strings.Contains(err.Error(), "checksum") {
		t.Errorf("a changed file was accepted: %v", err)
	}
	sums = "nothing here\n"
	if err := u.download(ctx, "1.2.3", dest); err == nil {
		t.Error("a release without a checksum was accepted")
	}
}
