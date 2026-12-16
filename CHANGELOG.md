# Changelog

All notable changes to **CourseDeck** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.0-beta.1] - 2026-12-16

### Added
- **Standalone Android App (`com.coursedeck.app`, ~129 KB APK)**:
  - Native Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) folder picker with persistent folder permissions across restarts.
  - Embedded multi-threaded HTTP/1.1 Range streaming server (`LocalHttpServer.java`) for smooth HD scrubbing.
  - Native Android `PdfRenderer` page viewer for inline PDF reading.
  - Android 15 / Android 16 (API 35–36) edge-to-edge `WindowInsets` & display cutout support, background server initialization, WebView renderer recovery, and an on-screen copyable crash viewer for diagnostics.
  - Clean adaptive Indigo stacked-cards launcher icon + 96×96 fallback PNGs.
- **Zero-Dependency Desktop / Web Server (`web/server.py`)**:
  - Cross-platform launchers for Windows (`start-windows.bat`), macOS (`start-mac.command`), Linux (`start-linux.sh`), and Termux (`start-termux.sh`).
  - Browser onboarding & folder picker modal (`GET /api/fs/browse`, `POST /api/folder`) plus optional native OS System Dialog (`POST /api/fs/native-pick`), restricted strictly to `localhost`.
  - Remembers the user's selected folder in SQLite `app_settings` (with optional `--dir` CLI override).
  - Auto-detection of multi-course libraries, sectioned course folders, and flat video folders, plus `.courseignore` and `--ignore` support.
- **Unified Study UI (`web/static/`)**:
  - Custom video player with playback speed (`0.5×`–`2.5×`), keyboard shortcuts, theater mode, PiP, mobile double-tap seek, and auto-play next lecture.
  - Multi-language `.vtt`/`.srt` closed captions with pinned **CC Off** toggle and persisted caption preference.
  - Interactive synced transcript, timestamped study notes with Markdown export, course-wide search, and inline `.html` / `.pdf` / `.docx` / code viewers.
  - Dark & light themes with Indigo brand palette.
- **Reproducible No-Gradle APK Builder (`android/build_apk.py`)**:
  - Bundles `web/static/` automatically, supports release signing via environment variables (`CD_KEYSTORE_PATH`, `CD_KEY_ALIAS`, `CD_STORE_PASS`, `CD_KEY_PASS`), and outputs APK SHA-256 checksums.
