const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createHarness} = require('./frontend_harness.cjs');
const {sandbox, element, run, html} = createHarness();
const fixture = JSON.parse(fs.readFileSync(path.join(__dirname, 'fixtures/action_sequence.json'), 'utf8'));
const gpt = {id:'gpt-old', target_package:'com.openai.chatgpt', status:'complete', created_at:'2026-11-29T20:00:00Z', mode:'trace', workload:'W1'};
const newest = {...gpt, id:'gpt-new', created_at:'2026-11-30T20:00:00Z'};
const gemini = {...gpt, id:'gemini', target_package:'com.google.android.googlequicksearchbox'};
const geminiRequest = {...fixture.requests.find(r => r.role === 'core'), id:'gemini-only', method:'startActivity', sender:{process:'com.google.android.googlequicksearchbox:search', upid:12, pid:120, tid:120}};
function summary(sequence) {return {transaction_count:5674, peer_process_count:9, direction_counts:{outgoing:42}, matched_sync_calls:3,
  sync_latency_ms:{median:.52,p95:6.32}, warnings:[], top_peers:[], interfaces:[], candidate_paths:[], unidentified_interface_count:0,
  action_sequence:sequence, timeline:[{second:0,incoming:1,outgoing:2,internal:0}], edges:[], markers:[]};}
const summaries = {'gpt-old': summary(fixture), 'gpt-new':summary(fixture), gemini:summary({...fixture, core_status:'candidate', counts:{...fixture.counts,core:1},requests:[geminiRequest]})};
let pendingResolve;
let delay = false;
let fail = false;
let noSummary = new Set();
const requests=[];
sandbox.fetch = async url => {
  requests.push(url); if(fail) throw Error('offline');
  const [, , , id, name] = url.split('/');
  if(delay && id === 'gpt-new' && name === 'summary.json') return new Promise(resolve => {pendingResolve = () => resolve({ok:true,json:async()=>summaries[id]});});
  return {ok:true,json:async()=>name === 'artifacts' ? (noSummary.has(id) ? [] : ['summary.json']) : summaries[id]};
};
async function choose(agent) {element('visualization-agent').value=agent;await element('visualization-agent').onchange();}
async function main() {
  assert.equal(element('visualization-agent').value,'');
  assert.equal(element('visualization-content').hidden,true);
  await choose('');
  await run('refreshVisualization()'); assert.equal(requests.length,0);
  sandbox.runs=[gpt,gemini,newest,{...gpt,id:'baseline',mode:'baseline'},{...gpt,id:'recording',status:'recording'}];
  run('visualizationRuns=runs; active="gpt-old"');
  await choose('gpt');
  assert.equal(element('visualization-content').hidden,false);
  assert.match(element('visualization-source').textContent,/gpt-new.*Latest completed run for this agent/);
  assert.equal(element('visualization-core').textContent,'6');
  assert.equal(element('sequence-options').hidden,true);
  assert.equal(element('visualization-analysis').open,false);
  const before=requests.length;await run('refreshVisualization()');assert.equal(requests.length,before,'polls should not reload unchanged data');
  await choose('gemini');
  assert.equal(run('active'),'gpt-old','visualization must not change the recorded/edited run');
  assert.equal(element('visualization-core').textContent,'1');
  assert.match(element('sequence-status').textContent,/candidate.*not reviewed/);
  assert.match(element('sequence').textContent,/Gemini/);
  assert.doesNotMatch(element('sequence').textContent,/GPT/);
  await choose('');assert.equal(element('visualization-content').hidden,true);assert.equal(element('sequence').children.length,0);
  delay=true;element('visualization-agent').value='gpt';const slow=element('visualization-agent').onchange();
  await new Promise(resolve=>setImmediate(resolve));assert.ok(pendingResolve);
  await choose('gemini');pendingResolve();await slow;
  assert.equal(element('visualization-core').textContent,'1');assert.match(element('sequence').textContent,/Gemini/);
  element('visualization-agent').value='gpt';const slowAgain=element('visualization-agent').onchange();
  await new Promise(resolve=>setImmediate(resolve));await choose('');pendingResolve();await slowAgain;
  assert.equal(element('visualization-content').hidden,true);assert.equal(element('sequence').children.length,0);delay=false;
  run('active=""');await choose('gpt');assert.match(element('visualization-source').textContent,/gpt-new.*Latest completed/);
  noSummary.add('gpt-new');await choose('gpt');assert.match(element('visualization-source').textContent,/gpt-old/);
  noSummary.add('gpt-old');await choose('gpt');assert.equal(element('visualization-content').hidden,true);assert.match(element('visualization-empty').textContent,/No completed trace data for GPT/);
  noSummary.clear();fail=true;await choose('gpt');assert.equal(element('visualization-retry').hidden,false);assert.match(element('visualization-empty').textContent,/Unable to load/);
  fail=false;await element('visualization-retry').onclick();assert.equal(element('visualization-content').hidden,false);assert.equal(element('visualization-retry').hidden,true);
  const section=html.slice(html.indexOf('<section id="results"'),html.indexOf('<h2>Experiment evaluation'));
  assert.doesNotMatch(section, /\p{Script=Han}/u);
  assert.doesNotMatch(fs.readFileSync(path.join(__dirname, '../backend/web/app.js'), 'utf8'), /\p{Script=Han}/u);
  assert.match(section, />None<\/option>/);
  assert.match(section, /lang="en"/);
  assert.match(run('warningText("Task marker outside trace: browser_launched")'),/Browser launched/);
  assert.match(run('warningText("The trace contains no recognizable Binder events.")'),/no recognizable/);
  assert.doesNotMatch(section, /value="latest"/);
  console.log('PASS: Per-agent latest results, GPT/Gemini isolation, independent history, newest fallback, loading races, None cancellation, empty data, retry and English UI.');
}
main().catch(error=>{console.error(error);process.exitCode=1;});
