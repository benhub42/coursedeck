package com.coursedeck.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class DatabaseHelper extends SQLiteOpenHelper {
    private static final String DB_NAME = "coursedeck.db";
    private static final int DB_VERSION = 1;

    public static class DurationEntry {
        public final String relPath;
        public final long mtime;
        public final long size;
        public final double duration;

        public DurationEntry(String relPath, long mtime, long size, double duration) {
            this.relPath = relPath;
            this.mtime = mtime;
            this.size = size;
            this.duration = duration;
        }
    }

    public static class ProgressRecord {
        public double position;
        public double duration;
        public boolean completed;
        public boolean bookmarked;
        public long lastWatchedAt;
    }

    public static class CourseState {
        public String lastLectureId;
        public double playbackRate = 1.0;
        public String subtitleLang = "en";
        public long updatedAt = 0;
    }

    public DatabaseHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE IF NOT EXISTS duration_cache (" +
                "rel_path TEXT PRIMARY KEY, " +
                "mtime INTEGER NOT NULL, " +
                "size INTEGER NOT NULL, " +
                "duration REAL NOT NULL)"
        );
        db.execSQL(
                "CREATE TABLE IF NOT EXISTS lecture_progress (" +
                "lecture_id TEXT PRIMARY KEY, " +
                "course_id TEXT NOT NULL, " +
                "position REAL NOT NULL DEFAULT 0, " +
                "duration REAL NOT NULL DEFAULT 0, " +
                "completed INTEGER NOT NULL DEFAULT 0, " +
                "bookmarked INTEGER NOT NULL DEFAULT 0, " +
                "last_watched_at INTEGER NOT NULL DEFAULT 0)"
        );
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_lp_course ON lecture_progress(course_id)");
        db.execSQL(
                "CREATE TABLE IF NOT EXISTS course_state (" +
                "course_id TEXT PRIMARY KEY, " +
                "last_lecture_id TEXT, " +
                "playback_rate REAL NOT NULL DEFAULT 1.0, " +
                "subtitle_lang TEXT NOT NULL DEFAULT 'en', " +
                "updated_at INTEGER NOT NULL DEFAULT 0)"
        );
        db.execSQL(
                "CREATE TABLE IF NOT EXISTS notes (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "course_id TEXT NOT NULL, " +
                "lecture_id TEXT NOT NULL, " +
                "section_title TEXT NOT NULL DEFAULT '', " +
                "lecture_title TEXT NOT NULL DEFAULT '', " +
                "timestamp REAL NOT NULL DEFAULT 0, " +
                "content TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL, " +
                "updated_at INTEGER NOT NULL)"
        );
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_course ON notes(course_id)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_lecture ON notes(lecture_id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Initial schema
    }

    public synchronized Map<String, DurationEntry> getCachedDurations() {
        Map<String, DurationEntry> out = new HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT rel_path, mtime, size, duration FROM duration_cache", null)) {
            while (c.moveToNext()) {
                DurationEntry e = new DurationEntry(c.getString(0), c.getLong(1), c.getLong(2), c.getDouble(3));
                out.put(e.relPath, e);
            }
        }
        return out;
    }

    public synchronized void saveCachedDurations(List<DurationEntry> entries) {
        if (entries == null || entries.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (DurationEntry e : entries) {
                ContentValues cv = new ContentValues();
                cv.put("rel_path", e.relPath);
                cv.put("mtime", e.mtime);
                cv.put("size", e.size);
                cv.put("duration", e.duration);
                db.insertWithOnConflict("duration_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized Map<String, ProgressRecord> getCourseProgressMap(String courseId) {
        Map<String, ProgressRecord> out = new HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT lecture_id, position, duration, completed, bookmarked, last_watched_at " +
                "FROM lecture_progress WHERE course_id = ?",
                new String[]{courseId})) {
            while (c.moveToNext()) {
                ProgressRecord pr = new ProgressRecord();
                pr.position = c.getDouble(1);
                pr.duration = c.getDouble(2);
                pr.completed = c.getInt(3) != 0;
                pr.bookmarked = c.getInt(4) != 0;
                pr.lastWatchedAt = c.getLong(5);
                out.put(c.getString(0), pr);
            }
        }
        return out;
    }

    public synchronized CourseState getCourseState(String courseId) {
        CourseState cs = new CourseState();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT last_lecture_id, playback_rate, subtitle_lang, updated_at " +
                "FROM course_state WHERE course_id = ?",
                new String[]{courseId})) {
            if (c.moveToFirst()) {
                cs.lastLectureId = c.getString(0);
                cs.playbackRate = c.getDouble(1);
                cs.subtitleLang = c.getString(2);
                cs.updatedAt = c.getLong(3);
            }
        }
        return cs;
    }

    public synchronized JSONObject upsertProgress(
            String courseId,
            String lectureId,
            Double position,
            Double duration,
            Boolean completed,
            Double playbackRate,
            String subtitleLang,
            boolean touchLastLecture
    ) {
        long now = System.currentTimeMillis() / 1000L;
        SQLiteDatabase db = getWritableDatabase();

        double pos = 0.0;
        double dur = 0.0;
        int comp = 0;
        int bmk = 0;
        long watchedAt = 0L;

        try (Cursor c = db.rawQuery(
                "SELECT position, duration, completed, bookmarked, last_watched_at " +
                "FROM lecture_progress WHERE lecture_id = ?",
                new String[]{lectureId})) {
            if (c.moveToFirst()) {
                pos = c.getDouble(0);
                dur = c.getDouble(1);
                comp = c.getInt(2);
                bmk = c.getInt(3);
                watchedAt = c.getLong(4);
            }
        }

        if (position != null) {
            pos = Math.max(0.0, position);
            watchedAt = now;
        }
        if (duration != null && duration > 0) {
            dur = duration;
        }
        if (completed != null) {
            comp = completed ? 1 : 0;
            if (watchedAt == 0L) watchedAt = now;
        }

        ContentValues lp = new ContentValues();
        lp.put("lecture_id", lectureId);
        lp.put("course_id", courseId);
        lp.put("position", pos);
        lp.put("duration", dur);
        lp.put("completed", comp);
        lp.put("bookmarked", bmk);
        lp.put("last_watched_at", watchedAt);
        db.insertWithOnConflict("lecture_progress", null, lp, SQLiteDatabase.CONFLICT_REPLACE);

        CourseState prevState = getCourseState(courseId);
        String lastLec = touchLastLecture ? lectureId : prevState.lastLectureId;
        double rate = playbackRate != null ? playbackRate : prevState.playbackRate;
        String lang = subtitleLang != null ? subtitleLang : prevState.subtitleLang;

        ContentValues cs = new ContentValues();
        cs.put("course_id", courseId);
        cs.put("last_lecture_id", lastLec);
        cs.put("playback_rate", rate);
        cs.put("subtitle_lang", lang);
        cs.put("updated_at", now);
        db.insertWithOnConflict("course_state", null, cs, SQLiteDatabase.CONFLICT_REPLACE);

        JSONObject res = new JSONObject();
        try {
            res.put("lecture_id", lectureId);
            res.put("position", pos);
            res.put("duration", dur);
            res.put("completed", comp != 0);
            res.put("bookmarked", bmk != 0);
            res.put("last_watched_at", watchedAt);
        } catch (Exception ignored) {}
        return res;
    }

    public synchronized boolean toggleBookmark(String courseId, String lectureId, Boolean explicit) {
        long now = System.currentTimeMillis() / 1000L;
        SQLiteDatabase db = getWritableDatabase();
        boolean current = false;
        double pos = 0.0;
        double dur = 0.0;
        int comp = 0;
        long watchedAt = now;
        try (Cursor c = db.rawQuery(
                "SELECT position, duration, completed, bookmarked, last_watched_at " +
                "FROM lecture_progress WHERE lecture_id = ?",
                new String[]{lectureId})) {
            if (c.moveToFirst()) {
                pos = c.getDouble(0);
                dur = c.getDouble(1);
                comp = c.getInt(2);
                current = c.getInt(3) != 0;
                watchedAt = c.getLong(4);
            }
        }
        boolean nextVal = explicit != null ? explicit : !current;
        ContentValues lp = new ContentValues();
        lp.put("lecture_id", lectureId);
        lp.put("course_id", courseId);
        lp.put("position", pos);
        lp.put("duration", dur);
        lp.put("completed", comp);
        lp.put("bookmarked", nextVal ? 1 : 0);
        lp.put("last_watched_at", watchedAt);
        db.insertWithOnConflict("lecture_progress", null, lp, SQLiteDatabase.CONFLICT_REPLACE);
        return nextVal;
    }

    public synchronized List<JSONObject> listNotes(String courseId, String lectureId) {
        List<JSONObject> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String sql;
        String[] args;
        if (lectureId != null && !lectureId.isEmpty()) {
            sql = "SELECT id, course_id, lecture_id, section_title, lecture_title, timestamp, content, created_at, updated_at " +
                  "FROM notes WHERE course_id = ? AND lecture_id = ? ORDER BY timestamp ASC, id ASC";
            args = new String[]{courseId, lectureId};
        } else {
            sql = "SELECT id, course_id, lecture_id, section_title, lecture_title, timestamp, content, created_at, updated_at " +
                  "FROM notes WHERE course_id = ? ORDER BY updated_at DESC, id DESC";
            args = new String[]{courseId};
        }
        try (Cursor c = db.rawQuery(sql, args)) {
            while (c.moveToNext()) {
                list.add(cursorToNoteJson(c));
            }
        }
        return list;
    }

    public synchronized JSONObject saveNote(
            String courseId,
            String lectureId,
            String sectionTitle,
            String lectureTitle,
            double timestamp,
            String content,
            Long noteId
    ) {
        long now = System.currentTimeMillis() / 1000L;
        SQLiteDatabase db = getWritableDatabase();
        long id;
        if (noteId != null && noteId > 0) {
            ContentValues cv = new ContentValues();
            cv.put("content", content.trim());
            cv.put("timestamp", Math.max(0.0, timestamp));
            cv.put("updated_at", now);
            db.update("notes", cv, "id = ? AND course_id = ?", new String[]{String.valueOf(noteId), courseId});
            id = noteId;
        } else {
            ContentValues cv = new ContentValues();
            cv.put("course_id", courseId);
            cv.put("lecture_id", lectureId);
            cv.put("section_title", sectionTitle != null ? sectionTitle : "");
            cv.put("lecture_title", lectureTitle != null ? lectureTitle : "");
            cv.put("timestamp", Math.max(0.0, timestamp));
            cv.put("content", content.trim());
            cv.put("created_at", now);
            cv.put("updated_at", now);
            id = db.insert("notes", null, cv);
        }
        try (Cursor c = db.rawQuery(
                "SELECT id, course_id, lecture_id, section_title, lecture_title, timestamp, content, created_at, updated_at " +
                "FROM notes WHERE id = ?",
                new String[]{String.valueOf(id)})) {
            if (c.moveToFirst()) return cursorToNoteJson(c);
        }
        return new JSONObject();
    }

    public synchronized void deleteNote(long noteId) {
        getWritableDatabase().delete("notes", "id = ?", new String[]{String.valueOf(noteId)});
    }

    private static JSONObject cursorToNoteJson(Cursor c) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", c.getLong(0));
            o.put("course_id", c.getString(1));
            o.put("lecture_id", c.getString(2));
            o.put("section_title", c.getString(3));
            o.put("lecture_title", c.getString(4));
            o.put("timestamp", c.getDouble(5));
            o.put("content", c.getString(6));
            o.put("created_at", c.getLong(7));
            o.put("updated_at", c.getLong(8));
        } catch (Exception ignored) {}
        return o;
    }
}
