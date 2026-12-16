(() => {
  "use strict";

  const state = {
    courses: [],
    serverInfo: null,
    folderSelected: false,
    folderName: "",
    isAndroidApp: Boolean(window.AndroidBridge),
    canPickFolder: Boolean(window.AndroidBridge),
    nativePickerSupported: false,
    pickerCurrentPath: "",
    pickerParentPath: "",
    course: null,
    lectureMap: new Map(),
    sectionMap: new Map(),
    orderedLectures: [],
    currentLectureId: null,
    openSections: new Set(),
    playbackRate: 1.0,
    subtitleLang: "en",
    lastEnabledSubtitleLang: "en",
    autoplay: localStorage.getItem("cd_autoplay") !== "0",
    theaterMode: localStorage.getItem("cd_theater") === "1",
    theme: localStorage.getItem("cd_theme") || "dark",
    activeTab: window.innerWidth <= 980 ? "content" : "overview",
    transcriptCues: [],
    activeCueIndex: -1,
    editingNoteId: null,
    editingNoteTimestamp: 0,
    draftNoteTimestamp: null,
    lastProgressSentAt: 0,
    upNextTimer: null,
    upNextRemaining: 5,
    controlsHideTimer: null,
    modalCopyText: "",
  };

  const $ = (id) => document.getElementById(id);

  const els = {
    btnLibrary: $("btnLibrary"),
    headerCourseTitle: $("headerCourseTitle"),
    btnProgressSummary: $("btnProgressSummary"),
    progressRingArc: $("progressRingArc"),
    progressSummaryText: $("progressSummaryText"),
    btnTopChooseFolder: $("btnTopChooseFolder"),
    btnQuickSearch: $("btnQuickSearch"),
    btnThemeToggle: $("btnThemeToggle"),
    btnToggleSidebar: $("btnToggleSidebar"),

    libraryView: $("libraryView"),
    folderInfoText: $("folderInfoText"),
    btnLibraryChooseFolder: $("btnLibraryChooseFolder"),
    btnRescanCourses: $("btnRescanCourses"),
    scanningOverlay: $("scanningOverlay"),
    scanningTitle: $("scanningTitle"),
    lanBanner: $("lanBanner"),
    lanUrlCode: $("lanUrlCode"),
    btnCopyLanUrl: $("btnCopyLanUrl"),
    courseCardsGrid: $("courseCardsGrid"),

    playerWorkspace: $("playerWorkspace"),
    playerStage: $("playerStage"),
    videoContainer: $("videoContainer"),
    videoPlayer: $("videoPlayer"),
    skipFeedbackLeft: $("skipFeedbackLeft"),
    skipFeedbackRight: $("skipFeedbackRight"),
    btnStagePrev: $("btnStagePrev"),
    btnStageNext: $("btnStageNext"),
    upNextOverlay: $("upNextOverlay"),
    upNextCountdown: $("upNextCountdown"),
    upNextTitle: $("upNextTitle"),
    btnUpNextPlayNow: $("btnUpNextPlayNow"),
    btnUpNextCancel: $("btnUpNextCancel"),

    playerControls: $("playerControls"),
    timelineContainer: $("timelineContainer"),
    timelineBuffered: $("timelineBuffered"),
    timelinePlayed: $("timelinePlayed"),
    timelineSlider: $("timelineSlider"),
    timelineTooltip: $("timelineTooltip"),
    btnPlayPause: $("btnPlayPause"),
    iconPlay: $("iconPlay"),
    iconPause: $("iconPause"),
    btnRewind: $("btnRewind"),
    btnForward: $("btnForward"),
    btnMute: $("btnMute"),
    iconVolOn: $("iconVolOn"),
    iconVolOff: $("iconVolOff"),
    volumeSlider: $("volumeSlider"),
    timeDisplay: $("timeDisplay"),
    btnQuickNote: $("btnQuickNote"),
    btnSpeed: $("btnSpeed"),
    speedMenu: $("speedMenu"),
    btnSubtitles: $("btnSubtitles"),
    subsMenu: $("subsMenu"),
    btnOpenTranscript: $("btnOpenTranscript"),
    btnPip: $("btnPip"),
    btnTheater: $("btnTheater"),
    btnFullscreen: $("btnFullscreen"),

    articleContainer: $("articleContainer"),
    articleTitle: $("articleTitle"),
    articleBody: $("articleBody"),
    btnArticleComplete: $("btnArticleComplete"),

    currentSectionLabel: $("currentSectionLabel"),
    currentLectureTitle: $("currentLectureTitle"),
    btnBookmarkLecture: $("btnBookmarkLecture"),
    bookmarkIcon: $("bookmarkIcon"),
    btnToggleComplete: $("btnToggleComplete"),
    completeCheckIcon: $("completeCheckIcon"),

    notesCountBadge: $("notesCountBadge"),
    resourcesCountBadge: $("resourcesCountBadge"),
    mobileCurriculumMount: $("mobileCurriculumMount"),
    desktopCurriculumMount: $("desktopCurriculumMount"),

    statCompletedCount: $("statCompletedCount"),
    statTotalHours: $("statTotalHours"),
    statProgressPct: $("statProgressPct"),
    overviewProgressFill: $("overviewProgressFill"),
    bookmarksList: $("bookmarksList"),
    overviewLanUrl: $("overviewLanUrl"),

    transcriptFilterInput: $("transcriptFilterInput"),
    chkAutoScrollTranscript: $("chkAutoScrollTranscript"),
    transcriptList: $("transcriptList"),

    noteTimestampPreview: $("noteTimestampPreview"),
    notesScopeSelect: $("notesScopeSelect"),
    btnExportNotes: $("btnExportNotes"),
    noteInput: $("noteInput"),
    btnCancelNoteEdit: $("btnCancelNoteEdit"),
    btnSaveNote: $("btnSaveNote"),
    notesList: $("notesList"),

    resourcesContent: $("resourcesContent"),

    courseSearchInput: $("courseSearchInput"),
    btnRunSearch: $("btnRunSearch"),
    searchResultsContainer: $("searchResultsContainer"),

    curriculumSidebar: $("curriculumSidebar"),
    chkAutoplay: $("chkAutoplay"),
    btnCloseSidebar: $("btnCloseSidebar"),

    previewModal: $("previewModal"),
    modalTitle: $("modalTitle"),
    btnModalCopy: $("btnModalCopy"),
    btnModalDownload: $("btnModalDownload"),
    btnModalClose: $("btnModalClose"),
    modalBody: $("modalBody"),
    folderPickerModal: $("folderPickerModal"),
    btnNativeFolderPick: $("btnNativeFolderPick"),
    btnFolderModalClose: $("btnFolderModalClose"),
    folderQuickRoots: $("folderQuickRoots"),
    btnFolderUp: $("btnFolderUp"),
    folderPathInput: $("folderPathInput"),
    btnFolderGo: $("btnFolderGo"),
    folderList: $("folderList"),
    folderSelectedPathLabel: $("folderSelectedPathLabel"),
    btnFolderCancel: $("btnFolderCancel"),
    btnFolderConfirm: $("btnFolderConfirm"),
    toast: $("toast"),
  };

  /* ---------------- Formatting Helpers ---------------- */

  function formatClock(sec) {
    const total = Math.max(0, Math.floor(Number(sec) || 0));
    const h = Math.floor(total / 3600);
    const m = Math.floor((total % 3600) / 60);
    const s = total % 60;
    if (h > 0) {
      return `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
    }
    return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
  }

  function formatHumanDuration(sec) {
    const totalMin = Math.max(1, Math.round((Number(sec) || 0) / 60));
    const h = Math.floor(totalMin / 60);
    const m = totalMin % 60;
    if (h > 0 && m > 0) return `${h}hr ${m}min`;
    if (h > 0) return `${h}hr`;
    return `${m}min`;
  }

  function formatBytes(bytes) {
    const b = Number(bytes) || 0;
    if (b < 1024) return `${b} B`;
    if (b < 1024 * 1024) return `${(b / 1024).toFixed(1)} KB`;
    return `${(b / (1024 * 1024)).toFixed(1)} MB`;
  }

  function escapeHtml(str) {
    return String(str ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  let toastTimer = null;
  function showToast(msg) {
    els.toast.textContent = msg;
    els.toast.classList.remove("hidden");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => els.toast.classList.add("hidden"), 2600);
  }

  async function apiGet(url) {
    const res = await fetch(url, { cache: "no-store" });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return res.json();
  }

  async function apiPost(url, body, keepalive = false) {
    const res = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
      keepalive,
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return res.json();
  }

  function copyTextSafe(text) {
    if (!text) return;
    if (window.AndroidBridge && typeof window.AndroidBridge.copyText === "function") {
      window.AndroidBridge.copyText(text);
    } else if (navigator.clipboard) {
      navigator.clipboard.writeText(text).catch(() => {});
    }
  }

  function triggerPickFolder() {
    if (window.AndroidBridge && typeof window.AndroidBridge.pickFolder === "function") {
      window.AndroidBridge.pickFolder();
      return;
    }
    if (state.canPickFolder) {
      openWebFolderPicker();
      return;
    }
    showToast("Open CourseDeck on the host device to select a course folder.");
  }

  function closeWebFolderPicker() {
    if (els.folderPickerModal) {
      els.folderPickerModal.classList.add("hidden");
    }
  }

  async function browseWebFolder(pathStr = "") {
    if (!els.folderList) return;
    els.folderList.innerHTML = `<p class="muted-text small-text" style="padding:12px;">Loading folders...</p>`;
    try {
      const url = pathStr
        ? `/api/fs/browse?path=${encodeURIComponent(pathStr)}`
        : "/api/fs/browse";
      const data = await apiGet(url);
      state.pickerCurrentPath = data.current_path || "";
      state.pickerParentPath = data.parent_path || "";
      state.nativePickerSupported = Boolean(data.native_picker_supported);

      els.folderPathInput.value = state.pickerCurrentPath;
      els.folderSelectedPathLabel.textContent = state.pickerCurrentPath;
      els.folderSelectedPathLabel.title = state.pickerCurrentPath;
      els.btnFolderUp.disabled = !state.pickerParentPath;
      els.btnNativeFolderPick.classList.toggle("hidden", !state.nativePickerSupported);

      const roots = data.quick_roots || [];
      els.folderQuickRoots.innerHTML = roots
        .map(
          (r) =>
            `<button type="button" class="folder-chip" data-path="${escapeHtml(r.path)}">${escapeHtml(r.label)}</button>`
        )
        .join("");
      els.folderQuickRoots.querySelectorAll(".folder-chip").forEach((chip) => {
        chip.addEventListener("click", () => browseWebFolder(chip.dataset.path));
      });

      const entries = data.entries || [];
      if (!entries.length) {
        els.folderList.innerHTML = `<p class="muted-text small-text" style="padding:16px;text-align:center;">No subfolders here. Click <strong>Use This Folder</strong> if your course videos are directly inside this directory.</p>`;
        return;
      }

      els.folderList.innerHTML = entries
        .map(
          (item) => `
            <button type="button" class="folder-row" data-path="${escapeHtml(item.path)}">
              <span class="folder-row-left">
                <span>📁</span>
                <span class="folder-row-name">${escapeHtml(item.name)}</span>
              </span>
              ${item.hint ? `<span class="folder-row-hint">${escapeHtml(item.hint)}</span>` : ""}
            </button>
          `
        )
        .join("");

      els.folderList.querySelectorAll(".folder-row").forEach((row) => {
        row.addEventListener("click", () => browseWebFolder(row.dataset.path));
      });
    } catch (err) {
      els.folderList.innerHTML = `<p class="muted-text small-text" style="padding:16px;">Could not browse this path. Check the path and try again.</p>`;
    }
  }

  async function openWebFolderPicker() {
    if (!els.folderPickerModal) return;
    els.folderPickerModal.classList.remove("hidden");
    const startPath = (state.serverInfo && state.serverInfo.courses_root) || "";
    await browseWebFolder(startPath);
  }

  async function selectWebFolder(folderPath) {
    const clean = (folderPath || "").trim();
    if (!clean) {
      showToast("Please choose a valid folder path.");
      return;
    }
    closeWebFolderPicker();
    const label = clean.replace(/[\\/]+$/, "").split(/[\\/]/).pop() || clean;
    els.scanningTitle.textContent = `Indexing "${label}"...`;
    els.scanningOverlay.classList.remove("hidden");
    try {
      await apiPost("/api/folder", { path: clean });
      els.scanningOverlay.classList.add("hidden");
      await loadCatalog(true);
      showToast(
        state.courses.length
          ? `Loaded ${state.courses.length} course${state.courses.length > 1 ? "s" : ""}`
          : "Folder scanned"
      );
    } catch (err) {
      els.scanningOverlay.classList.add("hidden");
      showToast("Could not open selected folder.");
    }
  }

  async function triggerNativeDesktopPicker() {
    try {
      els.btnNativeFolderPick.disabled = true;
      els.btnNativeFolderPick.textContent = "Opening...";
      const res = await apiPost("/api/fs/native-pick", {
        initial_dir: state.pickerCurrentPath || "",
      });
      if (res.ok && res.path) {
        await selectWebFolder(res.path);
      }
    } catch (err) {
      showToast("System dialog unavailable; use the built-in folder browser.");
    } finally {
      els.btnNativeFolderPick.disabled = false;
      els.btnNativeFolderPick.textContent = "System Dialog";
    }
  }

  function triggerDownload(url, fallbackName) {
    if (window.AndroidBridge && typeof window.AndroidBridge.downloadFile === "function") {
      window.AndroidBridge.downloadFile(url, fallbackName || "download");
      return true;
    }
    return false;
  }

  function setKeepScreenOn(enabled) {
    if (window.AndroidBridge && typeof window.AndroidBridge.setKeepScreenOn === "function") {
      window.AndroidBridge.setKeepScreenOn(Boolean(enabled));
    }
  }

  /* ---------------- Theme, Tabs & Layout ---------------- */

  function applyTheme(theme) {
    state.theme = theme === "light" ? "light" : "dark";
    document.documentElement.setAttribute("data-theme", state.theme);
    localStorage.setItem("cd_theme", state.theme);
  }

  function applyTheaterMode(enabled) {
    state.theaterMode = Boolean(enabled);
    localStorage.setItem("cd_theater", state.theaterMode ? "1" : "0");
    els.playerWorkspace.classList.toggle("theater-mode", state.theaterMode);
    if (!state.theaterMode && state.activeTab === "content" && window.innerWidth > 980) {
      switchTab("overview");
    }
  }

  function switchTab(tabName) {
    state.activeTab = tabName;
    document.querySelectorAll(".tab-btn").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.tab === tabName);
    });
    document.querySelectorAll(".tab-panel").forEach((panel) => {
      panel.classList.toggle("active", panel.id === `panel-${tabName}`);
    });
    if (tabName === "transcript") {
      scrollActiveCueIntoView();
    }
  }

  /* ---------------- Library / Course Loading ---------------- */

  function showLibraryView() {
    els.videoPlayer.pause();
    els.playerWorkspace.classList.add("hidden");
    els.libraryView.classList.remove("hidden");
    els.headerCourseTitle.textContent = "Course Library";
    renderLibraryCards();
  }

  function renderLibraryCards() {
    const canPick = state.canPickFolder;
    els.btnTopChooseFolder.classList.toggle("hidden", !canPick);
    els.btnLibraryChooseFolder.classList.toggle("hidden", !canPick);
    if (canPick) {
      els.btnLibraryChooseFolder.textContent = state.folderSelected
        ? "Change Folder"
        : "Choose Folder";
    }
    els.btnRescanCourses.classList.toggle("hidden", !state.folderSelected);
    els.folderInfoText.textContent = state.folderSelected
      ? `Folder: ${state.folderName || "Selected folder"}${canPick ? " • Click Change Folder anytime to switch." : ""}`
      : canPick
        ? "Choose a folder on your device containing one or more local courses."
        : "Waiting for the host device to select a course folder.";

    if (state.serverInfo && state.serverInfo.lan_url) {
      els.lanUrlCode.textContent = state.serverInfo.lan_url;
      els.overviewLanUrl.textContent = state.serverInfo.lan_url;
      els.lanBanner.classList.toggle(
        "hidden",
        !state.folderSelected || state.serverInfo.lan_url.includes("127.0.0.1")
      );
    }

    if (!state.folderSelected) {
      els.courseCardsGrid.style.display = "block";
      els.courseCardsGrid.innerHTML = canPick
        ? `
          <div class="folder-empty-card">
            <div class="folder-empty-icon">📁</div>
            <h3>Choose Your Course Folder</h3>
            <p>Select either a single course folder or a parent folder containing multiple courses.</p>
            <button id="btnOnboardingPickFolder" type="button" class="btn btn-primary">Choose Course Folder</button>
          </div>
        `
        : `
          <div class="folder-empty-card">
            <div class="folder-empty-icon">📁</div>
            <h3>No Course Folder Selected Yet</h3>
            <p>Open CourseDeck on the host device to choose a course folder, then refresh this page.</p>
          </div>
        `;
      const btn = $("btnOnboardingPickFolder");
      if (btn) btn.addEventListener("click", triggerPickFolder);
      return;
    }

    if (!state.courses.length) {
      els.courseCardsGrid.style.display = "block";
      els.courseCardsGrid.innerHTML = canPick
        ? `
          <div class="folder-empty-card">
            <div class="folder-empty-icon">📂</div>
            <h3>No Video Lectures Found Here</h3>
            <p>We didn't find any <code>.mp4</code> or <code>.html</code> course lectures inside <strong>${escapeHtml(state.folderName || "this folder")}</strong>. Pick a folder that contains your course sections or course folders.</p>
            <button id="btnEmptyChangeFolder" type="button" class="btn btn-primary">Choose Another Folder</button>
          </div>
        `
        : `<div class="card"><p class="muted-text">No course folders found yet in <strong>${escapeHtml(state.folderName || "the selected folder")}</strong>.</p></div>`;
      const btn = $("btnEmptyChangeFolder");
      if (btn) btn.addEventListener("click", triggerPickFolder);
      return;
    }

    els.courseCardsGrid.style.display = "";

    els.courseCardsGrid.innerHTML = state.courses
      .map((c) => {
        const pct = Math.round(c.progress_pct || 0);
        return `
          <article class="course-card" data-course-id="${escapeHtml(c.id)}">
            <div class="course-card-banner">
              <div class="course-card-play">▶</div>
            </div>
            <div class="course-card-body">
              <h3>${escapeHtml(c.title)}</h3>
              <span class="muted-text small-text">
                ${c.total_sections} sections • ${c.total_lectures} lectures • ${formatHumanDuration(c.total_duration)}
              </span>
              <div class="wide-progress-bar">
                <div class="wide-progress-fill" style="width:${pct}%"></div>
              </div>
              <div style="display:flex;justify-content:space-between;align-items:center;" class="small-text">
                <span><strong>${pct}%</strong> complete (${c.completed_lectures}/${c.total_lectures})</span>
                <span style="color:var(--accent-soft);font-weight:700;">${c.completed_lectures > 0 ? "Continue →" : "Start Course →"}</span>
              </div>
            </div>
          </article>
        `;
      })
      .join("");

    els.courseCardsGrid.querySelectorAll(".course-card").forEach((card) => {
      card.addEventListener("click", () => openCourse(card.dataset.courseId));
    });
  }

  async function loadCatalog(autoOpenSingle = true) {
    const data = await apiGet("/api/courses");
    state.courses = data.courses || [];
    state.serverInfo = data.server || null;
    state.folderSelected = data.folder_selected === true;
    state.folderName = data.folder_name || "";
    state.canPickFolder = state.isAndroidApp || Boolean(data.can_pick_folder);
    state.nativePickerSupported = Boolean(data.native_picker_supported);
    renderLibraryCards();

    const savedCourseId = localStorage.getItem("cd_last_course");
    if (autoOpenSingle && state.folderSelected) {
      const target =
        state.courses.find((c) => c.id === savedCourseId) ||
        (state.courses.length === 1 ? state.courses[0] : null);
      if (target) {
        await openCourse(target.id);
        return;
      }
    }
    showLibraryView();
  }

  async function openCourse(courseId) {
    const detail = await apiGet(`/api/course?id=${encodeURIComponent(courseId)}`);
    state.course = detail;
    localStorage.setItem("cd_last_course", courseId);

    state.lectureMap.clear();
    state.sectionMap.clear();
    state.orderedLectures = [];

    detail.sections.forEach((sec) => {
      state.sectionMap.set(sec.index, sec);
      sec.lectures.forEach((lec) => {
        lec.sectionTitle = sec.title;
        state.lectureMap.set(lec.id, lec);
        state.orderedLectures.push(lec);
      });
    });

    state.playbackRate = Number(detail.playback_rate) || 1.0;
    state.subtitleLang = detail.subtitle_lang || "en";
    if (state.subtitleLang !== "off") {
      state.lastEnabledSubtitleLang = state.subtitleLang;
    }
    updateSpeedUI(state.playbackRate);

    els.headerCourseTitle.textContent = detail.title;
    document.title = `${detail.title} | CourseDeck`;
    els.btnExportNotes.href = `/api/notes/export?course_id=${encodeURIComponent(courseId)}`;

    els.libraryView.classList.add("hidden");
    els.playerWorkspace.classList.remove("hidden");

    const startId =
      detail.last_lecture_id && state.lectureMap.has(detail.last_lecture_id)
        ? detail.last_lecture_id
        : state.orderedLectures[0]?.id;

    if (startId) {
      const startLec = state.lectureMap.get(startId);
      state.openSections.clear();
      if (startLec) state.openSections.add(startLec.section_index);
    }

    refreshProgressStatsUI();
    renderCurriculum();
    renderBookmarks();

    if (startId) {
      await selectLecture(startId, { autoplay: false });
    }
  }

  /* ---------------- Progress & Curriculum UI ---------------- */

  function refreshProgressStatsUI() {
    if (!state.course) return;
    let completed = 0;
    const total = state.orderedLectures.length;
    const secCounts = new Map();

    state.orderedLectures.forEach((lec) => {
      if (lec.completed) {
        completed += 1;
        secCounts.set(lec.section_index, (secCounts.get(lec.section_index) || 0) + 1);
      }
    });

    state.course.sections.forEach((sec) => {
      sec.completed_lectures = secCounts.get(sec.index) || 0;
    });

    const pct = total > 0 ? Math.round((completed / total) * 100) : 0;
    state.course.completed_lectures = completed;
    state.course.progress_pct = pct;

    // SVG Ring circumference = 2 * pi * 15 = 94.25
    const circumference = 94.25;
    const offset = circumference - (pct / 100) * circumference;
    els.progressRingArc.style.strokeDashoffset = String(offset.toFixed(2));
    els.progressSummaryText.textContent = `${completed}/${total} (${pct}%)`;

    els.statCompletedCount.textContent = `${completed} / ${total}`;
    els.statTotalHours.textContent = formatHumanDuration(state.course.total_duration);
    els.statProgressPct.textContent = `${pct}%`;
    els.overviewProgressFill.style.width = `${pct}%`;
  }

  function buildCurriculumHtml() {
    if (!state.course) return "";
    return state.course.sections
      .map((sec) => {
        const isOpen = state.openSections.has(sec.index);
        const resTotal = (sec.resources?.length || 0) + (sec.external_links?.length || 0);
        const resLabel = resTotal > 0 ? ` • ${resTotal} resource${resTotal > 1 ? "s" : ""}` : "";
        const lecturesHtml = sec.lectures
          .map((lec) => {
            const isActive = lec.id === state.currentLectureId;
            const partialPct =
              !lec.completed && lec.duration > 0 && lec.position > 5
                ? Math.min(95, Math.round((lec.position / lec.duration) * 100))
                : 0;
            const typeIcon = lec.type === "article" ? "📄" : "▶";
            return `
              <div class="lec-row ${isActive ? "active" : ""}" data-lec-id="${escapeHtml(lec.id)}">
                <input type="checkbox" class="lec-check" data-check-id="${escapeHtml(lec.id)}" ${lec.completed ? "checked" : ""} title="Mark lecture complete" />
                <div class="lec-info">
                  <div class="lec-name">${lec.global_index}. ${escapeHtml(lec.title)}</div>
                  <div class="lec-submeta">
                    <span>${typeIcon} ${lec.type === "article" ? "Article" : formatClock(lec.duration)}</span>
                    ${partialPct > 0 ? `<span class="lec-mini-bar" title="Watched ${partialPct}%"><span style="width:${partialPct}%"></span></span>` : ""}
                    ${lec.bookmarked ? `<span title="Bookmarked" style="color:#facc15">★</span>` : ""}
                    ${lec.resources?.length ? `<span class="res-mini-pill">📎 ${lec.resources.length}</span>` : ""}
                  </div>
                </div>
              </div>
            `;
          })
          .join("");

        return `
          <div class="sec-block ${isOpen ? "open" : ""}" data-sec-idx="${sec.index}">
            <button type="button" class="sec-header" data-sec-toggle="${sec.index}">
              <div>
                <span class="sec-title">Section ${sec.index}: ${escapeHtml(sec.title)}</span>
                <span class="sec-meta">${sec.completed_lectures} / ${sec.total_lectures} | ${formatHumanDuration(sec.total_duration)}${resLabel}</span>
              </div>
              <span class="sec-chevron">▾</span>
            </button>
            <div class="sec-lectures">${lecturesHtml}</div>
          </div>
        `;
      })
      .join("");
  }

  function attachCurriculumEvents(container) {
    container.querySelectorAll("[data-sec-toggle]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const idx = Number(btn.dataset.secToggle);
        if (state.openSections.has(idx)) state.openSections.delete(idx);
        else state.openSections.add(idx);
        renderCurriculum();
      });
    });

    container.querySelectorAll(".lec-check").forEach((chk) => {
      chk.addEventListener("click", async (e) => {
        e.stopPropagation();
        const lecId = chk.dataset.checkId;
        await setLectureCompleted(lecId, chk.checked);
      });
    });

    container.querySelectorAll(".lec-row").forEach((row) => {
      row.addEventListener("click", () => {
        const lecId = row.dataset.lecId;
        selectLecture(lecId, { autoplay: true });
      });
    });
  }

  function renderCurriculum() {
    const html = buildCurriculumHtml();
    els.desktopCurriculumMount.innerHTML = html;
    els.mobileCurriculumMount.innerHTML = html;
    attachCurriculumEvents(els.desktopCurriculumMount);
    attachCurriculumEvents(els.mobileCurriculumMount);
  }

  function scrollActiveLectureIntoSidebar() {
    const activeEl = els.desktopCurriculumMount.querySelector(".lec-row.active");
    if (activeEl) {
      const container = els.desktopCurriculumMount;
      const top = activeEl.offsetTop - container.clientHeight / 2 + activeEl.clientHeight / 2;
      container.scrollTo({ top: Math.max(0, top), behavior: "smooth" });
    }
  }

  function renderBookmarks() {
    const bookmarked = state.orderedLectures.filter((l) => l.bookmarked);
    if (!bookmarked.length) {
      els.bookmarksList.innerHTML = `<span class="muted-text">No bookmarked lectures yet. Click ☆ Bookmark below any lecture to save it here.</span>`;
      return;
    }
    els.bookmarksList.innerHTML = bookmarked
      .map(
        (l) => `
        <div class="compact-item" data-bmk-lec="${escapeHtml(l.id)}">
          <span><strong>${l.global_index}. ${escapeHtml(l.title)}</strong> <span class="muted-text small-text">(Section ${l.section_index})</span></span>
          <span class="muted-text small-text">${formatClock(l.duration)}</span>
        </div>
      `
      )
      .join("");
    els.bookmarksList.querySelectorAll("[data-bmk-lec]").forEach((el) => {
      el.addEventListener("click", () => selectLecture(el.dataset.bmkLec, { autoplay: true }));
    });
  }

  /* ---------------- Lecture Selection & Playback ---------------- */

  function cancelUpNext() {
    if (state.upNextTimer) {
      clearInterval(state.upNextTimer);
      state.upNextTimer = null;
    }
    els.upNextOverlay.classList.add("hidden");
  }

  function getAdjacentLectures(lectureId) {
    const idx = state.orderedLectures.findIndex((l) => l.id === lectureId);
    return {
      prev: idx > 0 ? state.orderedLectures[idx - 1] : null,
      next: idx >= 0 && idx < state.orderedLectures.length - 1 ? state.orderedLectures[idx + 1] : null,
    };
  }

  async function selectLecture(lectureId, opts = {}) {
    const { autoplay = false, seekTo = null } = opts;
    const lec = state.lectureMap.get(lectureId);
    if (!lec || !state.course) return;

    // Flush current lecture position before switching
    if (state.currentLectureId && state.currentLectureId !== lectureId) {
      flushProgress(false);
    }

    cancelUpNext();
    state.currentLectureId = lectureId;
    state.openSections.add(lec.section_index);

    els.currentSectionLabel.textContent = `Section ${lec.section_index}: ${lec.sectionTitle}`;
    els.currentLectureTitle.textContent = `${lec.global_index}. ${lec.title}`;

    const adj = getAdjacentLectures(lectureId);
    els.btnStagePrev.classList.toggle("hidden", !adj.prev);
    els.btnStageNext.classList.toggle("hidden", !adj.next);
    if (adj.prev) els.btnStagePrev.title = `Previous: ${adj.prev.title}`;
    if (adj.next) els.btnStageNext.title = `Next: ${adj.next.title}`;

    syncStripButtons(lec);
    renderCurriculum();
    scrollActiveLectureIntoSidebar();
    renderSectionResources(lec);
    loadNotes();

    // Persist last_lecture_id immediately
    apiPost("/api/progress", {
      course_id: state.course.id,
      lecture_id: lec.id,
      touch_last_lecture: true,
    }).catch(() => {});

    if (lec.type === "article") {
      els.videoPlayer.pause();
      els.videoPlayer.removeAttribute("src");
      els.videoContainer.classList.add("hidden");
      els.articleContainer.classList.remove("hidden");
      state.transcriptCues = [];
      renderTranscriptCues();

      const art = await apiGet(`/api/article?path=${encodeURIComponent(lec.media_path)}`);
      els.articleTitle.textContent = `${lec.global_index}. ${lec.title}`;
      els.articleBody.innerHTML = art.html || "";
      els.articleBody.querySelectorAll("a").forEach((a) => {
        a.target = "_blank";
        a.rel = "noopener noreferrer";
      });
      return;
    }

    // Video Lecture
    els.articleContainer.classList.add("hidden");
    els.videoContainer.classList.remove("hidden");

    const mediaUrl = `/api/media?path=${encodeURIComponent(lec.media_path)}`;
    setupSubtitlesForLecture(lec);

    const onLoadedMeta = () => {
      els.videoPlayer.removeEventListener("loadedmetadata", onLoadedMeta);
      els.videoPlayer.playbackRate = state.playbackRate;
      const vidDur = els.videoPlayer.duration;

      if (vidDur && Number.isFinite(vidDur) && vidDur > 0 && (!lec.duration || lec.duration <= 0)) {
        lec.duration = vidDur;
        apiPost("/api/duration", { path: lec.media_path, duration: vidDur }).catch(() => {});
        renderCurriculum();
      }

      if (seekTo !== null && Number.isFinite(seekTo)) {
        els.videoPlayer.currentTime = Math.max(0, seekTo);
      } else if (lec.position > 4 && (!vidDur || lec.position < vidDur - 8)) {
        els.videoPlayer.currentTime = lec.position;
        showToast(`Resumed at ${formatClock(lec.position)}`);
      }

      applyActiveTextTrack();
      updateTimelineUI();

      if (autoplay) {
        els.videoPlayer.play().catch(() => {});
      }
    };

    els.videoPlayer.addEventListener("loadedmetadata", onLoadedMeta);
    els.videoPlayer.src = mediaUrl;
    els.videoPlayer.load();
  }

  function syncStripButtons(lec) {
    els.bookmarkIcon.textContent = lec.bookmarked ? "★" : "☆";
    els.completeCheckIcon.textContent = lec.completed ? "☑" : "☐";
    els.btnToggleComplete.classList.toggle("btn-active-complete", Boolean(lec.completed));
  }

  async function setLectureCompleted(lectureId, completed) {
    const lec = state.lectureMap.get(lectureId);
    if (!lec || !state.course) return;
    lec.completed = Boolean(completed);
    if (lectureId === state.currentLectureId) {
      syncStripButtons(lec);
    }
    refreshProgressStatsUI();
    renderCurriculum();

    await apiPost("/api/progress", {
      course_id: state.course.id,
      lecture_id: lectureId,
      completed: lec.completed,
      touch_last_lecture: false,
    }).catch(() => {});
  }

  function flushProgress(keepalive = false) {
    if (!state.course || !state.currentLectureId) return;
    const lec = state.lectureMap.get(state.currentLectureId);
    if (!lec || lec.type !== "video") return;
    const pos = els.videoPlayer.currentTime;
    const dur = els.videoPlayer.duration || lec.duration || 0;
    if (!Number.isFinite(pos) || pos <= 0) return;

    lec.position = pos;
    state.lastProgressSentAt = Date.now();
    apiPost(
      "/api/progress",
      {
        course_id: state.course.id,
        lecture_id: lec.id,
        position: Math.round(pos * 10) / 10,
        duration: dur > 0 ? Math.round(dur * 10) / 10 : undefined,
        playback_rate: state.playbackRate,
        subtitle_lang: state.subtitleLang,
      },
      keepalive
    ).catch(() => {});
  }

  function saveCoursePrefs() {
    if (!state.course || !state.currentLectureId) return;
    apiPost("/api/progress", {
      course_id: state.course.id,
      lecture_id: state.currentLectureId,
      playback_rate: state.playbackRate,
      subtitle_lang: state.subtitleLang,
      touch_last_lecture: false,
    }).catch(() => {});
  }

  /* ---------------- Subtitles & Interactive Transcript ---------------- */

  function clearVideoTextTracks() {
    const tracks = els.videoPlayer.textTracks;
    for (let i = 0; i < tracks.length; i++) {
      tracks[i].mode = "disabled";
    }
    Array.from(els.videoPlayer.querySelectorAll("track")).forEach((t) => t.remove());
  }

  function setupSubtitlesForLecture(lec) {
    clearVideoTextTracks();

    const subs = lec.subtitles || [];
    if (!subs.length) {
      els.btnSubtitles.classList.remove("active");
      els.btnSubtitles.textContent = "CC Off";
      els.subsMenu.innerHTML = `<button type="button" disabled>No subtitles</button>`;
      state.transcriptCues = [];
      renderTranscriptCues();
      return;
    }

    const hasSavedLang =
      state.subtitleLang === "off" || subs.some((s) => s.lang === state.subtitleLang);
    const effectiveLang = hasSavedLang ? state.subtitleLang : subs[0].lang;
    state.subtitleLang = effectiveLang;
    if (effectiveLang !== "off") {
      state.lastEnabledSubtitleLang = effectiveLang;
    }

    renderSubsMenu(subs);
    applyActiveTextTrack(subs);

    // Load transcript for active subtitle (or primary English subtitle if CC is off)
    const transcriptSub =
      subs.find((s) => s.lang === effectiveLang) ||
      subs.find((s) => s.lang === state.lastEnabledSubtitleLang) ||
      subs.find((s) => s.lang.startsWith("en")) ||
      subs[0];
    loadTranscriptFile(transcriptSub.path);
  }

  function setSubtitleLang(lang, subs, announce = false) {
    state.subtitleLang = lang;
    if (lang !== "off") {
      state.lastEnabledSubtitleLang = lang;
    }
    renderSubsMenu(subs);
    applyActiveTextTrack(subs);

    const chosen = subs.find((s) => s.lang === lang);
    if (chosen) {
      loadTranscriptFile(chosen.path);
    }
    saveCoursePrefs();

    if (announce) {
      showToast(lang === "off" ? "Subtitles Off" : `Subtitles: ${chosen ? chosen.label : lang.toUpperCase()}`);
    }
  }

  function renderSubsMenu(subs) {
    const isOff = state.subtitleLang === "off";
    const items = [
      `<button type="button" data-sub-lang="off" class="sub-off-btn ${isOff ? "active" : ""}">✕ Off (No Captions)</button>`,
      ...subs.map(
        (s) =>
          `<button type="button" data-sub-lang="${escapeHtml(s.lang)}" class="${state.subtitleLang === s.lang ? "active" : ""}">${escapeHtml(s.label)}</button>`
      ),
    ];
    els.subsMenu.innerHTML = items.join("");
    els.btnSubtitles.classList.toggle("active", !isOff);
    els.btnSubtitles.textContent = isOff ? "CC Off" : `CC · ${state.subtitleLang.toUpperCase()}`;

    els.subsMenu.querySelectorAll("[data-sub-lang]").forEach((btn) => {
      btn.addEventListener("click", (e) => {
        e.stopPropagation();
        els.subsMenu.classList.add("hidden");
        setSubtitleLang(btn.dataset.subLang, subs, true);
      });
    });
  }

  function applyActiveTextTrack(subsOverride = null) {
    clearVideoTextTracks();
    if (state.subtitleLang === "off") {
      return;
    }

    const lec = state.lectureMap.get(state.currentLectureId);
    const subs = subsOverride || lec?.subtitles || [];
    const activeSub = subs.find((s) => s.lang === state.subtitleLang);
    if (!activeSub) return;

    const track = document.createElement("track");
    track.kind = "subtitles";
    track.srclang = activeSub.lang;
    track.label = activeSub.label;
    track.default = true;
    track.src = `/api/subtitles?path=${encodeURIComponent(activeSub.path)}`;
    track.addEventListener("load", () => {
      if (state.subtitleLang === activeSub.lang && track.track) {
        track.track.mode = "showing";
      }
    });
    els.videoPlayer.appendChild(track);
    if (track.track) {
      track.track.mode = "showing";
    }
  }

  async function loadTranscriptFile(vttPath) {
    try {
      const data = await apiGet(`/api/transcript?path=${encodeURIComponent(vttPath)}`);
      state.transcriptCues = data.cues || [];
      state.activeCueIndex = -1;
      renderTranscriptCues();
    } catch {
      state.transcriptCues = [];
      renderTranscriptCues();
    }
  }

  function renderTranscriptCues() {
    const filter = els.transcriptFilterInput.value.trim().toLowerCase();
    if (!state.transcriptCues.length) {
      els.transcriptList.innerHTML = `<p class="muted-text" style="padding:10px;">No transcript available for this lecture.</p>`;
      return;
    }

    const rows = state.transcriptCues
      .map((cue, idx) => ({ cue, idx }))
      .filter(({ cue }) => !filter || cue.text.toLowerCase().includes(filter));

    if (!rows.length) {
      els.transcriptList.innerHTML = `<p class="muted-text" style="padding:10px;">No matching lines in this lecture transcript.</p>`;
      return;
    }

    els.transcriptList.innerHTML = rows
      .map(
        ({ cue, idx }) => `
        <div class="cue-row ${idx === state.activeCueIndex ? "active" : ""}" data-cue-idx="${idx}" data-cue-start="${cue.start}">
          <span class="ts-badge">${formatClock(cue.start)}</span>
          <span>${escapeHtml(cue.text)}</span>
        </div>
      `
      )
      .join("");

    els.transcriptList.querySelectorAll(".cue-row").forEach((row) => {
      row.addEventListener("click", () => {
        const start = Number(row.dataset.cueStart) || 0;
        els.videoPlayer.currentTime = start;
        els.videoPlayer.play().catch(() => {});
      });
    });
  }

  function syncTranscriptHighlight(currentTime) {
    if (!state.transcriptCues.length) return;
    let found = -1;
    for (let i = 0; i < state.transcriptCues.length; i++) {
      const c = state.transcriptCues[i];
      if (currentTime >= c.start && currentTime <= c.end + 0.35) {
        found = i;
        break;
      }
    }
    if (found === -1 || found === state.activeCueIndex) return;
    state.activeCueIndex = found;

    els.transcriptList.querySelectorAll(".cue-row.active").forEach((el) => el.classList.remove("active"));
    const nextEl = els.transcriptList.querySelector(`.cue-row[data-cue-idx="${found}"]`);
    if (nextEl) {
      nextEl.classList.add("active");
      if (state.activeTab === "transcript" && els.chkAutoScrollTranscript.checked) {
        scrollActiveCueIntoView();
      }
    }
  }

  function scrollActiveCueIntoView() {
    const activeEl = els.transcriptList.querySelector(".cue-row.active");
    if (!activeEl) return;
    const container = els.transcriptList;
    const targetTop = activeEl.offsetTop - container.clientHeight / 2 + activeEl.clientHeight / 2;
    container.scrollTo({ top: Math.max(0, targetTop), behavior: "smooth" });
  }

  /* ---------------- Notes Management ---------------- */

  async function loadNotes() {
    if (!state.course) return;
    const scope = els.notesScopeSelect.value;
    const lectureParam =
      scope === "lecture" && state.currentLectureId
        ? `&lecture_id=${encodeURIComponent(state.currentLectureId)}`
        : "";
    const data = await apiGet(
      `/api/notes?course_id=${encodeURIComponent(state.course.id)}${lectureParam}`
    );
    const notes = data.notes || [];

    // Update badge with total notes for current lecture (or visible count)
    els.notesCountBadge.textContent = String(notes.length);
    els.notesCountBadge.classList.toggle("hidden", notes.length === 0);

    if (!notes.length) {
      els.notesList.innerHTML = `<p class="muted-text">No notes saved ${scope === "lecture" ? "for this lecture" : "in this course"} yet.</p>`;
      return;
    }

    els.notesList.innerHTML = notes
      .map(
        (n) => `
        <article class="note-card" data-note-id="${n.id}">
          <div class="note-card-top">
            <div class="note-meta-left">
              <button type="button" class="ts-badge" data-jump-lec="${escapeHtml(n.lecture_id)}" data-jump-ts="${n.timestamp}" title="Jump to ${formatClock(n.timestamp)}">
                ▶ ${formatClock(n.timestamp)}
              </button>
              <span class="note-lec-label">${escapeHtml(n.lecture_title || "")}</span>
            </div>
            <div class="note-btn-group">
              <button type="button" class="btn btn-sm btn-outline" data-edit-note="${n.id}">Edit</button>
              <button type="button" class="btn btn-sm btn-outline" data-del-note="${n.id}">Delete</button>
            </div>
          </div>
          <div class="note-body">${escapeHtml(n.content)}</div>
        </article>
      `
      )
      .join("");

    els.notesList.querySelectorAll("[data-jump-lec]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const targetLecId = btn.dataset.jumpLec;
        const ts = Number(btn.dataset.jumpTs) || 0;
        if (targetLecId === state.currentLectureId) {
          els.videoPlayer.currentTime = ts;
          els.videoPlayer.play().catch(() => {});
        } else {
          selectLecture(targetLecId, { autoplay: true, seekTo: ts });
        }
      });
    });

    els.notesList.querySelectorAll("[data-edit-note]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const note = notes.find((x) => x.id === Number(btn.dataset.editNote));
        if (!note) return;
        state.editingNoteId = note.id;
        state.editingNoteTimestamp = note.timestamp;
        els.noteTimestampPreview.textContent = formatClock(note.timestamp);
        els.noteInput.value = note.content;
        els.btnSaveNote.textContent = "Update Note";
        els.btnCancelNoteEdit.classList.remove("hidden");
        els.noteInput.focus();
      });
    });

    els.notesList.querySelectorAll("[data-del-note]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const id = Number(btn.dataset.delNote);
        await fetch(`/api/notes?id=${id}`, { method: "DELETE" });
        showToast("Note deleted");
        loadNotes();
      });
    });
  }

  function resetNoteComposer() {
    state.editingNoteId = null;
    state.draftNoteTimestamp = null;
    els.noteInput.value = "";
    els.btnSaveNote.textContent = "Save Note";
    els.btnCancelNoteEdit.classList.add("hidden");
    els.noteTimestampPreview.textContent = formatClock(els.videoPlayer.currentTime || 0);
  }

  async function saveCurrentNote() {
    if (!state.course || !state.currentLectureId) return;
    const content = els.noteInput.value.trim();
    if (!content) return;
    const lec = state.lectureMap.get(state.currentLectureId);
    const ts = state.editingNoteId
      ? state.editingNoteTimestamp
      : state.draftNoteTimestamp ?? (els.videoPlayer.currentTime || 0);

    await apiPost("/api/notes", {
      id: state.editingNoteId,
      course_id: state.course.id,
      lecture_id: state.currentLectureId,
      section_title: `Section ${lec.section_index}: ${lec.sectionTitle}`,
      lecture_title: `${lec.global_index}. ${lec.title}`,
      timestamp: ts,
      content,
    });

    showToast(state.editingNoteId ? "Note updated" : `Saved note at ${formatClock(ts)}`);
    resetNoteComposer();
    loadNotes();
  }

  /* ---------------- Resources & Inline Preview Modal ---------------- */

  function renderSectionResources(lec) {
    const sec = state.sectionMap.get(lec.section_index);
    const files = sec?.resources || [];
    const extLinks = sec?.external_links || [];
    const totalCount = files.length + extLinks.length;

    els.resourcesCountBadge.textContent = String(totalCount);
    els.resourcesCountBadge.classList.toggle("hidden", totalCount === 0);

    if (totalCount === 0) {
      els.resourcesContent.innerHTML = `<p class="muted-text">No downloadable files or external links attached to Section ${lec.section_index}.</p>`;
      return;
    }

    let html = "";
    if (files.length) {
      html += `<h4 class="res-group-title">Section ${sec.index} Files &amp; Cheatsheets</h4><div class="res-grid">`;
      html += files
        .map((r) => {
          const canPreview = r.kind === "pdf" || r.kind === "text" || r.kind === "docx";
          const dlUrl = `/api/resource?path=${encodeURIComponent(r.path)}&download=1`;
          return `
            <div class="res-card">
              <div class="res-card-info">
                <div class="res-card-title">${escapeHtml(r.title)}</div>
                <div class="res-card-sub">${r.kind.toUpperCase()} • ${formatBytes(r.size)}</div>
              </div>
              <div class="res-card-actions">
                ${canPreview ? `<button type="button" class="btn btn-sm btn-outline" data-preview-path="${escapeHtml(r.path)}" data-preview-kind="${r.kind}" data-preview-title="${escapeHtml(r.title)}">View</button>` : ""}
                <a class="btn btn-sm btn-primary" href="${dlUrl}" download>Download</a>
              </div>
            </div>
          `;
        })
        .join("");
      html += `</div>`;
    }

    if (extLinks.length) {
      html += `<h4 class="res-group-title">External Lab &amp; Reference Links</h4><div class="res-grid">`;
      html += extLinks
        .map(
          (l) => `
          <div class="res-card">
            <div class="res-card-info">
              <div class="res-card-title">${escapeHtml(l.label)}</div>
              <div class="res-card-sub">${escapeHtml(l.url)}</div>
            </div>
            <div class="res-card-actions">
              <a class="btn btn-sm btn-outline" href="${escapeHtml(l.url)}" target="_blank" rel="noopener noreferrer">Open ↗</a>
            </div>
          </div>
        `
        )
        .join("");
      html += `</div>`;
    }

    els.resourcesContent.innerHTML = html;
    els.resourcesContent.querySelectorAll("[data-preview-path]").forEach((btn) => {
      btn.addEventListener("click", () =>
        openResourcePreview(btn.dataset.previewPath, btn.dataset.previewKind, btn.dataset.previewTitle)
      );
    });
  }

  async function openResourcePreview(relPath, kind, title) {
    els.modalTitle.textContent = title;
    els.btnModalDownload.href = `/api/resource?path=${encodeURIComponent(relPath)}&download=1`;
    state.modalCopyText = "";
    els.btnModalCopy.classList.add("hidden");
    els.modalBody.innerHTML = `<p class="muted-text">Loading preview...</p>`;
    els.previewModal.classList.remove("hidden");

    if (kind === "pdf") {
      const inlineUrl = `/api/resource?path=${encodeURIComponent(relPath)}&download=0`;
      if (state.isAndroidApp) {
        try {
          const info = await apiGet(`/api/pdf-info?path=${encodeURIComponent(relPath)}`);
          const pages = Number(info.page_count) || 0;
          if (pages > 0) {
            const imgs = [];
            for (let i = 0; i < pages; i++) {
              imgs.push(
                `<img class="pdf-page-img" loading="lazy" alt="Page ${i + 1}" src="/api/pdf-page?path=${encodeURIComponent(relPath)}&page=${i}" />`
              );
            }
            els.modalBody.innerHTML = `<div class="pdf-pages-wrap">${imgs.join("")}</div>`;
            return;
          }
        } catch {
          // fall through to download prompt
        }
        els.modalBody.innerHTML = `<p class="muted-text">Tap <strong>Download</strong> above to save and open this PDF.</p>`;
        return;
      }
      els.modalBody.innerHTML = `
        <iframe class="pdf-frame" src="${inlineUrl}"></iframe>
        <p class="muted-text small-text" style="margin-top:8px;">
          On mobile browsers that don't embed PDFs inline, tap <a href="${inlineUrl}" target="_blank" rel="noopener" style="color:var(--accent-soft)">Open PDF in Browser Tab</a> or <strong>Download</strong> above.
        </p>
      `;
      return;
    }

    try {
      const data = await apiGet(`/api/preview?path=${encodeURIComponent(relPath)}`);
      state.modalCopyText = data.text || "";
      els.btnModalCopy.classList.toggle("hidden", !state.modalCopyText);
      els.modalBody.innerHTML = `<pre class="preview-pre">${escapeHtml(data.text || "")}</pre>`;
    } catch {
      els.modalBody.innerHTML = `<p class="muted-text">Preview unavailable. Use Download to open this file.</p>`;
    }
  }

  function closeModal() {
    els.previewModal.classList.add("hidden");
    els.modalBody.innerHTML = "";
  }

  /* ---------------- Course-Wide Search ---------------- */

  async function runCourseSearch() {
    if (!state.course) return;
    const q = els.courseSearchInput.value.trim();
    if (!q) return;

    els.searchResultsContainer.innerHTML = `<p class="muted-text">Searching lectures, transcripts, resources, and notes...</p>`;
    const res = await apiGet(
      `/api/search?course_id=${encodeURIComponent(state.course.id)}&q=${encodeURIComponent(q)}`
    );

    const blocks = [];

    if (res.lectures?.length) {
      blocks.push(`<h4 class="res-group-title">Lectures (${res.lectures.length})</h4>`);
      res.lectures.forEach((l) => {
        blocks.push(`
          <div class="search-hit" data-hit-lec="${escapeHtml(l.lecture_id)}">
            <div><strong>${l.global_index}. ${escapeHtml(l.title)}</strong></div>
            <div class="muted-text small-text">${escapeHtml(l.section_title)} • ${formatClock(l.duration)}</div>
          </div>
        `);
      });
    }

    if (res.transcripts?.length) {
      blocks.push(`<h4 class="res-group-title">Spoken in Video Transcripts (${res.transcripts.length})</h4>`);
      res.transcripts.forEach((t) => {
        blocks.push(`
          <div class="search-hit" data-hit-lec="${escapeHtml(t.lecture_id)}" data-hit-ts="${t.timestamp}">
            <div style="display:flex;align-items:center;gap:8px;margin-bottom:4px;">
              <span class="ts-badge">▶ ${formatClock(t.timestamp)}</span>
              <strong>${t.global_index}. ${escapeHtml(t.lecture_title)}</strong>
            </div>
            <div class="small-text">${escapeHtml(t.snippet)}</div>
          </div>
        `);
      });
    }

    if (res.resources?.length) {
      blocks.push(`<h4 class="res-group-title">Resources (${res.resources.length})</h4>`);
      res.resources.forEach((r) => {
        blocks.push(`
          <div class="search-hit" data-hit-lec="${escapeHtml(r.first_lecture_id || "")}" data-switch-tab="resources">
            <div><strong>📎 ${escapeHtml(r.title)}</strong> <span class="muted-text small-text">(${escapeHtml(r.section_title)})</span></div>
            ${r.snippet ? `<div class="muted-text small-text">${escapeHtml(r.snippet)}</div>` : ""}
          </div>
        `);
      });
    }

    if (res.notes?.length) {
      blocks.push(`<h4 class="res-group-title">Your Notes (${res.notes.length})</h4>`);
      res.notes.forEach((n) => {
        blocks.push(`
          <div class="search-hit" data-hit-lec="${escapeHtml(n.lecture_id)}" data-hit-ts="${n.timestamp}">
            <div style="display:flex;align-items:center;gap:8px;margin-bottom:4px;">
              <span class="ts-badge">▶ ${formatClock(n.timestamp)}</span>
              <strong>${escapeHtml(n.lecture_title)}</strong>
            </div>
            <div class="small-text">${escapeHtml(n.content)}</div>
          </div>
        `);
      });
    }

    if (!blocks.length) {
      els.searchResultsContainer.innerHTML = `<p class="muted-text">No matches found for "<strong>${escapeHtml(q)}</strong>".</p>`;
      return;
    }

    els.searchResultsContainer.innerHTML = blocks.join("");
    els.searchResultsContainer.querySelectorAll(".search-hit").forEach((el) => {
      el.addEventListener("click", () => {
        const lecId = el.dataset.hitLec;
        const ts = el.dataset.hitTs !== undefined ? Number(el.dataset.hitTs) : null;
        const nextTab = el.dataset.switchTab;
        if (lecId) {
          selectLecture(lecId, { autoplay: true, seekTo: ts });
        }
        if (nextTab) switchTab(nextTab);
      });
    });
  }

  /* ---------------- Video Player Controls & Shortcuts ---------------- */

  function updatePlayIcons() {
    const paused = els.videoPlayer.paused;
    els.iconPlay.classList.toggle("hidden", !paused);
    els.iconPause.classList.toggle("hidden", paused);
    els.videoContainer.classList.toggle("paused", paused);
  }

  function updateTimelineUI() {
    const cur = els.videoPlayer.currentTime || 0;
    const dur = els.videoPlayer.duration || 0;
    const pct = dur > 0 ? (cur / dur) * 100 : 0;
    els.timelinePlayed.style.width = `${pct}%`;
    els.timelineSlider.value = String(Math.round(pct * 10));
    els.timeDisplay.textContent = `${formatClock(cur)} / ${formatClock(dur)}`;

    if (els.videoPlayer.buffered.length > 0 && dur > 0) {
      const bufEnd = els.videoPlayer.buffered.end(els.videoPlayer.buffered.length - 1);
      els.timelineBuffered.style.width = `${Math.min(100, (bufEnd / dur) * 100)}%`;
    }

    if (!state.editingNoteId && state.draftNoteTimestamp === null) {
      els.noteTimestampPreview.textContent = formatClock(cur);
    }
  }

  function updateSpeedUI(rate) {
    state.playbackRate = rate;
    els.videoPlayer.playbackRate = rate;
    els.btnSpeed.textContent = `${rate}x`;
    els.speedMenu.querySelectorAll("[data-rate]").forEach((b) => {
      b.classList.toggle("active", Number(b.dataset.rate) === rate);
    });
  }

  function skipBy(deltaSec) {
    const dur = els.videoPlayer.duration || Infinity;
    els.videoPlayer.currentTime = Math.max(0, Math.min(dur, (els.videoPlayer.currentTime || 0) + deltaSec));
    const el = deltaSec < 0 ? els.skipFeedbackLeft : els.skipFeedbackRight;
    el.classList.remove("hidden");
    setTimeout(() => el.classList.add("hidden"), 450);
  }

  function togglePlayPause() {
    if (els.videoContainer.classList.contains("hidden")) return;
    if (els.videoPlayer.paused) els.videoPlayer.play().catch(() => {});
    else els.videoPlayer.pause();
  }

  function toggleFullscreen() {
    if (document.fullscreenElement || document.webkitFullscreenElement) {
      (document.exitFullscreen || document.webkitExitFullscreen).call(document);
    } else if (els.videoContainer.requestFullscreen) {
      els.videoContainer.requestFullscreen().catch(() => {
        if (els.videoPlayer.webkitEnterFullscreen) els.videoPlayer.webkitEnterFullscreen();
      });
    } else if (els.videoPlayer.webkitEnterFullscreen) {
      els.videoPlayer.webkitEnterFullscreen();
    }
  }

  function flashControlsVisible() {
    els.videoContainer.classList.add("controls-visible");
    clearTimeout(state.controlsHideTimer);
    state.controlsHideTimer = setTimeout(() => {
      if (!els.videoPlayer.paused) {
        els.videoContainer.classList.remove("controls-visible");
      }
    }, 2800);
  }

  function startUpNextCountdown(nextLec) {
    if (!state.autoplay) return;
    cancelUpNext();
    state.upNextRemaining = 5;
    els.upNextCountdown.textContent = "5";
    els.upNextTitle.textContent = `${nextLec.global_index}. ${nextLec.title}`;
    els.upNextOverlay.classList.remove("hidden");

    state.upNextTimer = setInterval(() => {
      state.upNextRemaining -= 1;
      els.upNextCountdown.textContent = String(state.upNextRemaining);
      if (state.upNextRemaining <= 0) {
        cancelUpNext();
        selectLecture(nextLec.id, { autoplay: true });
      }
    }, 1000);
  }

  /* ---------------- Wire All Event Listeners ---------------- */

  function bindEvents() {
    els.btnLibrary.addEventListener("click", showLibraryView);
    els.btnTopChooseFolder.addEventListener("click", triggerPickFolder);
    els.btnLibraryChooseFolder.addEventListener("click", triggerPickFolder);
    els.btnThemeToggle.addEventListener("click", () =>
      applyTheme(state.theme === "dark" ? "light" : "dark")
    );
    els.btnToggleSidebar.addEventListener("click", () => applyTheaterMode(!state.theaterMode));
    els.btnCloseSidebar.addEventListener("click", () => applyTheaterMode(true));
    els.btnTheater.addEventListener("click", () => applyTheaterMode(!state.theaterMode));

    els.btnProgressSummary.addEventListener("click", () => {
      // Jump toOverview tab or next incomplete lecture
      switchTab("overview");
    });

    els.btnQuickSearch.addEventListener("click", () => {
      if (!els.libraryView.classList.contains("hidden") && state.courses[0]) {
        openCourse(state.courses[0].id).then(() => {
          switchTab("search");
          els.courseSearchInput.focus();
        });
        return;
      }
      switchTab("search");
      els.courseSearchInput.focus();
    });

    els.btnRescanCourses.addEventListener("click", async () => {
      els.btnRescanCourses.disabled = true;
      els.btnRescanCourses.textContent = "Scanning...";
      try {
        const res = await apiPost("/api/rescan", {});
        state.courses = res.courses || [];
        renderLibraryCards();
        showToast("Folder rescanned!");
      } finally {
        els.btnRescanCourses.disabled = false;
        els.btnRescanCourses.textContent = "Rescan Folder";
      }
    });

    els.btnCopyLanUrl.addEventListener("click", () => {
      const txt = els.lanUrlCode.textContent;
      copyTextSafe(txt);
      showToast("Copied LAN URL");
    });

    // Tabs
    document.querySelectorAll(".tab-btn").forEach((btn) => {
      btn.addEventListener("click", () => switchTab(btn.dataset.tab));
    });

    // Autoplay toggle
    els.chkAutoplay.checked = state.autoplay;
    els.chkAutoplay.addEventListener("change", () => {
      state.autoplay = els.chkAutoplay.checked;
      localStorage.setItem("cd_autoplay", state.autoplay ? "1" : "0");
    });

    // Video events
    els.videoPlayer.addEventListener("play", () => {
      updatePlayIcons();
      setKeepScreenOn(true);
    });
    els.videoPlayer.addEventListener("pause", () => {
      updatePlayIcons();
      setKeepScreenOn(false);
      flushProgress(false);
    });

    els.videoPlayer.addEventListener("timeupdate", () => {
      updateTimelineUI();
      const cur = els.videoPlayer.currentTime || 0;
      const dur = els.videoPlayer.duration || 0;
      syncTranscriptHighlight(cur);

      // Auto-mark completed at 90% watched
      if (dur > 10 && cur / dur >= 0.9 && state.currentLectureId) {
        const lec = state.lectureMap.get(state.currentLectureId);
        if (lec && !lec.completed) {
          setLectureCompleted(lec.id, true);
        }
      }

      if (Date.now() - state.lastProgressSentAt > 5000) {
        flushProgress(false);
      }
    });

    els.videoPlayer.addEventListener("ended", () => {
      setKeepScreenOn(false);
      if (!state.currentLectureId) return;
      const lec = state.lectureMap.get(state.currentLectureId);
      if (lec && !lec.completed) setLectureCompleted(lec.id, true);
      const { next } = getAdjacentLectures(state.currentLectureId);
      if (next) startUpNextCountdown(next);
    });

    // Video Tap / Click / Double-tap mobile seek
    let lastTapTime = 0;
    els.videoPlayer.addEventListener("touchend", (e) => {
      const now = Date.now();
      const rect = els.videoPlayer.getBoundingClientRect();
      const touchX = e.changedTouches[0]?.clientX - rect.left;
      if (now - lastTapTime < 280 && rect.width > 0) {
        e.preventDefault();
        if (touchX < rect.width * 0.35) skipBy(-10);
        else if (touchX > rect.width * 0.65) skipBy(10);
        else toggleFullscreen();
        lastTapTime = 0;
        return;
      }
      lastTapTime = now;
      flashControlsVisible();
    });

    els.videoPlayer.addEventListener("click", (e) => {
      // On touch devices touchend handles controls; on mouse toggle play/pause
      if (e.pointerType === "touch") return;
      togglePlayPause();
    });

    els.videoPlayer.addEventListener("dblclick", () => toggleFullscreen());
    els.videoContainer.addEventListener("mousemove", flashControlsVisible);

    // Control buttons
    els.btnPlayPause.addEventListener("click", togglePlayPause);
    els.btnRewind.addEventListener("click", () => skipBy(-10));
    els.btnForward.addEventListener("click", () => skipBy(10));

    els.timelineSlider.addEventListener("input", () => {
      const dur = els.videoPlayer.duration || 0;
      if (dur > 0) {
        const target = (Number(els.timelineSlider.value) / 1000) * dur;
        els.videoPlayer.currentTime = target;
        updateTimelineUI();
      }
    });

    els.timelineContainer.addEventListener("mousemove", (e) => {
      const dur = els.videoPlayer.duration || 0;
      if (dur <= 0) return;
      const rect = els.timelineContainer.getBoundingClientRect();
      const ratio = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
      els.timelineTooltip.textContent = formatClock(ratio * dur);
      els.timelineTooltip.style.left = `${ratio * 100}%`;
      els.timelineTooltip.classList.remove("hidden");
    });

    els.timelineContainer.addEventListener("mouseleave", () => {
      els.timelineTooltip.classList.add("hidden");
    });

    els.btnMute.addEventListener("click", () => {
      els.videoPlayer.muted = !els.videoPlayer.muted;
      els.iconVolOn.classList.toggle("hidden", els.videoPlayer.muted);
      els.iconVolOff.classList.toggle("hidden", !els.videoPlayer.muted);
    });

    els.volumeSlider.addEventListener("input", () => {
      els.videoPlayer.volume = Number(els.volumeSlider.value);
      els.videoPlayer.muted = els.videoPlayer.volume === 0;
      els.iconVolOn.classList.toggle("hidden", els.videoPlayer.muted);
      els.iconVolOff.classList.toggle("hidden", !els.videoPlayer.muted);
    });

    // Menus (Speed & Subtitles)
    els.btnSpeed.addEventListener("click", (e) => {
      e.stopPropagation();
      els.subsMenu.classList.add("hidden");
      els.speedMenu.classList.toggle("hidden");
    });

    els.speedMenu.querySelectorAll("[data-rate]").forEach((btn) => {
      btn.addEventListener("click", (e) => {
        e.stopPropagation();
        updateSpeedUI(Number(btn.dataset.rate));
        els.speedMenu.classList.add("hidden");
        saveCoursePrefs();
      });
    });

    els.btnSubtitles.addEventListener("click", (e) => {
      e.stopPropagation();
      els.speedMenu.classList.add("hidden");
      els.subsMenu.classList.toggle("hidden");
    });

    document.addEventListener("click", () => {
      els.speedMenu.classList.add("hidden");
      els.subsMenu.classList.add("hidden");
    });

    els.btnOpenTranscript.addEventListener("click", () => switchTab("transcript"));
    els.btnPip.addEventListener("click", () => {
      if (document.pictureInPictureElement) document.exitPictureInPicture().catch(() => {});
      else if (els.videoPlayer.requestPictureInPicture) els.videoPlayer.requestPictureInPicture().catch(() => {});
    });
    els.btnFullscreen.addEventListener("click", toggleFullscreen);

    // Quick Note button
    const openNoteComposerAtCurrentTime = () => {
      const ts = els.videoPlayer.currentTime || 0;
      els.videoPlayer.pause();
      state.draftNoteTimestamp = ts;
      els.noteTimestampPreview.textContent = formatClock(ts);
      switchTab("notes");
      els.noteInput.focus();
    };
    els.btnQuickNote.addEventListener("click", openNoteComposerAtCurrentTime);

    // Stage Next / Prev & UpNext
    els.btnStagePrev.addEventListener("click", () => {
      const { prev } = getAdjacentLectures(state.currentLectureId);
      if (prev) selectLecture(prev.id, { autoplay: true });
    });
    els.btnStageNext.addEventListener("click", () => {
      const { next } = getAdjacentLectures(state.currentLectureId);
      if (next) selectLecture(next.id, { autoplay: true });
    });
    els.btnUpNextPlayNow.addEventListener("click", () => {
      const { next } = getAdjacentLectures(state.currentLectureId);
      cancelUpNext();
      if (next) selectLecture(next.id, { autoplay: true });
    });
    els.btnUpNextCancel.addEventListener("click", cancelUpNext);

    // Article complete
    els.btnArticleComplete.addEventListener("click", async () => {
      if (!state.currentLectureId) return;
      await setLectureCompleted(state.currentLectureId, true);
      const { next } = getAdjacentLectures(state.currentLectureId);
      if (next) selectLecture(next.id, { autoplay: true });
    });

    // Strip Bookmark & Complete buttons
    els.btnToggleComplete.addEventListener("click", () => {
      if (!state.currentLectureId) return;
      const lec = state.lectureMap.get(state.currentLectureId);
      if (lec) setLectureCompleted(lec.id, !lec.completed);
    });

    els.btnBookmarkLecture.addEventListener("click", async () => {
      if (!state.course || !state.currentLectureId) return;
      const lec = state.lectureMap.get(state.currentLectureId);
      if (!lec) return;
      const res = await apiPost("/api/bookmark", {
        course_id: state.course.id,
        lecture_id: lec.id,
      });
      lec.bookmarked = res.bookmarked;
      syncStripButtons(lec);
      renderCurriculum();
      renderBookmarks();
      showToast(lec.bookmarked ? "Lecture bookmarked" : "Bookmark removed");
    });

    // Transcript filter
    els.transcriptFilterInput.addEventListener("input", renderTranscriptCues);

    // Notes
    els.notesScopeSelect.addEventListener("change", loadNotes);
    els.btnSaveNote.addEventListener("click", saveCurrentNote);
    els.btnCancelNoteEdit.addEventListener("click", resetNoteComposer);
    els.noteInput.addEventListener("focus", () => {
      if (!state.editingNoteId && state.draftNoteTimestamp === null) {
        state.draftNoteTimestamp = els.videoPlayer.currentTime || 0;
        els.noteTimestampPreview.textContent = formatClock(state.draftNoteTimestamp);
      }
    });
    els.noteInput.addEventListener("keydown", (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
        e.preventDefault();
        saveCurrentNote();
      }
    });

    // Search
    els.btnRunSearch.addEventListener("click", runCourseSearch);
    els.courseSearchInput.addEventListener("keydown", (e) => {
      if (e.key === "Enter") runCourseSearch();
    });

    // Modal
    els.btnModalClose.addEventListener("click", closeModal);
    els.previewModal.addEventListener("click", (e) => {
      if (e.target === els.previewModal) closeModal();
    });
    els.btnModalCopy.addEventListener("click", () => {
      if (state.modalCopyText) {
        copyTextSafe(state.modalCopyText);
        showToast("Copied to clipboard!");
      }
    });

    // Web Folder Picker Modal
    if (els.folderPickerModal) {
      els.btnFolderModalClose.addEventListener("click", closeWebFolderPicker);
      els.btnFolderCancel.addEventListener("click", closeWebFolderPicker);
      els.folderPickerModal.addEventListener("click", (e) => {
        if (e.target === els.folderPickerModal) closeWebFolderPicker();
      });
      els.btnFolderUp.addEventListener("click", () => {
        if (state.pickerParentPath) browseWebFolder(state.pickerParentPath);
      });
      els.btnFolderGo.addEventListener("click", () => {
        browseWebFolder(els.folderPathInput.value);
      });
      els.folderPathInput.addEventListener("keydown", (e) => {
        if (e.key === "Enter") {
          e.preventDefault();
          browseWebFolder(els.folderPathInput.value);
        } else if (e.key === "Escape") {
          closeWebFolderPicker();
        }
      });
      els.btnFolderConfirm.addEventListener("click", () => {
        const chosen = els.folderPathInput.value.trim() || state.pickerCurrentPath;
        selectWebFolder(chosen);
      });
      els.btnNativeFolderPick.addEventListener("click", triggerNativeDesktopPicker);
    }

    // Intercept downloads & external links inside Android WebView
    document.addEventListener("click", (e) => {
      if (!state.isAndroidApp) return;
      const anchor = e.target?.closest?.("a");
      if (!anchor) return;
      const href = anchor.getAttribute("href") || "";
      if (anchor.hasAttribute("download") && href && href !== "#") {
        e.preventDefault();
        const fname = anchor.getAttribute("download") || els.modalTitle.textContent || "download";
        triggerDownload(href, fname);
        return;
      }
      if (/^https?:\/\//i.test(href) && anchor.target === "_blank") {
        e.preventDefault();
        window.AndroidBridge?.openExternalUrl?.(href);
      }
    });

    // Global Keyboard Shortcuts (Windows / Desktop friendly)
    document.addEventListener("keydown", (e) => {
      const tag = (e.target?.tagName || "").toLowerCase();
      if (tag === "input" || tag === "textarea" || tag === "select" || e.target?.isContentEditable) {
        if (e.key === "Escape") e.target.blur();
        return;
      }
      if (!els.previewModal.classList.contains("hidden")) {
        if (e.key === "Escape") closeModal();
        return;
      }
      if (els.folderPickerModal && !els.folderPickerModal.classList.contains("hidden")) {
        if (e.key === "Escape") closeWebFolderPicker();
        return;
      }
      if (!els.libraryView.classList.contains("hidden")) return;

      switch (e.key) {
        case " ":
        case "k":
        case "K":
          e.preventDefault();
          togglePlayPause();
          break;
        case "ArrowLeft":
        case "j":
        case "J":
          e.preventDefault();
          skipBy(-10);
          break;
        case "ArrowRight":
        case "l":
        case "L":
          e.preventDefault();
          skipBy(10);
          break;
        case "f":
        case "F":
          e.preventDefault();
          toggleFullscreen();
          break;
        case "t":
        case "T":
          e.preventDefault();
          applyTheaterMode(!state.theaterMode);
          break;
        case "m":
        case "M":
          e.preventDefault();
          els.btnMute.click();
          break;
        case "c":
        case "C": {
          e.preventDefault();
          const lec = state.lectureMap.get(state.currentLectureId);
          if (!lec?.subtitles?.length) break;
          if (state.subtitleLang === "off") {
            const preferred =
              lec.subtitles.find((s) => s.lang === state.lastEnabledSubtitleLang) ||
              lec.subtitles[0];
            setSubtitleLang(preferred.lang, lec.subtitles, true);
          } else {
            setSubtitleLang("off", lec.subtitles, true);
          }
          break;
        }
        case "n":
        case "N":
          e.preventDefault();
          openNoteComposerAtCurrentTime();
          break;
        case "/":
          e.preventDefault();
          switchTab("search");
          els.courseSearchInput.focus();
          break;
      }
    });

    // Save exact timestamp when switching apps on phone or closing tab on Windows
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "hidden") flushProgress(true);
    });
    window.addEventListener("pagehide", () => flushProgress(true));
  }

  /* ---------------- Android Native Callbacks ---------------- */

  window.onAndroidScanStart = (folderLabel) => {
    els.scanningTitle.textContent = folderLabel
      ? `Indexing "${folderLabel}"...`
      : "Indexing course folder...";
    els.scanningOverlay.classList.remove("hidden");
  };

  window.onAndroidFolderSelected = async () => {
    try {
      els.scanningOverlay.classList.add("hidden");
      await loadCatalog(true);
      showToast(
        state.courses.length
          ? `Loaded ${state.courses.length} course${state.courses.length > 1 ? "s" : ""}`
          : "Folder scanned"
      );
    } catch (err) {
      els.scanningOverlay.classList.add("hidden");
      showToast("Failed to load folder");
    }
  };

  window.onAndroidScanError = (msg) => {
    els.scanningOverlay.classList.add("hidden");
    showToast(msg || "Unable to read selected folder");
  };

  window.handleAndroidBack = () => {
    if (!els.previewModal.classList.contains("hidden")) {
      closeModal();
      return "handled";
    }
    if (!els.speedMenu.classList.contains("hidden") || !els.subsMenu.classList.contains("hidden")) {
      els.speedMenu.classList.add("hidden");
      els.subsMenu.classList.add("hidden");
      return "handled";
    }
    if (els.libraryView.classList.contains("hidden") && state.courses.length > 0) {
      showLibraryView();
      return "handled";
    }
    return "exit";
  };

  /* ---------------- Boot ---------------- */

  applyTheme(state.theme);
  applyTheaterMode(state.theaterMode);
  switchTab(state.activeTab);
  bindEvents();
  loadCatalog(true).catch((err) => {
    console.error(err);
    showToast("Failed to connect to local server.");
  });
})();
