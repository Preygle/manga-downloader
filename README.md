<p align="center">
  <img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/logo.png" width="150" alt="MangaBinder logo: a golden dragon guarding a glowing orb above an open manga">
</p>

<h1 align="center">MangaBinder</h1>

<p align="center">
  Read manga on Windows and Android, with your library and place kept in sync.<br>
  Download chapters, convert them to PDF, bind them into volumes and export CBZ.
</p>

<p align="center">
  <a href="https://pypi.org/project/mangabinder/"><img src="https://img.shields.io/pypi/v/mangabinder?color=3b5bdb" alt="PyPI"></a>
  <a href="https://github.com/Preygle/manga-downloader/releases/latest"><img src="https://img.shields.io/github/v/release/Preygle/manga-downloader?label=windows%20.exe&color=3b5bdb" alt="Windows download"></a>
  <img src="https://img.shields.io/pypi/pyversions/mangabinder" alt="Python versions">
  <a href="https://github.com/Preygle/manga-downloader/actions/workflows/ci.yml"><img src="https://github.com/Preygle/manga-downloader/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-green" alt="MIT license"></a>
</p>

<p align="center">
  <a href="https://github.com/Preygle/manga-downloader/blob/stats/DOWNLOADS.md"><img src="https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2FPreygle%2Fmanga-downloader%2Fstats%2Fbadges%2Ftotal.json" alt="Total downloads"></a>
  <a href="https://github.com/Preygle/manga-downloader/blob/stats/DOWNLOADS.md"><img src="https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2FPreygle%2Fmanga-downloader%2Fstats%2Fbadges%2Fwindows.json" alt="Windows downloads"></a>
  <a href="https://github.com/Preygle/manga-downloader/blob/stats/DOWNLOADS.md"><img src="https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2FPreygle%2Fmanga-downloader%2Fstats%2Fbadges%2Fandroid.json" alt="Android downloads"></a>
  <a href="https://github.com/Preygle/manga-downloader/blob/stats/DOWNLOADS.md"><img src="https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2FPreygle%2Fmanga-downloader%2Fstats%2Fbadges%2Fpython.json" alt="Python (pip) downloads"></a>
</p>

<p align="center">
  <img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/screenshot-overview.png" width="900" alt="MangaBinder web interface with the main features annotated">
</p>

## Which download is for me?

