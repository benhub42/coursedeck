package com.coursedeck.app;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class CourseCatalog {

    public static class DocNode {
        public final String docId;
        public final String name;
        public final String mime;
        public final long size;
        public final long lastModified;
        public final Uri uri;
        public final boolean isDirectory;

        public DocNode(String docId, String name, String mime, long size, long lastModified, Uri uri) {
            this.docId = docId;
            this.name = name != null ? name : "";
            this.mime = mime != null ? mime : "";
            this.size = Math.max(0L, size);
            this.lastModified = lastModified;
            this.uri = uri;
            this.isDirectory = DocumentsContract.Document.MIME_TYPE_DIR.equals(this.mime);
        }
    }

    public static class SubtitleItem {
        public String lang;
        public String label;
        public String path;
    }

    public static class ResourceItem {
        public String title;
        public String filename;
        public String path;
        public String kind;
        public long size;
        public String lectureTitle;
    }

    public static class LectureItem {
        public String id;
        public int globalIndex;
        public int sectionIndex;
        public int localIndex;
        public String title;
        public String type; // "video" | "article"
        public String mediaPath;
        public double duration;
        public List<SubtitleItem> subtitles = new ArrayList<>();
        public List<ResourceItem> resources = new ArrayList<>();
    }

    public static class SectionItem {
        public int index;
        public String folderName;
        public String title;
        public double totalDuration;
        public List<LectureItem> lectures = new ArrayList<>();
        public List<ResourceItem> resources = new ArrayList<>();
        public List<JSONObject> externalLinks = new ArrayList<>();
    }

    public static class CourseItem {
        public String id;
        public String title;
        public String folderName;
        public int totalSections;
        public int totalLectures;
        public double totalDuration;
        public List<SectionItem> sections = new ArrayList<>();
    }

    private static class ProbeTask {
        final String relPath;
        final Uri uri;
        final long mtime;
        final long size;

        ProbeTask(String relPath, Uri uri, long mtime, long size) {
            this.relPath = relPath;
            this.uri = uri;
            this.mtime = mtime;
            this.size = size;
        }
    }

    private static final String[] CHILD_PROJECTION = new String[]{
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
    };

    private static final Pattern SUB_LANG_PATTERN = Pattern.compile("^[_.\\s\\-]+([a-zA-Z]{2,3}(?:-[a-zA-Z]{2})?)$");
    private static final Pattern LECTURE_NUM_PREFIX = Pattern.compile("^(\\d{1,4})\\b");
    private static final Pattern RESOURCE_LEC_PREFIX = Pattern.compile("^(\\d{1,3})(?!\\d)\\s*[\\-._)]?\\s*");

    private final Context context;
    private final DatabaseHelper db;
    private final Object lock = new Object();

    private volatile Uri currentTreeUri;
    private volatile String currentFolderName = "";
    private Map<String, CourseItem> courses = new LinkedHashMap<>();
    private Map<String, DocNode> fileIndex = new HashMap<>();
    private final Map<String, List<JSONObject>> transcriptCache = new ConcurrentHashMap<>();

    public CourseCatalog(Context context, DatabaseHelper db) {
        this.context = context.getApplicationContext();
        this.db = db;
    }

    public boolean hasFolderSelected() {
        return currentTreeUri != null;
    }

    public String getFolderName() {
        return currentFolderName;
    }

    public Uri getTreeUri() {
        return currentTreeUri;
    }

    public DocNode getDocByPath(String relPath) {
        if (relPath == null || relPath.isEmpty()) return null;
        synchronized (lock) {
            return fileIndex.get(relPath);
        }
    }

    public void clearFolder() {
        synchronized (lock) {
            currentTreeUri = null;
            currentFolderName = "";
            courses = new LinkedHashMap<>();
            fileIndex = new HashMap<>();
            transcriptCache.clear();
        }
    }

    public void scanTree(Uri treeUri) {
        if (treeUri == null) {
            clearFolder();
            return;
        }

        String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        String rootName = resolveRootDisplayName(treeUri, rootDocId);

        Map<String, DatabaseHelper.DurationEntry> cachedDurations = db.getCachedDurations();
        List<ProbeTask> toProbe = new ArrayList<>();
        Map<String, DocNode> newFileIndex = new HashMap<>();
        Map<String, CourseItem> discovered = new LinkedHashMap<>();

        List<DocNode> rootChildren = listChildren(treeUri, rootDocId);
        List<DocNode> rootDirs = new ArrayList<>();
        List<DocNode> rootFiles = new ArrayList<>();
        for (DocNode n : rootChildren) {
            if (n.isDirectory) rootDirs.add(n);
            else rootFiles.add(n);
        }

        // Determine whether chosen folder is a Multi-Course Library, a Single Sectioned Course, or a Flat Course
        boolean hasGrandchildLectures = false;
        Map<String, List<DocNode>> childListingCache = new HashMap<>();

        for (DocNode d : rootDirs) {
            List<DocNode> dChildren = listChildren(treeUri, d.docId);
            childListingCache.put(d.docId, dChildren);
            for (DocNode sub : dChildren) {
                if (sub.isDirectory) {
                    List<DocNode> grand = listChildren(treeUri, sub.docId);
                    childListingCache.put(sub.docId, grand);
                    if (containsLectureFile(grand)) {
                        hasGrandchildLectures = true;
                        break;
                    }
                }
            }
            if (hasGrandchildLectures) break;
        }

        if (hasGrandchildLectures) {
            // Multi-course library folder (e.g., Courses/ containing one or more course folders)
            Collections.sort(rootDirs, (a, b) -> a.name.toLowerCase(Locale.ROOT).compareTo(b.name.toLowerCase(Locale.ROOT)));
            for (DocNode courseDir : rootDirs) {
                CourseItem item = scanSingleCourse(
                        treeUri, courseDir.docId, courseDir.name, courseDir.name,
                        childListingCache, cachedDurations, toProbe, newFileIndex
                );
                if (item != null && item.totalLectures > 0) {
                    discovered.put(item.id, item);
                }
            }
        } else {
            // Single course folder (either sectioned e.g. My Course/01 - Intro/... OR flat .mp4 files)
            childListingCache.put(rootDocId, rootChildren);
            CourseItem single = scanSingleCourse(
                    treeUri, rootDocId, rootName, rootName,
                    childListingCache, cachedDurations, toProbe, newFileIndex
            );
            if (single != null && single.totalLectures > 0) {
                discovered.put(single.id, single);
            }
        }

        // Probe uncached video durations concurrently using MediaMetadataRetriever
        if (!toProbe.isEmpty()) {
            probeDurationsParallel(toProbe, discovered);
        }

        synchronized (lock) {
            this.currentTreeUri = treeUri;
            this.currentFolderName = rootName;
            this.courses = discovered;
            this.fileIndex = newFileIndex;
            this.transcriptCache.clear();
        }
    }

    public void rescan() {
        Uri uri = currentTreeUri;
        if (uri != null) {
            scanTree(uri);
        }
    }

    private void probeDurationsParallel(List<ProbeTask> tasks, Map<String, CourseItem> discovered) {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        Map<String, Double> probedMap = new HashMap<>();
        List<DatabaseHelper.DurationEntry> dbEntries = new ArrayList<>();
        try {
            List<Future<DatabaseHelper.DurationEntry>> futures = new ArrayList<>();
            for (ProbeTask task : tasks) {
                futures.add(pool.submit((Callable<DatabaseHelper.DurationEntry>) () -> {
                    double dur = probeSingleDuration(task.uri);
                    return new DatabaseHelper.DurationEntry(task.relPath, task.mtime, task.size, dur);
                }));
            }
            for (Future<DatabaseHelper.DurationEntry> f : futures) {
                try {
                    DatabaseHelper.DurationEntry entry = f.get();
                    probedMap.put(entry.relPath, entry.duration);
                    if (entry.duration > 0) {
                        dbEntries.add(entry);
                    }
                } catch (Exception ignored) {}
            }
        } finally {
            pool.shutdownNow();
        }

        if (!dbEntries.isEmpty()) {
            db.saveCachedDurations(dbEntries);
        }

        for (CourseItem c : discovered.values()) {
            double cTotal = 0.0;
            for (SectionItem sec : c.sections) {
                double sTotal = 0.0;
                for (LectureItem lec : sec.lectures) {
                    Double d = probedMap.get(lec.mediaPath);
                    if (d != null && d > 0) {
                        lec.duration = d;
                    }
                    sTotal += lec.duration;
                }
                sec.totalDuration = round2(sTotal);
                cTotal += sTotal;
            }
            c.totalDuration = round2(cTotal);
        }
    }

    private double probeSingleDuration(Uri uri) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(context, uri);
            String msStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (msStr != null && !msStr.isEmpty()) {
                long ms = Long.parseLong(msStr);
                if (ms > 0) return round2(ms / 1000.0);
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                mmr.release();
            } catch (Throwable ignored) {}
        }
        return 0.0;
    }

    private CourseItem scanSingleCourse(
            Uri treeUri,
            String courseDocId,
            String courseFolderName,
            String courseRelPrefix,
            Map<String, List<DocNode>> listingCache,
            Map<String, DatabaseHelper.DurationEntry> cachedDurations,
            List<ProbeTask> toProbe,
            Map<String, DocNode> newFileIndex
    ) {
        List<DocNode> children = getCachedOrListChildren(treeUri, courseDocId, listingCache);
        List<DocNode> sectionDirs = new ArrayList<>();
        List<DocNode> directFiles = new ArrayList<>();
        for (DocNode n : children) {
            if (n.isDirectory) sectionDirs.add(n);
            else directFiles.add(n);
        }

        Collections.sort(sectionDirs, (a, b) -> Utils.compareNaturalPrefix(a.name, b.name));

        List<SectionItem> sections = new ArrayList<>();
        int globalLectureIdx = 0;
        double courseTotalDur = 0.0;

        if (!sectionDirs.isEmpty()) {
            int secPos = 0;
            for (DocNode secDir : sectionDirs) {
                List<DocNode> secFiles = getCachedOrListChildren(treeUri, secDir.docId, listingCache);
                List<DocNode> onlyFiles = new ArrayList<>();
                for (DocNode f : secFiles) {
                    if (!f.isDirectory) onlyFiles.add(f);
                }
                SectionItem sec = buildSection(
                        secDir.name,
                        Utils.cleanSectionTitle(secDir.name),
                        courseRelPrefix + "/" + secDir.name,
                        onlyFiles,
                        secPos + 1,
                        globalLectureIdx,
                        cachedDurations,
                        toProbe,
                        newFileIndex
                );
                // Skip folders that have neither lectures nor real document resources (e.g. shortcut-only folders)
                if (sec.lectures.isEmpty() && sec.resources.isEmpty()) {
                    continue;
                }
                secPos++;
                globalLectureIdx += sec.lectures.size();
                courseTotalDur += sec.totalDuration;
                sections.add(sec);
            }
        }

        // Flat course fallback (videos directly inside course folder)
        if (globalLectureIdx == 0 && containsLectureFile(directFiles)) {
            SectionItem flat = buildSection(
                    courseFolderName,
                    "Course Lectures",
                    courseRelPrefix,
                    directFiles,
                    1,
                    0,
                    cachedDurations,
                    toProbe,
                    newFileIndex
            );
            if (!flat.lectures.isEmpty()) {
                globalLectureIdx = flat.lectures.size();
                courseTotalDur = flat.totalDuration;
                sections.add(flat);
            }
        }

        if (globalLectureIdx == 0) return null;

        CourseItem course = new CourseItem();
        course.id = courseFolderName;
        course.folderName = courseFolderName;
        course.title = Utils.cleanCourseTitle(courseFolderName);
        course.sections = sections;
        course.totalSections = sections.size();
        course.totalLectures = globalLectureIdx;
        course.totalDuration = round2(courseTotalDur);
        return course;
    }

    private SectionItem buildSection(
            String folderName,
            String cleanTitle,
            String sectionRelPrefix,
            List<DocNode> files,
            int secIndex,
            int startGlobalIdx,
            Map<String, DatabaseHelper.DurationEntry> cachedDurations,
            List<ProbeTask> toProbe,
            Map<String, DocNode> newFileIndex
    ) {
        List<DocNode> lectureFiles = new ArrayList<>();
        List<DocNode> subtitleFiles = new ArrayList<>();
        List<DocNode> otherFiles = new ArrayList<>();

        for (DocNode f : files) {
            if (f.name.startsWith(".")) continue;
            String ext = Utils.getExtension(f.name);
            if (Utils.VIDEO_EXTS.contains(ext) || Utils.ARTICLE_EXTS.contains(ext)) {
                lectureFiles.add(f);
            } else if (Utils.SUBTITLE_EXTS.contains(ext)) {
                subtitleFiles.add(f);
            } else {
                otherFiles.add(f);
            }
        }

        Collections.sort(lectureFiles, (a, b) -> Utils.compareNaturalPrefix(a.name, b.name));
        Collections.sort(otherFiles, (a, b) -> Utils.compareNaturalPrefix(a.name, b.name));

        // Deduplicate video + html sharing identical stem
        Set<String> videoStems = new HashSet<>();
        for (DocNode f : lectureFiles) {
            if (Utils.VIDEO_EXTS.contains(Utils.getExtension(f.name))) {
                videoStems.add(Utils.getStem(f.name).toLowerCase(Locale.ROOT));
            }
        }
        List<DocNode> filteredLectures = new ArrayList<>();
        for (DocNode f : lectureFiles) {
            String ext = Utils.getExtension(f.name);
            if (Utils.ARTICLE_EXTS.contains(ext) && videoStems.contains(Utils.getStem(f.name).toLowerCase(Locale.ROOT))) {
                otherFiles.add(f);
            } else {
                filteredLectures.add(f);
            }
        }

        SectionItem sec = new SectionItem();
        sec.index = secIndex;
        sec.folderName = folderName;
        sec.title = cleanTitle;

        Map<String, LectureItem> prefixToLecture = new HashMap<>();
        double secTotalDur = 0.0;
        int localIdx = 0;

        for (DocNode lf : filteredLectures) {
            localIdx++;
            int gIdx = startGlobalIdx + localIdx;
            String relPath = sectionRelPrefix + "/" + lf.name;
            newFileIndex.put(relPath, lf);

            String ext = Utils.getExtension(lf.name);
            String ltype = Utils.VIDEO_EXTS.contains(ext) ? "video" : "article";
            String stem = Utils.getStem(lf.name);

            LectureItem lec = new LectureItem();
            lec.id = relPath;
            lec.globalIndex = gIdx;
            lec.sectionIndex = secIndex;
            lec.localIndex = localIdx;
            lec.title = Utils.cleanLectureTitle(stem);
            lec.type = ltype;
            lec.mediaPath = relPath;

            if ("video".equals(ltype)) {
                String stemLow = stem.toLowerCase(Locale.ROOT);
                for (DocNode sf : subtitleFiles) {
                    String sfStem = Utils.getStem(sf.name);
                    String sfLow = sfStem.toLowerCase(Locale.ROOT);
                    String lang = null;
                    if (sfLow.equals(stemLow)) {
                        lang = "en";
                    } else if (sfLow.startsWith(stemLow) && sfStem.length() > stem.length()) {
                        String tail = sfStem.substring(stem.length());
                        Matcher ml = SUB_LANG_PATTERN.matcher(tail);
                        if (ml.matches()) {
                            lang = ml.group(1).toLowerCase(Locale.ROOT);
                        }
                    }
                    if (lang == null) continue;

                    String subRel = sectionRelPrefix + "/" + sf.name;
                    newFileIndex.put(subRel, sf);
                    SubtitleItem sub = new SubtitleItem();
                    sub.lang = lang;
                    sub.label = Utils.LANG_LABELS.containsKey(lang)
                            ? Utils.LANG_LABELS.get(lang)
                            : lang.toUpperCase(Locale.ROOT);
                    sub.path = subRel;
                    lec.subtitles.add(sub);
                }
                Collections.sort(lec.subtitles, (a, b) -> {
                    int pa = a.lang.startsWith("en") ? 0 : 1;
                    int pb = b.lang.startsWith("en") ? 0 : 1;
                    if (pa != pb) return Integer.compare(pa, pb);
                    return a.label.compareToIgnoreCase(b.label);
                });

                DatabaseHelper.DurationEntry cached = cachedDurations.get(relPath);
                if (cached != null && cached.mtime == lf.lastModified && cached.size == lf.size && cached.duration > 0) {
                    lec.duration = cached.duration;
                } else {
                    if (cached != null && cached.duration > 0) {
                        lec.duration = cached.duration;
                    }
                    toProbe.add(new ProbeTask(relPath, lf.uri, lf.lastModified, lf.size));
                }
            } else {
                lec.duration = 120.0;
            }

            secTotalDur += lec.duration;
            sec.lectures.add(lec);

            Matcher mNum = LECTURE_NUM_PREFIX.matcher(stem);
            if (mNum.find()) {
                String key = mNum.group(1);
                if (!prefixToLecture.containsKey(key)) {
                    prefixToLecture.put(key, lec);
                }
            }
        }

        // Section supplementary resources & external-assets-links.txt
        for (DocNode of : otherFiles) {
            String lowName = of.name.toLowerCase(Locale.ROOT);
            if ("external-assets-links.txt".equals(lowName)) {
                String txt = readSmallText(of.uri, 262144);
                sec.externalLinks.addAll(Utils.parseExternalLinksText(txt));
                continue;
            }
            if (".url".equals(Utils.getExtension(of.name))) {
                String txt = readSmallText(of.uri, 32768);
                JSONObject shortcut = Utils.parseUrlShortcutText(of.name, txt);
                if (shortcut != null) sec.externalLinks.add(shortcut);
                continue;
            }

            String resRel = sectionRelPrefix + "/" + of.name;
            newFileIndex.put(resRel, of);

            ResourceItem r = new ResourceItem();
            r.title = Utils.cleanResourceTitle(of.name);
            r.filename = of.name;
            r.path = resRel;
            r.size = of.size;
            r.kind = detectResourceKind(of);

            Matcher mLec = RESOURCE_LEC_PREFIX.matcher(of.name);
            if (mLec.find()) {
                LectureItem target = prefixToLecture.get(mLec.group(1));
                if (target != null) {
                    r.lectureTitle = target.title;
                    target.resources.add(r);
                }
            }
            sec.resources.add(r);
        }

        sec.totalDuration = round2(secTotalDur);
        return sec;
    }

    private String detectResourceKind(DocNode doc) {
        String ext = Utils.getExtension(doc.name);
        if (".pdf".equals(ext)) return "pdf";
        if (".docx".equals(ext)) return "docx";
        if (Utils.TEXT_PREVIEW_EXTS.contains(ext)) return "text";
        if (ext.isEmpty() && doc.size <= 262144) {
            try (InputStream in = context.getContentResolver().openInputStream(doc.uri)) {
                if (in != null) {
                    byte[] sample = Utils.readAllBytesLimited(in, 4096);
                    if (Utils.looksLikeUtf8Text(sample)) return "text";
                }
            } catch (Exception ignored) {}
        }
        return "download";
    }

    public String readSmallText(Uri uri, int maxBytes) {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return "";
            byte[] bytes = Utils.readAllBytesLimited(in, maxBytes);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private boolean containsLectureFile(List<DocNode> nodes) {
        for (DocNode n : nodes) {
            if (!n.isDirectory) {
                String ext = Utils.getExtension(n.name);
                if (Utils.VIDEO_EXTS.contains(ext) || Utils.ARTICLE_EXTS.contains(ext)) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<DocNode> getCachedOrListChildren(
            Uri treeUri, String parentDocId, Map<String, List<DocNode>> cache
    ) {
        List<DocNode> existing = cache.get(parentDocId);
        if (existing != null) return existing;
        List<DocNode> fresh = listChildren(treeUri, parentDocId);
        cache.put(parentDocId, fresh);
        return fresh;
    }

    private List<DocNode> listChildren(Uri treeUri, String parentDocId) {
        List<DocNode> out = new ArrayList<>();
        ContentResolver cr = context.getContentResolver();
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
        try (Cursor c = cr.query(childrenUri, CHILD_PROJECTION, null, null, null)) {
            if (c == null) return out;
            while (c.moveToNext()) {
                String docId = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                long size = c.isNull(3) ? 0L : c.getLong(3);
                long mtime = c.isNull(4) ? 0L : c.getLong(4);
                if (name == null || name.startsWith(".")) continue;
                boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                if (isDir && Utils.IGNORED_DIR_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                out.add(new DocNode(docId, name, mime, size, mtime, docUri));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private String resolveRootDisplayName(Uri treeUri, String rootDocId) {
        Uri rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId);
        try (Cursor c = context.getContentResolver().query(
                rootDocUri,
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.trim().isEmpty()) return n.trim();
            }
        } catch (Throwable ignored) {}

        if (rootDocId != null) {
            int slash = rootDocId.lastIndexOf('/');
            int colon = rootDocId.lastIndexOf(':');
            int cut = Math.max(slash, colon);
            if (cut >= 0 && cut + 1 < rootDocId.length()) {
                return rootDocId.substring(cut + 1);
            }
        }
        return "Courses";
    }

    public void updateRuntimeDuration(String relPath, double duration) {
        if (duration <= 0) return;
        DocNode doc = getDocByPath(relPath);
        if (doc == null) return;
        double rounded = round2(duration);
        db.saveCachedDurations(Collections.singletonList(
                new DatabaseHelper.DurationEntry(relPath, doc.lastModified, doc.size, rounded)
        ));
        synchronized (lock) {
            for (CourseItem c : courses.values()) {
                for (SectionItem sec : c.sections) {
                    for (LectureItem lec : sec.lectures) {
                        if (relPath.equals(lec.mediaPath) && lec.duration <= 0) {
                            lec.duration = rounded;
                            double sSum = 0.0;
                            for (LectureItem x : sec.lectures) sSum += x.duration;
                            sec.totalDuration = round2(sSum);
                            double cSum = 0.0;
                            for (SectionItem s : c.sections) cSum += s.totalDuration;
                            c.totalDuration = round2(cSum);
                            return;
                        }
                    }
                }
            }
        }
    }

    public List<JSONObject> getTranscript(String relPath) {
        if (relPath == null || relPath.isEmpty()) return Collections.emptyList();
        List<JSONObject> cached = transcriptCache.get(relPath);
        if (cached != null) return cached;
        DocNode doc = getDocByPath(relPath);
        if (doc == null) return Collections.emptyList();
        String raw = readSmallText(doc.uri, 2 * 1024 * 1024);
        List<JSONObject> cues = Utils.parseVttCues(raw);
        transcriptCache.put(relPath, cues);
        return cues;
    }

    public JSONArray listCoursesWithProgress() {
        List<CourseItem> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(courses.values());
        }
        JSONArray arr = new JSONArray();
        for (CourseItem c : snapshot) {
            Map<String, DatabaseHelper.ProgressRecord> pmap = db.getCourseProgressMap(c.id);
            DatabaseHelper.CourseState cs = db.getCourseState(c.id);
            int completed = 0;
            double watchedSec = 0.0;
            String firstLectureId = null;

            for (SectionItem sec : c.sections) {
                for (LectureItem lec : sec.lectures) {
                    if (firstLectureId == null) firstLectureId = lec.id;
                    DatabaseHelper.ProgressRecord p = pmap.get(lec.id);
                    if (p != null) {
                        if (p.completed) {
                            completed++;
                            watchedSec += lec.duration;
                        } else if (p.position > 0) {
                            watchedSec += Math.min(lec.duration, p.position);
                        }
                    }
                }
            }

            double pct = c.totalLectures > 0
                    ? Math.round((completed * 1000.0) / c.totalLectures) / 10.0
                    : 0.0;
            try {
                JSONObject o = new JSONObject();
                o.put("id", c.id);
                o.put("title", c.title);
                o.put("total_sections", c.totalSections);
                o.put("total_lectures", c.totalLectures);
                o.put("completed_lectures", completed);
                o.put("progress_pct", pct);
                o.put("total_duration", c.totalDuration);
                o.put("watched_duration", round2(watchedSec));
                o.put("last_lecture_id", cs.lastLectureId != null ? cs.lastLectureId : firstLectureId);
                o.put("updated_at", cs.updatedAt);
                arr.put(o);
            } catch (Exception ignored) {}
        }
        return arr;
    }

    public JSONObject getCourseDetail(String courseId) {
        CourseItem c;
        synchronized (lock) {
            c = courses.get(courseId);
        }
        if (c == null) return null;

        Map<String, DatabaseHelper.ProgressRecord> pmap = db.getCourseProgressMap(courseId);
        DatabaseHelper.CourseState cs = db.getCourseState(courseId);
        int completedTotal = 0;
        String firstLectureId = null;

        JSONArray sectionsArr = new JSONArray();
        try {
            for (SectionItem sec : c.sections) {
                int secCompleted = 0;
                JSONArray lecsArr = new JSONArray();
                for (LectureItem lec : sec.lectures) {
                    if (firstLectureId == null) firstLectureId = lec.id;
                    DatabaseHelper.ProgressRecord p = pmap.get(lec.id);
                    boolean isComp = p != null && p.completed;
                    if (isComp) {
                        secCompleted++;
                        completedTotal++;
                    }
                    JSONObject lo = new JSONObject();
                    lo.put("id", lec.id);
                    lo.put("global_index", lec.globalIndex);
                    lo.put("section_index", lec.sectionIndex);
                    lo.put("local_index", lec.localIndex);
                    lo.put("title", lec.title);
                    lo.put("type", lec.type);
                    lo.put("media_path", lec.mediaPath);
                    lo.put("duration", lec.duration);
                    lo.put("position", p != null ? round2(p.position) : 0.0);
                    lo.put("completed", isComp);
                    lo.put("bookmarked", p != null && p.bookmarked);
                    lo.put("last_watched_at", p != null ? p.lastWatchedAt : 0L);

                    JSONArray subsArr = new JSONArray();
                    for (SubtitleItem s : lec.subtitles) {
                        JSONObject so = new JSONObject();
                        so.put("lang", s.lang);
                        so.put("label", s.label);
                        so.put("path", s.path);
                        subsArr.put(so);
                    }
                    lo.put("subtitles", subsArr);
                    lo.put("resources", resourcesToJson(lec.resources));
                    lecsArr.put(lo);
                }

                JSONObject secObj = new JSONObject();
                secObj.put("index", sec.index);
                secObj.put("title", sec.title);
                secObj.put("total_duration", sec.totalDuration);
                secObj.put("completed_lectures", secCompleted);
                secObj.put("total_lectures", sec.lectures.size());
                secObj.put("lectures", lecsArr);
                secObj.put("resources", resourcesToJson(sec.resources));
                secObj.put("external_links", Utils.toJsonArray(sec.externalLinks));
                sectionsArr.put(secObj);
            }

            double pct = c.totalLectures > 0
                    ? Math.round((completedTotal * 1000.0) / c.totalLectures) / 10.0
                    : 0.0;
            JSONObject out = new JSONObject();
            out.put("id", c.id);
            out.put("title", c.title);
            out.put("total_sections", c.totalSections);
            out.put("total_lectures", c.totalLectures);
            out.put("completed_lectures", completedTotal);
            out.put("progress_pct", pct);
            out.put("total_duration", c.totalDuration);
            out.put("last_lecture_id", cs.lastLectureId != null ? cs.lastLectureId : firstLectureId);
            out.put("playback_rate", cs.playbackRate);
            out.put("subtitle_lang", cs.subtitleLang);
            out.put("sections", sectionsArr);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    public JSONObject searchCourse(String courseId, String query) {
        JSONObject result = new JSONObject();
        JSONArray lecHits = new JSONArray();
        JSONArray trHits = new JSONArray();
        JSONArray resHits = new JSONArray();
        JSONArray noteHits = new JSONArray();

        try {
            result.put("lectures", lecHits);
            result.put("transcripts", trHits);
            result.put("resources", resHits);
            result.put("notes", noteHits);

            String q = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
            if (q.isEmpty()) return result;

            CourseItem c;
            synchronized (lock) {
                c = courses.get(courseId);
            }
            if (c == null) return result;

            for (SectionItem sec : c.sections) {
                String secLabel = "Section " + sec.index + ": " + sec.title;
                String firstSecLecId = sec.lectures.isEmpty() ? "" : sec.lectures.get(0).id;

                for (LectureItem lec : sec.lectures) {
                    if (lecHits.length() < 40 && (sec.title + " " + lec.title).toLowerCase(Locale.ROOT).contains(q)) {
                        JSONObject o = new JSONObject();
                        o.put("lecture_id", lec.id);
                        o.put("global_index", lec.globalIndex);
                        o.put("section_title", secLabel);
                        o.put("title", lec.title);
                        o.put("duration", lec.duration);
                        lecHits.put(o);
                    }

                    if (trHits.length() < 60 && !lec.subtitles.isEmpty()) {
                        List<JSONObject> cues = getTranscript(lec.subtitles.get(0).path);
                        int perLec = 0;
                        for (JSONObject cue : cues) {
                            String txt = cue.optString("text", "");
                            if (txt.toLowerCase(Locale.ROOT).contains(q)) {
                                JSONObject o = new JSONObject();
                                o.put("lecture_id", lec.id);
                                o.put("global_index", lec.globalIndex);
                                o.put("lecture_title", lec.title);
                                o.put("section_title", secLabel);
                                o.put("timestamp", cue.optDouble("start", 0.0));
                                o.put("snippet", txt);
                                trHits.put(o);
                                perLec++;
                                if (perLec >= 4 || trHits.length() >= 60) break;
                            }
                        }
                    }
                }

                for (ResourceItem r : sec.resources) {
                    if (resHits.length() >= 30) break;
                    boolean matched = r.title.toLowerCase(Locale.ROOT).contains(q)
                            || r.filename.toLowerCase(Locale.ROOT).contains(q);
                    String snippet = "";
                    if (!matched && "text".equals(r.kind)) {
                        DocNode doc = getDocByPath(r.path);
                        if (doc != null) {
                            String txt = readSmallText(doc.uri, 262144);
                            int idx = txt.toLowerCase(Locale.ROOT).indexOf(q);
                            if (idx >= 0) {
                                matched = true;
                                int s = Math.max(0, idx - 40);
                                int e = Math.min(txt.length(), idx + 80);
                                snippet = txt.substring(s, e).replace('\n', ' ').trim();
                            }
                        }
                    }
                    if (matched) {
                        JSONObject o = new JSONObject();
                        o.put("section_index", sec.index);
                        o.put("section_title", secLabel);
                        o.put("first_lecture_id", firstSecLecId);
                        o.put("title", r.title);
                        o.put("path", r.path);
                        o.put("kind", r.kind);
                        o.put("snippet", snippet);
                        resHits.put(o);
                    }
                }

                for (JSONObject extLink : sec.externalLinks) {
                    if (resHits.length() >= 30) break;
                    String label = extLink.optString("label", "");
                    String url = extLink.optString("url", "");
                    if (label.toLowerCase(Locale.ROOT).contains(q) || url.toLowerCase(Locale.ROOT).contains(q)) {
                        JSONObject o = new JSONObject();
                        o.put("section_index", sec.index);
                        o.put("section_title", secLabel);
                        o.put("first_lecture_id", firstSecLecId);
                        o.put("title", label);
                        o.put("url", url);
                        o.put("kind", "external");
                        o.put("snippet", url);
                        resHits.put(o);
                    }
                }
            }

            List<JSONObject> allNotes = db.listNotes(courseId, null);
            for (JSONObject n : allNotes) {
                if (noteHits.length() >= 30) break;
                if (n.optString("content", "").toLowerCase(Locale.ROOT).contains(q)
                        || n.optString("lecture_title", "").toLowerCase(Locale.ROOT).contains(q)) {
                    noteHits.put(n);
                }
            }
        } catch (Exception ignored) {}

        return result;
    }

    public String exportNotesMarkdown(String courseId) {
        CourseItem c;
        synchronized (lock) {
            c = courses.get(courseId);
        }
        if (c == null) return null;

        List<JSONObject> notes = db.listNotes(courseId, null);
        Map<String, List<JSONObject>> byLec = new HashMap<>();
        for (JSONObject n : notes) {
            String lid = n.optString("lecture_id", "");
            byLec.computeIfAbsent(lid, k -> new ArrayList<>()).add(n);
        }
        for (List<JSONObject> lst : byLec.values()) {
            Collections.sort(lst, Comparator.comparingDouble(o -> o.optDouble("timestamp", 0.0)));
        }

        StringBuilder md = new StringBuilder();
        md.append("# ").append(c.title).append(" — Study Notes\n\n");
        if (notes.isEmpty()) {
            md.append("_No notes saved yet._\n");
            return md.toString();
        }
        for (SectionItem sec : c.sections) {
            boolean secAdded = false;
            for (LectureItem lec : sec.lectures) {
                List<JSONObject> lnotes = byLec.get(lec.id);
                if (lnotes == null || lnotes.isEmpty()) continue;
                if (!secAdded) {
                    md.append("## Section ").append(sec.index).append(": ").append(sec.title).append("\n\n");
                    secAdded = true;
                }
                md.append("### ").append(lec.globalIndex).append(". ").append(lec.title).append("\n\n");
                for (JSONObject n : lnotes) {
                    md.append("- **`[")
                            .append(Utils.formatClock(n.optDouble("timestamp", 0.0)))
                            .append("]`** ")
                            .append(n.optString("content", ""))
                            .append("\n");
                }
                md.append("\n");
            }
        }
        return md.toString();
    }

    public String getCourseTitle(String courseId) {
        synchronized (lock) {
            CourseItem c = courses.get(courseId);
            return c != null ? c.title : "Course";
        }
    }

    private static JSONArray resourcesToJson(List<ResourceItem> items) throws Exception {
        JSONArray arr = new JSONArray();
        for (ResourceItem r : items) {
            JSONObject o = new JSONObject();
            o.put("title", r.title);
            o.put("filename", r.filename);
            o.put("path", r.path);
            o.put("kind", r.kind);
            o.put("size", r.size);
            if (r.lectureTitle != null) o.put("lecture_title", r.lectureTitle);
            arr.put(o);
        }
        return arr;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
