# Contributing to CourseDeck

Thanks for your interest in improving **CourseDeck**!

## Project Structure

- **`web/static/`** is the **single source of truth** for the UI (`index.html`, `styles.css`, `app.js`, `icon.svg`, `manifest.json`). Changes here automatically apply to both the desktop web app and the Android APK when rebuilt.
- **`web/server.py`** is the zero-dependency Python 3.10+ backend (standard library only — please avoid adding pip dependencies).
- **`android/`** contains the pure-Java Android app (`com.coursedeck.app`, minSdk 24, targetSdk 35) and `build_apk.py` (no Gradle required).

## Running Locally

### Web App
```bash
python3 web/server.py --db /tmp/coursedeck-dev.db --port 8000 --open
```

### Android APK (Debug Build)
Ensure `ANDROID_HOME` (or `ANDROID_SDK_ROOT`) points to an Android SDK containing `platforms/android-35/android.jar`, and `aapt2`, `d8`, `zipalign`, `apksigner`, `javac`, and `keytool` are on `PATH`:
```bash
python3 android/build_apk.py --out /tmp/CourseDeck-debug.apk
```

## Guidelines Before Opening a Pull Request

1. **Keep it zero-dependency**: Stick to Python's standard library on `web/` and Android framework APIs on `android/`.
2. **Android ICU regex safety**: Inside Java `Pattern.compile(...)`, always escape literal `-` inside character classes (`[\\-._)]`) so Android's ICU regex engine never throws `PatternSyntaxException`.
3. **Never commit sensitive or generated files**: Do not commit `*.db`, `*.jks`, `*.keystore`, `*.apk`, or any personal/copyrighted media files.
4. **Test both platforms when touching `web/static/`**: Verify desktop browser behavior (dark/light theme, folder picker, CC toggle, playback) as well as Android WebView feature-gating (`Boolean(window.AndroidBridge)`).
5. **Respect trademarks & copyrights**: Keep all code, icons, documentation, and examples neutral and independent of third-party learning platforms.