| I want to… | Get |
| --- | --- |
| Read manga on my PC | [**Windows app**](#windows-app): `MangaBinder-Desktop.exe` |
| Read manga on my phone | [**Android app**](#android-app): `MangaBinder.apk` |
| Download a series from a website and make PDF volumes | [**Downloader**](#install): `mangabinder.exe`, or `pip install mangabinder` |

The two apps [sync with each other](#accounts-and-sync) when you sign in to the same account.

## Windows app

<img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/desktop/genres.jpg" width="900" alt="The Windows app's genre guide">

1. Download **`MangaBinder-Desktop.exe`** from the [latest release](https://github.com/Preygle/manga-downloader/releases/latest) and open it. Nothing to install.
2. Windows SmartScreen may warn about an unrecognised app because it isn't code-signed. Click **More info → Run anyway**.

- **Browse** by [genre](#genres), popularity, rating or latest update, or search by name
- **Read** as a vertical strip or page by page (left-to-right or right-to-left), full screen, with next-chapter and remembered pages
- **Sync** your library and place with the Android app
- **Save** chapters or whole volumes as CBZ files in `Documents\MangaBinder`
- **Updates itself** from this project's releases, after checking the download

Reader keys: `Space`/`Page Down` next, arrows turn pages, `N`/`P` next or previous chapter, `F` full screen, `Esc` back.

## Genres

Both apps have a guide to 73 genres, themes and formats, each with a short explanation and a cover that shows what
it's about. Combine several and choose whether titles need **all of** them or **any of** them.

## Why some manga have no chapters

The apps read from [MangaDex](https://mangadex.org), a community-run library. Publishers have had it remove
about 222,000 English chapters, so many famous series there have only a few chapters, or none.

- **Lists show complete manga.** Home, genres and *See all* leave out titles with chapters missing. A weekly
  [catalog job](.github/workflows/catalog.yml) counts the chapters of every manga to know which those are. Turn it off
  in Settings, or with **All chapters** on a genre's page.
- **Search finds everything** and shows how much is there, for example *12 of 200 chapters*.
- **Missing chapters are named** in the chapter list, and the reader tells you before it skips any.
- **Official chapters** that MangaDex links to (MANGA Plus, Manga UP!, K MANGA…) are listed too and open in your browser.
  Some need an account or payment.

The count is for English. In other chapter languages the lists show everything, and each manga's page still tells what's missing.

## Accounts and sync

Create an account with a username and password in either app (**Account**), then sign in to the same one in the other.

- **What syncs:** the manga in your library and how far you've read. Downloads and settings stay on each device.
- **When:** as you open or leave the app, a few seconds after you change your library, and every minute while it's open.
- **If two devices disagree,** the newest change wins. Signing out keeps everything on the device.
- Accounts are optional: everything else works without one. Use your email address as the username if you want to be
  able to reset a forgotten password.

## Downloader features

- **Parallel downloads.** Finds every chapter on a series page and downloads many chapters at once.
- **Resume anywhere.** Progress is saved, so an interrupted download picks up where it stopped.
- **Chapter PDFs.** Each chapter becomes one PDF. Re-runs only rebuild chapters that changed.
- **Volume PDFs.** Chapters are bound into volumes using real volume data from MangaDex / AniList, with a bookmark for every chapter.
- **CBZ export.** For e-readers and comic apps. Two-page spreads are split in right-to-left order.
- **Browser interface.** Run everything, watch live progress, and read your volumes in the browser.
- **Nothing extra to install.** A standalone Windows `.exe`, or `pip install` on Windows, macOS and Linux. No Poppler, no Ghostscript.

## Install

The two apps are above ([Windows](#windows-app)) and below ([Android](#android-app)). This is the downloader.

### Windows downloader (web interface)

1. Download **`mangabinder.exe`** from the [latest release](https://github.com/Preygle/manga-downloader/releases/latest).
2. Double-click it. The web interface opens in your browser, and your downloads go to `Documents\MangaBinder`.

> Windows SmartScreen may warn about an unrecognised app because the `.exe` isn't code-signed.
> Click **More info → Run anyway**.

### Command line (any OS, from PyPI)

Requires Python 3.10 or newer.

```bash
pipx install mangabinder        # recommended: isolated install, adds the command to PATH
# or
pip install mangabinder
```

Then use the [command line](#command-line). `mangabinder web` opens the same browser interface as the `.exe`.

### Android app

1. On your phone, download **`MangaBinder.apk`** from the [latest release](https://github.com/Preygle/manga-downloader/releases/latest).
2. Open it and allow your browser to install apps when Android asks. Android 8.0 or newer.

## Android app

A full manga app built on the [MangaDex](https://mangadex.org) catalogue:

- **Home** with suggestions: popular, latest updates, top rated and new titles, plus *Continue reading*
- **[Genres](#genres)**: 73 of them, which you can combine
- **Search** any manga by name, with covers everywhere
- **[Sync](#accounts-and-sync)** your library and place with the Windows app
- **Details** with description, tags and every chapter grouped by volume
- **Reader**: vertical scroll or pages (left-to-right or right-to-left), pinch and double-tap zoom, remembers your page
- **Scroll with the volume keys** while reading. If music, a video or a call is playing, they change the volume as usual
- **Downloads** run in the background, survive closing the app, and work offline
- **Export** a chapter or a whole volume as **PDF** (with a bookmark per chapter) or **CBZ**
- **Library** of the manga you saved or downloaded
- **Settings** for chapter language, content filters and data saver

<p>
  <img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/android/home.jpg" width="200" alt="Home screen with suggestions">
  <img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/android/genres.jpg" width="200" alt="Genre guide">
  <img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/android/search.jpg" width="200" alt="Search by name">
  <img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/android/chapters.jpg" width="200" alt="Chapters grouped by volume with download buttons">
</p>

<p>
  <img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/android/reader.jpg" width="200" alt="Reader">
  <img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/android/library.jpg" width="200" alt="Library">
  <img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/android/settings.jpg" width="200" alt="Settings">
</p>

The app's source is in [`android/`](android). Build it with `cd android && ./gradlew assembleDebug`.

## Using the web interface

```bash
mangabinder web                          # opens http://127.0.0.1:8765
mangabinder web --library D:\Manga       # keep downloads somewhere else
mangabinder web --host 0.0.0.0           # also reachable from other devices (no login!)
```

### 1. Download

Paste the **series page**, the page on the site that links to every chapter. Then press **Download + convert to PDF**.

<img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/screenshot-download.png" width="820" alt="Download form with each option numbered and explained">

Chapter links like `…/chapter-12` are detected automatically. Fill in **Chapter link pattern** only if a site names its chapters differently (see [Supported sites](#supported-sites)).

### 2. Watch it run

The **Activity** panel streams the output of every job live. **Stop** cancels the current job. Resume is on by default, so pressing the button again later continues from where it stopped.

### 3. Read, merge and export

Everything you've downloaded appears in the **Library**:

<img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/screenshot-library.png" width="820" alt="Library panel with each action numbered and explained">

Click a volume to read it in your browser's PDF viewer. Each chapter is bookmarked:

<img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/screenshot-reader.png" width="820" alt="A merged volume open in the browser PDF viewer">

<details>
<summary><b>Dark mode</b> follows your system setting</summary>
<br>
<img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/screenshot-dark.png" width="700" alt="MangaBinder in dark mode">
</details>

## Command line

One command runs the whole pipeline: download, then chapter PDFs, then volumes.

```bash
mangabinder download https://example.com/manga/series-name/ --volumes
```

<img src="https://raw.githubusercontent.com/Preygle/manga-downloader/master/docs/screenshot-cli.png" width="900" alt="Terminal output of a full download, convert and merge run, annotated">

Or run each step on its own:

| Command | What it does |
| --- | --- |
| `mangabinder download URL` | Download every chapter into `./<site>/<chapter>/` |
| `mangabinder convert FOLDER` | Build `FOLDER_pdf/<chapter>.pdf` from the chapter images |
| `mangabinder merge FOLDER_pdf` | Bind chapter PDFs into `FOLDER_pdf_volumes/<Title> v01.pdf`, … |
| `mangabinder cbz PDF_FOLDER` | Convert PDFs (chapters or volumes) to CBZ in `PDF_FOLDER_cbz/` |
| `mangabinder web` | Open the browser interface |
| `mangabinder gui` | Small desktop window for PDF → CBZ |

Useful options (run `mangabinder <command> --help` for all of them):

```bash
# download
mangabinder download URL --pattern title-chapter-   # only follow links containing this text
mangabinder download URL --start 120                # skip chapters before 120
mangabinder download URL --threads 8                # gentler on the site (default 16)
mangabinder download URL --fresh                    # ignore saved progress
mangabinder download URL --convert                  # also make chapter PDFs

# volumes
mangabinder merge example.com_pdf --dry-run         # print the volume plan only
mangabinder merge example.com_pdf --title "Monster"  # when the guessed title is wrong
mangabinder merge example.com_pdf --series-id <id> --source mangadex

# cbz
mangabinder cbz example.com_pdf_volumes --dpi 200 --no-split
```

## How it works

### Output layout

```
Documents/MangaBinder/                 (or the folder you ran the command in)
├── example.com/                       downloaded images, one folder per chapter
│   ├── series-chapter-1/1.jpg, 2.jpg, …
│   └── download_state.txt             finished chapters, used to resume
├── example.com_pdf/                   one PDF per chapter
├── example.com_pdf_volumes/           one PDF per volume + volume_map.json
└── example.com_pdf_volumes_cbz/       CBZ files
```

### Supported sites

MangaBinder works with the common "online reader" layout:

- The series page links to each chapter with a normal link (`<a href="…/chapter-12/">`).
- Each chapter page shows its pages as images (`<img src>`, or lazy-loaded `data-src`).

If **no chapters are found**, open any chapter, look at its address, and pass the part every chapter link shares as the pattern. For example, for `https://site.com/manga/monster-chapter-162/` use `--pattern monster-chapter-`. Sites that load pages with JavaScript only, or that need a login, aren't supported.

> **Git Bash users:** a pattern starting with `/` gets rewritten into a Windows path by Git Bash.
> Leave off the leading slash (`monster-chapter-`) or run the command from PowerShell / cmd.

### Volume mapping

The series title is guessed from the chapter names (`monster-chapter-1` → *Monster*) and looked up on **MangaDex** and **AniList**. No API key is needed.

1. **MangaDex per-chapter volume data** is used when it covers at least 70% of the chapters. This is the accurate path.
2. **Even split** across the published volume count is the fallback when no per-chapter data exists. This is *approximate*, and the run prints a warning.

Each run writes `volume_map.json` into the volumes folder. **Edit the `mapping` (chapter → volume) and re-run**. A map file always wins over a new lookup, so your corrections stick. Lookups are cached in your user cache folder.

## Download stats

The download badges at the top of this page count every Windows `.exe` and Android `.apk` downloaded
from GitHub releases, plus installs from PyPI (excluding mirrors). The
[Download stats workflow](.github/workflows/download-stats.yml) records them every 6 hours on the
`stats` branch, where **[DOWNLOADS.md](https://github.com/Preygle/manga-downloader/blob/stats/DOWNLOADS.md)**
breaks them down by platform and release, with a daily history.

## Troubleshooting

| Problem | Fix |
| --- | --- |
| "No chapters found" | Pass `--pattern` (see [Supported sites](#supported-sites)), and check the URL is the series page, not a chapter |
| Some chapters failed | Run the same command again. Finished chapters and pages are skipped |
| Wrong series picked for volumes | `--title "Exact Name"`, or `--series-id` with the MangaDex id |
| Volume boundaries slightly off | Edit `volume_map.json` in the volumes folder and run `merge --overwrite` |
| Port 8765 already in use | `mangabinder web --port 9000` (it also tries the next 9 ports automatically) |

## Development

```bash
git clone https://github.com/Preygle/manga-downloader.git
cd manga-downloader
python -m venv .venv && .venv/Scripts/activate      # macOS/Linux: source .venv/bin/activate
pip install -e ".[dev]"
pytest
```

Build the Windows executable locally:

```bash
pip install pyinstaller
pyinstaller --onefile --console --name mangabinder --icon packaging/icon.ico \
  --collect-all pypdfium2 --collect-all pypdfium2_raw --collect-data mangabinder packaging/entry.py
```

Build the Windows app (needs [Go](https://go.dev)), and run its tests:

```bash
python desktop/build.py                             # desktop/bin/MangaBinder-Desktop.exe
cd desktop && go test . && npm test
```

### Accounts in your own build

Accounts use [Firebase](https://firebase.google.com) through its REST APIs. Without a project the apps build and run
normally, just without the account features. To turn them on:

1. In the Firebase console create a project, enable **Authentication → Email/Password**, and create a **Firestore** database with these rules, which let an account reach only its own data:

   ```
   rules_version = '2';
   service cloud.firestore {
     match /databases/{database}/documents {
       match /users/{uid} {
         allow read, write: if request.auth != null && request.auth.uid == uid;
       }
     }
   }
   ```

2. Put the web app's key and project id in `firebase.properties` next to this README (`apiKey=…` and `projectId=…`), or in
   `MANGABINDER_FIREBASE_API_KEY` and `MANGABINDER_FIREBASE_PROJECT_ID`. Releases take them from repository secrets of the same names.

To try sync without Firebase, use the stand-in server in [`desktop/testdata/fake_firebase.py`](desktop/testdata/fake_firebase.py).

### Releasing

1. Bump `__version__` in `src/mangabinder/__init__.py` and merge to `master`.
2. `gh release create vX.Y.Z --generate-notes`

Publishing the release runs [`release.yml`](.github/workflows/release.yml), which builds the wheel, sdist,
`mangabinder.exe`, `MangaBinder-Desktop.exe` and the signed `MangaBinder.apk`, attaches them to the release, and uploads the wheel and sdist to PyPI with
[trusted publishing](https://docs.pypi.org/trusted-publishers/), so no API token is stored.

## Responsible use

MangaBinder is a general-purpose tool. Only download content you have the right to download, respect each site's terms of service, and support the creators by buying official releases where they're available.

## License

[MIT](LICENSE) © Mohammad Owais
