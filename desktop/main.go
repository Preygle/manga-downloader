// MangaBinder for Windows: a native window around the web app in web/.
//
// The page is embedded in the executable and served on a fixed loopback address together with
// MangaDex access (mangadex.go), downloads (downloads.go) and in-app updates (updater.go), then shown
// in a WebView2 window. The address is fixed so the page's origin, and with it the saved library,
// progress and sign-in, stays the same between launches. A second launch focuses the open window.
package main

import (
	"embed"
	"encoding/json"
	"io/fs"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"runtime/debug"
	"strings"
	"sync"

	webview2 "github.com/jchv/go-webview2"
	"golang.org/x/sys/windows"
)

//go:embed all:web
var embedded embed.FS

const appName = "MangaBinder"

// Set by build.py: the project's version and the Firebase project for accounts (empty = no accounts).
var (
	version         = "0.0.0"
	firebaseKey     = ""
	firebaseProject = ""
)

// MANGABINDER_ADDR and MANGABINDER_PROFILE move a second copy out of the installed app's way (testing).
var preferredAddr = envOr("MANGABINDER_ADDR", "127.0.0.1:47614")

func envOr(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}

var (
	window   webview2.WebView
	windowMu sync.Mutex
)

func main() {
	// The Go side only relays data; keep its heap small and leave the memory to WebView2.
	debug.SetMemoryLimit(128 << 20)

	var listener net.Listener
	listen := func() (err error) {
		listener, err = net.Listen("tcp", preferredAddr)
		return err
	}
	waitForPreviousExit(listen) // just updated: the previous version may still be closing
	if listener == nil {
		listen()
	}
	go removePreviousExe()
	if listener == nil {
		if focusRunningInstance() {
			return
		}
		// Another program has the port. A random one would open an empty library, so say what's wrong.
		fatal("Another program is using the address " + preferredAddr + ", which " + appName + " needs.\n\nClose that program (or restart Windows) and start " + appName + " again.")
	}
	host := listener.Addr().String()
	web, _ := fs.Sub(embedded, "web")
	go http.Serve(listener, newHandler(host, web, newDownloader(downloadsDir())))

	if os.Getenv("MANGABINDER_NO_WINDOW") != "" { // tests drive the page from a browser
		select {}
	}

	w := webview2.NewWithOptions(webview2.WebViewOptions{
		AutoFocus: true,
		DataPath:  envOr("MANGABINDER_PROFILE", filepath.Join(os.Getenv("LOCALAPPDATA"), appName, "WebView2")),
		WindowOptions: webview2.WindowOptions{
			Title:  appName,
			Width:  1280,
			Height: 840,
			IconId: 1,
			Center: true,
		},
	})
	if w == nil {
		fatal(appName + " needs the Microsoft Edge WebView2 Runtime.\n\nInstall it from https://go.microsoft.com/fwlink/p/?LinkId=2124703 and start " + appName + " again.")
	}
	defer w.Destroy()
	windowMu.Lock()
	window = w
	windowMu.Unlock()

	hwnd := uintptr(w.Window())
	useDarkTitleBar(hwnd)
	w.Bind("mangabinderFullscreen", func(on bool) { setFullscreen(hwnd, on) })
	w.SetSize(480, 600, webview2.HintMin)
	w.Navigate("http://" + host + "/")
	w.Run()
}

func downloadsDir() string {
	documents, err := windows.KnownFolderPath(windows.FOLDERID_Documents, 0)
	if err != nil {
		documents, _ = os.UserHomeDir()
	}
	return envOr("MANGABINDER_DOWNLOADS", filepath.Join(documents, appName))
}

// The page may only load its own files and talk to its own server and Firebase.
var contentPolicy = "default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; connect-src 'self' " +
	"https://identitytoolkit.googleapis.com https://securetoken.googleapis.com https://firestore.googleapis.com " +
	os.Getenv("MANGABINDER_FIREBASE_TEST_HOST")

