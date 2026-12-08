"""Development-only UI preparation. Never controls Markor during an active run."""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

serial, requested_task = sys.argv[1:3]
tasks = {'MarkorCreateNote', 'MarkorEditNote', 'MarkorMoveNote'}
if requested_task not in tasks:
    raise SystemExit('Unsupported task')
base = ['adb', '-s', serial]
def adb(*args):
    return subprocess.check_output(base + list(args), text=True, encoding='utf-8', stderr=subprocess.STDOUT)
def preferences():
    try:
        root = ET.fromstring(adb('shell', 'run-as', 'edu.cs211.androidworld', 'cat', 'shared_prefs/runner.xml'))
        return {node.attrib.get('name'): node.text or '' for node in root}
    except subprocess.CalledProcessError:
        return {}
def ui():
    path = '/sdcard/androidworld_setup.xml'
    adb('shell', 'uiautomator', 'dump', path)
    content = adb('shell', 'cat', path)
    adb('shell', 'rm', path)
    return ET.fromstring(content)
def tap(node):
    points = [int(n) for n in re.findall(r'\d+', node.attrib['bounds'])]
    adb('shell', 'input', 'tap', str((points[0] + points[2]) // 2), str((points[1] + points[3]) // 2))
def with_text(root, text):
    return next((node for node in root.iter('node') if node.attrib.get('text') == text), None)
def wait_accessibility():
    for _ in range(30):
        state = adb('shell', 'dumpsys', 'accessibility')
        if re.search(r'Bound services:.*AndroidWorld task control', state):
            time.sleep(.35)
            return
        time.sleep(.2)
    raise RuntimeError('AndroidWorld accessibility service is not bound')

previous = preferences().get('last_run', '')
if previous:
    import json
    result = json.loads(adb('shell', 'run-as', 'edu.cs211.androidworld', 'cat', f'files/runs/{previous}/result.json'))
    if result['status'] in {'initializing', 'running'}:
        raise SystemExit('A run is active; refusing UI inspection or input. Use the read-only monitor.')
adb('shell', 'am', 'start', '-W', '-n', 'edu.cs211.androidworld/.MainActivity')
services = adb('shell', 'settings', 'get', 'secure', 'enabled_accessibility_services').strip()
others = [s for s in services.split(':') if s and s != 'null' and not s.startswith('edu.cs211.androidworld/')]
adb('shell', 'settings', 'put', 'secure', 'enabled_accessibility_services', ':'.join(others) or 'null')
adb('shell', 'settings', 'put', 'secure', 'enabled_accessibility_services', services)
adb('shell', 'input', 'swipe', '550', '2150', '550', '900', '450')
root = ui()
selection = next((node for node in root.iter('node') if node.attrib.get('text') in tasks), None)
if selection is None:
    raise RuntimeError('Task selector is not visible')
if selection.attrib['text'] != requested_task:
    tap(selection)
    root = ui()
    target = with_text(root, requested_task)
    if target is None:
        raise RuntimeError('Requested task is not in selector')
    tap(target)
    root = ui()
start = with_text(root, 'START WORKLOAD')
if start is None:
    raise RuntimeError('Start workload button is not visible')
wait_accessibility()
tap(start)
root = ui()  # No workload exists yet: only the consent dialog is open.
if with_text(root, 'Start phone workload?') is None:
    raise RuntimeError('Start confirmation did not open')
confirm = next((node for node in root.iter('node') if node.attrib.get('resource-id') == 'android:id/button1'
                and node.attrib.get('text') == 'START'), None)
if confirm is None:
    raise RuntimeError('Start confirmation is missing')
wait_accessibility()
import os
from pathlib import Path
handshake = os.environ.get('ANDROIDWORLD_CAPTURE_HANDSHAKE')
if handshake:
    ready = Path(handshake)
    ready.write_text('ready', encoding='utf-8')
    deadline = time.monotonic() + 75
    while not ready.with_suffix('.go').exists():
        if time.monotonic() > deadline:
            raise TimeoutError('Trace recorder did not acknowledge the Start handshake')
        time.sleep(.1)
tap(confirm)
# From this point forward: no more UIAutomator calls or device input.
for _ in range(40):
    current = preferences()
    if current.get('last_run') and current['last_run'] != previous:
        print('STARTED', requested_task, current['last_run'])
        break
    time.sleep(.2)
else:
    raise RuntimeError('No new run journal appeared; inspect app preflight status')
