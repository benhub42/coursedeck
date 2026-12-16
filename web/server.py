#!/usr/bin/env python3
"""
CourseDeck - Zero-Dependency Offline Course Player Server
Works identically on Windows, macOS, Linux, and Android (Termux).
"""

from __future__ import annotations

import argparse
import concurrent.futures
import html
import json
import mimetypes
import os
import re
import shutil
import socket
import sqlite3
import subprocess
import sys
import threading
import time
import urllib.parse
import xml.etree.ElementTree as ET
import zipfile
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

APP_DIR = Path(__file__).resolve().parent
REPO_DIR = APP_DIR.parent
STATIC_DIR = APP_DIR / "static"
DEFAULT_COURSES_ROOT = REPO_DIR.parent
DB_PATH = APP_DIR / "coursedeck.db"

VIDEO_EXTS = {".mp4", ".webm", ".mkv", ".m4v", ".mov"}
ARTICLE_EXTS = {".html", ".htm"}
SUBTITLE_EXTS = {".vtt", ".srt"}
TEXT_PREVIEW_EXTS = {
    ".txt", ".md", ".sh", ".bash", ".py", ".js", ".ts", ".sql",
    ".json", ".yaml", ".yml", ".ini", ".cfg", ".conf", ".xml", ".csv",
}

IGNORED_DIR_NAMES = {
    "coursedeck",
    "__pycache__",
    "node_modules",
    ".git",
    ".idea",
    ".vscode",
    "$recycle.bin",
    "system volume information",
}

LANG_LABELS = {
    "en": "English",
    "en-us": "English (US)",
    "en-gb": "English (UK)",
    "es": "Spanish (Español)",
    "de": "German (Deutsch)",
    "fr": "French (Français)",
    "it": "Italian (Italiano)",
    "pt": "Portuguese (Português)",
    "id": "Indonesian (Bahasa)",
    "pl": "Polish (Polski)",
    "ro": "Romanian (Română)",
    "th": "Thai (ไทย)",
    "tr": "Turkish (Türkçe)",
    "ru": "Russian (Русский)",
    "ar": "Arabic (العربية)",
    "hi": "Hindi (हिन्दी)",
    "ja": "Japanese (日本語)",
    "ko": "Korean (한국어)",
    "zh": "Chinese (中文)",
    "nl": "Dutch (Nederlands)",
    "vi": "Vietnamese (Tiếng Việt)",
}

mimetypes.init()
mimetypes.add_type("video/mp4", ".mp4")
mimetypes.add_type("video/webm", ".webm")
mimetypes.add_type("video/x-matroska", ".mkv")
mimetypes.add_type("text/vtt", ".vtt")
mimetypes.add_type("application/pdf", ".pdf")
mimetypes.add_type("image/svg+xml", ".svg")
mimetypes.add_type("application/manifest+json", ".webmanifest")


def to_posix_rel(path: Path, root: Path) -> str:
    return path.resolve().relative_to(root.resolve()).as_posix()


def natural_prefix_key(name: str) -> tuple[int, int, str]:
    m = re.match(r"^\s*(\d+)", name)
    if m:
        return (0, int(m.group(1)), name.lower())
    return (1, 0, name.lower())


def clean_section_title(folder_name: str) -> str:
    cleaned = re.sub(r"^\s*\d+\s*[-._)]\s*", "", folder_name).strip()
    return cleaned or folder_name.strip()


def clean_lecture_title(stem: str) -> str:
    cleaned = re.sub(r"^\s*\d+\s*[-._)]?\s*", "", stem).strip()
    return cleaned or stem.strip()


def clean_resource_title(filename: str) -> str:
    # Strip leading numeric asset ID prefix e.g. "7157940-Lab-Guide.pdf" -> "Lab Guide.pdf"
    cleaned = re.sub(r"^\d{5,}-", "", filename)
    cleaned = re.sub(r"^\d{1,4}\s*[-._)]\s*", "", cleaned)
    stem, ext = os.path.splitext(cleaned)
    readable_stem = stem.replace("-", " ").replace("_", " ").strip()
    readable_stem = re.sub(r"\s{2,}", " ", readable_stem)
    return f"{readable_stem}{ext}" if readable_stem else filename


def clean_course_title(folder_name: str) -> str:
    cleaned = re.sub(r"\s{2,}", " ", folder_name).strip()
    return cleaned or folder_name


def load_ignore_patterns(courses_root: Path, extra_patterns: list[str] | None = None) -> tuple[str, ...]:
    patterns: list[str] = []
    ignore_file = courses_root / ".courseignore"
    if ignore_file.is_file():
        try:
            for line in ignore_file.read_text(encoding="utf-8", errors="replace").splitlines():
                t = line.strip().lower()
                if t and not t.startswith("#"):
                    patterns.append(t)
        except OSError:
            pass
    if extra_patterns:
        for p in extra_patterns:
            t = p.strip().lower()
            if t:
                patterns.append(t)
    return tuple(patterns)


def is_ignored_name(name: str, ignore_patterns: tuple[str, ...] = ()) -> bool:
    if not ignore_patterns:
        return False
    low = name.lower()
    return any(pat in low for pat in ignore_patterns)


def parse_timestamp_seconds(ts: str) -> float:
    ts = ts.strip().replace(",", ".")
    parts = ts.split(":")
    try:
        if len(parts) == 3:
            return int(parts[0]) * 3600 + int(parts[1]) * 60 + float(parts[2])
        if len(parts) == 2:
            return int(parts[0]) * 60 + float(parts[1])
        return float(parts[0])
    except ValueError:
        return 0.0


def format_duration_clock(seconds: float) -> str:
    total = max(0, int(round(seconds or 0)))
    h, rem = divmod(total, 3600)
    m, s = divmod(rem, 60)
    if h > 0:
        return f"{h}:{m:02d}:{s:02d}"
    return f"{m:02d}:{s:02d}"


def srt_to_vtt(srt_text: str) -> str:
    lines = srt_text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    out = ["WEBVTT", ""]
    ts_re = re.compile(r"^(\d{1,2}:\d{2}:\d{2}[,.]\d{3}|\d{1,2}:\d{2}[,.]\d{3})\s*-->\s*(\d{1,2}:\d{2}:\d{2}[,.]\d{3}|\d{1,2}:\d{2}[,.]\d{3})(.*)$")
    for line in lines:
        if re.match(r"^\d+\s*$", line):
            continue
        m = ts_re.match(line.strip())
        if m:
            start = m.group(1).replace(",", ".")
            end = m.group(2).replace(",", ".")
            rest = m.group(3)
            out.append(f"{start} --> {end}{rest}")
        else:
            out.append(line)
    return "\n".join(out)


def parse_vtt_cues(raw_text: str) -> list[dict]:
    text = raw_text.lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n")
    blocks = re.split(r"\n\s*\n", text)
    ts_re = re.compile(
        r"(\d{1,2}:\d{2}:\d{2}[.,]\d{1,3}|\d{1,2}:\d{2}[.,]\d{1,3})\s*-->\s*"
        r"(\d{1,2}:\d{2}:\d{2}[.,]\d{1,3}|\d{1,2}:\d{2}[.,]\d{1,3})"
    )
    tag_re = re.compile(r"<[^>]+>")
    cues: list[dict] = []

    for block in blocks:
        lines = [ln.strip() for ln in block.split("\n") if ln.strip()]
        if not lines or lines[0].upper().startswith("WEBVTT") or lines[0].startswith("NOTE"):
            continue
        ts_idx = -1
        match = None
        for idx, ln in enumerate(lines[:3]):
            m = ts_re.search(ln)
            if m:
                ts_idx = idx
                match = m
                break
        if match is None:
            continue
        start = parse_timestamp_seconds(match.group(1))
        end = parse_timestamp_seconds(match.group(2))
        body_lines = lines[ts_idx + 1 :]
        if not body_lines:
            continue
        cleaned_text = " ".join(tag_re.sub("", ln).strip() for ln in body_lines)
        cleaned_text = html.unescape(re.sub(r"\s{2,}", " ", cleaned_text)).strip()
        if not cleaned_text:
            continue
        # Merge adjacent tiny identical cues if needed
        if cues and cues[-1]["text"] == cleaned_text and abs(cues[-1]["end"] - start) < 1.0:
            cues[-1]["end"] = end
        else:
            cues.append({"start": round(start, 2), "end": round(end, 2), "text": cleaned_text})
    return cues


