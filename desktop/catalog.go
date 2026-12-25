package main

// The weekly count of which manga have all their chapters (.github/scripts/catalog.mjs), kept on disk
// and looked for again at most once a day.

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"sync"
	"time"
)

const (
	catalogURL = "https://raw.githubusercontent.com/Preygle/manga-downloader/catalog/en.json"
	maxCatalog = 32 << 20
)

type catalog struct {
	url, file string
	client    *http.Client
	mu        sync.Mutex
}

func newCatalog() *catalog {
	return &catalog{
		url:    catalogURL,
		file:   filepath.Join(os.Getenv("LOCALAPPDATA"), appName, "catalog-en.json"),
		client: &http.Client{Timeout: 25 * time.Second},
	}
}

func (c *catalog) get(ctx context.Context) ([]byte, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	kept, err := os.ReadFile(c.file)
	if err == nil {
		if info, e := os.Stat(c.file); e == nil && time.Since(info.ModTime()) < 24*time.Hour {
			return kept, nil
		}
	}
	fresh, downloadErr := c.download(ctx)
	if downloadErr != nil {
		if err == nil {
			return kept, nil // an older count is better than none
		}
		return nil, downloadErr
	}
	// Without a place to keep it, it is simply downloaded again next time
	if os.MkdirAll(filepath.Dir(c.file), 0o755) == nil && os.WriteFile(c.file+".part", fresh, 0o644) == nil {
		os.Rename(c.file+".part", c.file)
	}
	return fresh, nil
}

func (c *catalog) download(ctx context.Context) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, c.url, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", userAgent())
	res, err := c.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("HTTP %d", res.StatusCode)
	}
	body, err := io.ReadAll(io.LimitReader(res.Body, maxCatalog))
	if err == nil && !json.Valid(body) {
		err = errors.New("not a catalog")
	}
	return body, err
}

func (c *catalog) serve(rw http.ResponseWriter, r *http.Request) {
	body, err := c.get(r.Context())
	if err != nil {
		writeError(rw, http.StatusBadGateway, "No catalog right now.")
		return
	}
	rw.Header().Set("Content-Type", "application/json")
	rw.Header().Set("Cache-Control", "no-store")
	rw.Write(body)
}
