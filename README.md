<p align="center">
  <img src="web/static/icon.svg" alt="CourseDeck Logo" width="84" height="84" />
</p>

<h1 align="center">CourseDeck</h1>

<p align="center">
  <strong>Zero-dependency offline course player for Android, Windows, macOS, Linux, and Termux.</strong><br/>
  Turn any local folder of video lectures, subtitles, PDFs, and study resources into a clean, structured learning workspace — 100% offline.
</p>

<p align="center">
  <a href="https://github.com/benhub42/coursedeck/releases"><img src="https://img.shields.io/badge/Android-APK%20(~129%20KB)-6366f1?style=flat-square" alt="Android APK" /></a>
  <img src="https://img.shields.io/badge/Android%20Support-API%2024--36%20(7.0--16)-4f46e5?style=flat-square" alt="Android 7 to 16" />
  <img src="https://img.shields.io/badge/Desktop-Python%203.10%2B%20(Stdlib)-3b82f6?style=flat-square" alt="Python 3.10+" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-22c55e?style=flat-square" alt="MIT License" /></a>
</p>

---

## Why CourseDeck?

Watching offline courses, university lectures, conference talks, or creator downloads out of a raw file manager breaks focus — you lose track of progress, struggle with multi-language subtitles, and have nowhere to keep timestamped notes.

**CourseDeck** wraps your local folders in a focused, distraction-free course interface with **zero external dependencies**, **no accounts**, and **no cloud tracking**.

---

## Features

- **Choose Any Folder (Android & Web)**:
  - **Android**: Uses Android's Storage Access Framework (`Choose Folder`) — pick any folder without broad storage permissions or background tools.
  - **Web / Desktop**: Starts cleanly with no folder selected until you pick one in the built-in browser folder picker (or native OS System Dialog on Windows/macOS/Linux), and remembers your choice across restarts.
- **Smart Layout Auto-Detection**: Works out of the box with multi-course libraries, sectioned course folders (`01 - Intro/`, `02 - Lab/`), and flat folders of video files.
- **Custom Study Video Player**:
  - Playback speed (`0.5×` – `2.5×`), theater mode, Picture-in-Picture, resume where you left off, and optional auto-play next lecture.
  - Mobile-friendly sticky player, double-tap ±10s seek, and fullscreen landscape rotation.
  - Multi-language `.vtt` and `.srt` closed captions with a pinned **CC Off** toggle.
- **Synced Interactive Transcript**: Auto-scrolling clickable transcript cues that jump straight to that timestamp.
- **Timestamped Study Notes & Markdown Export**: Save notes anchored to exact video moments, filter by lecture or course, and export all course notes as `.md`.
- **Built-in Resource Viewer**: Read `.html` articles, `.pdf` documents (native `PdfRenderer` on Android, inline viewer on desktop), `.docx` text previews, scripts/code files, and external reference links without leaving the app.
- **Course-Wide Search**: Search lecture titles, subtitle transcripts, resources, and your own notes simultaneously.
- **Optional Local Wi-Fi (LAN) Sync**: Watch on your PC browser while running on another device on the same Wi-Fi — progress and notes stay synced locally.
- **Dark & Light Themes**: Indigo-accented dark-first design with instant theme switching.
- **Tiny & Zero-Dependency**: Pure Python 3 standard library for desktop/web, and pure Java Android SDK (~129 KB APK) backed by local SQLite.

---

## Quick Start

### Option 1: Android App (Standalone APK)

