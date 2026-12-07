"""Read-only development observer. Never sends input or reads API credentials."""
import json
import pathlib
import subprocess
import sys
import xml.etree.ElementTree as ET

sys.stdout.reconfigure(encoding='utf-8')

serial = sys.argv[1]
command = ['adb', '-s', serial, 'shell', 'run-as', 'edu.cs211.androidworld', 'cat']
def read(path):
    return subprocess.check_output(command + [path], text=True, encoding='utf-8')

preferences = ET.fromstring(read('shared_prefs/runner.xml'))
run_id = next(node.text for node in preferences if node.attrib.get('name') == 'last_run')
result = json.loads(read(f'files/runs/{run_id}/result.json'))
events = []
for line in read(f'files/runs/{run_id}/events.jsonl').splitlines():
    try:
        events.append(json.loads(line))
    except json.JSONDecodeError:
        pass  # A final event may still be being appended.
print(json.dumps({key: result.get(key) for key in (
    'run_id', 'status', 'task', 'model', 'steps', 'decisions', 'successful',
    'evaluator_success', 'error', 'error_type', 'evaluation_detail')}, ensure_ascii=False))
print('phases:', [event['phase'] for event in events][-10:])
for event in events[-4:]:
    if event['phase'] != 'observation':
        print(json.dumps(event, ensure_ascii=False))
destination = pathlib.Path(__file__).resolve().parent.parent / 'runs' / 'androidworld-phone-validation'
destination.mkdir(parents=True, exist_ok=True)
(destination / (run_id + '.json')).write_text(json.dumps(
    {'result': result, 'events': events}, ensure_ascii=False, indent=2), encoding='utf-8')