def parse_external_links_file(file_path: Path) -> list[dict]:
    try:
        content = file_path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return []
    lines = [ln.strip() for ln in content.splitlines()]
    links: list[dict] = []
    pending_label: str | None = None
    for ln in lines:
        if not ln:
            continue
        # Check inline "Label: https://..."
        inline_match = re.match(r"^([^:]+):\s*(https?://\S+)$", ln)
        if inline_match and not ln.lower().startswith(("http://", "https://")):
            label = inline_match.group(1).replace("-", " ").strip()
            url = inline_match.group(2).strip()
            links.append({"label": label or url, "url": url})
            pending_label = None
            continue
        if ln.lower().startswith(("http://", "https://")):
            url = ln
            label = pending_label
            if label:
                label = label.replace("-", " ").replace("_", " ").strip()
            else:
                parsed = urllib.parse.urlparse(url)
                label = parsed.netloc + (parsed.path if parsed.path not in ("", "/") else "")
            links.append({"label": label, "url": url})
            pending_label = None
        else:
            pending_label = ln
    return links


def parse_url_shortcut_file(file_path: Path) -> dict | None:
    try:
        content = file_path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return None
    for ln in content.splitlines():
        if ln.strip().upper().startswith("URL="):
            url = ln.strip()[4:].strip()
            if url:
                return {"label": clean_resource_title(file_path.stem), "url": url}
    return None


def extract_docx_text(file_path: Path) -> str:
    try:
        with zipfile.ZipFile(file_path, "r") as zf:
            if "word/document.xml" not in zf.namelist():
                return "Unable to preview DOCX structure; use Download to open in Word/Docs."
            xml_bytes = zf.read("word/document.xml")
        root = ET.fromstring(xml_bytes)
        ns = {"w": "http://schemas.openxmlformats.org/wordprocessingml/2006/main"}
        paragraphs: list[str] = []
        for p in root.iter(f"{{{ns['w']}}}p"):
            runs = [t.text for t in p.iter(f"{{{ns['w']}}}t") if t.text]
            line = "".join(runs).strip()
            if line:
                paragraphs.append(line)
        return "\n\n".join(paragraphs) if paragraphs else "(Document contains no extractable plain text.)"
    except Exception as exc:
        return f"Preview unavailable ({exc}). Please download the file to view it."


def detect_resource_kind(file_path: Path) -> str:
    ext = file_path.suffix.lower()
    if ext == ".pdf":
        return "pdf"
    if ext == ".docx":
        return "docx"
    if ext in TEXT_PREVIEW_EXTS:
        return "text"
    if ext == "":
        try:
            size = file_path.stat().st_size
            if size <= 262144:
                raw = file_path.read_bytes()
                if b"\x00" not in raw:
                    raw.decode("utf-8")
                    return "text"
        except Exception:
            pass
    return "download"


def get_lan_ip() -> str:
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.settimeout(0.5)
            s.connect(("8.8.8.8", 80))
            ip = s.getsockname()[0]
            if ip and not ip.startswith("127."):
                return ip
    except OSError:
        pass
    try:
        hostname = socket.gethostname()
        for info in socket.getaddrinfo(hostname, None, socket.AF_INET):
            ip = info[4][0]
            if ip and not ip.startswith("127."):
                return ip
    except OSError:
        pass
    return "127.0.0.1"


