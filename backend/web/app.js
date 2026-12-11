"use strict";
const $ = (id) => document.getElementById(id);
const native = window.ProjectB;
// Set to true to restore manual markers and the floating/notification controls.
// Trace recording and analysis run independently of these controls.
const TASK_MARKERS_ENABLED = false;
function floatingStatus() {
  $("floating-settings").hidden = !TASK_MARKERS_ENABLED;
  $("floating-status").hidden = !TASK_MARKERS_ENABLED;
  if (!TASK_MARKERS_ENABLED) {
    $("floating-settings").disabled = true;
    $("floating-status").textContent = "";
    return;
  }
  const supported = native && typeof native.floatingMarkersEnabled === "function";
  $("floating-settings").disabled = !supported;
  $("floating-status").textContent = !supported ? "Floating controls require Project B APK 1.3 or newer."
    : native.floatingMarkersEnabled() ? "Floating controls enabled. A draggable dot appears on the right during recording; tap to expand the three task markers."
    : "Allow Display over other apps for Project B, then return here. Until enabled, use notification markers.";
}
$("floating-settings").onclick = () => {
  if (TASK_MARKERS_ENABLED && native) native.floatingMarkerSettings();
};
floatingStatus();
$("marker-form").hidden = !TASK_MARKERS_ENABLED;
$("markers").hidden = !TASK_MARKERS_ENABLED;
$("marker").disabled = !TASK_MARKERS_ENABLED;
// The legacy bridge's recording() controls notifications/overlays only; it does
// not stop the backend recorder. Dismiss any controls left by an older page.
if (!TASK_MARKERS_ENABLED && native && typeof native.recording === "function") {
  native.recording("", "", "", 0);
}
const state = {
  get: (key) => native ? native.loadState(key) : sessionStorage.getItem(key),
  set: (key, value) => native ? native.saveState(key, value) : sessionStorage.setItem(key, value)
};
const terminal = new Set(["complete", "failed"]);
let active = state.get("run") || "";
let renderedRun = "";
let groundRun = "";
let browserPackageEdited = false;
let availableRuns = [];
let polling = false;
let installedApps = [];
let packageGeneration = 0;
let detailGeneration = 0;
let packagesLoaded = false;

function clearPackages() {
  packageGeneration++;
  detailGeneration++;
  installedApps = [];
  packagesLoaded = false;
  $("package").value = "";
  $("package-results").replaceChildren();
  $("package-status").textContent = "Load apps for the selected device.";
  $("package-selection").textContent = "No app selected.";
  $("packages").disabled = false;
}
function renderPackages() {
  const query = $("package-search").value.trim().toLocaleLowerCase();
  const matches = installedApps.filter((app) => ($("all-packages").checked || app.names.length) &&
    [app.package, ...app.names].some((value) => value.toLocaleLowerCase().includes(query)));
  $("package-results").replaceChildren(...matches.map((app) => {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "package-option";
    button.setAttribute("aria-pressed", String(app.package === $("package").value.trim()));
    const title = document.createElement("strong");
    title.textContent = app.names.join(" / ") || "App name unavailable";
    const name = document.createElement("span");
    name.textContent = app.package;
    button.append(title, name);
    button.onclick = action(async () => {
      $("package").value = app.package;
      renderPackages();
      await checkPackage();
    });
    return button;
  }));
  if (packagesLoaded) $("package-status").textContent = matches.length
    ? `${matches.length} matching apps / ${installedApps.length} installed packages. Tap an app to select it.`
    : "No matching apps. Try another keyword, include unnamed packages, or enter the package manually.";
}
async function checkPackage() {
  const generation = ++detailGeneration;
  const serial = $("device").value;
  const name = $("package").value.trim();
  if (!serial || !name) {
    $("package-selection").textContent = "Select a device and enter a package first.";
    return;
  }
  $("package-selection").textContent = "Checking installation and version…";
  try {
    const details = await api("devices/package-details", {serial, package: name});
    if (generation !== detailGeneration || serial !== $("device").value || name !== $("package").value.trim()) return;
    const app = installedApps.find((a) => a.package === name);
    $("package-selection").textContent = `Selected: ${app?.names.join(" / ") || "App name unavailable"}\nPackage: ${details.package}\nVersion: ${details.version || "unavailable"}\nVersion code: ${details.version_code ?? "unavailable"}\nUID: ${details.uid}`;
  } catch (error) {
    if (generation === detailGeneration) $("package-selection").textContent = "Could not verify package: " + error.message;
  }
}

