"""Record one Perfetto trace per phone-local task. Never reads Gemini credentials."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET
from datetime import datetime, timezone

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from backend import analyzer, collector

PACKAGE = 'edu.cs211.androidworld'
TASKS = ('MarkorCreateNote', 'MarkorEditNote', 'MarkorMoveNote')


def now():
    return datetime.now(timezone.utc).isoformat()


class Phone:
    def __init__(self, serial):
        self.serial = serial

    def read(self, path):
        return collector.adb('shell', 'run-as', PACKAGE, 'cat', path, serial=self.serial)

    def prefs(self, name):
        if name not in ('runner', 'settings'):
            raise ValueError('Only non-secret preferences may be read.')
        return {n.attrib['name']: n.text for n in ET.fromstring(self.read(f'shared_prefs/{name}.xml'))}

    def result(self, run_id):
        if not re.fullmatch(r'aw_[a-f0-9]{16}', run_id):
            raise ValueError('Invalid phone run identity')
        return json.loads(self.read(f'files/runs/{run_id}/result.json'))

    def bundle(self, run_id):
        return {'result': self.result(run_id), 'events': [json.loads(line) for line in
                self.read(f'files/runs/{run_id}/events.jsonl').splitlines() if line.strip()]}


def capture(serial, task, root):
    phone = Phone(serial)
    old_id = phone.prefs('runner').get('last_run')
    if old_id and phone.result(old_id)['status'] in ('initializing', 'running'):
        raise RuntimeError('A phone task is already active; refusing setup automation.')
    run_id = uuid.uuid4().hex
    folder = root/run_id
    folder.mkdir(parents=True, exist_ok=False)
    packages = collector.packages(serial)
    run = {'id': run_id, 'status': 'preparing', 'serial': serial, 'created_at': now(),
           'target_package': PACKAGE, 'target_uid': packages[PACKAGE], 'packages': packages,
           'workload': 'ANDROIDWORLD', 'task_name': task, 'mode': 'trace', 'repetition': 1,
           'diagnostic': True, 'formal_trial': False, 'device_label': 'OPPO Find X7 / PHZ110',
           'conditions': 'Phone-local agent; cloud Gemini; seeded synthetic Markor task; Perfetto enabled',
           'duration_seconds': 600, 'markers': [], 'notes': 'Three-task trace pilot; not W0/W1/W2 formal data.'}
    analyzer.save_json(folder/'metadata.json', run)
    ready, go = folder/'capture.ready', folder/'capture.go'
    env = dict(os.environ, ANDROIDWORLD_CAPTURE_HANDSHAKE=str(ready))
    helper = subprocess.Popen([sys.executable, str(Path(__file__).with_name('Start-PhoneWorkload.py')), serial, task],
                              env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding='utf-8')
    recorder = collector.Recording(run, folder)
    started = False
    try:
        deadline = time.monotonic()+75
        while not ready.exists():
            if helper.poll() is not None:
                raise RuntimeError('Phone setup failed: '+helper.communicate()[0])
            if time.monotonic() > deadline:
                raise TimeoutError('Phone setup did not reach the Start confirmation.')
            time.sleep(.2)
        recorder.start()
        started = True
        run.update(status='recording', recording_at=now())
        analyzer.save_json(folder/'metadata.json', run)
        go.write_text('capture started', encoding='utf-8')
        output, _ = helper.communicate(timeout=25)
        match = re.search(r'STARTED\s+'+task+r'\s+(aw_[a-f0-9]{16})', output)
        if helper.returncode or not match:
            raise RuntimeError('Task start failed: '+output)
        native_id = match.group(1)
        run['phone_run_id'] = native_id
        analyzer.save_json(folder/'metadata.json', run)
        print(json.dumps({'phase':'task_started', 'task':task, 'capture_id':run_id, 'phone_run_id':native_id}), flush=True)
        deadline = time.monotonic()+740
        while True:
            result = phone.result(native_id)
            if result['status'] not in ('running', 'initializing') and result.get('finished_elapsed_ns'):
                break
            if time.monotonic()>deadline:
                raise TimeoutError('Phone did not finalize its run journal.')
            time.sleep(1)
        time.sleep(1)
        recorder.collect(True)
        started = False
        bundle = phone.bundle(native_id)
        analyzer.save_json(folder/'phone_run.json', bundle)
        run['markers'] = [{'label':label, 'boottime_ns':result[key], 'source':'android_elapsed_realtime'}
                          for label, key in [('task_start','started_elapsed_ns'),('task_end','finished_elapsed_ns')]]
        run.update(status='captured', outcome='success' if result['successful'] else 'failure',
                   phone_status=result['status'], finished_at=now(), trace_bytes=(folder/'capture.pftrace').stat().st_size)
        analyzer.save_json(folder/'metadata.json', run)
        print(json.dumps({'phase':'captured', 'task':task, 'successful':result['successful'], 'capture_id':run_id}), flush=True)
        return folder
    except BaseException as error:
        run.update(status='failed', failed_stage='capture', error=str(error), finished_at=now())
        analyzer.save_json(folder/'metadata.json', run)
        raise
    finally:
        if helper.poll() is None:
            helper.terminate()
        if started:
            recorder.collect(True)


def analyze(folder):
    from perfetto.trace_processor import TraceProcessor
    from backend.phone_trace import build
    run = json.loads((folder/'metadata.json').read_text(encoding='utf-8'))
    bundle = json.loads((folder/'phone_run.json').read_text(encoding='utf-8'))
    trace = folder/'capture.pftrace'
    begun = time.monotonic()
    runner_tx, summary = analyzer.analyze(trace, run)
    markor_run = dict(run, target_package='net.gsantner.markor', target_uid=run['packages']['net.gsantner.markor'])
    markor_tx, markor_summary = analyzer.analyze(trace, markor_run)
    with TraceProcessor(trace=str(trace)) as tp:
        bounds = analyzer.rows(tp, 'SELECT * FROM trace_bounds')[0]
        clocks = analyzer.rows(tp, "SELECT * FROM clock_snapshot WHERE clock_name='BOOTTIME'")
    timeline = build(bundle, bounds, clocks, runner_tx, markor_tx, summary['warnings'])
    summary['phone_workload'] = timeline
    analyzer.save_json(folder/'phone_timeline.json', timeline)
    analyzer.export(folder, runner_tx, summary)
    (folder/'markor').mkdir(exist_ok=True)
    analyzer.export(folder/'markor', markor_tx, markor_summary)
    run.update(status='complete', analysis_wall_seconds=time.monotonic()-begun,
               task_trace_covered=timeline['alignment']['task_fully_covered'])
    analyzer.save_json(folder/'metadata.json', run)
    print(json.dumps({'phase':'analyzed', 'task':run['task_name'], 'task_success':timeline['successful'],
                      'trace_covered':run['task_trace_covered'], 'runner_requests':timeline['runner_task_requests'],
                      'markor_requests':timeline['markor_task_requests'], 'warnings':timeline['trace_warnings']}), flush=True)
    return timeline


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--task', choices=TASKS, action='append')
    parser.add_argument('--analyze-only', action='store_true')
    args = parser.parse_args()
    if args.analyze_only:
        folders = [p.parent for p in args.output.glob('*/phone_run.json')]
    else:
        folders = [capture(args.serial, task, args.output) for task in args.task or TASKS]
    for folder in folders:
        analyze(folder)