1. Download **`CourseDeck.apk`** from [GitHub Releases](https://github.com/benhub42/coursedeck/releases).
2. Verify the APK's **SHA-256** checksum against the release notes (recommended).
3. Install on **Android 7.0 – Android 16** (API 24+).
4. Open **CourseDeck**, tap **Choose Course Folder**, and pick either a single course folder or a parent folder containing multiple courses.

---

### Option 2: Windows, macOS, Linux, or Termux (Web Player)

**Requirements:** Python **3.10+** (optional: `ffprobe` from FFmpeg for instant upfront duration indexing; without it, video durations are captured automatically when played).

Clone or download this repository, then start the local server:

#### Windows
Double-click **`web/start-windows.bat`**, or run in Command Prompt / PowerShell:
```bat
python web\server.py --open
```

#### macOS
Double-click **`web/start-mac.command`** in Finder *(first time: right-click → Open, or `chmod +x web/start-mac.command`)*, or run in Terminal:
```bash
./web/start-mac.command
```

#### Linux
```bash
chmod +x web/start-linux.sh
./web/start-linux.sh
```

#### Android (Termux)
```bash
bash web/start-termux.sh
```

CourseDeck opens at `http://localhost:8000` with a **Choose Course Folder** screen — pick any folder on your machine and start learning!

#### Optional CLI Flags
```text
--dir PATH        Start directly with a specific folder (skips initial folder picker)
--port PORT       Server port (default: 8000)
--host HOST       Bind host (default: 0.0.0.0 for optional LAN access; use 127.0.0.1 for local-only)
--db PATH         Custom SQLite database path (default: web/coursedeck.db)
--ignore PATTERN  Case-insensitive filename/folder substring to skip (repeatable)
--open            Open the default browser automatically on startup
```

You can also place an optional `.courseignore` file in your courses directory (one substring per line, `#` for comments) to skip custom clutter files or folders.

---

## Keyboard Shortcuts (Desktop)

| Key | Action |
| --- | --- |
| `Space` or `K` | Play / Pause |
| `←` / `J` | Rewind 10 seconds |
| `→` / `L` | Forward 10 seconds |
| `M` | Mute / Unmute |
| `C` | Toggle Closed Captions (On / Off) |
| `F` | Toggle Fullscreen |
| `T` | Toggle Theater Mode |
| `N` | Jump to Notes & capture current timestamp |
| `/` | Focus Course Search |
| `Esc` | Close active modal / menu |

---

## Supported Folder Layouts

CourseDeck automatically recognizes all three common layouts:

```text
# 1. Multi-course library folder
MyCourses/
├── Python Fundamentals/
│   ├── 01 - Getting Started/
│   │   ├── 01 - Welcome.mp4
│   │   ├── 01 - Welcome_en.vtt
│   │   └── slides.pdf
│   └── 02 - Variables/
└── Web Security Lab/

# 2. Single sectioned course folder
Python Fundamentals/
├── 01 - Getting Started/
└── 02 - Variables/

# 3. Flat video folder
Conference Talks/
├── 01 - Keynote.mp4
└── 02 - Deep Dive.mp4
```

**Supported media & study files:**
- **Videos:** `.mp4`, `.webm`, `.mkv`, `.m4v`, `.mov`
- **Articles:** `.html`, `.htm`
- **Subtitles:** `.vtt`, `.srt` (auto-matched by lecture filename, e.g., `01 - Intro_en.vtt`, `01 - Intro.es.srt`)
- **Documents & Resources:** `.pdf`, `.docx`, `.txt`, `.md`, code/scripts (`.py`, `.js`, `.sh`, `.sql`, `.json`, `.yaml`, etc.), and `external-assets-links.txt`

---

## Architecture

```text
coursedeck/
├── web/
│   ├── server.py               # Zero-dependency HTTP/1.1 + Range + SQLite backend
│   ├── start-windows.bat       # Windows launcher
│   ├── start-mac.command       # macOS Finder / Terminal launcher
│   ├── start-linux.sh          # Linux launcher
│   ├── start-termux.sh         # Android Termux launcher
│   └── static/                 # Single source of truth UI (shared with Android APK)
│       ├── index.html
│       ├── styles.css
│       ├── app.js
│       ├── icon.svg
│       └── manifest.json
└── android/
    ├── AndroidManifest.xml     # com.coursedeck.app (minSdk 24, targetSdk 35)
    ├── build_apk.py            # Standalone APK builder (no Gradle required)
    ├── res/                    # Adaptive icons, themes, network security config
    └── src/com/coursedeck/app/ # MainActivity, LocalHttpServer, CourseCatalog, DatabaseHelper, Utils
```

---

## Building the Android APK from Source

Requires **JDK 11+** and Android SDK build tools (`aapt2`, `d8`, `zipalign`, `apksigner`, `keytool`, and `android.jar` API 35+) on `PATH`, with `ANDROID_HOME` (or `ANDROID_SDK_ROOT`) set.

### Debug Build (for testing / contributors)
```bash
python3 android/build_apk.py
```
Automatically bundles `web/static/`, signs with a temporary local debug keystore, and outputs `dist/CourseDeck.apk` with its SHA-256 hash.

### Release Build (with your own private keystore)
```bash
export CD_KEYSTORE_PATH="/path/to/your-release.jks"
export CD_KEY_ALIAS="coursedeck"
export CD_STORE_PASS="your-keystore-password"
export CD_KEY_PASS="your-key-password"
python3 android/build_apk.py --out dist/CourseDeck.apk
```

---

## Privacy, Security & Disclaimer

- **100% Local & Offline:** CourseDeck makes zero external network calls, includes no analytics or trackers, and stores all progress, bookmarks, and notes locally in SQLite.
- **Host-Only Folder Picker:** On the web server, filesystem browsing and folder selection (`/api/fs/*`, `POST /api/folder`) are strictly restricted to `localhost` clients (`403 Forbidden` for remote LAN viewers). See [SECURITY.md](SECURITY.md) for details.
- **Bring Your Own Media:** CourseDeck is an independent local media player intended strictly for organizing and studying your own legally obtained offline courses and educational videos. It does not download, scrape, host, or bundle any course content, and is not affiliated with or endorsed by any online learning platform.

---

## Contributing & Changelog

- See [CONTRIBUTING.md](CONTRIBUTING.md) for development setup and PR guidelines.
- See [CHANGELOG.md](CHANGELOG.md) for release history.

## License

Released under the [MIT License](LICENSE).