func newHandler(host string, web fs.FS, downloads *downloader) http.Handler {
	static := http.FileServerFS(web)
	dex := newMangaDex()
	updates := newUpdater()
	downloads.dex = dex

	data := http.NewServeMux()
	data.HandleFunc("GET /api/", dex.serveAPI)
	data.HandleFunc("GET /img", dex.serveImage)
	data.HandleFunc("GET /catalog", newCatalog().serve)
	data.HandleFunc("GET /config", func(rw http.ResponseWriter, r *http.Request) {
		writeJSON(rw, map[string]string{
			"version": version, "downloads": downloads.dir,
			"firebaseKey": firebaseKey, "firebaseProject": firebaseProject,
			"firebaseHost": os.Getenv("MANGABINDER_FIREBASE_TEST_HOST"), // tests only
		})
	})
	data.HandleFunc("POST /open", serveOpenLink)
	data.HandleFunc("GET /download/status", downloads.serveStatus)
	data.HandleFunc("POST /download/start", downloads.serveStart)
	data.HandleFunc("POST /download/have", downloads.serveHave)
	data.HandleFunc("POST /download/clear", downloads.serveClear)
	data.HandleFunc("POST /download/open", downloads.serveOpen)
	data.HandleFunc("GET /update/latest", updates.serveLatest)
	data.HandleFunc("GET /update/status", updates.serveStatus)
	data.HandleFunc("POST /update/start", updates.serveStart)

	return http.HandlerFunc(func(rw http.ResponseWriter, r *http.Request) {
		// Only answer requests addressed to this app's own origin (blocks DNS-rebinding pages)...
		if r.Host != host {
			http.Error(rw, "forbidden", http.StatusForbidden)
			return
		}
		if r.URL.Path == "/__mangabinder/focus" {
			rw.Write([]byte(appName))
			go focusWindow()
			return
		}
		handler, pattern := data.Handler(r)
		if pattern == "" {
			rw.Header().Set("Cache-Control", "no-cache") // the files change with every update
			rw.Header().Set("Content-Security-Policy", contentPolicy)
			static.ServeHTTP(rw, r)
			return
		}
		// ...and only let the app's own page use the data endpoints, not other sites open in a browser.
		if site := r.Header.Get("Sec-Fetch-Site"); site != "" && site != "same-origin" && site != "none" {
			http.Error(rw, "forbidden", http.StatusForbidden)
			return
		}
		if r.Method == http.MethodPost && !strings.HasPrefix(r.Header.Get("Content-Type"), "application/json") {
			http.Error(rw, "expected application/json", http.StatusUnsupportedMediaType)
			return
		}
		handler.ServeHTTP(rw, r)
	})
}

// webLink accepts only plain https addresses, so nothing else can be started through the browser handler.
func webLink(address string) (string, bool) {
	u, err := url.Parse(address)
	if err != nil || u.Scheme != "https" || u.Hostname() == "" || u.User != nil || strings.ContainsAny(address, "\"'<>|^`\\ \t\r\n") {
		return "", false
	}
	return u.String(), true
}

// serveOpenLink opens a title's MangaDex page, or a chapter on an official site, in the default browser.
func serveOpenLink(rw http.ResponseWriter, r *http.Request) {
	var request struct {
		URL string `json:"url"`
	}
	err := readJSON(r, &request)
	link, ok := webLink(request.URL)
	if err != nil || !ok {
		writeError(rw, http.StatusBadRequest, "not a web address")
		return
	}
	exec.Command("rundll32.exe", "url.dll,FileProtocolHandler", link).Start()
	writeJSON(rw, map[string]bool{"ok": true})
}

func writeJSON(rw http.ResponseWriter, value any) {
	rw.Header().Set("Content-Type", "application/json")
	rw.Header().Set("Cache-Control", "no-store")
	json.NewEncoder(rw).Encode(value)
}

func writeError(rw http.ResponseWriter, status int, message string) {
	rw.Header().Set("Content-Type", "application/json")
	rw.WriteHeader(status)
	json.NewEncoder(rw).Encode(map[string]string{"error": message})
}

func readJSON(r *http.Request, into any) error {
	return json.NewDecoder(http.MaxBytesReader(nil, r.Body, 4<<20)).Decode(into)
}