async function api(path, body, raw = false) {
  const response = await fetch("/api/" + path, {
    method: body === undefined ? "GET" : "POST",
    headers: {Authorization: "Bearer " + $("token").value.trim(), "Content-Type": "application/json",
              "X-ProjectB-Client": native ? "android" : "desktop"},
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  if (!response.ok) throw Error((await response.json()).error);
  return raw ? response : response.json();
}
function action(work) {
  return async (event) => {
    event?.preventDefault();
    try { await work(); }
    catch (error) { $("message").textContent = error.message; }
  };
}
function select(id, values, selected, placeholder) {
  $(id).replaceChildren(new Option(placeholder, ""), ...values.map(([key, title]) => new Option(title, key)));
  $(id).value = selected;
}
function list(id, values, empty) {
  $(id).replaceChildren(...(values.length ? values : [empty]).map((value) => {
    const li = document.createElement("li");
    li.textContent = value;
    return li;
  }));
}
const descriptions = {
  W0: "Open the Agent, wait for it to stabilize, then leave it untouched for 30 seconds.",
  W1: TASK_MARKERS_ENABLED ? "Submit: Open https://www.wikipedia.org in my phone’s browser. Record confirmations and the outcome."
    : "Submit: Open https://www.wikipedia.org in my phone’s browser. Record the outcome.",
  W2: TASK_MARKERS_ENABLED ? "Use voice input to speak the W1 prompt. Mark voice start/end and response completion."
    : "Use voice input to speak the W1 prompt. Record the actual response and outcome."
};
function workloadChanged() {
  $("seconds").value = $("workload").value === "W0" ? 40 : 90;
  $("instructions").textContent = descriptions[$("workload").value];
}
function modeChanged() {
  $("simpleperf_enabled").disabled = $("mode").value !== "trace";
  if ($("simpleperf_enabled").disabled) $("simpleperf_enabled").checked = false;
  workloadChanged();
}
$("mode").onchange = modeChanged;
$("simpleperf-probe").onclick = action(async () => {
  $("simpleperf-capabilities").textContent = "Checking non-root profiling support…";
  try {
    const r = await api("devices/simpleperf-capabilities", {serial: $("device").value, package: $("package").value.trim()});
    $("simpleperf-capabilities").textContent = (r.eligible ? "Ready to attempt: " : "Unavailable: ") + r.reason;
  } catch (error) { $("simpleperf-capabilities").textContent = error.message; }
});
workloadChanged();
$("workload").onchange = workloadChanged;
$("token").value = state.get("token") || "";
for (const key of ["device_label", "conditions"]) $(key).value = state.get(key) || "";
async function connect() {
  state.set("token", $("token").value.trim());
  const old = $("device").value;
  await refresh(true);
  try {
    const devices = await api("devices");
    select("device", devices.map((id) => [id, id]), devices.includes(old) ? old : devices[0] || "", "Select a device");
    if (old !== $("device").value) clearPackages();
    $("message").textContent = devices.length ? "Connected." : "Connected. No authorized ADB devices.";
  } catch (error) {
    $("message").textContent = "Backend connected. ADB: " + error.message;
  }
}
$("connect").onclick = action(connect);
$("packages").onclick = action(async () => {
  const serial = $("device").value;
  if (!serial) { $("package-status").textContent = "Connect and select an ADB device first."; return; }
  clearPackages();
  const generation = packageGeneration;
  $("packages").disabled = true;
  $("package-status").textContent = "Loading installed packages…";
  try {
    const packages = await api("devices/packages", {serial});
    if (generation !== packageGeneration || serial !== $("device").value) return;
    const labels = new Map();
    if (native && typeof native.appLabels === "function") {
      try {
        for (const app of JSON.parse(native.appLabels())) {
          if (!labels.has(app.package)) labels.set(app.package, new Set());
          labels.get(app.package).add(app.name);
        }
      } catch (_) { /* Package-only search remains available. */ }
    }
    installedApps = packages.map((name) => ({package: name, names: [...(labels.get(name) || [])]}));
    installedApps.sort((a, b) => (a.names[0] || a.package).localeCompare(b.names[0] || b.package));
    const hasLabels = installedApps.some((a) => a.names.length);
    $("all-packages").checked = !hasLabels;
    $("package-help").textContent = hasLabels
      ? "Search app names or package names. Names come from this phone: select this same phone in ADB. Versions are checked on the selected ADB device."
      : "Package-name search is available. For app-name search, install the updated Project B APK on the selected phone. Unavailable names are not guessed.";
    packagesLoaded = true;
    renderPackages();
  } catch (error) {
    if (generation === packageGeneration) $("package-status").textContent = "Could not load apps: " + error.message + ". Check the connection and retry.";
  } finally {
    if (generation === packageGeneration) $("packages").disabled = false;
  }
});
$("device").addEventListener("change", clearPackages);
$("package-search").addEventListener("input", renderPackages);
$("all-packages").addEventListener("change", renderPackages);
$("package-check").onclick = action(checkPackage);
$("select-chatgpt").onclick = action(async () => {
  $("package").value = "com.openai.chatgpt";
  $("package-search").value = "com.openai.chatgpt";
  renderPackages();
  await checkPackage();
});
$("package").addEventListener("input", () => {
  detailGeneration++;
  $("package-selection").textContent = "Manual entry: click Check selected package to verify installation and version.";
  renderPackages();
});
function choose(id) {
  active = id;
  state.set("run", id);
  renderedRun = "";
  $("exports").replaceChildren();
  $("quality").textContent = "";
}
$("setup").onsubmit = action(async () => {
  for (const key of ["device_label", "conditions"]) state.set(key, $(key).value.trim());
  const run = await api("runs", {
    serial: $("device").value, target_package: $("package").value.trim(), workload: $("workload").value,
    duration_seconds: Number($("seconds").value), repetition: Number($("repetition").value),
    mode: $("mode").value, device_label: $("device_label").value.trim(), conditions: $("conditions").value.trim(),
    simpleperf_enabled: $("simpleperf_enabled").checked
  });
  choose(run.id);
  await refresh(true);
});
$("history").onchange = action(async () => {
  choose($("history").value);
  await refresh(true);
});
$("marker-form").onsubmit = action(async () => {
  if (!TASK_MARKERS_ENABLED) return;
  const body = {label: $("marker").value};
  if (native) body.boottime_ns = native.boottimeNs();
  await api("runs/" + active + "/markers", body);
  $("marker").value = "";
  await refresh(true);
});
$("stop").onclick = action(async () => {
  await api("runs/" + active + "/stop", {});
  $("stop").disabled = true;
  await refresh(true);
});
const fields = ["outcome", "notes", "browser_package", "recognized_text", "actual_response"];
$("browser_package").addEventListener("input", () => { browserPackageEdited = true; });
$("ground").onsubmit = action(async () => {
  await api("runs/" + active + "/outcome", Object.fromEntries(fields.map((key) => [key, $(key).value])));
  $("message").textContent = "Ground truth saved.";
  browserPackageEdited = false;
  renderedRun = "";
  await refresh(true);
});
async function refresh(force = false) {
  floatingStatus();
  if (polling && !force) return;
  polling = true;
  try {
    const runs = await api("runs");
    visualizationRuns = runs;
    const busy = runs.find((run) => !terminal.has(run.status));
    if (native) native.recording(TASK_MARKERS_ENABLED && busy?.status === "recording" ? busy.id : "",
                                 busy?.workload || "", $("token").value.trim(),
                                 busy?.duration_seconds || 0);
    if (!active && busy) choose(busy.id);
    if (JSON.stringify(runs.map((r) => r.id)) !== JSON.stringify(availableRuns)) {
      availableRuns = runs.map((r) => r.id);
      select("history", runs.map((r) => [r.id, (r.mode || "trace") + " · " + (r.task_name || r.workload) + " · " + r.target_package + " · " +
             new Date(r.created_at).toLocaleString()]), active, "Select a run");
    }
    $("history").value = active;
    const run = runs.find((r) => r.id === active);
    $("start").disabled = Boolean(busy);
    $("stop").disabled = !["preparing", "recording"].includes(run?.status);
    $("add-marker").disabled = !TASK_MARKERS_ENABLED || run?.status !== "recording";
    $("ground").hidden = !run;
    $("status").textContent = run ? (run.mode === "baseline" ? "Baseline (no Perfetto) · " : "") + run.status + (run.error ? " · " + run.failed_stage + ": " + run.error : "") : "";
    list("markers", run?.markers.map((m) => m.label) || [], "No markers recorded.");
    if (run && groundRun !== run.id) {
      fields.forEach((key) => { $(key).value = run[key] || ""; });
      groundRun = run.id;
      browserPackageEdited = false;
    }
    if (run && !browserPackageEdited && $("browser_package").value !== (run.browser_package || "")) {
      $("browser_package").value = run.browser_package || "";
      renderedRun = "";
    }
    $("simpleperf-status").textContent = run?.simpleperf_requested
      ? "Simpleperf diagnostic · " + (run.simpleperf?.status || "pending") +
        (run.simpleperf?.sample_count != null ? ` · ${run.simpleperf.sample_count} samples` : "") +
        (run.simpleperf?.reason ? " · " + run.simpleperf.reason : "") +
        " · Excluded from formal comparisons. See simpleperf.json and available report files."
      : "";
    const detection = run?.browser_detection;
    $("browser-detection").textContent = detection?.status === "pending" ? "Checking the foreground browser…"
      : detection?.status === "detected" ? "Detected browser: " + detection.package + ". Confirm the webpage actually appeared; any manual entry is preserved."
      : detection?.reason || "Browser detection runs when a browser_launched marker is saved.";
    if (run && terminal.has(run.status) && renderedRun !== run.id) {
      const names = await api("runs/" + run.id + "/artifacts");
      const quality = await api("runs/" + run.id + "/quality");
      if (active === run.id) {
        renderExports(names, run.id);
        $("quality").textContent = quality.valid ? "Ground truth and available trace checks passed." : quality.issues.join(" · ");
        if (run.workload === "ANDROIDWORLD") {
          $("quality").textContent = "Native phone task timestamps aligned to Perfetto BOOTTIME. " + $("quality").textContent;
        } else if (!TASK_MARKERS_ENABLED) {
          $("quality").textContent = "Manual task markers are disabled. Trace capture and analysis still run; task timing and marker-based validation may be unavailable. " + $("quality").textContent;
        }
        renderedRun = run.id;
      }
    }
    await refreshVisualization(force);
  } finally {
    polling = false;
  }
}
function svgNode(name, attrs, text) {
  const node = document.createElementNS("http://www.w3.org/2000/svg", name);
  Object.entries(attrs).forEach(([key, value]) => node.setAttribute(key, value));
  if (text !== undefined) node.textContent = text;
  return node;
}
// Follow completed traces independently of the history entry being edited above.
let visualizationRuns = [];
let visualizationKey = "";
let visualizationGeneration = 0;
let visualizationRun = null;
let visualizationSummary = null;
let visualizationPending = null;
let actionSequence = null;
let peerTimeline = null;
let sequencePage = 0;
const sequencePageSize = 12;
const agentLabels = {gpt: "GPT", gemini: "Gemini", androidworld: "AndroidWorld Phone"};
const phoneTaskLabels = {MarkorCreateNote: "Create note", MarkorEditNote: "Edit note", MarkorMoveNote: "Move note"};
const roleLabels = {core: "Core", related: "Related", context: "Background context", peer: "Peer request", return: "Sync return"};
const directionLabels = {outgoing: "Outgoing", incoming: "Incoming", internal: "Internal"};
const markerLabels = {
  idle_start: "Idle start", idle_end: "Idle end", prompt_submitted: "Prompt submitted",
  confirmation: "Confirmation", browser_launched: "Browser launched", voice_start: "Voice start",
  voice_end: "Voice end", response_complete: "Response complete", unexpected_activity: "Unexpected activity",
  task_start: "Task start", task_end: "Task end", trace_start: "Trace start"
};
const markerText = value => markerLabels[value] || "Custom task marker";
const numberText = (value, digits = 2) => Number.isFinite(value) ? value.toLocaleString("en-US", {
  minimumFractionDigits: digits, maximumFractionDigits: digits
}) : "Unavailable";
const endpointKey = e => e.upid != null ? `upid:${e.upid}` : `unresolved:${e.pid ?? e.process ?? "unknown"}`;
const endpointText = e => `${e.process || "Unresolved process"} · PID ${e.pid ?? "unknown"} / TID ${e.tid ?? "unknown"} / UPID ${e.upid ?? "unknown"}`;
const sequenceMethod = r => r.method || (r.code != null ? "code 0x" + Number(r.code).toString(16) : "Unknown method");
function shortProcess(name) {
  if (!name) return "Unresolved process";
  if (name === "system_server") return "Android";
  if (name === "edu.cs211.androidworld") return "Phone agent";
  if (name === "net.gsantner.markor") return "Markor";
  if (name === "cmd" || name === "/system/bin/cmd") return "cmd";
  if (name === "com.openai.chatgpt") return "GPT";
  if (name.startsWith("com.openai.chatgpt:")) return "GPT subprocess";
  if (name.startsWith("com.google.android.googlequicksearchbox")) {
    return name.endsWith(":search") ? "Gemini Search" : name.endsWith(":interactor") ? "Gemini Interactor" : "Gemini";
  }
  if (name.startsWith("com.google.android.apps.bard")) return "Gemini";
  if (name === visualizationRun?.browser_package || name === "com.heytap.browser") return "Browser";
  if (name === "/system/bin/audioserver" || name === "audioserver") return "Audio service";
  return name.split("/").pop();
}
function agentForRun(run) {
  const name = run.target_package || "";
  if (name === "edu.cs211.androidworld") return "androidworld";
  if (name === "com.openai.chatgpt") return "gpt";
  if (["com.google.android.googlequicksearchbox", "com.google.android.apps.bard"].includes(name)) return "gemini";
  return "";
}
function clearVisualization(message) {
  visualizationRun = null;
  visualizationSummary = null;
  actionSequence = null;
  peerTimeline = null;
  $("sequence-title").textContent = "Core timeline";
  $("sequence-peer-control").hidden = true;
  $("sequence-window-control").hidden = true;
  $("sequence-peer-note").hidden = true;
  $("sequence-peer-retry").hidden = true;
  $("visualization-content").hidden = true;
  $("visualization-empty").hidden = false;
  $("visualization-empty").textContent = message;
  $("visualization-retry").hidden = true;
  $("visualization-context").textContent = "Core request timeline";
  $("sequence").replaceChildren();
  window.PhoneTimeline?.render($("phone-workload-timeline"), null);
  $("sequence-detail").hidden = true;
  $("sequence-display").open = false;
  $("sequence-options").hidden = true;
  $("visualization-analysis").open = false;
  $("timeline-analysis").open = false;
  $("graph-analysis").open = false;
  $("sequence-technical").open = false;
  for (const id of ["timeline", "graph", "peers", "interfaces", "paths", "warnings", "sequence-inventory"]) $(id).replaceChildren();
}
function visualizationCandidates(agent) {
  const completedAt = run => Date.parse(run.finished_at) || Date.parse(run.created_at) || 0;
  const task = agent === "androidworld" ? $("visualization-task").value : "";
  return visualizationRuns.filter(run => agentForRun(run) === agent && run.status === "complete" &&
    (run.mode || "trace") === "trace" && (!task || run.task_name === task)).sort((a, b) => {
      return completedAt(b) - completedAt(a) ||
        (Date.parse(b.created_at) || 0) - (Date.parse(a.created_at) || 0);
    });
}
async function refreshVisualization(force = false) {
  const agent = $("visualization-agent").value;
  $("visualization-task-control").hidden = agent !== "androidworld";
  const task = agent === "androidworld" ? $("visualization-task").value : "";
  const label = agentLabels[agent] && agentLabels[agent] + (task ? " · " + phoneTaskLabels[task] : "");
  const candidates = visualizationCandidates(agent);
  const key = JSON.stringify([agent, task, candidates.map(run => [run.id, run.finished_at, run.browser_package])]);
  if (!force && key === visualizationKey) return visualizationPending;
  visualizationKey = key;
  const generation = ++visualizationGeneration;
  if (!label) {
    clearVisualization("Select an agent to view its latest completed experiment.");
    visualizationPending = null;
    return;
  }
  clearVisualization("Loading the " + label + " timeline…");
  const current = () => generation === visualizationGeneration && $("visualization-agent").value === agent;
  visualizationPending = (async () => {
    try {
      for (const run of candidates) {
        const names = await api("runs/" + run.id + "/artifacts");
        if (!current()) return;
        if (!names.includes("summary.json")) continue;
        const summary = await api("runs/" + run.id + "/summary.json");
        if (!current()) return;
        visualizationRun = run;
        visualizationSummary = summary;
        render(summary, run.id);
        renderActionSequence(summary.action_sequence || null);
        $("visualization-empty").hidden = true;
        $("visualization-content").hidden = false;
        return;
      }
      if (current()) clearVisualization("No completed trace data for " + label + ". Complete an experiment first.");
    } catch (_) {
      if (current()) {
        clearVisualization("Unable to load the timeline. Check the connection and access token, then retry.");
        $("visualization-retry").hidden = false;
        // Allow the next poll or explicit selection to retry a transient failure.
        visualizationKey = "";
      }
    }
  })();
  return visualizationPending;
}
const savedVisualizationAgent = state.get("visualization_agent");
$("visualization-agent").value = agentLabels[savedVisualizationAgent] ? savedVisualizationAgent : "";
const savedVisualizationTask = state.get("visualization_task");
$("visualization-task").value = phoneTaskLabels[savedVisualizationTask] ? savedVisualizationTask : "";
$("visualization-task").onchange = () => {
  state.set("visualization_task", $("visualization-task").value);
  return refreshVisualization(true);
};
$("visualization-agent").onchange = () => {
  state.set("visualization_agent", $("visualization-agent").value);
  return refreshVisualization(true);
};
$("visualization-reload").onclick = () => refreshVisualization(true);
$("visualization-retry").onclick = () => refreshVisualization(true);
$("sequence-display").addEventListener("toggle", () => {
  $("sequence-options").hidden = !$("sequence-display").open;
});
$("sequence-detail-close").onclick = () => { $("sequence-detail").hidden = true; };
function selectionReasonText(value) {
  const labels = {
    "reviewed action evidence": "Reviewed action evidence",
    "reviewed structural context": "Reviewed structural context",
    "observed launch-command process; action candidate": "Observed launch-command process; action candidate",
    "Agent activity-launch request; action candidate": "Agent activity-launch request; action candidate",
    "Agent accessibility action request; action candidate": "Observed Agent accessibility action request; action candidate",
    "Agent audio lifecycle; action candidate (includes padding)": "Agent audio lifecycle candidate, including task-window padding",
    "nearby lifecycle candidate; cross-thread causality unverified": "Nearby lifecycle candidate; cross-thread causality unverified",
    "Agent background context; not attributed to action": "Agent background context; not attributed to the action",
    "Direct Agent-peer request; task attribution unverified": "Direct Agent-peer request; task attribution unverified"
  };
  if (labels[value]) return labels[value];
  if (value?.startsWith("nested on serving thread of ")) return "Nested on the serving thread of " + value.slice(28);
  return "Check against the original trace";
}
function evidenceText(value) {
  return {perfetto_matched_transaction: "Matched Perfetto transaction", perfetto_transaction: "Perfetto transaction",
    binder_send_only: "Binder send event only"}[value] || "No identifiable evidence";
}
function warningText(value) {
  const warnings = {
    "No Binder requests attributed to the target. Check the app, trace and UID.": "No Binder requests attributed to the target. Check the app, trace and UID.",
    "The trace contains no recognizable Binder events.": "The trace contains no recognizable Binder events.",
    "Binder request slices unavailable. Unmatched sends may be missing.": "Binder request slices unavailable. Unmatched sends may be missing."
  };
  if (warnings[value]) return warnings[value];
  if (value.startsWith("Task marker outside trace: ")) return "Task marker outside trace: " + markerText(value.slice(27));
  if (/^[\w.]+: \d+$/.test(value)) return "Trace diagnostic count: " + value;
  return "Trace quality warning; inspect the exported raw data.";
}
function renderActionSequence(model) {
  actionSequence = model;
  peerTimeline = null;
  sequencePage = 0;
  $("sequence-title").textContent = "Core timeline";
  $("sequence-peer-control").hidden = true;
  $("sequence-window-control").hidden = true;
  $("sequence-peer-note").hidden = true;
  $("sequence-peer-retry").hidden = true;
  $("sequence-peer").replaceChildren(new Option("All peers", ""));
  $("sequence-peer").value = "";
  $("sequence-window").value = "full";
  $("sequence-task-window").disabled = !model?.task_window_valid;
  $("sequence-role").value = "core";
  $("sequence-search").value = "";
  $("sequence-replies").checked = false;
  $("sequence-names").value = "short";
  $("sequence-detail").hidden = true;
  $("sequence-technical").open = false;
  $("visualization-core").textContent = numberText(model?.counts?.core, 0);
  if (!model) {
    $("sequence-status").textContent = "No request sequence data for this run";
    $("sequence").replaceChildren("Reanalyze the original trace to generate the timeline.");
    $("sequence-inventory").replaceChildren();
    $("sequence-pages").hidden = true;
    $("sequence-limits").textContent = "Only summary statistics are available; request sequence data has not been generated.";
    return;
  }
  const c = model.counts;
  $("sequence-status").textContent = `${c.core} ${model.core_status === "reviewed" ? "reviewed core request" : "core candidate"}${c.core === 1 ? "" : "s"}${model.core_status === "reviewed" ? "" : " · not reviewed"}`;
  $("sequence-limits").textContent = `Time origin: ${markerText(model.time_origin)}. Related requests: ${c.related}; background context retained: ${c.context_shown}/${c.context}. ` +
    "Synchronous returns are not additional requests. Candidate labels and chronological adjacency do not prove task causality. Cloud transport internals, Binder payloads and HTTP requests are not captured.";
  drawSequence();
}
function sequenceDetail(r) {
  const offset = value => value == null ? "Not observed" : "+" + numberText((value - actionSequence.time_origin_ns) / 1e9, 6) + " s";
  const latency = r.latency_ns != null ? numberText(r.latency_ns / 1e6, 3) + " ms" : "No sync latency";
  $("sequence-detail").hidden = false;
  $("sequence-technical").open = false;
  $("sequence-detail-title").textContent = sequenceMethod(r);
  $("sequence-detail-summary").textContent = `${shortProcess(r.sender.process)} → ${shortProcess(r.receiver.process)} · ${r.type === "sync" ? "Synchronous" : "Asynchronous"} · ${latency}`;
  $("sequence-detail-technical").textContent = `${roleLabels[r.role] || "Other request"} · ${r.id}\n${endpointText(r.sender)}\n→ ${endpointText(r.receiver)}\n` +
    `Interface: ${r.interface || "Unresolved interface"} · ${sequenceMethod(r)}\nSent: ${offset(r.ts_ns)}\nReceived: ${offset(r.server_ts_ns)}\n` +
    `Client sync wall time: ${latency}\nSelection basis: ${selectionReasonText(r.selection_reason)}\nEvidence: ${evidenceText(r.evidence)}; Reply observed: ${r.reply_observed ? "yes" : "no"}`;
}
async function loadPeerTimeline(force = false) {
  if (!actionSequence || !visualizationRun) return;
  if (!force && peerTimeline?.status === "ready") return;
  if (!force && peerTimeline?.status === "loading") return peerTimeline.pending;
  const runId = visualizationRun.id;
  const model = actionSequence;
  const current = {runId, status: "loading", rows: [], peers: [], pending: null};
  peerTimeline = current;
  drawSequence();
  current.pending = (async () => {
    try {
      const transactions = await api("runs/" + runId + "/transactions.json");
      if (peerTimeline !== current || actionSequence !== model || visualizationRun?.id !== runId) return;
      if (!Array.isArray(transactions)) throw Error("Invalid transaction export");
      const retained = new Map(model.requests.map(r => [r.id, r]));
      const peers = new Map();
      const seen = new Set();
      for (const t of transactions) {
        // Match Run peers: direct incoming/outgoing requests with a resolved external endpoint.
        // Internal Agent traffic and requests with unresolved peers stay outside this view.
        if (t.direction !== "incoming" && t.direction !== "outgoing") continue;
        if (!t.sender || !t.receiver || !Number.isFinite(t.ts_ns) || !t.id) throw Error("Invalid transaction record");
        const endpoint = t.direction === "outgoing" ? t.receiver : t.sender;
        if (endpoint.upid == null || seen.has(t.id)) continue;
        seen.add(t.id);
        const key = endpointKey(endpoint);
        if (!peers.has(key)) peers.set(key, {key, endpoint, count: 0});
        peers.get(key).count++;
        const existing = retained.get(t.id);
        current.rows.push({...t, peer_key: key,
          role: existing?.role || "peer",
          selection_reason: existing?.selection_reason || "Direct Agent-peer request; task attribution unverified",
          offset_s: (t.ts_ns - model.time_origin_ns) / 1e9});
      }
      current.peers = [...peers.values()].sort((a, b) =>
        (a.endpoint.process || "").localeCompare(b.endpoint.process || "") || a.endpoint.upid - b.endpoint.upid);
      $("sequence-peer").replaceChildren(new Option("All peers (" + current.peers.length + ")", ""),
        ...current.peers.map(p => new Option(`${shortProcess(p.endpoint.process)} · PID ${p.endpoint.pid ?? "unknown"} / UPID ${p.endpoint.upid} · ${p.count} requests`, p.key)));
      $("sequence-peer").value = "";
      current.status = "ready";
    } catch (_) {
      if (peerTimeline !== current) return;
      current.status = "error";
    }
  })();
  await current.pending;
}
function sequenceRows() {
  if (!actionSequence) return [];
  const role = $("sequence-role").value;
  const query = $("sequence-search").value.trim().toLowerCase();
  const rows = role === "peers" ? peerTimeline?.rows || [] : actionSequence.requests;
  return rows.filter(r => (role === "peers" || role === "all" || (role === "action" ? r.role !== "context" : r.role === role)) &&
    (role !== "peers" || ((!$("sequence-peer").value || r.peer_key === $("sequence-peer").value) &&
      ($("sequence-window").value !== "task" || !actionSequence.task_window_valid ||
        (r.ts_ns >= actionSequence.task_start_ns && r.ts_ns < actionSequence.task_end_ns)))) &&
    [r.id, r.interface, sequenceMethod(r), endpointText(r.sender), endpointText(r.receiver), shortProcess(r.sender.process), shortProcess(r.receiver.process)]
      .join(" ").toLowerCase().includes(query)).sort((a, b) => a.ts_ns - b.ts_ns);
}
function drawSequence() {
  if (!actionSequence) return;
  const peerView = $("sequence-role").value === "peers";
  $("sequence-title").textContent = peerView ? "Peer request timeline" : "Core timeline";
  $("sequence").setAttribute("aria-label", peerView ? "Direct Agent-peer request timeline" : "Core interprocess request timeline");
  $("sequence-peer-control").hidden = !peerView;
  $("sequence-window-control").hidden = !peerView;
  $("sequence-peer-note").hidden = !peerView;
  $("sequence-peer-retry").hidden = !peerView || peerTimeline?.status !== "error";
  $("sequence-detail").hidden = true;
  if (peerView && peerTimeline?.status !== "ready") {
    const failed = peerTimeline?.status === "error";
    $("sequence-status").textContent = failed ? "Peer requests unavailable" : "Loading peer requests…";
    $("sequence").replaceChildren(failed
      ? "Unable to load the full transaction export. Retry peer requests or return to Core requests."
      : "Loading all direct Agent-peer requests from the saved recording…");
    $("sequence-pages").hidden = true;
    $("sequence-peer-note").textContent = "This view requires transactions.json. Retained samples are not a substitute for the full export.";
    $("sequence-inventory").replaceChildren();
    return;
  }
  const rows = sequenceRows();
  if (peerView) {
    const expected = visualizationSummary?.peer_process_count;
    const available = peerTimeline.peers.length;
    const mismatch = Number.isFinite(expected) && expected !== available
      ? ` Recorded Run peers: ${expected}; available export peers: ${available}.` : "";
    $("sequence-status").textContent = `${rows.length} filtered requests · ${available} peers in the full export`;
    $("sequence-peer-note").textContent = ($("sequence-window").value === "task" ? "Marked task window. " : "Full recording. ") +
      "Direct requests with resolved peers only. Background traffic is not proof of task activity." + mismatch;
  } else {
    const c = actionSequence.counts;
    $("sequence-status").textContent = `${c.core} ${actionSequence.core_status === "reviewed" ? "reviewed core request" : "core candidate"}${c.core === 1 ? "" : "s"}${actionSequence.core_status === "reviewed" ? "" : " · not reviewed"}`;
  }
  const pages = Math.max(1, Math.ceil(rows.length / sequencePageSize));
  sequencePage = Math.max(0, Math.min(sequencePage, pages - 1));
  const shown = rows.slice(sequencePage * sequencePageSize, (sequencePage + 1) * sequencePageSize);
  $("sequence-page").textContent = `${rows.length} ${rows.length === 1 ? "request" : "requests"} · Page ${sequencePage + 1}/${pages}`;
  $("sequence-pages").hidden = pages === 1;
  $("sequence-prev").disabled = sequencePage === 0;
  $("sequence-next").disabled = sequencePage + 1 >= pages;
  renderSequenceInventory(rows);
  if (!shown.length) {
    $("sequence").replaceChildren($("sequence-role").value === "core" && !$("sequence-search").value.trim()
      ? "No core requests identified. Use Display options to inspect related requests or background context."
      : "No matching requests. Change the scope or clear the search.");
    return;
  }
  const laneMap = new Map();
  for (const r of shown) for (const endpoint of [r.sender, r.receiver]) if (!laneMap.has(endpointKey(endpoint))) laneMap.set(endpointKey(endpoint), endpoint);
  const lanes = [...laneMap.values()];
  const laneIndex = endpoint => lanes.findIndex(lane => endpointKey(lane) === endpointKey(endpoint));
  const diagram = document.createElement("div"); diagram.className = "sequence-diagram";
  diagram.style.setProperty("--lane-count", String(lanes.length));
  // Extra lanes can pan horizontally, while common 2–4 lane sequences fit the screen.
  if (lanes.length > 4) diagram.style.minWidth = (72 + lanes.length * 100) + "px";
  const labels = document.createElement("div"); labels.className = "sequence-lanes";
  for (const endpoint of lanes) {
    const label = document.createElement("span");
    label.textContent = $("sequence-names").value === "full" ? endpoint.process || "Unresolved process" : shortProcess(endpoint.process);
    label.title = endpointText(endpoint); labels.append(label);
  }
  diagram.append(labels);
  const body = document.createElement("div"); body.className = "sequence-rows";
  const guides = document.createElement("div"); guides.className = "sequence-guides"; guides.setAttribute("aria-hidden", "true");
  lanes.forEach(() => guides.append(document.createElement("span"))); body.append(guides);
  const events = shown.map(r => ({ts: r.ts_ns, r, returning: false}));
  if ($("sequence-replies").checked) for (const r of shown) if (r.type === "sync" && r.reply_observed && r.latency_ns > 0) events.push({ts: r.ts_ns + r.latency_ns, r, returning: true});
  events.sort((a, b) => a.ts - b.ts);
  for (const event of events) {
    const r = event.r, a = laneIndex(event.returning ? r.receiver : r.sender), b = laneIndex(event.returning ? r.sender : r.receiver);
    const button = document.createElement("button"); button.type = "button";
    button.className = "sequence-request sequence-role-" + (event.returning ? "return" : r.role);
    button.setAttribute("aria-pressed", "false");
    button.setAttribute("aria-label", `${roleLabels[r.role] || "Other request"}: ${endpointText(r.sender)} → ${endpointText(r.receiver)}; ${sequenceMethod(r)}; ${event.returning ? "Sync return; " : ""}View details`);
    const time = document.createElement("span"); time.className = "sequence-time";
    time.textContent = numberText((event.ts - actionSequence.time_origin_ns) / 1e9, 3) + " s";
    const track = document.createElement("span"); track.className = "sequence-track";
    const method = document.createElement("span"); method.className = "sequence-method";
    method.textContent = event.returning ? "Sync return · " + numberText(r.latency_ns / 1e6, 2) + " ms" : sequenceMethod(r);
    const arrow = document.createElement("span"); arrow.className = "sequence-arrow" + (a > b ? " sequence-arrow-left" : "") + (a === b ? " sequence-arrow-self" : "");
    arrow.style.setProperty("--arrow-start", ((Math.min(a, b) + 0.5) / lanes.length * 100) + "%");
    arrow.style.setProperty("--arrow-span", (Math.abs(a - b) / lanes.length * 100) + "%");
    track.append(method, arrow); button.append(time, track);
    button.onclick = () => {
      for (const peer of body.children) if (peer.tagName === "BUTTON") peer.setAttribute("aria-pressed", String(peer === button));
      sequenceDetail(r);
    };
    body.append(button);
  }
  diagram.append(body); $("sequence").replaceChildren(diagram);
}
function renderSequenceInventory(rows) {
  const table = document.createElement("table"), head = document.createElement("tr");
  for (const text of ["Role", "Interface / method", "Count across all filtered pages"]) { const th = document.createElement("th"); th.textContent = text; head.append(th); }
  table.append(head);
  const counts = new Map();
  for (const r of rows) { const key = [roleLabels[r.role] || "Other request", r.interface || "Unresolved interface", sequenceMethod(r)].join(" · "); counts.set(key, (counts.get(key) || 0) + 1); }
  for (const [key, count] of [...counts].sort((a, b) => b[1] - a[1])) {
    const tr = document.createElement("tr"), split = key.indexOf(" · ");
    for (const text of [key.slice(0, split), key.slice(split + 3), numberText(count, 0)]) { const td = document.createElement("td"); td.textContent = text; tr.append(td); }
    table.append(tr);
  }
  $("sequence-inventory").replaceChildren(table);
}
$("sequence-role").addEventListener("change", async () => {
  sequencePage = 0;
  if ($("sequence-role").value === "peers") await loadPeerTimeline();
  drawSequence();
});
$("sequence-peer-retry").onclick = async () => {
  sequencePage = 0;
  await loadPeerTimeline(true);
  drawSequence();
};
for (const id of ["sequence-search", "sequence-replies", "sequence-names", "sequence-peer", "sequence-window"]) {
  $(id).addEventListener(id === "sequence-search" ? "input" : "change", () => { sequencePage = 0; drawSequence(); });
}
$("sequence-prev").onclick = () => { sequencePage--; drawSequence(); };
$("sequence-next").onclick = () => { sequencePage++; drawSequence(); };
function timeline(summary) {
  const bins = summary.timeline || [];
  if (!bins.length) { $("timeline").replaceChildren("No request frequency data."); return; }
  const width = Math.max(330, bins.length * 7 + 40);
  const chart = svgNode("svg", {width, height: 170, role: "img", "aria-label": "Binder requests per second"});
  const sum = b => b.incoming + b.outgoing + b.internal;
  const peak = Math.max(1, ...bins.map(sum));
  chart.append(svgNode("text", {x: 0, y: 14, "font-size": 12}, "Peak " + peak + " requests/s"));
  for (const bin of bins) {
    const height = 105 * sum(bin) / peak;
    const bar = svgNode("rect", {x: 16 + 7 * bin.second, y: 130 - height, width: 6, height, fill: "#126078"});
    bar.append(svgNode("title", {}, "At " + bin.second + " s: " + sum(bin) + " requests")); chart.append(bar);
  }
  for (const marker of (summary.markers || []).filter(m => m.inside_trace)) {
    const x = 16 + 7 * marker.offset_seconds;
    const line = svgNode("line", {x1: x, x2: x, y1: 24, y2: 135, stroke: "#d05b00", "stroke-width": 2});
    line.append(svgNode("title", {}, markerText(marker.label) + " at " + numberText(marker.offset_seconds) + " s")); chart.append(line);
  }
  chart.append(svgNode("text", {x: 16, y: 155, "font-size": 12}, "0 s"));
  chart.append(svgNode("text", {x: width - 4, y: 155, "text-anchor": "end", "font-size": 12}, bins[bins.length - 1].second + " s"));
  $("timeline").replaceChildren(chart);
}
function graph(edges) {
  const top = (edges || []).slice(0, 12);
  const sources = [...new Set(top.map(edge => edge.sender))], sinks = [...new Set(top.map(edge => edge.receiver))];
  const chart = svgNode("svg", {width: 810, height: Math.max(60, Math.max(sources.length, sinks.length) * 33 + 35), role: "img", "aria-label": "Directed process interaction graph"});
  const defs = svgNode("defs", {}), arrow = svgNode("marker", {id: "process-graph-arrow", markerWidth: 9, markerHeight: 9, refX: 8, refY: 4, orient: "auto", markerUnits: "userSpaceOnUse"});
  arrow.append(svgNode("path", {d: "M0,0 L8,4 L0,8 Z", fill: "#126078"})); defs.append(arrow); chart.append(defs);
  const y = i => 48 + i * 33;
  for (const edge of top) {
    const line = svgNode("line", {x1: 290, x2: 510, y1: y(sources.indexOf(edge.sender)), y2: y(sinks.indexOf(edge.receiver)), stroke: "#126078", "stroke-width": Math.min(7, 1 + Math.log2(edge.count)), "marker-end": "url(#process-graph-arrow)"});
    line.append(svgNode("title", {}, edge.sender + " → " + edge.receiver + ": " + edge.count + " requests")); chart.append(line);
  }
  for (const [names, x, heading] of [[sources, 4, "Sender"], [sinks, 520, "Receiver"]]) {
    chart.append(svgNode("text", {x, y: 19, "font-weight": "bold"}, heading));
    names.forEach((name, i) => { const label = svgNode("text", {x, y: y(i) + 5, "font-size": 13}, name.length > 40 ? name.slice(0, 39) + "…" : name); label.append(svgNode("title", {}, name)); chart.append(label); });
  }
  $("graph").replaceChildren(top.length ? chart : "No observed process connections.");
}
$("timeline-analysis").addEventListener("toggle", () => { if ($("timeline-analysis").open && visualizationSummary) timeline(visualizationSummary); });
$("graph-analysis").addEventListener("toggle", () => { if ($("graph-analysis").open && visualizationSummary) graph(visualizationSummary.edges); });
function render(summary, id) {
  window.PhoneTimeline?.render($("phone-workload-timeline"), summary.phone_workload || null);
  $("visualization-peers").textContent = numberText(summary.peer_process_count, 0);
  $("visualization-latency").textContent = numberText(summary.sync_latency_ms?.p95);
  $("visualization-context").textContent = (agentLabels[agentForRun(visualizationRun || {})] ||
    visualizationRun?.target_package || "Agent") + " · " + (visualizationRun?.task_name || visualizationRun?.workload || "Run results");
  $("visualization-source").textContent = "Run " + id.slice(0, 8) + " · " +
    ($("visualization-agent").value === "androidworld" && $("visualization-task").value
      ? "Latest completed run for this task" : "Latest completed run for this agent") +
    (visualizationRun?.finished_at || visualizationRun?.created_at ? " · " +
      (visualizationRun.finished_at ? "Completed " : "Started ") +
      new Date(visualizationRun.finished_at || visualizationRun.created_at).toLocaleString("en-US") : "");
  $("metrics").textContent = `${numberText(summary.transaction_count, 0)} requests · ${numberText(summary.peer_process_count, 0)} resolved peers · ` +
    `Outgoing ${numberText(summary.direction_counts?.outgoing || 0, 0)} · incoming ${numberText(summary.direction_counts?.incoming || 0, 0)} · ` +
    `Median sync latency ${numberText(summary.sync_latency_ms?.median)} ms · ${numberText(summary.matched_sync_calls, 0)} matched synchronous calls`;
  list("warnings", (summary.warnings || []).map(warningText), "No trace quality warnings detected.");
  list("peers", (summary.top_peers || []).map(([peer, count]) => peer + ": " + numberText(count, 0) + " calls"), "No resolved peers.");
  list("interfaces", [...(summary.interfaces || []).slice(0, 5).map(i => i.interface + "." + i.method + " · " +
    (directionLabels[i.direction] || "Unknown direction") + " · " + numberText(i.count, 0) + " calls"), numberText(summary.unidentified_interface_count, 0) + " requests with unidentified interfaces"], "No interface data.");
  list("paths", (summary.candidate_paths || []).slice(0, 10).map(p => p.processes.join(" → ") + " · " + p.hops + " hops · nested serving-thread candidate; causality unverified"), "No candidate mediated paths.");
}

async function download(path, name) {
  if (native) {
    native.exportFile(path, $("token").value.trim());
    return;
  }
  const response = await api(path, undefined, true);
  const url = URL.createObjectURL(await response.blob());
  const link = document.createElement("a");
  link.href = url;
  link.download = name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
function renderExports(names, id) {
  $("exports").replaceChildren(...names.map((name) => {
    const button = document.createElement("button");
    button.textContent = name;
    button.onclick = action(() => download("runs/" + id + "/" + name, name));
    return button;
  }));
}
$("evaluate").onclick = action(async () => {
  const r = await api("evaluation.json");
  const percent = (n) => n == null ? "unavailable" : (100 * n).toFixed(1) + "%";
  const lines = [r.protocol_has_at_least_two_agents_with_three_repetitions ? "Workload matrix complete." : "Workload matrix incomplete.",
    "Classifier coverage: " + percent(r.classification_coverage) + "; accuracy on classified successful tasks: " + percent(r.accuracy_when_classified),
    ...r.coverage.map((g) => `${g.device} / ${g.conditions} / ${g.agent} / ${g.workload}: ${g.distinct_repetitions} valid repetitions, ${g.successful_runs} successes`),
    "Simpleperf diagnostic runs: " + (r.simpleperf_runs || []).length,
    "Excluded classifier runs: " + r.excluded_runs.length,
    "Paired overhead trials: " + r.overhead.pairs.length,
    ...r.overhead.groups.map((g) => `${g.agent} / ${g.workload}: ${g.pair_count} pairs, median task time change ${g.median_delta_seconds.toFixed(2)}s (${g.median_relative_change_percent.toFixed(1)}%)`),
    "Overhead measures incremental tracing impact with the controller enabled; operator and network variation remain.",
    "Download evaluation JSON for per-run evidence, outcomes, uncertain predictions and exclusions."];
  $("evaluation").textContent = lines.join("\n");
});
$("evaluation-export").onclick = action(() => download("evaluation.json", "evaluation.json"));
if ($("token").value) action(connect)();
setInterval(() => {
  if ($("token").value) refresh().catch((error) => { $("message").textContent = error.message; });
}, 1800);
