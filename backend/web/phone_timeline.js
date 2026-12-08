/* Shared by the existing analyzer and the standalone three-task report. */
(function (global) {
  "use strict";
  const ns = "http://www.w3.org/2000/svg";
  function el(tag, text) { const node = document.createElement(tag); if (text != null) node.textContent = text; return node; }
  function svg(tag, attrs, text) {
    const node = document.createElementNS(ns, tag);
    for (const [key, value] of Object.entries(attrs)) node.setAttribute(key, value);
    if (text != null) node.textContent = text;
    return node;
  }
  function render(container, model) {
    container.replaceChildren();
    container.hidden = !model;
    if (!model) return;
    container.append(el("h3", "Phone workload timeline"));
    container.append(el("p", `${model.task} · ${model.successful ? "SUCCESS" : "NOT SUCCESSFUL"} · ${model.duration_s.toFixed(3)} s · ${model.decisions} decisions / ${model.actions} actions`));
    container.append(el("p", `${model.resolved_model || model.model} · ${model.thinking_level} · Seed ${model.seed}`));
    container.append(el("p", `Task-window Binder requests: runner ${model.runner_task_requests}; Markor ${model.markor_task_requests}. Full trace coverage: ${model.alignment.task_fully_covered ? "verified" : "INCOMPLETE"}.`));
    const wrapper = el("div"); wrapper.style.overflowX = "auto";
    const width = 1040, left = 155, right = 1020, duration = Math.max(model.duration_s, .001);
    const x = t => left + (right-left)*t/duration;
    const chart = svg("svg", {width, height: 310, viewBox: `0 0 ${width} 310`, role: "group", "aria-label": "Time-scaled observation, model API, action and Binder activity"});
    const lanes = [[55, "UI observation"], [105, "Model API round trip"], [155, "Action execution"], [205, "Runner Binder / s"], [255, "Markor Binder / s"]];
    for (let i = 0; i <= 5; i++) {
      const t = duration*i/5;
      chart.append(svg("line", {x1:x(t),x2:x(t),y1:25,y2:275,stroke:"#e2e8f0"}));
      chart.append(svg("text", {x:x(t),y:296,"text-anchor": i===5 ? "end" : "start","font-size":12,fill:"#334155"}, `${t.toFixed(1)} s`));
    }
    for (const [y, title] of lanes) chart.append(svg("text", {x:3,y:y+4,"font-size":12,fill:"#334155"}, title));
    const detail = el("pre", "Click an API or action interval for timing and overlapping Binder counts.");
    detail.style.whiteSpace = "pre-wrap";
    for (const span of model.spans) {
      const y = span.kind === "observation" ? 42 : span.kind === "model_api" ? 92 : 142;
      const label = `${span.label} · step ${span.step+1} · ${span.start_s.toFixed(3)}–${(span.start_s+span.duration_s).toFixed(3)} s · ${span.duration_s.toFixed(3)} s`;
      const rect = svg("rect", {x:x(span.start_s),y,width:Math.max(3,x(span.start_s+span.duration_s)-x(span.start_s)),height:24,rx:3,fill:span.kind==="observation" ? "#7c3aed" : span.kind==="model_api" ? "#3b82f6" : "#15803d",tabindex:0,role:"button","aria-label":label});
      rect.append(svg("title", {}, label));
      const show = () => { detail.textContent = label + `\nOverlapping requests: runner ${span.runner_requests}; Markor ${span.markor_requests}. Temporal overlap does not establish causality.\n` + JSON.stringify({action:span.action,target:span.target,observed_elements:span.observed_elements,provider:span.provider_metadata,binder_examples:span.binder_examples}, null, 2); };
      rect.addEventListener("click", show);
      rect.addEventListener("keydown", event => { if (event.key==="Enter" || event.key===" ") show(); });
      chart.append(rect);
    }
    for (const [kind,y,color] of [["runner",205,"#0f766e"],["markor",255,"#a16207"]]) {
      const peak = Math.max(1, ...model.binder_bins.map(b=>b[kind]));
      for (const bin of model.binder_bins) {
        const height = 28*bin[kind]/peak;
        const bar = svg("rect", {x:x(bin.second),y:y+13-height,width:Math.max(.5,x(Math.min(duration,bin.second+1))-x(bin.second)-1),height,fill:color});
        bar.append(svg("title", {}, `${kind} · ${bin.second}–${Math.min(duration,bin.second+1).toFixed(3)} s · ${bin[kind]} requests`));
        chart.append(bar);
      }
      chart.append(svg("text", {x:3,y:y+20,"font-size":10,fill:"#64748b"}, `Independent scale; peak ${peak}`));
    }
    wrapper.append(chart); container.append(wrapper, detail);
    container.append(el("p", `UI observations: ${(model.observation_wall_s || 0).toFixed(3)} s; API round trips: ${model.model_api_wall_s.toFixed(3)} s; action calls: ${model.action_wall_s.toFixed(3)} s. Short intervals have a minimum visible width of 3 px.`));
    container.append(el("p", model.limits.join(" ")));
    if (model.trace_warnings.length) container.append(el("p", "Trace warnings: " + model.trace_warnings.join("; ")));
    if (!model.successful) container.append(el("p", model.error || model.evaluation_detail || model.status));
  }
  global.PhoneTimeline = {render};
})(window);
