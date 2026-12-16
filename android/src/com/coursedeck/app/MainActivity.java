package com.coursedeck.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_OPEN_FOLDER = 1001;
    private static final String PREFS_NAME = "coursedeck_prefs";
    private static final String KEY_TREE_URI = "tree_uri";

    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();

    private DatabaseHelper db;
    private CourseCatalog catalog;
    private LocalHttpServer httpServer;

    private FrameLayout rootLayout;
    private FrameLayout webContainer;
    private WebView webView;
    private FrameLayout fullscreenContainer;
    private LinearLayout startupSplash;

    private View customFullscreenView;
    private WebChromeClient.CustomViewCallback customViewCallback;

    private int insetTop = 0;
    private int insetBottom = 0;
    private int insetLeft = 0;
    private int insetRight = 0;
    private volatile int serverPort = 8765;
    private volatile boolean pageLoaded = false;
    private volatile boolean destroyed = false;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        try {
            initUiAndStart();
        } catch (Throwable t) {
            showCrashScreen("Startup failed", t);
        }
    }

    private void initUiAndStart() {
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.parseColor("#181920"));

        webContainer = new FrameLayout(this);
        webContainer.setBackgroundColor(Color.parseColor("#111216"));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#111216"));
        setupWebView();
        webContainer.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        startupSplash = buildStartupSplash();
        webContainer.addView(startupSplash, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        rootLayout.addView(webContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        fullscreenContainer = new FrameLayout(this);
        fullscreenContainer.setBackgroundColor(Color.BLACK);
        fullscreenContainer.setVisibility(View.GONE);
        rootLayout.addView(fullscreenContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Handle Android 15/16 edge-to-edge system bar, cutout & IME insets cleanly
        rootLayout.setOnApplyWindowInsetsListener((v, insets) -> {
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars()
                                    | WindowInsets.Type.ime()
                                    | WindowInsets.Type.displayCutout()
                    );
                    insetTop = bars.top;
                    insetBottom = bars.bottom;
                    insetLeft = bars.left;
                    insetRight = bars.right;
                } else {
                    insetTop = insets.getSystemWindowInsetTop();
                    insetBottom = insets.getSystemWindowInsetBottom();
                    insetLeft = insets.getSystemWindowInsetLeft();
                    insetRight = insets.getSystemWindowInsetRight();
                }
                applyContainerInsets();
            } catch (Throwable ignored) {}
            return insets;
        });

        setContentView(rootLayout);

        // Configure system bars ONLY after setContentView and view attachment (avoids Android 15/16 crash)
        rootLayout.post(() -> {
            if (isAlive()) {
                configureSystemBars(false);
            }
        });

        db = new DatabaseHelper(this);
        catalog = new CourseCatalog(this, db);
        httpServer = new LocalHttpServer(this, db, catalog);

        // Start local HTTP server & restore saved SAF folder off the main thread
        bgExecutor.submit(() -> {
            try {
                serverPort = httpServer.start();
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (isAlive()) {
                        showCrashScreen("Failed to start local server", t);
                    }
                });
                return;
            }

            try {
                Uri savedUri = loadSavedValidTreeUri();
                if (savedUri != null) {
                    try {
                        catalog.scanTree(savedUri);
                    } catch (Throwable ignored) {
                        catalog.clearFolder();
                    }
                }
            } catch (Throwable ignored) {}

            runOnUiThread(() -> {
                if (isAlive()) {
                    loadWebApp();
                }
            });
        });
    }

    private boolean isAlive() {
        return !destroyed && !isFinishing() && !isDestroyed();
    }

    private LinearLayout buildStartupSplash() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setGravity(Gravity.CENTER);
        ll.setBackgroundColor(Color.parseColor("#111216"));

        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminate(true);
        ll.addView(pb);

        TextView tv = new TextView(this);
        tv.setText("Loading CourseDeck...");
        tv.setTextColor(Color.parseColor("#d1d7dc"));
        tv.setTextSize(15f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 32;
        ll.addView(tv, lp);
        return ll;
    }

    private void loadWebApp() {
        if (!isAlive() || webView == null) return;
        if (startupSplash != null) {
            startupSplash.setVisibility(View.GONE);
        }
        webView.loadUrl("http://127.0.0.1:" + serverPort + "/");
    }

    private void showCrashScreen(String title, Throwable t) {
        StringWriter sw = new StringWriter();
        if (t != null) {
            t.printStackTrace(new PrintWriter(sw));
        }
        final String fullReport = title + "\nAndroid API: " + Build.VERSION.SDK_INT
                + " (" + Build.VERSION.RELEASE + ")\n\n" + sw.toString();

        // Best-effort write crash log to app external dir
        try {
            File dir = getExternalFilesDir(null);
            if (dir != null) {
                File out = new File(dir, "last_crash.txt");
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(fullReport.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable ignored) {}

        try {
            LinearLayout container = new LinearLayout(this);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setBackgroundColor(Color.parseColor("#111216"));
            container.setPadding(40, 120, 40, 80);

            TextView heading = new TextView(this);
            heading.setText("CourseDeck Error");
            heading.setTextColor(Color.parseColor("#ff6b6b"));
            heading.setTextSize(20f);
            heading.setTypeface(Typeface.DEFAULT_BOLD);
            container.addView(heading);

            Button copyBtn = new Button(this);
            copyBtn.setText("Copy Error Details");
            copyBtn.setOnClickListener(v -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("CourseDeckCrash", fullReport));
                        Toast.makeText(this, "Copied error log", Toast.LENGTH_SHORT).show();
                    }
                } catch (Throwable ignored) {}
            });
            LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            btnLp.topMargin = 24;
            btnLp.bottomMargin = 24;
            container.addView(copyBtn, btnLp);

            ScrollView scroll = new ScrollView(this);
            TextView trace = new TextView(this);
            trace.setText(fullReport);
            trace.setTextColor(Color.parseColor("#e5e7eb"));
            trace.setTextSize(12f);
            trace.setTypeface(Typeface.MONOSPACE);
            trace.setTextIsSelectable(true);
            scroll.addView(trace);
            container.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            setContentView(container);
        } catch (Throwable ignored) {
            Toast.makeText(this, title + ": " + (t != null ? t.getMessage() : ""), Toast.LENGTH_LONG).show();
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        if (Build.VERSION.SDK_INT >= 26) {
            webView.setWebViewClient(new Api26WebViewClient());
        } else {
            webView.setWebViewClient(new BaseWebViewClient());
        }

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customFullscreenView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customFullscreenView = view;
                customViewCallback = callback;
                fullscreenContainer.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                fullscreenContainer.setVisibility(View.VISIBLE);
                webContainer.setVisibility(View.GONE);
                try {
                    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                } catch (Throwable ignored) {}
                configureSystemBars(true);
            }

            @Override
            public void onHideCustomView() {
                exitCustomFullscreen();
            }
        });

        webView.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            String filename = "download";
            if (contentDisposition != null && contentDisposition.contains("filename=")) {
                int idx = contentDisposition.indexOf("filename=");
                filename = contentDisposition.substring(idx + 9).replace("\"", "").trim();
            }
            downloadFromLocalServer(url, filename);
        });
    }

    private class BaseWebViewClient extends WebViewClient {
        @Override
        public void onPageFinished(WebView view, String url) {
            pageLoaded = true;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (uri == null) return false;
            String host = uri.getHost();
            if ("127.0.0.1".equals(host) || "localhost".equals(host)) {
                return false;
            }
            openExternalUrlInternal(uri.toString());
            return true;
        }
    }

    private class Api26WebViewClient extends BaseWebViewClient {
        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            if (!isAlive()) return true;
            try {
                if (webContainer != null && webView != null) {
                    webContainer.removeView(webView);
                    webView.destroy();
                    webView = new WebView(MainActivity.this);
                    webView.setBackgroundColor(Color.parseColor("#111216"));
                    setupWebView();
                    webContainer.addView(webView, 0, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    loadWebApp();
                }
            } catch (Throwable ignored) {}
            return true;
        }
    }

    private void applyContainerInsets() {
        if (webContainer == null) return;
        if (customFullscreenView != null) {
            webContainer.setPadding(0, 0, 0, 0);
        } else {
            webContainer.setPadding(insetLeft, insetTop, insetRight, insetBottom);
        }
    }

    private void configureSystemBars(boolean fullscreen) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController ctrl = getWindow() != null ? getWindow().getInsetsController() : null;
                if (ctrl != null) {
                    if (fullscreen) {
                        ctrl.hide(WindowInsets.Type.systemBars());
                        ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    } else {
                        ctrl.show(WindowInsets.Type.systemBars());
                        ctrl.setSystemBarsAppearance(0,
                                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                    }
                }
            } else {
                View decor = getWindow() != null ? getWindow().getDecorView() : null;
                if (decor != null) {
                    if (fullscreen) {
                        decor.setSystemUiVisibility(
                                View.SYSTEM_UI_FLAG_FULLSCREEN
                                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        );
                    } else {
                        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
                    }
                }
            }
        } catch (Throwable ignored) {}
        applyContainerInsets();
    }

    private void exitCustomFullscreen() {
        if (customFullscreenView == null) return;
        fullscreenContainer.removeView(customFullscreenView);
        fullscreenContainer.setVisibility(View.GONE);
        webContainer.setVisibility(View.VISIBLE);
        customFullscreenView = null;
        if (customViewCallback != null) {
            customViewCallback.onCustomViewHidden();
            customViewCallback = null;
        }
        try {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        } catch (Throwable ignored) {}
        configureSystemBars(false);
    }

    private Uri loadSavedValidTreeUri() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            String raw = prefs.getString(KEY_TREE_URI, null);
            if (raw == null || raw.isEmpty()) return null;
            Uri uri = Uri.parse(raw);
            List<UriPermission> perms = getContentResolver().getPersistedUriPermissions();
            for (UriPermission p : perms) {
                if (uri.equals(p.getUri()) && p.isReadPermission()) {
                    return uri;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private void launchFolderPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        if (Build.VERSION.SDK_INT >= 26 && catalog != null && catalog.getTreeUri() != null) {
            try {
                Uri tree = catalog.getTreeUri();
                String docId = DocumentsContract.getTreeDocumentId(tree);
                Uri docUri = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
                intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, docUri);
            } catch (Throwable ignored) {}
        }
        try {
            startActivityForResult(intent, REQ_OPEN_FOLDER);
        } catch (Throwable e) {
            Toast.makeText(this, "No folder picker available on this device", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_OPEN_FOLDER || resultCode != RESULT_OK || data == null) return;

        Uri treeUri = data.getData();
        if (treeUri == null) return;

        try {
            final int takeFlags = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
            getContentResolver().takePersistableUriPermission(
                    treeUri,
                    takeFlags != 0 ? takeFlags : Intent.FLAG_GRANT_READ_URI_PERMISSION
            );
        } catch (Throwable ignored) {
            // Some custom providers don't support persistable grants; continue with temporary read access
        }

        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(KEY_TREE_URI, treeUri.toString())
                .apply();

        if (pageLoaded) {
            evalJs("window.onAndroidScanStart && window.onAndroidScanStart('')");
        }

        bgExecutor.submit(() -> {
            try {
                catalog.scanTree(treeUri);
                runOnUiThread(() -> {
                    if (!isAlive()) return;
                    if (pageLoaded) {
                        evalJs("window.onAndroidFolderSelected && window.onAndroidFolderSelected()");
                    } else {
                        loadWebApp();
                    }
                });
            } catch (Throwable e) {
                String msg = JSONObject.quote("Could not read folder: " + e.getMessage());
                runOnUiThread(() -> {
                    if (isAlive()) {
                        evalJs("window.onAndroidScanError && window.onAndroidScanError(" + msg + ")");
                    }
                });
            }
        });
    }

    private void evalJs(String script) {
        if (isAlive() && webView != null) {
            try {
                webView.evaluateJavascript(script, null);
            } catch (Throwable ignored) {}
        }
    }

    private void openExternalUrlInternal(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(i);
        } catch (Throwable e) {
            Toast.makeText(this, "Cannot open link", Toast.LENGTH_SHORT).show();
        }
    }

    private void downloadFromLocalServer(String urlOrPath, String fallbackName) {
        String fullUrl = urlOrPath.startsWith("http")
                ? urlOrPath
                : ("http://127.0.0.1:" + serverPort + (urlOrPath.startsWith("/") ? urlOrPath : "/" + urlOrPath));
        String safeName = (fallbackName == null || fallbackName.trim().isEmpty())
                ? "course_resource"
                : fallbackName.replaceAll("[\\\\/:*?\"<>|]", "_").trim();

        bgExecutor.submit(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(fullUrl).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(30000);
                int code = conn.getResponseCode();
                if (code != 200) {
                    runOnUiThread(() -> Toast.makeText(this, "Download failed (" + code + ")", Toast.LENGTH_SHORT).show());
                    return;
                }
                String disp = conn.getHeaderField("Content-Disposition");
                String finalName = safeName;
                if (disp != null && disp.contains("filename=")) {
                    int idx = disp.indexOf("filename=");
                    String parsed = disp.substring(idx + 9).replace("\"", "").trim();
                    if (!parsed.isEmpty()) finalName = parsed.replaceAll("[\\\\/:*?\"<>|]", "_");
                }
                String mime = conn.getContentType();
                if (mime == null || mime.isEmpty()) mime = "application/octet-stream";
                int semi = mime.indexOf(';');
                if (semi > 0) mime = mime.substring(0, semi).trim();

                try (InputStream in = conn.getInputStream()) {
                    if (Build.VERSION.SDK_INT >= 29) {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.Downloads.DISPLAY_NAME, finalName);
                        cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                        cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CourseDeck");
                        ContentResolver cr = getContentResolver();
                        Uri dest = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                        if (dest == null) throw new Exception("MediaStore insert failed");
                        try (OutputStream out = cr.openOutputStream(dest)) {
                            if (out == null) throw new Exception("OutputStream null");
                            copyStream(in, out);
                        }
                    } else {
                        File dir = new File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "CourseDeck");
                        if (!dir.exists()) dir.mkdirs();
                        File dest = new File(dir, finalName);
                        try (OutputStream out = new FileOutputStream(dest)) {
                            copyStream(in, out);
                        }
                    }
                }
                String savedLabel = finalName;
                runOnUiThread(() -> Toast.makeText(this, "Saved to Downloads/CourseDeck/" + savedLabel, Toast.LENGTH_LONG).show());
            } catch (Throwable e) {
                runOnUiThread(() -> Toast.makeText(this, "Download error: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private static void copyStream(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        out.flush();
    }

    @Override
    public void onBackPressed() {
        if (customFullscreenView != null) {
            exitCustomFullscreen();
            return;
        }
        if (pageLoaded && webView != null && isAlive()) {
            try {
                webView.evaluateJavascript("window.handleAndroidBack ? window.handleAndroidBack() : 'exit'", value -> {
                    if (isAlive() && (value == null || !value.contains("handled"))) {
                        finish();
                    }
                });
                return;
            } catch (Throwable ignored) {}
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (httpServer != null) httpServer.stop();
        bgExecutor.shutdownNow();
        if (webView != null) {
            try {
                webView.destroy();
            } catch (Throwable ignored) {}
            webView = null;
        }
        if (db != null) {
            try {
                db.close();
            } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }

    private class AndroidBridge {
        @JavascriptInterface
        public void pickFolder() {
            runOnUiThread(() -> {
                if (isAlive()) launchFolderPicker();
            });
        }

        @JavascriptInterface
        public void openExternalUrl(String url) {
            if (url != null && !url.isEmpty()) {
                runOnUiThread(() -> {
                    if (isAlive()) openExternalUrlInternal(url);
                });
            }
        }

        @JavascriptInterface
        public void downloadFile(String url, String filename) {
            if (url != null && !url.isEmpty()) {
                downloadFromLocalServer(url, filename);
            }
        }

        @JavascriptInterface
        public void copyText(String text) {
            if (text == null) return;
            runOnUiThread(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("CourseDeck", text));
                    }
                } catch (Throwable ignored) {}
            });
        }

        @JavascriptInterface
        public void setKeepScreenOn(boolean keepOn) {
            runOnUiThread(() -> {
                if (!isAlive()) return;
                try {
                    if (keepOn) {
                        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    } else {
                        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    }
                } catch (Throwable ignored) {}
            });
        }
    }
}
