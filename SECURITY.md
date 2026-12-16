# Security Policy

## Security & Privacy Model

CourseDeck is designed to run **100% locally and offline**:

- **No External Network Traffic**: Neither the web server nor the Android app sends telemetry, analytics, or course metadata to any remote server.
- **Host-Only Filesystem Picker**: When running `web/server.py` (which binds `0.0.0.0` by default to allow optional LAN playback from another device on your Wi-Fi), all filesystem browsing and folder selection endpoints (`/api/fs/browse`, `/api/fs/native-pick`, `POST /api/folder`) are strictly limited to `localhost` (`127.0.0.1` / `::1`). Remote LAN devices receive `403 Forbidden`.
  - If you do not need LAN access at all, run with `--host 127.0.0.1`.
- **Path Traversal Protection**: All file-serving endpoints validate resolved paths against the active course root directory (`is_relative_to`) on desktop and map strictly through indexed Storage Access Framework document URIs on Android.
- **Minimal Android Permissions**: The Android app only requests `INTERNET` and `ACCESS_NETWORK_STATE` (for its local embedded HTTP streaming server and optional LAN URL display) and reads user-selected folders via Android's scoped Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`).
- **APK Integrity Verification**: Official APKs are published exclusively on [GitHub Releases](https://github.com/benhub42/coursedeck/releases) with a SHA-256 checksum. Verify the hash before installing APKs shared elsewhere:
  ```bash
  sha256sum CourseDeck.apk
  ```

## Reporting a Vulnerability

If you discover a security vulnerability (for example, a path traversal bug, XSS in article/resource rendering, or LAN access bypass):

1. Please **do not** disclose exploit details publicly before a fix is available.
2. Report it privately using GitHub's **Security Advisories** tab on this repository (or open a minimal issue asking for a private contact channel).
3. Include clear reproduction steps and the affected version/platform so we can verify and patch it promptly.
