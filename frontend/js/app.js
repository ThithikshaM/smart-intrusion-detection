(() => {
  const CFG = window.APP_CONFIG;
  const STORAGE_KEY = "sids_backend_url";
  const LOCAL_HOSTS = ["localhost", "127.0.0.1", "0.0.0.0", "[::1]", "::1"];

  const state = {
    backendUrl: resolveInitialBackendUrl(),
    currentPage: 0,
    pageSize: 15,
    totalPages: 1,
    search: "",
    startDate: "",
    endDate: "",
    lastSeenEventId: null,
    acknowledgedEventId: null,
    cachedEvents: [],
    refreshing: false,
    hasConnected: false
  };

  let wakeNoticeTimer = null;

  function resolveInitialBackendUrl() {
    const params = new URLSearchParams(window.location.search);
    const paramUrl = params.get("api");
    if (paramUrl) {
      const cleaned = cleanUrl(paramUrl);
      if (isAllowedOverride(cleaned)) {
        localStorage.setItem(STORAGE_KEY, cleaned);
        return cleaned;
      }
    }
    const saved = localStorage.getItem(STORAGE_KEY);
    if (saved) {
      const cleaned = cleanUrl(saved);
      if (isAllowedOverride(cleaned)) {
        return cleaned;
      }
      // Purge stale localhost overrides saved on a deployed page.
      localStorage.removeItem(STORAGE_KEY);
    }
    return cleanUrl(CFG.DEFAULT_BACKEND_URL);
  }

  function isLocalDevHost() {
    return LOCAL_HOSTS.includes(window.location.hostname);
  }

  function isLocalBackendUrl(url) {
    try {
      return LOCAL_HOSTS.includes(new URL(url).hostname);
    } catch (err) {
      return false;
    }
  }

  // A localhost backend is only valid while the dashboard itself runs locally.
  function isAllowedOverride(url) {
    return isLocalDevHost() || !isLocalBackendUrl(url);
  }

  function cleanUrl(url) {
    return (url || "").trim().replace(/\/+$/, "");
  }

  // DOM Elements
  const sidebar = document.getElementById("sidebar");
  const sidebarBackdrop = document.getElementById("sidebarBackdrop");
  const menuToggleBtn = document.getElementById("menuToggleBtn");
  const navItems = document.querySelectorAll(".nav-item");
  const sections = document.querySelectorAll(".view-section");

  const backendStatusBadge = document.getElementById("backendStatusBadge");
  const backendStatusText = document.getElementById("backendStatusText");
  const lastSyncTime = document.getElementById("lastSyncTime");
  const backendErrorBanner = document.getElementById("backendErrorBanner");
  const backendErrorText = document.getElementById("backendErrorText");

  const backendUrlInput = document.getElementById("backendUrlInput");
  const backendConfigForm = document.getElementById("backendConfigForm");
  const resetBackendUrlBtn = document.getElementById("resetBackendUrlBtn");

  const filterForm = document.getElementById("filterForm");
  const searchInput = document.getElementById("searchInput");
  const startDateInput = document.getElementById("startDateInput");
  const endDateInput = document.getElementById("endDateInput");
  const resetFiltersBtn = document.getElementById("resetFiltersBtn");
  const exportCsvBtn = document.getElementById("exportCsvBtn");
  const prevPageBtn = document.getElementById("prevPageBtn");
  const nextPageBtn = document.getElementById("nextPageBtn");
  const ackAlertBtn = document.getElementById("ackAlertBtn");

  // Navigation
  function switchSection(sectionName) {
    navItems.forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.section === sectionName);
    });
    sections.forEach((sec) => {
      sec.classList.toggle("active", sec.id === `section-${sectionName}`);
    });
    closeMobileSidebar();
  }

  function closeMobileSidebar() {
    sidebar.classList.remove("open");
    sidebarBackdrop.classList.remove("open");
  }

  navItems.forEach((btn) => {
    btn.addEventListener("click", () => switchSection(btn.dataset.section));
  });

  menuToggleBtn.addEventListener("click", () => {
    sidebar.classList.toggle("open");
    sidebarBackdrop.classList.toggle("open");
  });

  sidebarBackdrop.addEventListener("click", closeMobileSidebar);

  // Formatting Helpers
  function formatDateParts(isoString) {
    if (!isoString) return { date: "--", time: "--", full: "--" };
    const d = new Date(isoString);
    if (Number.isNaN(d.getTime())) return { date: "--", time: "--", full: "--" };
    const date = d.toLocaleDateString(undefined, { year: "numeric", month: "short", day: "2-digit" });
    const time = d.toLocaleTimeString(undefined, { hour: "2-digit", minute: "2-digit", second: "2-digit" });
    return { date, time, full: `${date} ${time}` };
  }

  function escapeHtml(str) {
    return String(str ?? "")
      .replaceAll("&", "&amp;")
      .replaceAll("<", "&lt;")
      .replaceAll(">", "&gt;")
      .replaceAll('"', "&quot;");
  }

  function setSensorPill(el, text, state) {
    el.textContent = text;
    el.className = `status-pill ${state}`;
  }

  function applySensorStates(deviceOnline, vibrationActive, ultrasonicActive, distanceCm) {
    const vibPill = document.getElementById("sensorVibrationPill");
    const usPill = document.getElementById("sensorUltrasonicPill");
    const usDistance = document.getElementById("sensorUltrasonicDistance");

    if (!deviceOnline) {
      setSensorPill(vibPill, "N/A", "unknown");
      setSensorPill(usPill, "N/A", "unknown");
    } else {
      setSensorPill(vibPill, vibrationActive ? "TRIGGERED" : "NORMAL", vibrationActive ? "offline" : "online");
      setSensorPill(usPill, ultrasonicActive ? "DETECTED" : "CLEAR", ultrasonicActive ? "offline" : "online");
    }

    usDistance.textContent = distanceCm != null ? `${distanceCm} cm` : "--";
  }

  // API Helpers
  async function apiGet(path, timeoutMs = 15000) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const response = await fetch(`${state.backendUrl}${path}`, {
        headers: { Accept: "application/json" },
        cache: "no-store",
        signal: controller.signal
      });
      if (response.status === 204) {
        return null;
      }
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      return response.json();
    } catch (err) {
      if (err.name === "AbortError") {
        throw new Error(`request timed out after ${Math.round(timeoutMs / 1000)}s`);
      }
      throw err;
    } finally {
      clearTimeout(timer);
    }
  }

  function setBackendConnecting(message) {
    backendStatusBadge.classList.remove("connecting", "online", "offline");
    backendStatusBadge.classList.add("connecting");
    backendStatusText.textContent = message;
  }

  function setBackendConnected(isConnected, errorMessage = "") {
    backendStatusBadge.classList.remove("connecting", "online", "offline");
    if (isConnected) {
      backendStatusBadge.classList.add("online");
      backendStatusText.textContent = "Backend Connected";
      backendErrorBanner.classList.add("hidden");
      lastSyncTime.textContent = new Date().toLocaleTimeString();
    } else {
      backendStatusBadge.classList.add("offline");
      backendStatusText.textContent = "Connection Error";
      backendErrorText.textContent = errorMessage || "Unable to reach Spring Boot REST API.";
      backendErrorBanner.classList.remove("hidden");
    }
  }

  // Render Functions
  function renderStats(stats) {
    document.getElementById("statTotalAlerts").textContent = stats.totalVibrationAlerts ?? 0;
    document.getElementById("statUltrasonicAlerts").textContent = stats.totalUltrasonicAlerts ?? 0;
    document.getElementById("statTodaysAlerts").textContent = stats.todaysAlerts ?? 0;
    document.getElementById("statTotalStored").textContent = stats.totalStoredEvents ?? 0;

    const lastUltrasonic = formatDateParts(stats.lastDetectedUltrasonic);
    document.getElementById("statLastUltrasonic").textContent = stats.lastDetectedUltrasonic
      ? `Last: ${lastUltrasonic.date} ${lastUltrasonic.time}`
      : "No ultrasonic events yet";

    applySensorStates(
      Boolean(stats.deviceOnline),
      Boolean(stats.vibrationActive),
      Boolean(stats.ultrasonicActive),
      stats.distanceCm
    );

    const statusEl = document.getElementById("statDeviceStatus");
    const statusIcon = document.getElementById("statDeviceIcon");
    const online = Boolean(stats.deviceOnline);
    statusEl.textContent = online ? "ONLINE" : "OFFLINE";
    statusEl.className = `stat-value ${online ? "text-online" : "text-offline"}`;
    statusIcon.className = `stat-icon ${online ? "emerald" : "red"}`;

    const lastVib = formatDateParts(stats.lastDetectedVibration);
    document.getElementById("statLastVibration").textContent = lastVib.time;
    document.getElementById("statLastVibrationDate").textContent =
      stats.lastDetectedVibration ? lastVib.date : "No events recorded yet";

    const overviewBadge = document.getElementById("overviewOnlineBadge");
    overviewBadge.textContent = online ? "ONLINE" : "OFFLINE";
    overviewBadge.className = `status-pill ${online ? "online" : "offline"}`;

    document.getElementById("overviewLastHb").textContent = formatDateParts(stats.lastHeartbeat).full;
    document.getElementById("overviewLastComm").textContent = formatDateParts(stats.lastCommunication).full;
  }

  function renderDeviceStatus(dev) {
    const online = Boolean(dev.online);
    const badge = document.getElementById("deviceSectionBadge");
    badge.textContent = online ? "ONLINE" : "OFFLINE";
    badge.className = `status-pill ${online ? "online" : "offline"}`;

    document.getElementById("devDeviceId").textContent = dev.deviceId || CFG.DEVICE_ID;
    const connEl = document.getElementById("devConnStatus");
    connEl.textContent = online ? "ONLINE" : "OFFLINE";
    connEl.style.color = online ? "var(--green)" : "var(--red)";

    const vibStateEl = document.getElementById("devVibrationState");
    vibStateEl.textContent = online ? (dev.vibrationActive ? "TRIGGERED" : "NORMAL") : "UNKNOWN";
    vibStateEl.style.color = online ? (dev.vibrationActive ? "var(--red)" : "var(--green)") : "var(--text-muted)";

    const usStateEl = document.getElementById("devUltrasonicState");
    usStateEl.textContent = online ? (dev.ultrasonicActive ? "DETECTED" : "CLEAR") : "UNKNOWN";
    usStateEl.style.color = online ? (dev.ultrasonicActive ? "var(--red)" : "var(--green)") : "var(--text-muted)";

    document.getElementById("devUltrasonicDistance").textContent =
      dev.distanceCm != null ? `${dev.distanceCm} cm` : "--";

    document.getElementById("devLastHeartbeat").textContent = formatDateParts(dev.lastHeartbeat).full;
    document.getElementById("devLastVibration").textContent = formatDateParts(dev.lastVibration).full;
    document.getElementById("devLastComm").textContent = formatDateParts(dev.lastCommunication).full;
    document.getElementById("devThresholds").textContent =
      `${dev.heartbeatIntervalSeconds ?? 15}s / ${dev.offlineThresholdSeconds ?? 45}s`;
  }

  function renderLatestAlert(latestEvent, deviceStatus = {}) {
    const overviewBox = document.getElementById("overviewAlertBox");
    const overviewTitle = document.getElementById("overviewAlertTitle");
    const overviewDesc = document.getElementById("overviewAlertDesc");
    const overviewMeta = document.getElementById("overviewAlertMeta");

    const livePanel = document.getElementById("liveAlertPanel");
    const liveTitle = document.getElementById("liveAlertTitle");
    const liveMessage = document.getElementById("liveAlertMessage");
    const liveGrid = document.getElementById("liveAlertDetailsGrid");
    const navDot = document.getElementById("navAlertDot");

    const liveVibration = Boolean(deviceStatus.online && deviceStatus.vibrationActive);
    const liveUltrasonic = Boolean(deviceStatus.online && deviceStatus.ultrasonicActive);

    if (liveVibration || liveUltrasonic) {
      renderActiveSensorState(liveVibration, liveUltrasonic, deviceStatus);
      if (latestEvent?.id != null) state.lastSeenEventId = latestEvent.id;
      return;
    }

    // An online device reporting both sensors clear is authoritative;
    // do not keep showing a stale alert just because the event is recent.
    if (deviceStatus.online) {
      if (latestEvent?.id != null) state.lastSeenEventId = latestEvent.id;
      setNormalState(latestEvent);
      return;
    }

    if (!latestEvent) {
      setNormalState();
      return;
    }

    const eventMs = new Date(latestEvent.eventTimestamp).getTime();
    const isRecent = !Number.isNaN(eventMs) && (Date.now() - eventMs) <= CFG.ACTIVE_ALERT_WINDOW_MS;
    const isAcknowledged = state.acknowledgedEventId === latestEvent.id;
    const isNewInSession = state.lastSeenEventId !== null && latestEvent.id !== state.lastSeenEventId;

    if (isNewInSession) {
      state.acknowledgedEventId = null;
    }
    state.lastSeenEventId = latestEvent.id;

    if (isRecent && !isAcknowledged) {
      const parts = formatDateParts(latestEvent.eventTimestamp);
      const isUltrasonic = /ULTRASONIC|HC-SR04/i.test(`${latestEvent.event || ""} ${latestEvent.sensor || ""}`);
      const alertTitle = isUltrasonic ? "ULTRASONIC INTRUSION DETECTED!" : "VIBRATION DETECTED!";

      overviewBox.className = "alert-hero intrusion";
      overviewTitle.textContent = alertTitle;
      overviewDesc.textContent = latestEvent.message ||
        (isUltrasonic ? "Ultrasonic proximity intrusion detected" : "Intrusion vibration detected");
      overviewMeta.textContent = `${latestEvent.deviceId} • ${latestEvent.sensor} • ${parts.full}`;

      livePanel.className = "alert-hero large intrusion";
      liveTitle.textContent = alertTitle;
      liveMessage.textContent = isUltrasonic
        ? "Active ultrasonic proximity intrusion received from ESP32-S3 hardware."
        : "Active intrusion alert received from ESP32-S3 hardware.";
      liveGrid.classList.remove("hidden");
      ackAlertBtn.classList.remove("hidden");
      navDot.classList.remove("hidden");

      document.getElementById("liveDetailDate").textContent = parts.date;
      document.getElementById("liveDetailTime").textContent = parts.time;
      document.getElementById("liveDetailSensor").textContent = latestEvent.sensor;
      document.getElementById("liveDetailDevice").textContent = latestEvent.deviceId;
      document.getElementById("liveDetailDesc").textContent = latestEvent.message;
      document.getElementById("liveDetailStatus").textContent = latestEvent.status || "RECORDED";
    } else {
      setNormalState(latestEvent);
    }

    function renderActiveSensorState(vibrationActive, ultrasonicActive, dev) {
      const sensorLabel = [
        vibrationActive ? CFG.SENSOR_NAME : null,
        ultrasonicActive ? CFG.ULTRASONIC_SENSOR_NAME : null
      ].filter(Boolean).join(" + ");
      const alertTitle = vibrationActive && ultrasonicActive
        ? "VIBRATION + ULTRASONIC DETECTED!"
        : ultrasonicActive
          ? "ULTRASONIC INTRUSION DETECTED!"
          : "VIBRATION DETECTED!";
      const message = vibrationActive && ultrasonicActive
        ? `Vibration and ultrasonic proximity intrusion active on ${CFG.DEVICE_ID}.`
        : ultrasonicActive
          ? `Ultrasonic proximity detected${dev.distanceCm != null ? ` at ${dev.distanceCm} cm` : ""} by ${CFG.DEVICE_ID}.`
          : `Vibration detected by ${CFG.DEVICE_ID}.`;
      const parts = formatDateParts(dev.lastHeartbeat || new Date().toISOString());

      overviewBox.className = "alert-hero intrusion";
      overviewTitle.textContent = alertTitle;
      overviewDesc.textContent = message;
      overviewMeta.textContent = `${dev.deviceId || CFG.DEVICE_ID} • ${sensorLabel} • live at ${parts.full}`;

      livePanel.className = "alert-hero large intrusion";
      liveTitle.textContent = alertTitle;
      liveMessage.textContent =
        `${message} Sensor state is reported by hardware heartbeats and clears automatically when detection stops.`;
      liveGrid.classList.remove("hidden");
      ackAlertBtn.classList.add("hidden");
      navDot.classList.remove("hidden");

      document.getElementById("liveDetailDate").textContent = parts.date;
      document.getElementById("liveDetailTime").textContent = parts.time;
      document.getElementById("liveDetailSensor").textContent =
        `${sensorLabel}${ultrasonicActive && dev.distanceCm != null ? ` (${dev.distanceCm} cm)` : ""}`;
      document.getElementById("liveDetailDevice").textContent = dev.deviceId || CFG.DEVICE_ID;
      document.getElementById("liveDetailDesc").textContent = message;
      document.getElementById("liveDetailStatus").textContent = "ACTIVE";
    }

    function setNormalState(lastEvt = null) {
      overviewBox.className = "alert-hero normal";
      overviewTitle.textContent = "SYSTEM NORMAL – NO ACTIVE INTRUSION.";
      overviewDesc.textContent =
        `Continuous monitoring active on ${CFG.DEVICE_ID} (${CFG.SENSOR_NAME} + ${CFG.ULTRASONIC_SENSOR_NAME}).`;
      overviewMeta.textContent = lastEvt
        ? `Last recorded event: #${lastEvt.id} at ${formatDateParts(lastEvt.eventTimestamp).full}`
        : "No intrusion events recorded yet.";

      livePanel.className = "alert-hero large normal";
      liveTitle.textContent = "SYSTEM NORMAL – NO ACTIVE INTRUSION.";
      liveMessage.textContent =
        "No active vibration or ultrasonic intrusion detected. All alerts are sourced directly from physical ESP32-S3 hardware telemetry.";
      liveGrid.classList.add("hidden");
      ackAlertBtn.classList.add("hidden");
      navDot.classList.add("hidden");
    }
  }

  function renderEventsTable(paged) {
    const tbody = document.getElementById("eventsTableBody");
    const items = paged?.content || [];
    state.cachedEvents = items;
    state.totalPages = Math.max(paged?.totalPages || 1, 1);

    if (items.length === 0) {
      tbody.innerHTML = `<tr><td colspan="7" class="empty-cell">No events match the current criteria.</td></tr>`;
    } else {
      tbody.innerHTML = items.map((evt) => {
        const parts = formatDateParts(evt.eventTimestamp);
        return `
          <tr>
            <td class="mono">#${escapeHtml(evt.id)}</td>
            <td class="mono">${escapeHtml(evt.deviceId)}</td>
            <td class="mono">${escapeHtml(evt.sensor)}</td>
            <td><span class="event-badge">${escapeHtml(evt.event)}</span></td>
            <td>${escapeHtml(parts.date)}</td>
            <td class="mono">${escapeHtml(parts.time)}</td>
            <td><span class="status-tag">${escapeHtml(evt.status || "RECORDED")}</span></td>
          </tr>
        `;
      }).join("");
    }

    document.getElementById("paginationInfo").textContent =
      `Showing ${items.length} of ${paged?.totalElements ?? 0} total events`;
    document.getElementById("pageIndicator").textContent =
      `Page ${(paged?.page ?? 0) + 1} of ${state.totalPages}`;
    prevPageBtn.disabled = !paged?.hasPrevious;
    nextPageBtn.disabled = !paged?.hasNext;
  }

  function renderEventsError(message) {
    const tbody = document.getElementById("eventsTableBody");
    tbody.innerHTML = `
      <tr>
        <td colspan="7" class="empty-cell error-cell">
          Unable to load events: ${escapeHtml(message)}.
          <button type="button" class="btn btn-ghost btn-sm" data-action="retry">Retry now</button>
        </td>
      </tr>
    `;
  }

  // Polling Loop
  async function refreshAll() {
    // Never stack polls: a slow cold start would otherwise queue dozens of requests.
    if (state.refreshing) {
      return;
    }
    state.refreshing = true;

    const firstLoad = !state.hasConnected;
    const timeoutMs = firstLoad ? 75000 : 15000;

    if (firstLoad) {
      setBackendConnecting("Connecting...");
      clearTimeout(wakeNoticeTimer);
      wakeNoticeTimer = setTimeout(() => {
        if (!state.hasConnected) {
          setBackendConnecting("Waking backend... (free tier may take ~60s)");
        }
      }, 6000);
    }

    try {
      const query = new URLSearchParams({
        page: String(state.currentPage),
        size: String(state.pageSize)
      });
      if (state.search) query.set("search", state.search);
      if (state.startDate) query.set("startDate", state.startDate);
      if (state.endDate) query.set("endDate", state.endDate);

      const [stats, deviceStatus, latestEvent, pagedEvents] = await Promise.all([
        apiGet("/api/dashboard/stats", timeoutMs),
        apiGet("/api/device/status", timeoutMs),
        apiGet("/api/events/latest", timeoutMs),
        apiGet(`/api/events?${query.toString()}`, timeoutMs)
      ]);

      state.hasConnected = true;
      renderStats(stats);
      renderDeviceStatus(deviceStatus);
      renderLatestAlert(latestEvent, deviceStatus);
      renderEventsTable(pagedEvents);
      setBackendConnected(true);
    } catch (err) {
      const hint = firstLoad
        ? " Render free services sleep after 15 minutes; the first request can take up to 60 seconds."
        : "";
      setBackendConnected(false, `Unable to reach ${state.backendUrl} (${err.message}).${hint}`);
      if (state.cachedEvents.length === 0) {
        renderEventsError(err.message);
      }
    } finally {
      clearTimeout(wakeNoticeTimer);
      wakeNoticeTimer = null;
      state.refreshing = false;
    }
  }

  // Event Listeners
  document.getElementById("backendRetryBtn").addEventListener("click", () => refreshAll());

  document.getElementById("eventsTableBody").addEventListener("click", (e) => {
    if (e.target.closest("[data-action='retry']")) {
      refreshAll();
    }
  });

  ackAlertBtn.addEventListener("click", () => {
    if (state.lastSeenEventId !== null) {
      state.acknowledgedEventId = state.lastSeenEventId;
      refreshAll();
    }
  });

  filterForm.addEventListener("submit", (e) => {
    e.preventDefault();
    state.search = searchInput.value.trim();
    state.startDate = startDateInput.value;
    state.endDate = endDateInput.value;
    state.currentPage = 0;
    refreshAll();
  });

  resetFiltersBtn.addEventListener("click", () => {
    searchInput.value = "";
    startDateInput.value = "";
    endDateInput.value = "";
    state.search = "";
    state.startDate = "";
    state.endDate = "";
    state.currentPage = 0;
    refreshAll();
  });

  prevPageBtn.addEventListener("click", () => {
    if (state.currentPage > 0) {
      state.currentPage -= 1;
      refreshAll();
    }
  });

  nextPageBtn.addEventListener("click", () => {
    if (state.currentPage + 1 < state.totalPages) {
      state.currentPage += 1;
      refreshAll();
    }
  });

  exportCsvBtn.addEventListener("click", () => {
    const rows = state.cachedEvents || [];
    if (rows.length === 0) {
      return;
    }
    const header = ["Event ID", "Device ID", "Sensor", "Event Type", "Message", "Timestamp (UTC)", "Status"];
    const csvLines = [
      header.join(","),
      ...rows.map((r) => [
        r.id,
        `"${String(r.deviceId).replaceAll('"', '""')}"`,
        `"${String(r.sensor).replaceAll('"', '""')}"`,
        `"${String(r.event).replaceAll('"', '""')}"`,
        `"${String(r.message).replaceAll('"', '""')}"`,
        `"${String(r.eventTimestamp).replaceAll('"', '""')}"`,
        `"${String(r.status || "RECORDED").replaceAll('"', '""')}"`
      ].join(","))
    ];
    const blob = new Blob([csvLines.join("\n")], { type: "text/csv;charset=utf-8;" });
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = `intrusion-events-${new Date().toISOString().slice(0, 10)}.csv`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
  });

  // Backend Endpoint Configuration
  backendUrlInput.value = state.backendUrl;
  backendConfigForm.addEventListener("submit", (e) => {
    e.preventDefault();
    const nextUrl = cleanUrl(backendUrlInput.value);
    if (!nextUrl) return;
    if (!isAllowedOverride(nextUrl)) {
      backendErrorText.textContent =
        "Localhost backend URLs are only allowed when this dashboard is opened locally. Deployed pages must use the public HTTPS backend URL.";
      backendErrorBanner.classList.remove("hidden");
      return;
    }
    state.backendUrl = nextUrl;
    localStorage.setItem(STORAGE_KEY, nextUrl);
    refreshAll();
  });

  resetBackendUrlBtn.addEventListener("click", () => {
    localStorage.removeItem(STORAGE_KEY);
    state.backendUrl = cleanUrl(CFG.DEFAULT_BACKEND_URL);
    backendUrlInput.value = state.backendUrl;
    refreshAll();
  });

  // Initialize
  refreshAll();
  setInterval(refreshAll, CFG.POLL_INTERVAL_MS);
})();
