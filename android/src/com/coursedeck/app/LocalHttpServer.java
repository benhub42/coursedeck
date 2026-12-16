package com.coursedeck.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LocalHttpServer {

    private final Context context;
    private final DatabaseHelper db;
    private final CourseCatalog catalog;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Object pdfLock = new Object();

    private ServerSocket serverSocket;
    private volatile boolean running;
    private int port = 8765;

    public LocalHttpServer(Context context, DatabaseHelper db, CourseCatalog catalog) {
        this.context = context.getApplicationContext();
        this.db = db;
        this.catalog = catalog;
    }

    public int start() throws IOException {
        InetAddress anyAddr = InetAddress.getByAddress(new byte[]{0, 0, 0, 0});
        InetAddress loopAddr = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        InetSocketAddress[] candidates = new InetSocketAddress[]{
                new InetSocketAddress(anyAddr, 8765),
                new InetSocketAddress(anyAddr, 0),
                new InetSocketAddress(loopAddr, 8765),
                new InetSocketAddress(loopAddr, 0)
        };

        IOException lastErr = null;
        ServerSocket bound = null;
        for (InetSocketAddress addr : candidates) {
            ServerSocket ss = null;
            try {
                ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(addr);
                bound = ss;
                break;
            } catch (IOException e) {
                lastErr = e;
                try {
                    if (ss != null) ss.close();
                } catch (IOException ignored) {}
            } catch (SecurityException se) {
                lastErr = new IOException(se.getMessage(), se);
                try {
                    if (ss != null) ss.close();
                } catch (IOException ignored) {}
            }
        }
        if (bound == null) {
            throw (lastErr != null ? lastErr : new IOException("Unable to bind local HTTP server"));
        }

        serverSocket = bound;
        port = serverSocket.getLocalPort();
        running = true;

        Thread acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket client = serverSocket.accept();
                    if (!running) {
                        try { client.close(); } catch (IOException ignored) {}
                        break;
                    }
                    executor.submit(() -> handleClient(client));
                } catch (Throwable e) {
                    if (!running) break;
                }
            }
        }, "CourseDeck-Accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return port;
    }

    public int getPort() {
        return port;
    }

    public void stop() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {}
        executor.shutdownNow();
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(30000);
            BufferedInputStream in = new BufferedInputStream(s.getInputStream(), 16384);
            OutputStream out = s.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;

            String method = parts[0].toUpperCase(Locale.ROOT);
            String fullTarget = parts[1];

            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(
                            line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).trim()
                    );
                }
            }

            String route = fullTarget;
            String rawQuery = "";
            int qIdx = fullTarget.indexOf('?');
            if (qIdx >= 0) {
                route = fullTarget.substring(0, qIdx);
                rawQuery = fullTarget.substring(qIdx + 1);
            }
            Map<String, String> qs = Utils.parseQuery(rawQuery);

            if ("POST".equals(method)) {
                byte[] body = readBody(in, headers);
                handlePost(route, body, out);
            } else if ("DELETE".equals(method)) {
                handleDelete(route, qs, out);
            } else if ("GET".equals(method) || "HEAD".equals(method)) {
                handleGetOrHead(route, qs, headers, "HEAD".equals(method), out);
            } else {
                sendJson(out, 405, "{\"error\":\"Method not allowed\"}");
            }
        } catch (Throwable ignored) {
            // Normal client disconnects during Range video scrubbing
        }
    }

    private void handlePost(String route, byte[] bodyBytes, OutputStream out) throws IOException {
        JSONObject data;
        try {
            String raw = new String(bodyBytes, StandardCharsets.UTF_8);
            data = raw.trim().isEmpty() ? new JSONObject() : new JSONObject(raw);
        } catch (Exception e) {
            data = new JSONObject();
        }

        try {
            if ("/api/progress".equals(route)) {
                String courseId = data.optString("course_id", "").trim();
                String lectureId = data.optString("lecture_id", "").trim();
                if (courseId.isEmpty() || lectureId.isEmpty()) {
                    sendErrorJson(out, 400, "Missing course_id or lecture_id");
                    return;
                }
                Double pos = data.has("position") && !data.isNull("position") ? data.optDouble("position") : null;
                Double dur = data.has("duration") && !data.isNull("duration") ? data.optDouble("duration") : null;
                Boolean comp = data.has("completed") && !data.isNull("completed") ? data.optBoolean("completed") : null;
                Double rate = data.has("playback_rate") && !data.isNull("playback_rate") ? data.optDouble("playback_rate") : null;
                String lang = data.has("subtitle_lang") && !data.isNull("subtitle_lang") ? data.optString("subtitle_lang") : null;
                boolean touch = data.optBoolean("touch_last_lecture", true);

                JSONObject updated = db.upsertProgress(courseId, lectureId, pos, dur, comp, rate, lang, touch);
                JSONObject resp = new JSONObject();
                resp.put("ok", true);
                resp.put("progress", updated);
                sendJson(out, 200, resp.toString());
                return;
            }

            if ("/api/duration".equals(route)) {
                String path = data.optString("path", "").trim();
                double duration = data.optDouble("duration", 0.0);
                if (!path.isEmpty() && duration > 0) {
                    catalog.updateRuntimeDuration(path, duration);
                }
                sendJson(out, 200, "{\"ok\":true}");
                return;
            }

            if ("/api/bookmark".equals(route)) {
                String courseId = data.optString("course_id", "").trim();
                String lectureId = data.optString("lecture_id", "").trim();
                if (courseId.isEmpty() || lectureId.isEmpty()) {
                    sendErrorJson(out, 400, "Missing course_id or lecture_id");
                    return;
                }
                Boolean explicit = data.has("bookmarked") && !data.isNull("bookmarked") ? data.optBoolean("bookmarked") : null;
                boolean val = db.toggleBookmark(courseId, lectureId, explicit);
                JSONObject resp = new JSONObject();
                resp.put("ok", true);
                resp.put("bookmarked", val);
                sendJson(out, 200, resp.toString());
                return;
            }

            if ("/api/notes".equals(route)) {
                String courseId = data.optString("course_id", "").trim();
                String lectureId = data.optString("lecture_id", "").trim();
                String content = data.optString("content", "").trim();
                if (courseId.isEmpty() || lectureId.isEmpty() || content.isEmpty()) {
                    sendErrorJson(out, 400, "Course, lecture, and note content are required");
                    return;
                }
                Long noteId = data.has("id") && !data.isNull("id") ? data.optLong("id") : null;
                JSONObject note = db.saveNote(
                        courseId,
                        lectureId,
                        data.optString("section_title", ""),
                        data.optString("lecture_title", ""),
                        data.optDouble("timestamp", 0.0),
                        content,
                        noteId
                );
                JSONObject resp = new JSONObject();
                resp.put("ok", true);
                resp.put("note", note);
                sendJson(out, 200, resp.toString());
                return;
            }

            if ("/api/rescan".equals(route)) {
                catalog.rescan();
                JSONObject resp = new JSONObject();
                resp.put("ok", true);
                resp.put("courses", catalog.listCoursesWithProgress());
                sendJson(out, 200, resp.toString());
                return;
            }

            sendErrorJson(out, 404, "Unknown POST endpoint");
        } catch (Exception e) {
            sendErrorJson(out, 500, "Server error: " + e.getMessage());
        }
    }

    private void handleDelete(String route, Map<String, String> qs, OutputStream out) throws IOException {
        if ("/api/notes".equals(route)) {
            String idStr = qs.get("id");
            if (idStr == null || !idStr.matches("^\\d+$")) {
                sendErrorJson(out, 400, "Invalid note id");
                return;
            }
            db.deleteNote(Long.parseLong(idStr));
            sendJson(out, 200, "{\"ok\":true}");
            return;
        }
        sendErrorJson(out, 404, "Unknown DELETE endpoint");
    }

    private void handleGetOrHead(
            String route,
            Map<String, String> qs,
            Map<String, String> headers,
            boolean headOnly,
            OutputStream out
    ) throws IOException {
        try {
            if ("/api/courses".equals(route)) {
                String lanIp = Utils.getLanIp();
                JSONObject srv = new JSONObject();
                srv.put("local_url", "http://127.0.0.1:" + port);
                srv.put("lan_url", "http://" + lanIp + ":" + port);

                JSONObject resp = new JSONObject();
                resp.put("courses", catalog.listCoursesWithProgress());
                resp.put("folder_selected", catalog.hasFolderSelected());
                resp.put("folder_name", catalog.getFolderName());
                resp.put("is_android_app", true);
                resp.put("server", srv);
                sendJson(out, 200, resp.toString());
                return;
            }

            if ("/api/course".equals(route)) {
                String id = qs.get("id");
                JSONObject detail = catalog.getCourseDetail(id);
                if (detail == null) {
                    sendErrorJson(out, 404, "Course not found");
                    return;
                }
                sendJson(out, 200, detail.toString());
                return;
            }

            if ("/api/transcript".equals(route)) {
                List<JSONObject> cues = catalog.getTranscript(qs.get("path"));
                JSONObject resp = new JSONObject();
                resp.put("cues", Utils.toJsonArray(cues));
                sendJson(out, 200, resp.toString());
                return;
            }

            if ("/api/search".equals(route)) {
                JSONObject res = catalog.searchCourse(qs.get("course_id"), qs.get("q"));
                sendJson(out, 200, res.toString());
                return;
            }

            if ("/api/notes".equals(route)) {
                String courseId = qs.get("course_id");
                String lectureId = qs.get("lecture_id");
                JSONObject resp = new JSONObject();
                resp.put("notes", Utils.toJsonArray(db.listNotes(courseId != null ? courseId : "", lectureId)));
                sendJson(out, 200, resp.toString());
                return;
            }

            if ("/api/notes/export".equals(route)) {
                String courseId = qs.get("course_id");
                String md = catalog.exportNotesMarkdown(courseId);
                if (md == null) {
                    sendErrorJson(out, 404, "Course not found");
                    return;
                }
                byte[] body = md.getBytes(StandardCharsets.UTF_8);
                String safeTitle = catalog.getCourseTitle(courseId).replaceAll("[^\\w\\s\\-]", "").trim();
                if (safeTitle.isEmpty()) safeTitle = "Course";
                Map<String, String> extra = new HashMap<>();
                extra.put("Content-Disposition", "attachment; filename=\"" + safeTitle + " - Notes.md\"");
                sendBytes(out, 200, "text/markdown; charset=utf-8", body, headOnly, "no-store", extra);
                return;
            }

            if ("/api/subtitles".equals(route)) {
                CourseCatalog.DocNode doc = catalog.getDocByPath(qs.get("path"));
                if (doc == null) {
                    sendErrorJson(out, 404, "Subtitle not found");
                    return;
                }
                String raw = catalog.readSmallText(doc.uri, 2 * 1024 * 1024);
                if (".srt".equals(Utils.getExtension(doc.name))) {
                    raw = Utils.srtToVtt(raw);
                } else {
                    String trimmed = raw.startsWith("\ufeff") ? raw.substring(1) : raw;
                    if (!trimmed.startsWith("WEBVTT")) {
                        raw = "WEBVTT\n\n" + trimmed;
                    }
                }
                sendBytes(out, 200, "text/vtt; charset=utf-8", raw.getBytes(StandardCharsets.UTF_8), headOnly, "public, max-age=3600", null);
                return;
            }

            if ("/api/article".equals(route)) {
                CourseCatalog.DocNode doc = catalog.getDocByPath(qs.get("path"));
                if (doc == null) {
                    sendErrorJson(out, 404, "Article not found");
                    return;
                }
                String html = Utils.stripScriptTags(catalog.readSmallText(doc.uri, 2 * 1024 * 1024));
                JSONObject resp = new JSONObject();
                resp.put("html", html);
                resp.put("title", Utils.cleanLectureTitle(Utils.getStem(doc.name)));
                sendJson(out, 200, resp.toString());
                return;
            }

            if ("/api/preview".equals(route)) {
                CourseCatalog.DocNode doc = catalog.getDocByPath(qs.get("path"));
                if (doc == null) {
                    sendErrorJson(out, 404, "Resource not found");
                    return;
                }
                String ext = Utils.getExtension(doc.name);
                String text;
                String kind;
                if (".docx".equals(ext)) {
                    kind = "docx";
                    try (InputStream in = context.getContentResolver().openInputStream(doc.uri)) {
                        text = in != null ? Utils.extractDocxText(in) : "Unable to read file.";
                    }
                } else {
                    kind = "text";
                    text = catalog.readSmallText(doc.uri, 512 * 1024);
                }
                JSONObject resp = new JSONObject();
                resp.put("kind", kind);
                resp.put("title", Utils.cleanResourceTitle(doc.name));
                resp.put("text", text);
                sendJson(out, 200, resp.toString());
                return;
            }

            if ("/api/pdf-info".equals(route)) {
                CourseCatalog.DocNode doc = catalog.getDocByPath(qs.get("path"));
                if (doc == null) {
                    sendErrorJson(out, 404, "PDF not found");
                    return;
                }
                int count = getPdfPageCount(doc);
                JSONObject resp = new JSONObject();
                resp.put("page_count", count);
                sendJson(out, 200, resp.toString());
                return;
            }

            if ("/api/pdf-page".equals(route)) {
                CourseCatalog.DocNode doc = catalog.getDocByPath(qs.get("path"));
                if (doc == null) {
                    sendErrorJson(out, 404, "PDF not found");
                    return;
                }
                int pageIndex = 0;
                try {
                    pageIndex = Integer.parseInt(qs.getOrDefault("page", "0"));
                } catch (NumberFormatException ignored) {}
                byte[] png = renderPdfPagePng(doc, pageIndex);
                if (png == null) {
                    sendErrorJson(out, 404, "Page unavailable");
                    return;
                }
                sendBytes(out, 200, "image/png", png, headOnly, "public, max-age=3600", null);
                return;
            }

            if ("/api/resource".equals(route)) {
                CourseCatalog.DocNode doc = catalog.getDocByPath(qs.get("path"));
                if (doc == null) {
                    sendErrorJson(out, 404, "Resource not found");
                    return;
                }
                boolean download = "1".equals(qs.get("download"));
                String disp = (download ? "attachment" : "inline")
                        + "; filename=\"" + Utils.cleanResourceTitle(doc.name).replace("\"", "'") + "\"";
                Map<String, String> extra = new HashMap<>();
                extra.put("Content-Disposition", disp);
                streamDocRange(doc, Utils.guessContentType(doc.name), headers.get("range"), headOnly, extra, out);
                return;
            }

            if ("/api/media".equals(route)) {
                CourseCatalog.DocNode doc = catalog.getDocByPath(qs.get("path"));
                if (doc == null) {
                    sendErrorJson(out, 404, "Media not found");
                    return;
                }
                streamDocRange(doc, Utils.guessContentType(doc.name), headers.get("range"), headOnly, null, out);
                return;
            }

            // Static assets from APK assets/static/
            handleStaticAsset(route, headOnly, out);
        } catch (Exception e) {
            sendErrorJson(out, 500, "Internal error");
        }
    }

    private void handleStaticAsset(String route, boolean headOnly, OutputStream out) throws IOException {
        String rel;
        if ("/".equals(route) || "/index.html".equals(route)) {
            rel = "index.html";
        } else {
            rel = route.startsWith("/") ? route.substring(1) : route;
            if (rel.startsWith("static/")) {
                rel = rel.substring("static/".length());
            }
            if (rel.contains("..")) {
                sendErrorJson(out, 403, "Forbidden");
                return;
            }
        }
        String assetPath = "static/" + rel;
        byte[] data;
        try (InputStream is = context.getAssets().open(assetPath)) {
            data = Utils.readAllBytesLimited(is, 4 * 1024 * 1024);
        } catch (IOException missing) {
            if (!rel.contains(".")) {
                try (InputStream is = context.getAssets().open("static/index.html")) {
                    data = Utils.readAllBytesLimited(is, 4 * 1024 * 1024);
                    rel = "index.html";
                } catch (IOException e2) {
                    sendErrorJson(out, 404, "Not found");
                    return;
                }
            } else {
                sendErrorJson(out, 404, "Not found");
                return;
            }
        }
        sendBytes(out, 200, Utils.guessContentType(rel), data, headOnly, "no-cache", null);
    }

    private void streamDocRange(
            CourseCatalog.DocNode doc,
            String contentType,
            String rangeHeader,
            boolean headOnly,
            Map<String, String> extraHeaders,
            OutputStream out
    ) throws IOException {
        try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(doc.uri, "r")) {
            if (pfd == null) {
                sendErrorJson(out, 404, "File unavailable");
                return;
            }
            long statSize = pfd.getStatSize();
            long fileSize = statSize > 0 ? statSize : doc.size;

            long start = 0;
            long end = fileSize > 0 ? fileSize - 1 : 0;
            int status = 200;

            if (rangeHeader != null && rangeHeader.startsWith("bytes=") && fileSize > 0) {
                String spec = rangeHeader.substring(6).split(",")[0].trim();
                String[] parts = spec.split("-", 2);
                try {
                    if (parts[0].isEmpty()) {
                        long suffixLen = Long.parseLong(parts[1]);
                        start = Math.max(0, fileSize - suffixLen);
                        end = fileSize - 1;
                    } else {
                        start = Long.parseLong(parts[0]);
                        end = (parts.length > 1 && !parts[1].isEmpty()) ? Long.parseLong(parts[1]) : fileSize - 1;
                    }
                } catch (NumberFormatException e) {
                    start = 0;
                    end = fileSize - 1;
                }

                if (start < 0 || start >= fileSize || end < start) {
                    String hdr = "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                            "Content-Range: bytes */" + fileSize + "\r\n" +
                            "Connection: close\r\n\r\n";
                    out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    return;
                }
                end = Math.min(end, fileSize - 1);
                status = 206;
            }

            long contentLength = fileSize > 0 ? (end - start + 1) : 0;

            StringBuilder hdr = new StringBuilder();
            hdr.append("HTTP/1.1 ").append(status).append(status == 206 ? " Partial Content" : " OK").append("\r\n");
            hdr.append("Content-Type: ").append(contentType).append("\r\n");
            hdr.append("Accept-Ranges: bytes\r\n");
            hdr.append("Content-Length: ").append(contentLength).append("\r\n");
            hdr.append("Cache-Control: public, max-age=3600\r\n");
            if (status == 206) {
                hdr.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(fileSize).append("\r\n");
            }
            if (extraHeaders != null) {
                for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                    hdr.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                }
            }
            hdr.append("Connection: close\r\n\r\n");
            out.write(hdr.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.flush();

            if (headOnly || contentLength <= 0) return;

            try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor())) {
                if (start > 0) {
                    fis.getChannel().position(start);
                }
                byte[] buf = new byte[262144];
                long remaining = contentLength;
                while (remaining > 0) {
                    int toRead = (int) Math.min(buf.length, remaining);
                    int n = fis.read(buf, 0, toRead);
                    if (n <= 0) break;
                    out.write(buf, 0, n);
                    remaining -= n;
                }
                out.flush();
            }
        }
    }

    private int getPdfPageCount(CourseCatalog.DocNode doc) {
        synchronized (pdfLock) {
            try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(doc.uri, "r")) {
                if (pfd == null) return 0;
                try (PdfRenderer renderer = new PdfRenderer(pfd)) {
                    return renderer.getPageCount();
                }
            } catch (Exception e) {
                return 0;
            }
        }
    }

    private byte[] renderPdfPagePng(CourseCatalog.DocNode doc, int pageIndex) {
        synchronized (pdfLock) {
            try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(doc.uri, "r")) {
                if (pfd == null) return null;
                try (PdfRenderer renderer = new PdfRenderer(pfd)) {
                    if (pageIndex < 0 || pageIndex >= renderer.getPageCount()) return null;
                    try (PdfRenderer.Page page = renderer.openPage(pageIndex)) {
                        int targetWidth = 1100;
                        float scale = (float) targetWidth / Math.max(1, page.getWidth());
                        int targetHeight = Math.max(1, Math.round(page.getHeight() * scale));
                        Bitmap bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
                        try {
                            Canvas canvas = new Canvas(bmp);
                            canvas.drawColor(Color.WHITE);
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                            ByteArrayOutputStream baos = new ByteArrayOutputStream();
                            bmp.compress(Bitmap.CompressFormat.PNG, 90, baos);
                            return baos.toByteArray();
                        } finally {
                            bmp.recycle();
                        }
                    }
                }
            } catch (Exception e) {
                return null;
            }
        }
    }

    private static void sendJson(OutputStream out, int status, String json) throws IOException {
        sendBytes(out, status, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8), false, "no-store", null);
    }

    private static void sendErrorJson(OutputStream out, int status, String message) throws IOException {
        JSONObject o = new JSONObject();
        try {
            o.put("error", message);
        } catch (Exception ignored) {}
        sendJson(out, status, o.toString());
    }

    private static void sendBytes(
            OutputStream out,
            int status,
            String contentType,
            byte[] body,
            boolean headOnly,
            String cacheControl,
            Map<String, String> extraHeaders
    ) throws IOException {
        String reason = status == 200 ? "OK" : (status == 404 ? "Not Found" : "Error");
        StringBuilder hdr = new StringBuilder();
        hdr.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
        hdr.append("Content-Type: ").append(contentType).append("\r\n");
        hdr.append("Content-Length: ").append(body.length).append("\r\n");
        hdr.append("Cache-Control: ").append(cacheControl).append("\r\n");
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                hdr.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
        }
        hdr.append("Connection: close\r\n\r\n");
        out.write(hdr.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (!headOnly && body.length > 0) {
            out.write(body);
        }
        out.flush();
    }

    private static String readLine(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int b;
        boolean any = false;
        while ((b = in.read()) != -1) {
            any = true;
            if (b == '\n') break;
            if (b != '\r') baos.write(b);
            if (baos.size() > 16384) break;
        }
        if (!any) return null;
        return new String(baos.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readBody(BufferedInputStream in, Map<String, String> headers) throws IOException {
        String clStr = headers.get("content-length");
        if (clStr == null) return new byte[0];
        int len;
        try {
            len = Integer.parseInt(clStr);
        } catch (NumberFormatException e) {
            return new byte[0];
        }
        if (len <= 0 || len > 5 * 1024 * 1024) return new byte[0];
        byte[] buf = new byte[len];
        int offset = 0;
        while (offset < len) {
            int n = in.read(buf, offset, len - offset);
            if (n <= 0) break;
            offset += n;
        }
        if (offset == len) return buf;
        byte[] trimmed = new byte[offset];
        System.arraycopy(buf, 0, trimmed, 0, offset);
        return trimmed;
    }
}
