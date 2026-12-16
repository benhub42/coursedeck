package com.coursedeck.app;

import android.util.Xml;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class Utils {
    private Utils() {}

    public static final Set<String> VIDEO_EXTS = new HashSet<>(Arrays.asList(
            ".mp4", ".webm", ".mkv", ".m4v", ".mov"
    ));

    public static final Set<String> ARTICLE_EXTS = new HashSet<>(Arrays.asList(
            ".html", ".htm"
    ));

    public static final Set<String> SUBTITLE_EXTS = new HashSet<>(Arrays.asList(
            ".vtt", ".srt"
    ));

    public static final Set<String> TEXT_PREVIEW_EXTS = new HashSet<>(Arrays.asList(
            ".txt", ".md", ".sh", ".bash", ".py", ".js", ".ts", ".sql",
            ".json", ".yaml", ".yml", ".ini", ".cfg", ".conf", ".xml", ".csv"
    ));

    public static final Set<String> IGNORED_DIR_NAMES = new HashSet<>(Arrays.asList(
            "coursedeck", "__pycache__", "node_modules",
            ".git", ".idea", ".vscode",
            "$recycle.bin", "system volume information"
    ));

    public static final Map<String, String> LANG_LABELS = new HashMap<>();
    static {
        LANG_LABELS.put("en", "English");
        LANG_LABELS.put("en-us", "English (US)");
        LANG_LABELS.put("en-gb", "English (UK)");
        LANG_LABELS.put("es", "Spanish (Español)");
        LANG_LABELS.put("de", "German (Deutsch)");
        LANG_LABELS.put("fr", "French (Français)");
        LANG_LABELS.put("it", "Italian (Italiano)");
        LANG_LABELS.put("pt", "Portuguese (Português)");
        LANG_LABELS.put("id", "Indonesian (Bahasa)");
        LANG_LABELS.put("pl", "Polish (Polski)");
        LANG_LABELS.put("ro", "Romanian (Română)");
        LANG_LABELS.put("th", "Thai (ไทย)");
        LANG_LABELS.put("tr", "Turkish (Türkçe)");
        LANG_LABELS.put("ru", "Russian (Русский)");
        LANG_LABELS.put("ar", "Arabic (العربية)");
        LANG_LABELS.put("hi", "Hindi (हिन्दी)");
        LANG_LABELS.put("ja", "Japanese (日本語)");
        LANG_LABELS.put("ko", "Korean (한국어)");
        LANG_LABELS.put("zh", "Chinese (中文)");
        LANG_LABELS.put("nl", "Dutch (Nederlands)");
        LANG_LABELS.put("vi", "Vietnamese (Tiếng Việt)");
    }

    private static final Pattern LEADING_NUM = Pattern.compile("^\\s*(\\d+)");
    private static final Pattern SECTION_PREFIX = Pattern.compile("^\\s*\\d+\\s*[\\-._)]\\s*");
    private static final Pattern LECTURE_PREFIX = Pattern.compile("^\\s*\\d+\\s*[\\-._)]?\\s*");
    private static final Pattern ASSET_ID_PREFIX = Pattern.compile("^\\d{5,}-");
    private static final Pattern SMALL_RES_PREFIX = Pattern.compile("^\\d{1,4}\\s*[\\-._)]\\s*");
    private static final Pattern VTT_TS_PATTERN = Pattern.compile(
            "(\\d{1,2}:\\d{2}:\\d{2}[.,]\\d{1,3}|\\d{1,2}:\\d{2}[.,]\\d{1,3})\\s*-->\\s*" +
            "(\\d{1,2}:\\d{2}:\\d{2}[.,]\\d{1,3}|\\d{1,2}:\\d{2}[.,]\\d{1,3})"
    );
    private static final Pattern SRT_LINE_PATTERN = Pattern.compile(
            "^(\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{3}|\\d{1,2}:\\d{2}[,.]\\d{3})\\s*-->\\s*" +
            "(\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{3}|\\d{1,2}:\\d{2}[,.]\\d{3})(.*)$"
    );
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern INLINE_LINK_PATTERN = Pattern.compile("^([^:]+):\\s*(https?://\\S+)$");

    public static String getExtension(String filename) {
        if (filename == null) return "";
        int dot = filename.lastIndexOf('.');
        if (dot <= 0 || dot == filename.length() - 1) return "";
        return filename.substring(dot).toLowerCase(Locale.ROOT);
    }

    public static String getStem(String filename) {
        if (filename == null) return "";
        int dot = filename.lastIndexOf('.');
        if (dot <= 0) return filename;
        return filename.substring(0, dot);
    }

    public static int compareNaturalPrefix(String a, String b) {
        Matcher ma = LEADING_NUM.matcher(a);
        Matcher mb = LEADING_NUM.matcher(b);
        boolean ha = ma.find();
        boolean hb = mb.find();
        if (ha && !hb) return -1;
        if (!ha && hb) return 1;
        if (ha && hb) {
            try {
                long na = Long.parseLong(ma.group(1));
                long nb = Long.parseLong(mb.group(1));
                int c = Long.compare(na, nb);
                if (c != 0) return c;
            } catch (NumberFormatException ignored) {}
        }
        return a.toLowerCase(Locale.ROOT).compareTo(b.toLowerCase(Locale.ROOT));
    }

    public static String cleanCourseTitle(String folderName) {
        String cleaned = folderName.replaceAll("\\s{2,}", " ").trim();
        return cleaned.isEmpty() ? folderName : cleaned;
    }

    public static String cleanSectionTitle(String folderName) {
        String cleaned = SECTION_PREFIX.matcher(folderName).replaceFirst("").trim();
        return cleaned.isEmpty() ? folderName.trim() : cleaned;
    }

    public static String cleanLectureTitle(String stem) {
        String cleaned = LECTURE_PREFIX.matcher(stem).replaceFirst("").trim();
        return cleaned.isEmpty() ? stem.trim() : cleaned;
    }

    public static String cleanResourceTitle(String filename) {
        String cleaned = ASSET_ID_PREFIX.matcher(filename).replaceFirst("");
        cleaned = SMALL_RES_PREFIX.matcher(cleaned).replaceFirst("");
        String ext = getExtension(cleaned);
        String stem = ext.isEmpty() ? cleaned : cleaned.substring(0, cleaned.length() - ext.length());
        String readable = stem.replace('-', ' ').replace('_', ' ').replaceAll("\\s{2,}", " ").trim();
        return readable.isEmpty() ? filename : (readable + ext);
    }

    public static String formatClock(double seconds) {
        int total = Math.max(0, (int) Math.round(seconds));
        int h = total / 3600;
        int m = (total % 3600) / 60;
        int s = total % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    public static double parseTimestampSeconds(String ts) {
        String clean = ts.trim().replace(',', '.');
        String[] parts = clean.split(":");
        try {
            if (parts.length == 3) {
                return Integer.parseInt(parts[0]) * 3600.0
                        + Integer.parseInt(parts[1]) * 60.0
                        + Double.parseDouble(parts[2]);
            }
            if (parts.length == 2) {
                return Integer.parseInt(parts[0]) * 60.0
                        + Double.parseDouble(parts[1]);
            }
            return Double.parseDouble(parts[0]);
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    public static String srtToVtt(String srtText) {
        String normalized = srtText.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = normalized.split("\n", -1);
        StringBuilder out = new StringBuilder("WEBVTT\n\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.matches("^\\d+$")) {
                continue;
            }
            Matcher m = SRT_LINE_PATTERN.matcher(trimmed);
            if (m.matches()) {
                out.append(m.group(1).replace(',', '.'))
                        .append(" --> ")
                        .append(m.group(2).replace(',', '.'))
                        .append(m.group(3))
                        .append('\n');
            } else {
                out.append(line).append('\n');
            }
        }
        return out.toString();
    }

    public static String unescapeHtmlEntities(String text) {
        return text
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ");
    }

    public static List<JSONObject> parseVttCues(String rawText) {
        List<JSONObject> cues = new ArrayList<>();
        if (rawText == null || rawText.isEmpty()) return cues;
        String text = rawText;
        if (text.startsWith("\ufeff")) text = text.substring(1);
        text = text.replace("\r\n", "\n").replace("\r", "\n");
        String[] blocks = text.split("\n\\s*\n");

        for (String block : blocks) {
            String[] rawLines = block.split("\n");
            List<String> lines = new ArrayList<>();
            for (String ln : rawLines) {
                String t = ln.trim();
                if (!t.isEmpty()) lines.add(t);
            }
            if (lines.isEmpty()) continue;
            String firstUp = lines.get(0).toUpperCase(Locale.ROOT);
            if (firstUp.startsWith("WEBVTT") || firstUp.startsWith("NOTE")) continue;

            int tsIdx = -1;
            Matcher matched = null;
            int limit = Math.min(3, lines.size());
            for (int i = 0; i < limit; i++) {
                Matcher m = VTT_TS_PATTERN.matcher(lines.get(i));
                if (m.find()) {
                    tsIdx = i;
                    matched = m;
                    break;
                }
            }
            if (matched == null || tsIdx + 1 >= lines.size()) continue;

            double start = Math.round(parseTimestampSeconds(matched.group(1)) * 100.0) / 100.0;
            double end = Math.round(parseTimestampSeconds(matched.group(2)) * 100.0) / 100.0;
            StringBuilder sb = new StringBuilder();
            for (int i = tsIdx + 1; i < lines.size(); i++) {
                String clean = HTML_TAG_PATTERN.matcher(lines.get(i)).replaceAll("").trim();
                if (!clean.isEmpty()) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(clean);
                }
            }
            String cueText = unescapeHtmlEntities(sb.toString()).replaceAll("\\s{2,}", " ").trim();
            if (cueText.isEmpty()) continue;

            try {
                if (!cues.isEmpty()) {
                    JSONObject prev = cues.get(cues.size() - 1);
                    if (cueText.equals(prev.optString("text"))
                            && Math.abs(prev.optDouble("end") - start) < 1.0) {
                        prev.put("end", end);
                        continue;
                    }
                }
                JSONObject obj = new JSONObject();
                obj.put("start", start);
                obj.put("end", end);
                obj.put("text", cueText);
                cues.add(obj);
            } catch (Exception ignored) {}
        }
        return cues;
    }

    public static List<JSONObject> parseExternalLinksText(String content) {
        List<JSONObject> links = new ArrayList<>();
        if (content == null || content.isEmpty()) return links;
        String[] lines = content.replace("\r\n", "\n").replace("\r", "\n").split("\n");
        String pendingLabel = null;
        for (String raw : lines) {
            String ln = raw.trim();
            if (ln.isEmpty()) continue;
            String low = ln.toLowerCase(Locale.ROOT);
            if (!low.startsWith("http://") && !low.startsWith("https://")) {
                Matcher inline = INLINE_LINK_PATTERN.matcher(ln);
                if (inline.matches()) {
                    String url = inline.group(2).trim();
                    String label = inline.group(1).replace('-', ' ').trim();
                    addLink(links, label.isEmpty() ? url : label, url);
                    pendingLabel = null;
                    continue;
                }
                pendingLabel = ln;
            } else {
                String label = pendingLabel != null
                        ? pendingLabel.replace('-', ' ').replace('_', ' ').trim()
                        : ln;
                addLink(links, label.isEmpty() ? ln : label, ln);
                pendingLabel = null;
            }
        }
        return links;
    }

    public static JSONObject parseUrlShortcutText(String filename, String content) {
        if (filename == null || content == null) return null;
        for (String raw : content.split("\n")) {
            String t = raw.trim();
            if (t.toUpperCase(Locale.ROOT).startsWith("URL=")) {
                String url = t.substring(4).trim();
                if (!url.isEmpty()) {
                    try {
                        JSONObject o = new JSONObject();
                        o.put("label", cleanResourceTitle(getStem(filename)));
                        o.put("url", url);
                        return o;
                    } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    private static void addLink(List<JSONObject> list, String label, String url) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("label", label);
            obj.put("url", url);
            list.add(obj);
        } catch (Exception ignored) {}
    }

    public static String extractDocxText(InputStream in) {
        try (ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if ("word/document.xml".equals(entry.getName())) {
                    XmlPullParser parser = Xml.newPullParser();
                    parser.setInput(zis, "UTF-8");
                    StringBuilder result = new StringBuilder();
                    StringBuilder currentPara = new StringBuilder();
                    int event = parser.getEventType();
                    while (event != XmlPullParser.END_DOCUMENT) {
                        if (event == XmlPullParser.START_TAG) {
                            String name = parser.getName();
                            if ("p".equals(name)) {
                                currentPara.setLength(0);
                            } else if ("t".equals(name)) {
                                String text = parser.nextText();
                                if (text != null) currentPara.append(text);
                            }
                        } else if (event == XmlPullParser.END_TAG && "p".equals(parser.getName())) {
                            String line = currentPara.toString().trim();
                            if (!line.isEmpty()) {
                                if (result.length() > 0) result.append("\n\n");
                                result.append(line);
                            }
                        }
                        event = parser.next();
                    }
                    return result.length() > 0
                            ? result.toString()
                            : "(Document contains no extractable plain text.)";
                }
            }
            return "Unable to preview DOCX structure; use Download to open in Word/Docs.";
        } catch (Exception e) {
            return "Preview unavailable (" + e.getMessage() + "). Use Download to open.";
        }
    }

    public static byte[] readAllBytesLimited(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            if (total + n > maxBytes) {
                baos.write(buf, 0, maxBytes - total);
                break;
            }
            baos.write(buf, 0, n);
            total += n;
        }
        return baos.toByteArray();
    }

    public static boolean looksLikeUtf8Text(byte[] raw) {
        if (raw == null || raw.length == 0) return true;
        int checkLen = Math.min(raw.length, 4096);
        for (int i = 0; i < checkLen; i++) {
            if (raw[i] == 0) return false;
        }
        return true;
    }

    public static String guessContentType(String filename) {
        String ext = getExtension(filename);
        switch (ext) {
            case ".html":
            case ".htm":
                return "text/html; charset=utf-8";
            case ".css":
                return "text/css; charset=utf-8";
            case ".js":
                return "application/javascript; charset=utf-8";
            case ".json":
                return "application/json; charset=utf-8";
            case ".svg":
                return "image/svg+xml";
            case ".png":
                return "image/png";
            case ".jpg":
            case ".jpeg":
                return "image/jpeg";
            case ".mp4":
            case ".m4v":
                return "video/mp4";
            case ".webm":
                return "video/webm";
            case ".mkv":
                return "video/x-matroska";
            case ".mov":
                return "video/quicktime";
            case ".vtt":
                return "text/vtt; charset=utf-8";
            case ".pdf":
                return "application/pdf";
            case ".txt":
            case ".md":
                return "text/plain; charset=utf-8";
            case ".docx":
                return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case ".zip":
                return "application/zip";
            default:
                return "application/octet-stream";
        }
    }

    public static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> out = new HashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) return out;
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            try {
                if (eq >= 0) {
                    String k = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                    String v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                    out.put(k, v);
                } else {
                    out.put(URLDecoder.decode(pair, "UTF-8"), "");
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    public static String getLanIp() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        String ip = addr.getHostAddress();
                        if (ip != null && !ip.startsWith("127.")) {
                            return ip;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return "127.0.0.1";
    }

    public static JSONArray toJsonArray(List<JSONObject> list) {
        JSONArray arr = new JSONArray();
        for (JSONObject o : list) arr.put(o);
        return arr;
    }

    public static String stripScriptTags(String html) {
        if (html == null) return "";
        return html.replaceAll("(?is)<script.*?>.*?</script>", "");
    }
}
