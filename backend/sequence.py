"""Evidence-based action sequence for the phone WebView; no cloud handoffs inferred."""
from bisect import bisect_left
from collections import Counter, defaultdict, deque
import re

SECOND = 10**9
LABELS = {'ANDROIDWORLD': ('task_start', 'task_end'), 'W0': ('idle_start', 'idle_end'), 'W1': ('prompt_submitted', 'browser_launched'),
          'W2': ('voice_start', 'response_complete')}


def build(requests, processes, target, run, trace_start, scope='full_trace', reviewed=None):
    by_id = {t['id']: t for t in requests}
    ordered = sorted(by_id.values(), key=lambda t: (t['ts_ns'], t['id']))
    marks = defaultdict(list)
    for marker in run.get('markers', []):
        if isinstance(marker.get('boottime_ns'), int):
            marks[marker['label']].append(marker['boottime_ns'])
    labels = LABELS.get(run.get('workload'), ())
    valid = bool(labels) and all(len(marks[k]) == 1 for k in labels)
    start, end = (marks[k][0] for k in labels) if valid else (None, None)
    valid = valid and start < end
    if not valid:
        start = end = None
    origin = start if valid else trace_start
    window = [t for t in ordered if not valid or start <= t['ts_ns'] < end]
    padded = [t for t in ordered if not valid or start-5*SECOND <= t['ts_ns'] < end+5*SECOND]
    procs = {p['upid']: p for p in processes}
    launchers = set()
    for p in processes:
        command = p.get('cmdline') or ''
        if re.match(r'^(?:(?:/system/bin/)?sh\s+(?:-c\s+)?)?(?:/system/bin/)?(?:am\s+start|cmd\s+activity\s+start)(?:\s|$)', command):
            launchers.add(p['upid'])
    # Include short-lived descendants even when their command line missed process_stats polling.
    for p in processes:
        chain, seen = p, set()
        while chain and chain['upid'] not in seen:
            seen.add(chain['upid'])
            if chain['upid'] in launchers:
                launchers.add(p['upid'])
                break
            chain = procs.get(chain.get('parent_upid'))
    core, reasons = set(), {}
    for t in padded:
        method = t.get('method')
        inside = not valid or start <= t['ts_ns'] < end
        if t['sender'].get('upid') in launchers:
            core.add(t['id']); reasons[t['id']] = 'observed launch-command process; action candidate'
        elif t['sender'].get('upid') in target:
            if inside and method in {'startActivity', 'startActivities'}:
                core.add(t['id']); reasons[t['id']] = 'Agent activity-launch request; action candidate'
            elif inside and t.get('interface') == 'IAccessibilityServiceConnection' and method in {
                    'dispatchGesture', 'performAccessibilityAction', 'performGlobalAction'}:
                core.add(t['id']); reasons[t['id']] = 'Agent accessibility action request; action candidate'
            elif run.get('workload') == 'W2' and (method == 'createRecord' or
                    (t.get('interface') == 'IAudioRecord' and method in {'start', 'stop'})):
                core.add(t['id']); reasons[t['id']] = 'Agent audio lifecycle; action candidate (includes padding)'
    reviewed = reviewed or {}
    if reviewed and reviewed.get('run_id') != run['id']:
        raise ValueError('Reviewed sequence belongs to another run')
    if reviewed:
        wanted = set(reviewed['selected_ids']) | set(reviewed['core_ids'])
        if wanted - by_id.keys():
            raise ValueError('Reviewed sequence contains unavailable request IDs')
        core = set(reviewed['core_ids'])
        related = wanted - core
        reasons = {key: 'reviewed action evidence' if key in core else 'reviewed structural context' for key in wanted}
    else:
        by_sender = defaultdict(list)
        for t in padded:
            if t['sender'].get('utid') is not None:
                by_sender[t['sender']['utid']].append(t)
        times = {key: [t['ts_ns'] for t in values] for key, values in by_sender.items()}
        related, visited = set(), set()
        queue = deque((key, 0) for key in sorted(core))
        while queue:
            key, depth = queue.popleft()
            if key in visited:
                continue
            visited.add(key)
            t = by_id[key]
            thread, ts, dur = t['receiver'].get('utid'), t.get('server_ts_ns'), t.get('server_duration_ns')
            if thread is None or ts is None or not dur or dur <= 0 or depth >= 4:
                continue
            values = by_sender.get(thread, [])
            a, b = bisect_left(times.get(thread, []), ts), bisect_left(times.get(thread, []), ts+dur)
            for child in values[a:b]:
                if child['id'] != key and child['id'] not in core:
                    related.add(child['id']); reasons[child['id']] = 'nested on serving thread of ' + key
                    queue.append((child['id'], depth+1))
        # Lifecycle messages on other threads are candidates, not fabricated nesting edges.
        if core:
            low = min(by_id[key]['ts_ns'] for key in core)-SECOND//10
            high = max(by_id[key]['ts_ns'] for key in core)+SECOND
            browser = run.get('browser_package')
            for t in padded:
                names = [t[side].get('process') or '' for side in ('sender', 'receiver')]
                agent_or_browser = any(t[side].get('upid') in target for side in ('sender', 'receiver')) or (
                    bool(browser) and any(n == browser or n.startswith(browser+':') for n in names))
                if low <= t['ts_ns'] < high and agent_or_browser and t.get('method') in {
                        'scheduleTransaction', 'activityPaused', 'activityStopped', 'startActivity',
                        'activityTopResumedStateLost', 'finishDrawing'} and t['id'] not in core:
                    related.add(t['id']); reasons[t['id']] = 'nearby lifecycle candidate; cross-thread causality unverified'
    selected = core | related
    # Keep a bounded background sample; always retain every selected core/related request.
    context = [t for t in window if t['id'] not in selected and
               any(t[side].get('upid') in target for side in ('sender', 'receiver'))]
    context_ids = {t['id'] for t in context[:200]}
    display = []
    for t in ordered:
        if t['id'] not in selected | context_ids:
            continue
        role = 'core' if t['id'] in core else 'related' if t['id'] in related else 'context'
        display.append({**t, 'role': role, 'offset_s': (t['ts_ns']-origin)/SECOND,
                        'selection_reason': reasons.get(t['id'], 'Agent background context; not attributed to action')})
    inventory = Counter((t['role'], t.get('interface') or 'unresolved',
                         t.get('method') or (hex(t['code']) if isinstance(t.get('code'), int) else 'unknown')) for t in display)
    return {'schema_version': 1, 'run_id': run['id'], 'scope': scope,
            'time_origin_ns': origin, 'time_origin': labels[0] if valid else 'trace start (task markers unavailable)',
            'task_window_valid': valid, 'task_start_ns': start, 'task_end_ns': end,
            'core_status': 'reviewed' if reviewed else 'candidate',
            'counts': {'input_requests': len(by_id), 'task_requests': len(window) if valid else None,
                       'core': len(core), 'related': len(related), 'action_requests': len(selected),
                       'context': len(context), 'context_shown': len(context_ids)},
            'requests': display,
            'inventory': [{'role': role, 'interface': interface, 'method': method, 'count': n}
                          for (role, interface, method), n in sorted(inventory.items(), key=lambda item: (-item[1], item[0]))],
            'markers': [{**m, 'offset_s': (m['boottime_ns']-origin)/SECOND} for m in run.get('markers', [])
                        if isinstance(m.get('boottime_ns'), int)],
            'limits': ['Requests count once by outgoing ID; sync returns are not extra requests.',
                       'Candidate labels and chronological adjacency do not prove action causality or cross-thread handoffs.',
                       'No cloud transport, Binder payload, HTTP request or decoded scheduleTransaction lifecycle payload.',
                       'Context is limited to the first 200 Agent requests; all selected action requests are retained.']}
