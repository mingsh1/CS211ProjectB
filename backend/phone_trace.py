"""Join phone-local AndroidWorld timing with observed Binder requests, without causal claims."""
from collections import Counter

SECOND = 10**9


def build(bundle, bounds, clocks, runner_requests, markor_requests, warnings=()):
    result, events = bundle['result'], bundle['events']
    boot = [row for row in clocks if row.get('clock_name') == 'BOOTTIME']
    if not boot:
        raise ValueError('Trace has no BOOTTIME clock mapping; cannot align phone events.')
    offsets = [row['ts'] - row['clock_value'] for row in boot]
    if max(offsets) - min(offsets) > 1000:
        raise ValueError('BOOTTIME mapping changes inside trace; refusing a constant-offset join.')
    offset = offsets[0]
    start, end = result['started_elapsed_ns'] + offset, result['finished_elapsed_ns'] + offset
    if end <= start:
        raise ValueError('Invalid phone task time bounds.')
    covered = bounds['start_ts'] <= start < end <= bounds['end_ts']

    def count(requests, a, b):
        return sum(a <= tx['ts_ns'] < b for tx in requests)

    spans, network, observation_starts = [], [], {}
    observations = {event['data']['step']: event['data']['ui_elements']
                    for event in events if event['phase'] == 'observation'}
    for event in events:
        phase, data = event['phase'], event['data']
        timestamp = event['elapsed_ns'] + offset
        if phase == 'observation_requested':
            observation_starts[data['step']] = timestamp
        if phase == 'network_phase':
            network.append({'offset_s': (timestamp-start)/SECOND, 'state': data['state']})
        if phase not in {'model_response', 'action_executed', 'observation'}:
            continue
        observing = phase == 'observation'
        if observing and data['step'] not in observation_starts:
            raise ValueError('Observation has no matching requested timestamp.')
        duration = timestamp-observation_starts[data['step']] if observing else data['duration_ns']
        if duration < 0 or timestamp-duration < start or timestamp > end:
            raise ValueError('Phone duration falls outside its task window.')
        is_model = phase == 'model_response'
        action = data.get('action', {})
        target = next((node for node in observations.get(data['step'], [])
                       if node['index'] == action.get('index')), {})
        overlaps = [tx for tx in runner_requests if timestamp-duration <= tx['ts_ns'] < timestamp]
        controls = {'dispatchGesture', 'performAccessibilityAction', 'performGlobalAction'}
        chosen = sorted(overlaps, key=lambda tx: (tx.get('method') not in controls, tx['ts_ns']))[:8]
        examples = [dict(id=tx['id'], offset_s=(tx['ts_ns']-start)/SECOND,
                         interface=tx.get('interface'), method=tx.get('method'),
                         sender=tx.get('sender',{}).get('process'), receiver=tx.get('receiver',{}).get('process'))
                    for tx in sorted(chosen, key=lambda tx: tx['ts_ns'])]
        spans.append({'kind': 'observation' if observing else 'model_api' if is_model else 'action', 'step': data['step'],
                      'label': ('Observe ' if observing else 'API ') + str(data['step']+1) if observing or is_model else data['action']['action_type'],
                      'action': data.get('action'),
                      'target': {k: target.get(k) for k in ('text', 'description', 'resource_id')} if target else None,
                      'provider_metadata': data.get('provider_metadata'),
                      'observed_elements': len(data['ui_elements']) if observing else None,
                      'binder_examples': examples,
                      'start_s': (timestamp-duration-start)/SECOND, 'duration_s': duration/SECOND,
                      'runner_requests': count(runner_requests, timestamp-duration, timestamp),
                      'markor_requests': count(markor_requests, timestamp-duration, timestamp)})
    bins = []
    for second in range(int((end-start)//SECOND)+1):
        a, b = start+second*SECOND, min(end, start+(second+1)*SECOND)
        bins.append({'second': second, 'runner': count(runner_requests, a, b),
                     'markor': count(markor_requests, a, b)})
    counts = Counter(event['phase'] for event in events)
    return {'schema_version': 1, 'task': result['task'], 'phone_run_id': result['run_id'],
            'seed': result['seed'], 'model': result['model'], 'resolved_model': result.get('resolved_model'),
            'thinking_level': result.get('thinking_level'), 'status': result['status'],
            'successful': result['successful'], 'evaluator_success': result['evaluator_success'],
            'evaluation_detail': result.get('evaluation_detail'), 'error': result.get('error'),
            'duration_s': (end-start)/SECOND, 'task_start_ns': start, 'task_end_ns': end,
            'trace_start_ns': bounds['start_ts'], 'trace_end_ns': bounds['end_ts'],
            'alignment': {'source': 'Android elapsedRealtimeNanos → Perfetto BOOTTIME clock snapshot',
                          'offset_ns': offset, 'offset_spread_ns': max(offsets)-min(offsets),
                          'task_fully_covered': covered},
            'runner_task_requests': count(runner_requests, start, end),
            'markor_task_requests': count(markor_requests, start, end),
            'model_api_wall_s': sum(s['duration_s'] for s in spans if s['kind']=='model_api'),
            'action_wall_s': sum(s['duration_s'] for s in spans if s['kind']=='action'),
            'observation_wall_s': sum(s['duration_s'] for s in spans if s['kind']=='observation'),
            'decisions': counts['model_response'], 'actions': counts['action_executed'],
            'rejected_actions': counts['action_rejected'], 'unexecuted_actions': counts['action_not_executed'],
            'spans': spans, 'network_events': network, 'binder_bins': bins,
            'trace_warnings': list(warnings),
            'limits': ['API wall time includes network, provider waiting and retries; cloud execution is not traced.',
                       'Binder counts within an action/API interval show temporal overlap, not proven causality.',
                       'Action duration includes accessibility observation validation and execution.',
                       'Runner and Markor counts may overlap; do not add them as unique system requests.']}
