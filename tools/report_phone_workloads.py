"""Build a local, self-contained interactive report from captured phone task traces."""
import argparse
from collections import Counter
import hashlib
import html
import json
from pathlib import Path
import sys
import zipfile

REPOSITORY = Path(__file__).resolve().parents[1]


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def report(root):
    rows = []
    for path in (root/'runs').glob('*/phone_timeline.json'):
        timeline = json.loads(path.read_text(encoding='utf-8'))
        metadata = json.loads(path.with_name('metadata.json').read_text(encoding='utf-8'))
        summary = json.loads(path.with_name('summary.json').read_text(encoding='utf-8'))
        transactions = json.loads(path.with_name('transactions.json').read_text(encoding='utf-8'))
        inside = [tx for tx in transactions if timeline['task_start_ns'] <= tx['ts_ns'] < timeline['task_end_ns']]
        methods = Counter((tx.get('interface'), tx.get('method')) for tx in inside)
        timeline['observed_control_calls'] = {method: methods['IAccessibilityServiceConnection', method]
                  for method in ('dispatchGesture','performAccessibilityAction','performGlobalAction')}
        timeline['node_queries'] = methods['IAccessibilityServiceConnection','findAccessibilityNodeInfoByAccessibilityId']
        rows.append(dict(timeline=timeline,metadata=metadata,summary=summary,folder=path.parent))
    order = {'MarkorCreateNote':0,'MarkorEditNote':1,'MarkorMoveNote':2}
    rows.sort(key=lambda row: (order.get(row['timeline']['task'],9),row['metadata']['created_at']))
    if not rows: raise ValueError('No analyzed phone traces found')
    manifest = {'scope':'OPPO three-task rootless trace pilot; single seed and repetition; not formal W0/W1/W2',
                'runs':[], 'analysis_sources':{name:sha(REPOSITORY/name) for name in
                    ['backend/analyzer.py','backend/sequence.py','backend/phone_trace.py','backend/web/phone_timeline.js']}}
    table = []
    md = ['# AndroidWorld OPPO 真机 trace 试跑', '',
          'OPPO Find X7 / PHZ110，Android 16，无 root。每项 seed 30、一次运行。实际文件评分与 trace 质量分别核验。', '',
          '| 任务 | 文件评分 | 耗时 s | API 往返 s | 决策 / 动作 | Runner Binder | Markor Binder |',
          '| --- | --- | ---: | ---: | ---: | ---: | ---: |']
    for row in rows:
        t,m,s,folder = row['timeline'],row['metadata'],row['summary'],row['folder']
        md.append(f"| {t['task']} | {'PASS' if t['successful'] else 'FAIL'} | {t['duration_s']:.3f} | {t['model_api_wall_s']:.3f} | {t['decisions']} / {t['actions']} | {t['runner_task_requests']} | {t['markor_task_requests']} |")
        trace = f"runs/{folder.name}/capture.pftrace"
        table.append('<tr><td>'+html.escape(t['task'])+'</td><td>'+('PASS' if t['successful'] else 'FAIL')+
            f"</td><td>{t['duration_s']:.3f}</td><td>{t['model_api_wall_s']:.3f}</td><td>{t['decisions']} / {t['actions']}</td>"+
            f"<td>{t['runner_task_requests']}</td><td>{t['markor_task_requests']}</td>"+
            '<td><a href="'+trace+'">trace</a> · <a href="runs/'+folder.name+'/phone_timeline.json">JSON</a></td></tr>')
        manifest['runs'].append({'capture_id':folder.name,'phone_run_id':t['phone_run_id'],'task':t['task'],
            'model':t['resolved_model'] or t['model'],'thinking_level':t['thinking_level'],'seed':t['seed'],
            'successful':t['successful'],'duration_s':t['duration_s'],'model_api_wall_s':t['model_api_wall_s'],
            'runner_task_requests':t['runner_task_requests'],'markor_task_requests':t['markor_task_requests'],
            'clock_alignment':t['alignment'],'trace_warnings':t['trace_warnings'],
            'trace_bytes':(folder/'capture.pftrace').stat().st_size,'trace_sha256':sha(folder/'capture.pftrace'),
            'phone_evidence_sha256':sha(folder/'phone_run.json'),'summary_sha256':sha(folder/'summary.json')})
    md += ['', '## 分析', '']
    for row in rows:
        t=row['timeline']
        md.append(f"- {t['task']}：API 往返占总时间 {100*t['model_api_wall_s']/t['duration_s']:.1f}%；观察 UI {t['observation_wall_s']:.3f} 秒，动作调用 {t['action_wall_s']:.3f} 秒；观测到 {t['node_queries']} 次无障碍节点查询。控制调用：{t['observed_control_calls']}。")
    quality_text = f"{len(rows)} 项中 {sum(r['timeline']['successful'] for r in rows)} 项文件评分通过；{sum(r['timeline']['alignment']['task_fully_covered'] for r in rows)} 段 trace 完整覆盖；{sum(bool(r['timeline']['trace_warnings']) for r in rows)} 段报告质量警告。时钟偏移和变化范围见 evidence_manifest.json。"
    md += ['', quality_text,
           'Runner 的主要对端包括 system_server、Markor 和外部存储提供者。大量 Binder 活动对应无障碍查询及查询结果回调。',
           '新建、修改中的文本操作出现 performAccessibilityAction；移动任务主要出现 dispatchGesture。这里仅报告观测到的方法名，未解析 Binder 参数或消息内容。', '',
           '## 如何查看', '',
           '打开 index.html，在下拉框切换任务；点击观察、API 或动作区间，查看原生步骤、时间范围及同一时间段的 Binder 示例 slice ID。',
           '原始 capture.pftrace、phone_run.json、transactions.json 和 summary.json 位于各 runs/<capture-id>/ 目录。Markor 独立视角位于其 markor/ 子目录。', '',
           '## 解释边界', '',
           'API 往返时间包括网络传输、服务端等待和响应读取；trace 不显示云端模型内部执行。',
           '区间内的 Binder 请求数是时间重合关系，不自动证明动作因果关系。Runner 与 Markor 的计数存在交集，不能相加当作系统唯一请求数。',
           '其余耗时还包括准备、启动、显式等待及独立评分；不是 CPU 占用或能耗测量。',
           '每种任务只有一次运行，不能由此推断总体成功率，也不能与之前无 trace 的单次耗时比较来计算采集开销。',
           '本轮是三个 AndroidWorld 适配任务的诊断采集，未并入原 W0/W1/W2 正式实验。原始 trace 与界面日志仅保存在本机。', '']
    (root/'analysis.md').write_text('\n'.join(md),encoding='utf-8')
    (root/'evidence_manifest.json').write_text(json.dumps(manifest,indent=2,ensure_ascii=False)+'\n',encoding='utf-8')
    payload=json.dumps([row['timeline'] for row in rows],ensure_ascii=False).replace('<','\\u003c')
    library=(REPOSITORY/'backend/web/phone_timeline.js').read_text(encoding='utf-8')
    document='''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'">
<title>AndroidWorld · OPPO Trace Timeline</title><style>
body{font:16px/1.55 system-ui,sans-serif;color:#172b3a;background:#f3f6fa;margin:0}main{max-width:1250px;margin:auto;padding:28px}
section{background:white;border:1px solid #dbe3ec;border-radius:12px;padding:22px;margin:18px 0}h1,h2,h3{line-height:1.2}table{border-collapse:collapse;width:100%;font-size:14px}td,th{padding:11px;text-align:left;border-bottom:1px solid #e2e8f0}a{color:#075985}select{font:inherit;padding:8px;max-width:100%}pre{background:#f1f5f9;border-radius:8px;padding:14px;font-size:12px;max-height:340px;overflow:auto}svg{font-family:system-ui,sans-serif}svg [role=button]{cursor:pointer}svg [role=button]:focus{outline:3px solid #e87900}.table{overflow-x:auto}.muted{color:#526575}
</style><main><h1>AndroidWorld · OPPO 真机 Trace</h1><p>Find X7 · Android 16 · 无 root · '''+html.escape(' / '.join(sorted({str(r['timeline']['resolved_model'] or r['timeline']['model'])+' · '+str(r['timeline']['thinking_level'])+' · Seed '+str(r['timeline']['seed']) for r in rows})))+'''</p>
<section><h2>本轮结果</h2><div class="table"><table><thead><tr><th>任务</th><th>评分</th><th>总耗时 s</th><th>API 往返 s</th><th>决策 / 动作</th><th>Runner Binder</th><th>Markor Binder</th><th>原始文件</th></tr></thead><tbody>'''+''.join(table)+'''</tbody></table></div><p class="muted">各项仅一次运行；两类 Binder 计数可能重合。原始 trace 和界面日志仅在本机保存。</p></section>
<section><label for="task">查看任务 </label><select id="task"></select><div id="phone"></div></section>
<section><h2>如何解读</h2><p>紫色：观察 UI；蓝色：模型 API 往返；绿色：执行动作。下方两行是同一时钟上的 Binder 请求频率，各自按峰值缩放。</p><p>'''+html.escape(quality_text)+'''API 耗时包含网络及服务端等待；云端推理内部不可见。点击区间可查看 Binder 示例 slice ID，时间重合不自动证明因果。</p><p><a href="analysis.md">详细分析</a> · <a href="evidence_manifest.json">证据哈希与时钟核验</a></p></section></main>
<script>'''+library+'''</script><script>const models='''+payload+''';const select=document.getElementById('task');models.forEach((model,i)=>{const option=document.createElement('option');option.value=i;option.textContent=model.task;select.append(option)});select.onchange=()=>window.PhoneTimeline.render(document.getElementById('phone'),models[Number(select.value)]);select.value='0';select.onchange();</script></html>'''
    (root/'index.html').write_text(document,encoding='utf-8')
    with zipfile.ZipFile(root/'trace-pilot.zip','w',zipfile.ZIP_DEFLATED,compresslevel=3) as archive:
        for path in [root/'index.html',root/'analysis.md',root/'evidence_manifest.json',*(root/'runs').rglob('*.json'),*(root/'runs').rglob('*.jsonl'),*(root/'runs').rglob('*.csv'),*(root/'runs').rglob('*.pftrace')]:
            archive.write(path,path.relative_to(root))
    print(json.dumps(manifest,ensure_ascii=False,indent=2))


if __name__=='__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('root',type=Path)
    report(parser.parse_args().root)