class Database:
    """Thread-safe SQLite store compatible with Android shared storage & Windows."""

    def __init__(self, db_path: Path):
        self.db_path = db_path
        self.lock = threading.RLock()
        self._conn = sqlite3.connect(str(db_path), check_same_thread=False, timeout=30.0)
        self._conn.row_factory = sqlite3.Row
        with self.lock:
            # TRUNCATE avoids -shm mmap files that fail on Android FUSE/sdcardfs
            try:
                self._conn.execute("PRAGMA journal_mode=TRUNCATE;")
            except sqlite3.OperationalError:
                self._conn.execute("PRAGMA journal_mode=DELETE;")
            self._conn.execute("PRAGMA synchronous=NORMAL;")
            self._init_schema()

    def _init_schema(self) -> None:
        self._conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS duration_cache (
                rel_path TEXT PRIMARY KEY,
                mtime INTEGER NOT NULL,
                size INTEGER NOT NULL,
                duration REAL NOT NULL
            );

            CREATE TABLE IF NOT EXISTS lecture_progress (
                lecture_id TEXT PRIMARY KEY,
                course_id TEXT NOT NULL,
                position REAL NOT NULL DEFAULT 0,
                duration REAL NOT NULL DEFAULT 0,
                completed INTEGER NOT NULL DEFAULT 0,
                bookmarked INTEGER NOT NULL DEFAULT 0,
                last_watched_at INTEGER NOT NULL DEFAULT 0
            );
            CREATE INDEX IF NOT EXISTS idx_lp_course ON lecture_progress(course_id);

            CREATE TABLE IF NOT EXISTS course_state (
                course_id TEXT PRIMARY KEY,
                last_lecture_id TEXT,
                playback_rate REAL NOT NULL DEFAULT 1.0,
                subtitle_lang TEXT NOT NULL DEFAULT 'en',
                updated_at INTEGER NOT NULL DEFAULT 0
            );

            CREATE TABLE IF NOT EXISTS notes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                course_id TEXT NOT NULL,
                lecture_id TEXT NOT NULL,
                section_title TEXT NOT NULL DEFAULT '',
                lecture_title TEXT NOT NULL DEFAULT '',
                timestamp REAL NOT NULL DEFAULT 0,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_notes_course ON notes(course_id);
            CREATE INDEX IF NOT EXISTS idx_notes_lecture ON notes(lecture_id);

            CREATE TABLE IF NOT EXISTS app_settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );
            """
        )
        self._conn.commit()

    def get_setting(self, key: str) -> str | None:
        with self.lock:
            row = self._conn.execute(
                "SELECT value FROM app_settings WHERE key = ?", (key,)
            ).fetchone()
            return str(row["value"]) if row else None

    def set_setting(self, key: str, value: str) -> None:
        with self.lock:
            self._conn.execute(
                """
                INSERT INTO app_settings (key, value) VALUES (?, ?)
                ON CONFLICT(key) DO UPDATE SET value=excluded.value
                """,
                (key, value),
            )
            self._conn.commit()

    def get_cached_durations(self) -> dict[str, tuple[int, int, float]]:
        with self.lock:
            rows = self._conn.execute(
                "SELECT rel_path, mtime, size, duration FROM duration_cache"
            ).fetchall()
            return {r["rel_path"]: (r["mtime"], r["size"], r["duration"]) for r in rows}

    def save_cached_durations(self, items: list[tuple[str, int, int, float]]) -> None:
        if not items:
            return
        with self.lock:
            self._conn.executemany(
                """
                INSERT INTO duration_cache (rel_path, mtime, size, duration)
                VALUES (?, ?, ?, ?)
                ON CONFLICT(rel_path) DO UPDATE SET
                    mtime=excluded.mtime,
                    size=excluded.size,
                    duration=excluded.duration
                """,
                items,
            )
            self._conn.commit()

    def get_course_progress_map(self, course_id: str) -> dict[str, dict]:
        with self.lock:
            rows = self._conn.execute(
                """
                SELECT lecture_id, position, duration, completed, bookmarked, last_watched_at
                FROM lecture_progress WHERE course_id = ?
                """,
                (course_id,),
            ).fetchall()
            return {r["lecture_id"]: dict(r) for r in rows}

    def get_course_state(self, course_id: str) -> dict:
        with self.lock:
            row = self._conn.execute(
                "SELECT * FROM course_state WHERE course_id = ?", (course_id,)
            ).fetchone()
            if row:
                return dict(row)
            return {
                "course_id": course_id,
                "last_lecture_id": None,
                "playback_rate": 1.0,
                "subtitle_lang": "en",
                "updated_at": 0,
            }

    def upsert_progress(
        self,
        course_id: str,
        lecture_id: str,
        position: float | None = None,
        duration: float | None = None,
        completed: bool | None = None,
        playback_rate: float | None = None,
        subtitle_lang: str | None = None,
        touch_last_lecture: bool = True,
    ) -> dict:
        now = int(time.time())
        with self.lock:
            existing = self._conn.execute(
                "SELECT * FROM lecture_progress WHERE lecture_id = ?", (lecture_id,)
            ).fetchone()
            pos = existing["position"] if existing else 0.0
            dur = existing["duration"] if existing else 0.0
            comp = existing["completed"] if existing else 0
            bmk = existing["bookmarked"] if existing else 0
            watched_at = existing["last_watched_at"] if existing else 0

            if position is not None:
                pos = max(0.0, float(position))
                watched_at = now
            if duration is not None and float(duration) > 0:
                dur = float(duration)
            if completed is not None:
                comp = 1 if completed else 0
                if watched_at == 0:
                    watched_at = now

            self._conn.execute(
                """
                INSERT INTO lecture_progress (lecture_id, course_id, position, duration, completed, bookmarked, last_watched_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(lecture_id) DO UPDATE SET
                    course_id=excluded.course_id,
                    position=excluded.position,
                    duration=excluded.duration,
                    completed=excluded.completed,
                    last_watched_at=excluded.last_watched_at
                """,
                (lecture_id, course_id, pos, dur, comp, bmk, watched_at),
            )

            cs = self.get_course_state(course_id)
            last_lec = lecture_id if touch_last_lecture else cs["last_lecture_id"]
            rate = float(playback_rate) if playback_rate is not None else cs["playback_rate"]
            lang = str(subtitle_lang) if subtitle_lang is not None else cs["subtitle_lang"]
            self._conn.execute(
                """
                INSERT INTO course_state (course_id, last_lecture_id, playback_rate, subtitle_lang, updated_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(course_id) DO UPDATE SET
                    last_lecture_id=excluded.last_lecture_id,
                    playback_rate=excluded.playback_rate,
                    subtitle_lang=excluded.subtitle_lang,
                    updated_at=excluded.updated_at
                """,
                (course_id, last_lec, rate, lang, now),
            )
            self._conn.commit()
            return {
                "lecture_id": lecture_id,
                "position": pos,
                "duration": dur,
                "completed": bool(comp),
                "bookmarked": bool(bmk),
                "last_watched_at": watched_at,
            }

    def toggle_bookmark(self, course_id: str, lecture_id: str, bookmarked: bool | None = None) -> bool:
        now = int(time.time())
        with self.lock:
            existing = self._conn.execute(
                "SELECT bookmarked FROM lecture_progress WHERE lecture_id = ?", (lecture_id,)
            ).fetchone()
            current = bool(existing["bookmarked"]) if existing else False
            new_val = (not current) if bookmarked is None else bool(bookmarked)
            self._conn.execute(
                """
                INSERT INTO lecture_progress (lecture_id, course_id, position, duration, completed, bookmarked, last_watched_at)
                VALUES (?, ?, 0, 0, 0, ?, ?)
                ON CONFLICT(lecture_id) DO UPDATE SET bookmarked=excluded.bookmarked
                """,
                (lecture_id, course_id, 1 if new_val else 0, now),
            )
            self._conn.commit()
            return new_val

    def list_notes(self, course_id: str, lecture_id: str | None = None) -> list[dict]:
        with self.lock:
            if lecture_id:
                rows = self._conn.execute(
                    """
                    SELECT * FROM notes
                    WHERE course_id = ? AND lecture_id = ?
                    ORDER BY timestamp ASC, id ASC
                    """,
                    (course_id, lecture_id),
                ).fetchall()
            else:
                rows = self._conn.execute(
                    """
                    SELECT * FROM notes
                    WHERE course_id = ?
                    ORDER BY updated_at DESC, id DESC
                    """,
                    (course_id,),
                ).fetchall()
            return [dict(r) for r in rows]

    def save_note(
        self,
        course_id: str,
        lecture_id: str,
        section_title: str,
        lecture_title: str,
        timestamp: float,
        content: str,
        note_id: int | None = None,
    ) -> dict:
        now = int(time.time())
        clean_content = content.strip()
        with self.lock:
            if note_id:
                self._conn.execute(
                    """
                    UPDATE notes
                    SET content = ?, timestamp = ?, updated_at = ?
                    WHERE id = ? AND course_id = ?
                    """,
                    (clean_content, float(timestamp), now, int(note_id), course_id),
                )
                self._conn.commit()
                row = self._conn.execute("SELECT * FROM notes WHERE id = ?", (int(note_id),)).fetchone()
                return dict(row) if row else {}
            cur = self._conn.execute(
                """
                INSERT INTO notes (course_id, lecture_id, section_title, lecture_title, timestamp, content, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    course_id,
                    lecture_id,
                    section_title,
                    lecture_title,
                    max(0.0, float(timestamp)),
                    clean_content,
                    now,
                    now,
                ),
            )
            self._conn.commit()
            row = self._conn.execute("SELECT * FROM notes WHERE id = ?", (cur.lastrowid,)).fetchone()
            return dict(row)

    def delete_note(self, note_id: int) -> None:
        with self.lock:
            self._conn.execute("DELETE FROM notes WHERE id = ?", (int(note_id),))
            self._conn.commit()


class CourseCatalog:
    """Scans courses in a chosen directory and caches ffprobe durations & transcripts."""

    def __init__(
        self,
        courses_root: Path | None,
        db: Database,
        extra_ignore_patterns: list[str] | None = None,
    ):
        self.db = db
        self.extra_ignore_patterns = list(extra_ignore_patterns or [])
        self.ffprobe_bin = shutil.which("ffprobe")
        self.lock = threading.RLock()
        self.courses: dict[str, dict] = {}
        self.transcript_cache: dict[str, list[dict]] = {}
        if courses_root is not None:
            self.courses_root: Path | None = courses_root.resolve()
            self.ignore_patterns: tuple[str, ...] = load_ignore_patterns(
                self.courses_root, self.extra_ignore_patterns
            )
        else:
            self.courses_root = None
            self.ignore_patterns = load_ignore_patterns(REPO_DIR, self.extra_ignore_patterns)

    def has_folder_selected(self) -> bool:
        return self.courses_root is not None and self.courses_root.is_dir()

    def get_folder_name(self) -> str:
        if not self.courses_root:
            return ""
        return self.courses_root.name or str(self.courses_root)

    def set_folder(self, new_root: Path, persist: bool = True) -> None:
        resolved = new_root.expanduser().resolve()
        if not resolved.is_dir():
            raise ValueError(f"Folder does not exist: {resolved}")
        with self.lock:
            self.courses_root = resolved
            self.ignore_patterns = load_ignore_patterns(resolved, self.extra_ignore_patterns)
        self.scan()
        if persist:
            self.db.set_setting("courses_root", str(resolved))

    def resolve_safe_path(self, rel_path: str) -> Path | None:
        if not rel_path or self.courses_root is None:
            return None
        try:
            candidate = (self.courses_root / rel_path).resolve()
            if candidate.is_relative_to(self.courses_root) and candidate.exists():
                return candidate
        except (ValueError, OSError):
            return None
        return None

    def _probe_duration(self, video_path: Path) -> float:
        if not self.ffprobe_bin:
            return 0.0
        try:
            proc = subprocess.run(
                [
                    self.ffprobe_bin,
                    "-v",
                    "error",
                    "-show_entries",
                    "format=duration",
                    "-of",
                    "default=noprint_wrappers=1:nokey=1",
                    str(video_path),
                ],
                capture_output=True,
                text=True,
                timeout=15,
            )
            if proc.returncode == 0 and proc.stdout.strip():
                return round(float(proc.stdout.strip()), 2)
        except Exception:
            pass
        return 0.0

    def scan(self) -> None:
        if self.courses_root is None or not self.courses_root.is_dir():
            with self.lock:
                self.courses = {}
                self.transcript_cache.clear()
            return

        cached_durations = self.db.get_cached_durations()
        to_probe: list[tuple[str, Path, int, int]] = []
        discovered_courses: dict[str, dict] = {}

        def _is_app_dir(p: Path) -> bool:
            try:
                rp = p.resolve()
                if rp in (APP_DIR, REPO_DIR):
                    return True
            except OSError:
                pass
            return (p / "server.py").is_file() or (p / "AndroidManifest.xml").is_file()

        course_dirs = sorted(
            [
                p
                for p in self.courses_root.iterdir()
                if p.is_dir()
                and not p.name.startswith(".")
                and p.name.lower() not in IGNORED_DIR_NAMES
                and not _is_app_dir(p)
                and not is_ignored_name(p.name, self.ignore_patterns)
            ],
            key=lambda p: p.name.lower(),
        )

        # Determine whether courses_root is a multi-course library folder or a single course folder
        def _has_lecture_files(d: Path) -> bool:
            try:
                return any(
                    f.is_file() and not f.name.startswith(".") and f.suffix.lower() in (VIDEO_EXTS | ARTICLE_EXTS)
                    for f in d.iterdir()
                )
            except OSError:
                return False

        has_grandchild_lectures = False
        for d in course_dirs:
            try:
                for sub in d.iterdir():
                    if (
                        sub.is_dir()
                        and not sub.name.startswith(".")
                        and sub.name.lower() not in IGNORED_DIR_NAMES
                        and not is_ignored_name(sub.name, self.ignore_patterns)
                        and _has_lecture_files(sub)
                    ):
                        has_grandchild_lectures = True
                        break
            except OSError:
                continue
            if has_grandchild_lectures:
                break

        if has_grandchild_lectures:
            for course_dir in course_dirs:
                course_data = self._scan_single_course(course_dir, cached_durations, to_probe)
                if course_data and course_data["total_lectures"] > 0:
                    discovered_courses[course_data["id"]] = course_data
        else:
            single_course = self._scan_single_course(self.courses_root, cached_durations, to_probe)
            if single_course and single_course["total_lectures"] > 0:
                discovered_courses[single_course["id"]] = single_course

        if to_probe and self.ffprobe_bin:
            print(f"[Indexer] Probing video durations for {len(to_probe)} lecture(s) via ffprobe...")
            new_cache_entries: list[tuple[str, int, int, float]] = []
            duration_by_rel: dict[str, float] = {}

            def worker(item: tuple[str, Path, int, int]) -> tuple[str, int, int, float]:
                rel, vpath, mtime, size = item
                dur = self._probe_duration(vpath)
                return (rel, mtime, size, dur)

            with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
                for rel, mtime, size, dur in pool.map(worker, to_probe):
                    duration_by_rel[rel] = dur
                    if dur > 0:
                        new_cache_entries.append((rel, mtime, size, dur))

            self.db.save_cached_durations(new_cache_entries)

            # Update durations in discovered_courses
            for cdata in discovered_courses.values():
                course_total_dur = 0.0
                for sec in cdata["sections"]:
                    sec_dur = 0.0
                    for lec in sec["lectures"]:
                        if lec["media_path"] in duration_by_rel:
                            lec["duration"] = duration_by_rel[lec["media_path"]]
                        sec_dur += lec["duration"]
                    sec["total_duration"] = round(sec_dur, 2)
                    course_total_dur += sec_dur
                cdata["total_duration"] = round(course_total_dur, 2)

        with self.lock:
            self.courses = discovered_courses
            self.transcript_cache.clear()

    def _scan_single_course(
        self,
        course_dir: Path,
        cached_durations: dict[str, tuple[int, int, float]],
        to_probe: list[tuple[str, Path, int, int]],
    ) -> dict | None:
        course_id = course_dir.name
        section_dirs = [
            d
            for d in course_dir.iterdir()
            if d.is_dir()
            and not d.name.startswith(".")
            and d.name.lower() not in IGNORED_DIR_NAMES
            and not is_ignored_name(d.name, self.ignore_patterns)
        ]
        section_dirs.sort(key=lambda d: natural_prefix_key(d.name))

        # Support flat courses (videos directly inside course_dir) as well
        direct_lectures = [
            f
            for f in course_dir.iterdir()
            if f.is_file() and f.suffix.lower() in (VIDEO_EXTS | ARTICLE_EXTS)
        ]
        if direct_lectures and not section_dirs:
            section_dirs = [course_dir]

        sections: list[dict] = []
        global_lecture_idx = 0
        course_total_dur = 0.0

        for sec_dir in section_dirs:
            sec_data = self._scan_section(
                course_dir,
                sec_dir,
                len(sections) + 1,
                global_lecture_idx,
                cached_durations,
                to_probe,
            )
            # Skip folders that have neither lectures nor real document resources (e.g. shortcut-only clutter)
            if not sec_data["lectures"] and not sec_data["resources"]:
                continue
            global_lecture_idx += len(sec_data["lectures"])
            course_total_dur += sec_data["total_duration"]
            sections.append(sec_data)

        if global_lecture_idx == 0:
            return None

        return {
            "id": course_id,
            "title": clean_course_title(course_dir.name),
            "folder_name": course_dir.name,
            "total_sections": len(sections),
            "total_lectures": global_lecture_idx,
            "total_duration": round(course_total_dur, 2),
            "sections": sections,
        }

    def _scan_section(
        self,
        course_dir: Path,
        sec_dir: Path,
        sec_index: int,
        start_global_idx: int,
        cached_durations: dict[str, tuple[int, int, float]],
        to_probe: list[tuple[str, Path, int, int]],
    ) -> dict:
        all_files = [
            f
            for f in sec_dir.iterdir()
            if f.is_file() and not f.name.startswith(".") and not is_ignored_name(f.name, self.ignore_patterns)
        ]

        lecture_files: list[Path] = []
        subtitle_files: list[Path] = []
        other_files: list[Path] = []

        for f in all_files:
            ext = f.suffix.lower()
            if ext in VIDEO_EXTS or ext in ARTICLE_EXTS:
                lecture_files.append(f)
            elif ext in SUBTITLE_EXTS:
                subtitle_files.append(f)
            else:
                other_files.append(f)

        lecture_files.sort(key=lambda f: natural_prefix_key(f.name))
        other_files.sort(key=lambda f: natural_prefix_key(f.name))

        # Deduplicate if both .mp4 and .html share identical stem (keep .mp4 as lecture, .html as resource)
        seen_video_stems = {f.stem.lower() for f in lecture_files if f.suffix.lower() in VIDEO_EXTS}
        filtered_lectures: list[Path] = []
        for f in lecture_files:
            if f.suffix.lower() in ARTICLE_EXTS and f.stem.lower() in seen_video_stems:
                other_files.append(f)
            else:
                filtered_lectures.append(f)

        lectures: list[dict] = []
        prefix_to_lecture: dict[str, dict] = {}
        sec_total_dur = 0.0

        for local_idx, lfile in enumerate(filtered_lectures, start=1):
            g_idx = start_global_idx + local_idx
            rel_path = to_posix_rel(lfile, self.courses_root)
            ext = lfile.suffix.lower()
            ltype = "video" if ext in VIDEO_EXTS else "article"
            stem = lfile.stem

            # Match subtitles belonging to this lecture stem
            matched_subs: list[dict] = []
            if ltype == "video":
                stem_low = stem.lower()
                for sf in subtitle_files:
                    sf_stem = sf.stem
                    sf_low = sf_stem.lower()
                    if sf_low == stem_low:
                        lang = "en"
                    elif sf_low.startswith(stem_low) and len(sf_stem) > len(stem):
                        sep_tail = sf_stem[len(stem) :]
                        m_lang = re.match(r"^[_.\-\s]+([a-zA-Z]{2,3}(?:-[a-zA-Z]{2})?)$", sep_tail)
                        if not m_lang:
                            continue
                        lang = m_lang.group(1).lower()
                    else:
                        continue
                    matched_subs.append(
                        {
                            "lang": lang,
                            "label": LANG_LABELS.get(lang, lang.upper()),
                            "path": to_posix_rel(sf, self.courses_root),
                        }
                    )
                matched_subs.sort(key=lambda s: (0 if s["lang"].startswith("en") else 1, s["label"]))

            duration = 0.0
            if ltype == "video":
                try:
                    st = lfile.stat()
                    mtime, size = int(st.st_mtime), st.st_size
                    cached = cached_durations.get(rel_path)
                    if cached and cached[0] == mtime and cached[1] == size and cached[2] > 0:
                        duration = cached[2]
                    else:
                        if cached and cached[2] > 0:
                            duration = cached[2]
                        to_probe.append((rel_path, lfile, mtime, size))
                except OSError:
                    pass
            else:
                # Estimate ~2 min reading time for HTML articles
                duration = 120.0

            sec_total_dur += duration
            lec_obj = {
                "id": rel_path,
                "global_index": g_idx,
                "section_index": sec_index,
                "local_index": local_idx,
                "title": clean_lecture_title(stem),
                "type": ltype,
                "media_path": rel_path,
                "duration": round(duration, 2),
                "subtitles": matched_subs,
                "resources": [],
            }
            lectures.append(lec_obj)

            m_num = re.match(r"^(\d{1,4})\b", stem)
            if m_num:
                prefix_to_lecture.setdefault(m_num.group(1), lec_obj)

        external_links: list[dict] = []
        section_resources: list[dict] = []

        for ofile in other_files:
            low_name = ofile.name.lower()
            if low_name == "external-assets-links.txt":
                external_links.extend(parse_external_links_file(ofile))
                continue
            if ofile.suffix.lower() == ".url":
                parsed_shortcut = parse_url_shortcut_file(ofile)
                if parsed_shortcut:
                    external_links.append(parsed_shortcut)
                continue

            try:
                size = ofile.stat().st_size
            except OSError:
                size = 0

            res_obj = {
                "title": clean_resource_title(ofile.name),
                "filename": ofile.name,
                "path": to_posix_rel(ofile, self.courses_root),
                "kind": detect_resource_kind(ofile),
                "size": size,
            }

            # Attach to specific lecture if prefixed with matching 1-3 digit lecture number (not 5+ digit asset ID)
            m_lec_prefix = re.match(r"^(\d{1,3})(?!\d)\s*[-._)]?\s*", ofile.name)
            if m_lec_prefix and m_lec_prefix.group(1) in prefix_to_lecture:
                target_lec = prefix_to_lecture[m_lec_prefix.group(1)]
                res_obj["lecture_title"] = target_lec["title"]
                target_lec["resources"].append(res_obj)
            section_resources.append(res_obj)

        sec_title = (
            "Course Lectures"
            if sec_dir == course_dir
            else clean_section_title(sec_dir.name)
        )
        return {
            "index": sec_index,
            "folder_name": sec_dir.name,
            "title": sec_title,
            "total_duration": round(sec_total_dur, 2),
            "lectures": lectures,
            "resources": section_resources,
            "external_links": external_links,
        }

    def update_runtime_duration(self, rel_path: str, duration: float) -> None:
        if duration <= 0:
            return
        vpath = self.resolve_safe_path(rel_path)
        if not vpath:
            return
        try:
            st = vpath.stat()
            self.db.save_cached_durations([(rel_path, int(st.st_mtime), st.st_size, round(duration, 2))])
        except OSError:
            return
        with self.lock:
            for cdata in self.courses.values():
                for sec in cdata["sections"]:
                    for lec in sec["lectures"]:
                        if lec["media_path"] == rel_path and lec["duration"] <= 0:
                            lec["duration"] = round(duration, 2)
                            sec["total_duration"] = round(sum(x["duration"] for x in sec["lectures"]), 2)
                            cdata["total_duration"] = round(sum(s["total_duration"] for s in cdata["sections"]), 2)
                            return

    def get_transcript(self, vtt_rel_path: str) -> list[dict]:
        with self.lock:
            if vtt_rel_path in self.transcript_cache:
                return self.transcript_cache[vtt_rel_path]
        fpath = self.resolve_safe_path(vtt_rel_path)
        if not fpath:
            return []
        try:
            raw = fpath.read_text(encoding="utf-8", errors="replace")
        except OSError:
            return []
        cues = parse_vtt_cues(raw)
        with self.lock:
            self.transcript_cache[vtt_rel_path] = cues
        return cues

    def list_courses_with_progress(self) -> list[dict]:
        with self.lock:
            courses_list = list(self.courses.values())
        results: list[dict] = []
        for c in courses_list:
            prog_map = self.db.get_course_progress_map(c["id"])
            cstate = self.db.get_course_state(c["id"])
            completed_count = 0
            watched_seconds = 0.0
            first_lecture_id = None

            for sec in c["sections"]:
                for lec in sec["lectures"]:
                    if first_lecture_id is None:
                        first_lecture_id = lec["id"]
                    p = prog_map.get(lec["id"])
                    if p:
                        if p["completed"]:
                            completed_count += 1
                            watched_seconds += lec["duration"]
                        elif p["position"] > 0:
                            watched_seconds += min(lec["duration"], p["position"])

            total_lec = c["total_lectures"]
            pct = round((completed_count / total_lec) * 100, 1) if total_lec > 0 else 0.0
            results.append(
                {
                    "id": c["id"],
                    "title": c["title"],
                    "total_sections": c["total_sections"],
                    "total_lectures": total_lec,
                    "completed_lectures": completed_count,
                    "progress_pct": pct,
                    "total_duration": c["total_duration"],
                    "watched_duration": round(watched_seconds, 2),
                    "last_lecture_id": cstate["last_lecture_id"] or first_lecture_id,
                    "updated_at": cstate["updated_at"],
                }
            )
        return results

    def get_course_detail(self, course_id: str) -> dict | None:
        with self.lock:
            course = self.courses.get(course_id)
        if not course:
            return None

        prog_map = self.db.get_course_progress_map(course_id)
        cstate = self.db.get_course_state(course_id)
        completed_total = 0
        sections_out: list[dict] = []
        first_lecture_id = None

        for sec in course["sections"]:
            sec_completed = 0
            lecs_out: list[dict] = []
            for lec in sec["lectures"]:
                if first_lecture_id is None:
                    first_lecture_id = lec["id"]
                p = prog_map.get(lec["id"])
                is_comp = bool(p["completed"]) if p else False
                if is_comp:
                    sec_completed += 1
                    completed_total += 1
                lecs_out.append(
                    {
                        **lec,
                        "position": round(p["position"], 2) if p else 0.0,
                        "completed": is_comp,
                        "bookmarked": bool(p["bookmarked"]) if p else False,
                        "last_watched_at": p["last_watched_at"] if p else 0,
                    }
                )
            sections_out.append(
                {
                    "index": sec["index"],
                    "title": sec["title"],
                    "total_duration": sec["total_duration"],
                    "completed_lectures": sec_completed,
                    "total_lectures": len(lecs_out),
                    "lectures": lecs_out,
                    "resources": sec["resources"],
                    "external_links": sec["external_links"],
                }
            )

        total_lec = course["total_lectures"]
        return {
            "id": course["id"],
            "title": course["title"],
            "total_sections": course["total_sections"],
            "total_lectures": total_lec,
            "completed_lectures": completed_total,
            "progress_pct": round((completed_total / total_lec) * 100, 1) if total_lec > 0 else 0.0,
            "total_duration": course["total_duration"],
            "last_lecture_id": cstate["last_lecture_id"] or first_lecture_id,
            "playback_rate": cstate["playback_rate"],
            "subtitle_lang": cstate["subtitle_lang"],
            "sections": sections_out,
        }

    def search_course(self, course_id: str, query: str) -> dict:
        q = query.strip().lower()
        if not q:
            return {"lectures": [], "transcripts": [], "resources": [], "notes": []}

        with self.lock:
            course = self.courses.get(course_id)
        if not course:
            return {"lectures": [], "transcripts": [], "resources": [], "notes": []}

        lecture_hits: list[dict] = []
        transcript_hits: list[dict] = []
        resource_hits: list[dict] = []

        for sec in course["sections"]:
            for lec in sec["lectures"]:
                hay = f"{sec['title']} {lec['title']}".lower()
                if q in hay:
                    lecture_hits.append(
                        {
                            "lecture_id": lec["id"],
                            "global_index": lec["global_index"],
                            "section_title": f"Section {sec['index']}: {sec['title']}",
                            "title": lec["title"],
                            "duration": lec["duration"],
                        }
                    )

                # Search primary English (or first) transcript
                if len(transcript_hits) < 60 and lec["subtitles"]:
                    sub = lec["subtitles"][0]
                    cues = self.get_transcript(sub["path"])
                    per_lec_matches = 0
                    for cue in cues:
                        if q in cue["text"].lower():
                            transcript_hits.append(
                                {
                                    "lecture_id": lec["id"],
                                    "global_index": lec["global_index"],
                                    "lecture_title": lec["title"],
                                    "section_title": f"Section {sec['index']}: {sec['title']}",
                                    "timestamp": cue["start"],
                                    "snippet": cue["text"],
                                }
                            )
                            per_lec_matches += 1
                            if per_lec_matches >= 4 or len(transcript_hits) >= 60:
                                break

            for res in sec["resources"]:
                matched = q in res["title"].lower() or q in res["filename"].lower()
                snippet = ""
                if not matched and res["kind"] == "text":
                    rpath = self.resolve_safe_path(res["path"])
                    if rpath:
                        try:
                            txt = rpath.read_text(encoding="utf-8", errors="replace")
                            idx = txt.lower().find(q)
                            if idx != -1:
                                matched = True
                                start = max(0, idx - 40)
                                snippet = txt[start : idx + 80].replace("\n", " ").strip()
                        except OSError:
                            pass
                if matched:
                    resource_hits.append(
                        {
                            "section_index": sec["index"],
                            "section_title": f"Section {sec['index']}: {sec['title']}",
                            "first_lecture_id": sec["lectures"][0]["id"] if sec["lectures"] else None,
                            "title": res["title"],
                            "path": res["path"],
                            "kind": res["kind"],
                            "snippet": snippet,
                        }
                    )

            for ext_link in sec["external_links"]:
                if q in ext_link["label"].lower() or q in ext_link["url"].lower():
                    resource_hits.append(
                        {
                            "section_index": sec["index"],
                            "section_title": f"Section {sec['index']}: {sec['title']}",
                            "first_lecture_id": sec["lectures"][0]["id"] if sec["lectures"] else None,
                            "title": ext_link["label"],
                            "url": ext_link["url"],
                            "kind": "external",
                            "snippet": ext_link["url"],
                        }
                    )

        all_notes = self.db.list_notes(course_id)
        note_hits = [n for n in all_notes if q in n["content"].lower() or q in n["lecture_title"].lower()]

        return {
            "lectures": lecture_hits[:40],
            "transcripts": transcript_hits[:60],
            "resources": resource_hits[:30],
            "notes": note_hits[:30],
        }


def get_quick_roots() -> list[dict[str, str]]:
    roots: list[dict[str, str]] = []
    seen: set[str] = set()

    def add_root(label: str, path: Path) -> None:
        try:
            resolved = str(path.resolve())
        except OSError:
            return
        if resolved in seen or not path.is_dir():
            return
        seen.add(resolved)
        roots.append({"label": label, "path": resolved})

    if os.name == "nt":
        home = Path.home()
        add_root("Home", home)
        for sub in ("Desktop", "Downloads", "Documents", "Videos"):
            add_root(sub, home / sub)
        for letter in "CDEFGHIJKLMNOPQRSTUVWXYZ":
            drive = Path(f"{letter}:\\")
            if drive.exists():
                add_root(f"{letter}:\\", drive)
    else:
        android_storage = Path("/storage/emulated/0")
        if android_storage.is_dir():
            add_root("Internal Storage", android_storage)
            add_root("Downloads", android_storage / "Download")
        home = Path.home()
        add_root("Home", home)
        for sub in ("Desktop", "Downloads", "Documents", "Videos", "Movies"):
            add_root(sub, home / sub)
        add_root("Root (/)", Path("/"))
    return roots


def native_picker_available() -> bool:
    if sys.platform == "win32":
        return bool(shutil.which("powershell") or shutil.which("pwsh"))
    if sys.platform == "darwin":
        return bool(shutil.which("osascript"))
    if os.environ.get("DISPLAY") or os.environ.get("WAYLAND_DISPLAY"):
        if shutil.which("zenity") or shutil.which("kdialog"):
            return True
        try:
            import tkinter  # noqa: F401
            return True
        except Exception:
            return False
    return False


def open_native_folder_dialog(initial_dir: str | None = None) -> str | None:
    try:
        if sys.platform == "darwin" and shutil.which("osascript"):
            script = 'POSIX path of (choose folder with prompt "Choose Course Folder")'
            proc = subprocess.run(["osascript", "-e", script], capture_output=True, text=True, timeout=180)
            if proc.returncode == 0 and proc.stdout.strip():
                return proc.stdout.strip()
            return None

        if sys.platform == "win32":
            ps = shutil.which("powershell") or shutil.which("pwsh")
            if ps:
                init_escaped = (initial_dir or "").replace("'", "''")
                ps_script = (
                    "Add-Type -AssemblyName System.Windows.Forms; "
                    "$f = New-Object System.Windows.Forms.FolderBrowserDialog; "
                    "$f.Description = 'Choose Course Folder'; "
                    "$f.ShowNewFolderButton = $false; "
                    + (f"if (Test-Path '{init_escaped}') {{ $f.SelectedPath = '{init_escaped}' }}; " if init_escaped else "")
                    + "if ($f.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { Write-Output $f.SelectedPath }"
                )
                proc = subprocess.run([ps, "-NoProfile", "-STA", "-Command", ps_script], capture_output=True, text=True, timeout=180)
                if proc.returncode == 0 and proc.stdout.strip():
                    return proc.stdout.strip()
                return None

        if os.environ.get("DISPLAY") or os.environ.get("WAYLAND_DISPLAY"):
            if shutil.which("zenity"):
                cmd = ["zenity", "--file-selection", "--directory", "--title=Choose Course Folder"]
                if initial_dir and os.path.isdir(initial_dir):
                    cmd.append(f"--filename={initial_dir.rstrip('/')}/")
                proc = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
                if proc.returncode == 0 and proc.stdout.strip():
                    return proc.stdout.strip()
                return None
            if shutil.which("kdialog"):
                start_dir = initial_dir if (initial_dir and os.path.isdir(initial_dir)) else str(Path.home())
                proc = subprocess.run(
                    ["kdialog", "--getexistingdirectory", start_dir, "--title", "Choose Course Folder"],
                    capture_output=True, text=True, timeout=180,
                )
                if proc.returncode == 0 and proc.stdout.strip():
                    return proc.stdout.strip()
                return None
            try:
                import tkinter as tk
                from tkinter import filedialog

                root = tk.Tk()
                root.withdraw()
                root.attributes("-topmost", True)
                chosen = filedialog.askdirectory(
                    title="Choose Course Folder",
                    initialdir=initial_dir if (initial_dir and os.path.isdir(initial_dir)) else str(Path.home()),
                )
                root.destroy()
                return chosen or None
            except Exception:
                return None
    except Exception:
        return None
    return None


def browse_directory(raw_path: str | None, fallback_root: Path | None = None) -> dict:
    target: Path | None = None
    if raw_path and raw_path.strip():
        cand = Path(raw_path.strip()).expanduser()
        if cand.is_dir():
            target = cand.resolve()
    if target is None:
        if fallback_root and fallback_root.is_dir():
            target = fallback_root.resolve()
        elif Path("/storage/emulated/0").is_dir():
            target = Path("/storage/emulated/0").resolve()
        else:
            target = Path.home().resolve()

    parent_path = ""
    if target.parent != target:
        parent_path = str(target.parent)

    entries: list[dict] = []
    try:
        children = sorted(
            [p for p in target.iterdir() if p.is_dir() and not p.name.startswith(".")],
            key=lambda p: natural_prefix_key(p.name),
        )
    except OSError:
        children = []

    for child in children[:300]:
        hint = ""
        try:
            has_vid = False
            sub_count = 0
            for idx, item in enumerate(child.iterdir()):
                if idx >= 60:
                    break
                if item.name.startswith("."):
                    continue
                if item.is_file() and item.suffix.lower() in (VIDEO_EXTS | ARTICLE_EXTS):
                    has_vid = True
                    break
                if item.is_dir():
                    sub_count += 1
            if has_vid:
                hint = "Contains lectures"
            elif sub_count > 0:
                hint = f"{sub_count} folder{'s' if sub_count != 1 else ''}"
        except OSError:
            hint = ""
        entries.append(
            {
                "name": child.name,
                "path": str(child),
                "hint": hint,
            }
        )

    return {
        "current_path": str(target),
        "parent_path": parent_path,
        "folder_name": target.name or str(target),
        "quick_roots": get_quick_roots(),
        "entries": entries,
        "native_picker_supported": native_picker_available(),
    }


class CourseRequestHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "CourseDeck/1.0"

    # Attached by main()
    db: Database
    catalog: CourseCatalog
    server_port: int

    def _is_local_client(self) -> bool:
        host = self.client_address[0] if self.client_address else ""
        return host in ("127.0.0.1", "::1", "::ffff:127.0.0.1")

    def log_message(self, fmt: str, *args) -> None:
        # Keep terminal logs clean (ignore frequent progress pings & static assets)
        if args and isinstance(args[0], str):
            req_line = args[0]
            if any(skip in req_line for skip in ("/api/progress", "/api/media", "/static/")):
                return
        sys.stdout.write(f"[HTTP] {self.address_string()} - {fmt % args}\n")

    def _safe_write(self, data: bytes) -> bool:
        try:
            self.wfile.write(data)
            return True
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, OSError):
            return False

    def _send_json(self, payload: object, status: int = HTTPStatus.OK) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self._safe_write(body)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, OSError):
            pass

    def _send_error_json(self, message: str, status: int = HTTPStatus.BAD_REQUEST) -> None:
        self._send_json({"error": message}, status=status)

    def _read_json_body(self) -> dict:
        length = int(self.headers.get("Content-Length", "0") or "0")
        if length <= 0 or length > 5 * 1024 * 1024:
            return {}
        raw = self.rfile.read(length)
        try:
            return json.loads(raw.decode("utf-8"))
        except Exception:
            return {}

    def do_HEAD(self) -> None:
        self._dispatch(head_only=True)

    def do_GET(self) -> None:
        self._dispatch(head_only=False)

    def do_POST(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        route = parsed.path
        data = self._read_json_body()

        if route == "/api/progress":
            course_id = str(data.get("course_id", "")).strip()
            lecture_id = str(data.get("lecture_id", "")).strip()
            if not course_id or not lecture_id:
                return self._send_error_json("Missing course_id or lecture_id")
            updated = self.db.upsert_progress(
                course_id=course_id,
                lecture_id=lecture_id,
                position=data.get("position"),
                duration=data.get("duration"),
                completed=data.get("completed"),
                playback_rate=data.get("playback_rate"),
                subtitle_lang=data.get("subtitle_lang"),
                touch_last_lecture=bool(data.get("touch_last_lecture", True)),
            )
            return self._send_json({"ok": True, "progress": updated})

        if route == "/api/duration":
            rel_path = str(data.get("path", "")).strip()
            duration = float(data.get("duration", 0) or 0)
            if rel_path and duration > 0:
                self.catalog.update_runtime_duration(rel_path, duration)
            return self._send_json({"ok": True})

        if route == "/api/bookmark":
            course_id = str(data.get("course_id", "")).strip()
            lecture_id = str(data.get("lecture_id", "")).strip()
            if not course_id or not lecture_id:
                return self._send_error_json("Missing course_id or lecture_id")
            bookmarked = self.db.toggle_bookmark(course_id, lecture_id, data.get("bookmarked"))
            return self._send_json({"ok": True, "bookmarked": bookmarked})

        if route == "/api/notes":
            course_id = str(data.get("course_id", "")).strip()
            lecture_id = str(data.get("lecture_id", "")).strip()
            content = str(data.get("content", "")).strip()
            if not course_id or not lecture_id or not content:
                return self._send_error_json("Course, lecture, and note content are required")
            note = self.db.save_note(
                course_id=course_id,
                lecture_id=lecture_id,
                section_title=str(data.get("section_title", "")),
                lecture_title=str(data.get("lecture_title", "")),
                timestamp=float(data.get("timestamp", 0) or 0),
                content=content,
                note_id=data.get("id"),
            )
            return self._send_json({"ok": True, "note": note})

        if route == "/api/rescan":
            self.catalog.scan()
            return self._send_json({"ok": True, "courses": self.catalog.list_courses_with_progress()})

        if route == "/api/folder":
            if not self._is_local_client():
                return self._send_error_json(
                    "Folder selection is only allowed from the host device (localhost).",
                    HTTPStatus.FORBIDDEN,
                )
            raw_path = str(data.get("path", "")).strip()
            if not raw_path:
                return self._send_error_json("Missing folder path")
            target = Path(raw_path).expanduser()
            if not target.is_dir():
                return self._send_error_json(f"Folder not found: {raw_path}", HTTPStatus.BAD_REQUEST)
            try:
                self.catalog.set_folder(target, persist=True)
            except Exception as exc:
                return self._send_error_json(f"Could not open folder: {exc}", HTTPStatus.BAD_REQUEST)
            return self._send_json(
                {
                    "ok": True,
                    "folder_selected": self.catalog.has_folder_selected(),
                    "folder_name": self.catalog.get_folder_name(),
                    "courses_root": str(self.catalog.courses_root) if self.catalog.courses_root else "",
                    "courses": self.catalog.list_courses_with_progress(),
                }
            )

        if route == "/api/fs/native-pick":
            if not self._is_local_client():
                return self._send_error_json(
                    "Native folder picker is only allowed from the host device (localhost).",
                    HTTPStatus.FORBIDDEN,
                )
            initial = str(data.get("initial_dir", "")).strip() or (
                str(self.catalog.courses_root) if self.catalog.courses_root else None
            )
            chosen = open_native_folder_dialog(initial)
            if not chosen:
                return self._send_json({"ok": False, "cancelled": True})
            return self._send_json({"ok": True, "path": chosen})

        return self._send_error_json("Unknown POST endpoint", HTTPStatus.NOT_FOUND)

    def do_DELETE(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        qs = urllib.parse.parse_qs(parsed.query)
        if parsed.path == "/api/notes":
            note_id = qs.get("id", [""])[0]
            if not note_id.isdigit():
                return self._send_error_json("Invalid note id")
            self.db.delete_note(int(note_id))
            return self._send_json({"ok": True})
        return self._send_error_json("Unknown DELETE endpoint", HTTPStatus.NOT_FOUND)

    def _dispatch(self, head_only: bool) -> None:
        parsed = urllib.parse.urlparse(self.path)
        route = parsed.path
        qs = urllib.parse.parse_qs(parsed.query)

        if route == "/api/courses":
            lan_ip = get_lan_ip()
            is_local = self._is_local_client()
            return self._send_json(
                {
                    "courses": self.catalog.list_courses_with_progress(),
                    "folder_selected": self.catalog.has_folder_selected(),
                    "folder_name": self.catalog.get_folder_name(),
                    "can_pick_folder": is_local,
                    "native_picker_supported": is_local and native_picker_available(),
                    "server": {
                        "local_url": f"http://localhost:{self.server_port}",
                        "lan_url": f"http://{lan_ip}:{self.server_port}",
                        "courses_root": str(self.catalog.courses_root) if self.catalog.courses_root else "",
                    },
                }
            )

        if route == "/api/fs/browse":
            if not self._is_local_client():
                return self._send_error_json(
                    "Directory browsing is only allowed from the host device (localhost).",
                    HTTPStatus.FORBIDDEN,
                )
            req_path = qs.get("path", [""])[0]
            return self._send_json(browse_directory(req_path, self.catalog.courses_root))

        if route == "/api/course":
            course_id = qs.get("id", [""])[0]
            detail = self.catalog.get_course_detail(course_id)
            if not detail:
                return self._send_error_json("Course not found", HTTPStatus.NOT_FOUND)
            return self._send_json(detail)

        if route == "/api/transcript":
            rel_path = qs.get("path", [""])[0]
            cues = self.catalog.get_transcript(rel_path)
            return self._send_json({"cues": cues})

        if route == "/api/search":
            course_id = qs.get("course_id", [""])[0]
            query = qs.get("q", [""])[0]
            return self._send_json(self.catalog.search_course(course_id, query))

        if route == "/api/notes":
            course_id = qs.get("course_id", [""])[0]
            lecture_id = qs.get("lecture_id", [None])[0]
            return self._send_json({"notes": self.db.list_notes(course_id, lecture_id)})

        if route == "/api/notes/export":
            course_id = qs.get("course_id", [""])[0]
            return self._handle_notes_export(course_id, head_only)

        if route == "/api/subtitles":
            rel_path = qs.get("path", [""])[0]
            return self._handle_subtitles(rel_path, head_only)

        if route == "/api/article":
            rel_path = qs.get("path", [""])[0]
            return self._handle_article(rel_path)

        if route == "/api/preview":
            rel_path = qs.get("path", [""])[0]
            return self._handle_resource_preview(rel_path)

        if route == "/api/resource":
            rel_path = qs.get("path", [""])[0]
            download = qs.get("download", ["0"])[0] == "1"
            return self._handle_resource_file(rel_path, download, head_only)

        if route == "/api/media":
            rel_path = qs.get("path", [""])[0]
            return self._handle_media_stream(rel_path, head_only)

        # Static frontend serving
        return self._handle_static(route, head_only)

    def _handle_subtitles(self, rel_path: str, head_only: bool) -> None:
        fpath = self.catalog.resolve_safe_path(rel_path)
        if not fpath or fpath.suffix.lower() not in SUBTITLE_EXTS:
            return self._send_error_json("Subtitle not found", HTTPStatus.NOT_FOUND)
        try:
            raw = fpath.read_text(encoding="utf-8", errors="replace")
        except OSError:
            return self._send_error_json("Failed reading subtitle", HTTPStatus.INTERNAL_SERVER_ERROR)
        if fpath.suffix.lower() == ".srt":
            raw = srt_to_vtt(raw)
        elif not raw.lstrip("\ufeff").startswith("WEBVTT"):
            raw = "WEBVTT\n\n" + raw
        body = raw.encode("utf-8")
        try:
            self.send_response(HTTPStatus.OK)
            self.send_header("Content-Type", "text/vtt; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "public, max-age=3600")
            self.end_headers()
            if not head_only:
                self._safe_write(body)
        except OSError:
            pass

    def _handle_article(self, rel_path: str) -> None:
        fpath = self.catalog.resolve_safe_path(rel_path)
        if not fpath or fpath.suffix.lower() not in ARTICLE_EXTS:
            return self._send_error_json("Article not found", HTTPStatus.NOT_FOUND)
        try:
            content = fpath.read_text(encoding="utf-8", errors="replace")
        except OSError:
            return self._send_error_json("Failed reading article", HTTPStatus.INTERNAL_SERVER_ERROR)
        # Strip script tags for safety while preserving article formatting & links
        safe_html = re.sub(r"(?is)<script.*?>.*?</script>", "", content)
        return self._send_json({"html": safe_html, "title": clean_lecture_title(fpath.stem)})

    def _handle_resource_preview(self, rel_path: str) -> None:
        fpath = self.catalog.resolve_safe_path(rel_path)
        if not fpath or not fpath.is_file():
            return self._send_error_json("Resource not found", HTTPStatus.NOT_FOUND)
        kind = detect_resource_kind(fpath)
        if kind == "docx":
            text = extract_docx_text(fpath)
            return self._send_json({"kind": "docx", "title": clean_resource_title(fpath.name), "text": text})
        if kind == "text":
            try:
                text = fpath.read_text(encoding="utf-8", errors="replace")
            except OSError:
                text = "Could not read text file."
            return self._send_json({"kind": "text", "title": clean_resource_title(fpath.name), "text": text})
        return self._send_json({"kind": kind, "title": clean_resource_title(fpath.name), "text": ""})

    def _handle_resource_file(self, rel_path: str, download: bool, head_only: bool) -> None:
        fpath = self.catalog.resolve_safe_path(rel_path)
        if not fpath or not fpath.is_file():
            return self._send_error_json("Resource not found", HTTPStatus.NOT_FOUND)
        ctype, _ = mimetypes.guess_type(str(fpath))
        if not ctype:
            ctype = "application/octet-stream"
        disp_type = "attachment" if download else "inline"
        clean_name = clean_resource_title(fpath.name).replace('"', "'")
        return self._stream_file(
            fpath,
            content_type=ctype,
            head_only=head_only,
            extra_headers={"Content-Disposition": f'{disp_type}; filename="{clean_name}"'},
        )

    def _handle_notes_export(self, course_id: str, head_only: bool) -> None:
        detail = self.catalog.get_course_detail(course_id)
        if not detail:
            return self._send_error_json("Course not found", HTTPStatus.NOT_FOUND)
        notes = self.db.list_notes(course_id)
        notes_by_lec: dict[str, list[dict]] = {}
        for n in notes:
            notes_by_lec.setdefault(n["lecture_id"], []).append(n)
        for nlist in notes_by_lec.values():
            nlist.sort(key=lambda x: (x["timestamp"], x["id"]))

        md_lines = [f"# {detail['title']} — Study Notes", ""]
        if not notes:
            md_lines.append("_No notes saved yet._")
        else:
            for sec in detail["sections"]:
                sec_header_added = False
                for lec in sec["lectures"]:
                    lnotes = notes_by_lec.get(lec["id"], [])
                    if not lnotes:
                        continue
                    if not sec_header_added:
                        md_lines.append(f"## Section {sec['index']}: {sec['title']}")
                        md_lines.append("")
                        sec_header_added = True
                    md_lines.append(f"### {lec['global_index']}. {lec['title']}")
                    md_lines.append("")
                    for n in lnotes:
                        ts_str = format_duration_clock(n["timestamp"])
                        md_lines.append(f"- **`[{ts_str}]`** {n['content']}")
                    md_lines.append("")

        body = "\n".join(md_lines).encode("utf-8")
        safe_filename = re.sub(r"[^\w\s-]", "", detail["title"]).strip() or "Course"
        try:
            self.send_response(HTTPStatus.OK)
            self.send_header("Content-Type", "text/markdown; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header(
                "Content-Disposition", f'attachment; filename="{safe_filename} - Notes.md"'
            )
            self.end_headers()
            if not head_only:
                self._safe_write(body)
        except OSError:
            pass

    def _handle_media_stream(self, rel_path: str, head_only: bool) -> None:
        fpath = self.catalog.resolve_safe_path(rel_path)
        if not fpath or fpath.suffix.lower() not in VIDEO_EXTS:
            return self._send_error_json("Media file not found", HTTPStatus.NOT_FOUND)
        ctype, _ = mimetypes.guess_type(str(fpath))
        return self._stream_file(fpath, content_type=ctype or "video/mp4", head_only=head_only)

    def _handle_static(self, route: str, head_only: bool) -> None:
        if route in ("/", "/index.html"):
            target = STATIC_DIR / "index.html"
        else:
            rel = route.lstrip("/")
            if rel.startswith("static/"):
                rel = rel[len("static/") :]
            target = (STATIC_DIR / rel).resolve()
            if not target.is_relative_to(STATIC_DIR.resolve()) or not target.is_file():
                # SPA fallback to index.html for non-file routes
                if "." not in os.path.basename(route):
                    target = STATIC_DIR / "index.html"
                else:
                    return self._send_error_json("Not found", HTTPStatus.NOT_FOUND)

        if not target.is_file():
            return self._send_error_json("Frontend asset missing", HTTPStatus.NOT_FOUND)
        ctype, _ = mimetypes.guess_type(str(target))
        return self._stream_file(
            target,
            content_type=ctype or "application/octet-stream",
            head_only=head_only,
            cache_control="no-cache",
        )

    def _stream_file(
        self,
        fpath: Path,
        content_type: str,
        head_only: bool = False,
        cache_control: str = "public, max-age=3600",
        extra_headers: dict[str, str] | None = None,
    ) -> None:
        try:
            file_size = fpath.stat().st_size
        except OSError:
            return self._send_error_json("File inaccessible", HTTPStatus.NOT_FOUND)

        range_header = self.headers.get("Range")
        start = 0
        end = file_size - 1
        status = HTTPStatus.OK

        if range_header and range_header.startswith("bytes=") and file_size > 0:
            spec = range_header[6:].split(",")[0].strip()
            parts = spec.split("-", 1)
            try:
                if parts[0] == "":
                    # Suffix byte range: bytes=-500
                    suffix_len = int(parts[1])
                    start = max(0, file_size - suffix_len)
                    end = file_size - 1
                else:
                    start = int(parts[0])
                    end = int(parts[1]) if parts[1] else file_size - 1
            except (ValueError, IndexError):
                start, end = 0, file_size - 1

            if start >= file_size or start < 0 or end < start:
                try:
                    self.send_response(HTTPStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    self.send_header("Content-Range", f"bytes */{file_size}")
                    self.end_headers()
                except OSError:
                    pass
                return
            end = min(end, file_size - 1)
            status = HTTPStatus.PARTIAL_CONTENT

        content_length = (end - start + 1) if file_size > 0 else 0

        try:
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(content_length))
            self.send_header("Cache-Control", cache_control)
            if status == HTTPStatus.PARTIAL_CONTENT:
                self.send_header("Content-Range", f"bytes {start}-{end}/{file_size}")
            if extra_headers:
                for k, v in extra_headers.items():
                    self.send_header(k, v)
            self.end_headers()

            if head_only or content_length <= 0:
                return

            chunk_size = 262144  # 256 KB chunks for smooth HD video scrubbing
            remaining = content_length
            with fpath.open("rb") as fh:
                if start > 0:
                    fh.seek(start)
                while remaining > 0:
                    chunk = fh.read(min(chunk_size, remaining))
                    if not chunk:
                        break
                    if not self._safe_write(chunk):
                        break
                    remaining -= len(chunk)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, OSError):
            pass


def main() -> None:
    parser = argparse.ArgumentParser(description="CourseDeck - Offline Local Course Player")
    parser.add_argument("--port", type=int, default=8000, help="Port to listen on (default: 8000)")
    parser.add_argument("--host", type=str, default="0.0.0.0", help="Bind host (default: 0.0.0.0)")
    parser.add_argument(
        "--dir",
        type=str,
        default=None,
        help="Optional root directory containing one or more local course folders (if omitted, choose in browser)",
    )
    parser.add_argument(
        "--db",
        type=str,
        default=str(DB_PATH),
        help="Path to SQLite database for progress, notes, and cached durations",
    )
    parser.add_argument(
        "--ignore",
        action="append",
        default=[],
        help="Optional case-insensitive filename/folder substring to ignore (repeatable)",
    )
    parser.add_argument("--open", action="store_true", help="Open browser automatically on start")
    args = parser.parse_args()

    db_path = Path(args.db).resolve()
    print(f"[Init] Database: {db_path}")
    db = Database(db_path)

    courses_root: Path | None = None
    if args.dir:
        cand = Path(args.dir).expanduser().resolve()
        if not cand.is_dir():
            print(f"[Error] Folder does not exist: {cand}")
            sys.exit(1)
        courses_root = cand
    else:
        saved = db.get_setting("courses_root")
        if saved and Path(saved).is_dir():
            courses_root = Path(saved).resolve()

    catalog = CourseCatalog(courses_root, db, extra_ignore_patterns=args.ignore)
    if courses_root is not None:
        print(f"[Init] Scanning courses in: {courses_root}")
        t0 = time.time()
        catalog.scan()
        elapsed = time.time() - t0

        courses = catalog.list_courses_with_progress()
        print(f"[Init] Indexed {len(courses)} course(s) in {elapsed:.2f}s:")
        for c in courses:
            dur_hrs = c["total_duration"] / 3600.0
            print(
                f"   • {c['title']} ({c['total_sections']} sections, "
                f"{c['total_lectures']} lectures, {dur_hrs:.1f} hrs)"
            )
    else:
        print("[Init] No course folder selected yet. Choose a folder in the web UI to start.")

    CourseRequestHandler.db = db
    CourseRequestHandler.catalog = catalog
    CourseRequestHandler.server_port = args.port

    ThreadingHTTPServer.allow_reuse_address = True
    ThreadingHTTPServer.daemon_threads = True
    httpd = ThreadingHTTPServer((args.host, args.port), CourseRequestHandler)

    lan_ip = get_lan_ip()
    local_url = f"http://localhost:{args.port}"
    lan_url = f"http://{lan_ip}:{args.port}"

    print("\n" + "=" * 60)
    print("  CourseDeck is LIVE!")
    print(f"  • On this device:        {local_url}")
    if lan_ip != "127.0.0.1":
        print(f"  • On Windows / Wi-Fi:    {lan_url}")
    print("  Press Ctrl+C to stop.")
    print("=" * 60 + "\n")

    if args.open:
        import webbrowser

        threading.Timer(0.6, lambda: webbrowser.open(local_url)).start()

    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\n[Shutdown] Stopping server...")
        httpd.server_close()


if __name__ == "__main__":
    main()
