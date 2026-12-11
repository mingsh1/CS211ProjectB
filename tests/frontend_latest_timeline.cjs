const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createHarness} = require('./frontend_harness.cjs');
const {sandbox, element, run} = createHarness();
const fixture = JSON.parse(fs.readFileSync(path.join(__dirname, 'fixtures/action_sequence.json'), 'utf8'));
const old = {id:'old-history',target_package:'com.openai.chatgpt',workload:'W0',mode:'trace',status:'complete',
  created_at:'2026-11-28T20:00:00Z',finished_at:'2026-11-28T20:01:00Z',markers:[]};
const previous = {...old,id:'previous-result',workload:'W2',created_at:'2026-11-29T20:00:00Z',finished_at:'2026-11-29T20:01:00Z'};
const geminiPrevious = {...old,id:'gemini-previous',target_package:'com.google.android.googlequicksearchbox',
  created_at:'2026-11-27T20:00:00Z',finished_at:'2026-11-27T20:01:00Z'};
const fresh = {...old,id:'new-w1',workload:'W1',target_package:'com.google.android.googlequicksearchbox',
  created_at:'2026-11-30T20:00:00Z',finished_at:null,status:'recording'};
const summary = {transaction_count:42,peer_process_count:2,direction_counts:{outgoing:20,incoming:22},
  matched_sync_calls:2,sync_latency_ms:{median:1,p95:2},warnings:[],top_peers:[],interfaces:[],
  candidate_paths:[],unidentified_interface_count:0,action_sequence:fixture,edges:[],markers:[],
  timeline:[{second:0,incoming:22,outgoing:20,internal:0}]};
let runs=[old,previous,geminiPrevious];
const fetched=[];
sandbox.fetch = async url => {
  fetched.push(url);
  let data;
  if(url==='/api/runs') data=runs;
  else if(url.endsWith('/artifacts')) data=['summary.json'];
  else if(url.endsWith('/quality')) data={valid:true,issues:[]};
  else if(url.endsWith('/summary.json')) data=summary;
  else throw Error('Unexpected URL: '+url);
  return {ok:true,json:async()=>data};
};
const source=()=>element('visualization-source').textContent;
async function main() {
  assert.equal(element('visualization-agent').value,'');
  element('visualization-agent').value='gemini';await element('visualization-agent').onchange();
  run('active="old-history"');
  await run('refresh()');
  assert.match(source(),/gemini-p.*Latest completed run for this agent/);
  assert.match(element('visualization-context').textContent,/Gemini.*W0/);
  const summaryLoads=()=>fetched.filter(url=>url.endsWith('/summary.json')).length;
  const before=summaryLoads();
  runs.push(fresh);await run('refresh()');
  assert.match(source(),/gemini-p/);
  fresh.status='analyzing';await run('refresh()');
  assert.match(source(),/gemini-p/);
  assert.equal(summaryLoads(),before,'recording and analysis must retain the last rendered result');
  fresh.status='complete';fresh.finished_at='2026-11-30T20:02:00Z';await run('refresh()');
  assert.match(source(),/new-w1.*Latest completed run for this agent.*Completed/);
  assert.match(element('visualization-context').textContent,/Gemini.*W1/);
  assert.equal(run('active'),'old-history','automatic timeline updates must preserve the history/outcome form');
  element('history').value='old-history';await element('history').onchange();
  assert.match(source(),/new-w1/,'selecting old history must not pin the timeline');
  const voice={...previous,id:'new-w2',workload:'W2',created_at:'2026-12-01T20:00:00Z',finished_at:'2026-12-01T20:01:00Z',outcome:'failure'};
  runs.push(voice);await run('refresh()');
  assert.match(source(),/new-w1/,'a completed GPT run must not replace the Gemini view');
  element('visualization-agent').value='gpt';await element('visualization-agent').onchange();
  assert.match(source(),/new-w2/);assert.match(element('visualization-context').textContent,/GPT.*W2/);
  // A task failure can still have a completed, useful trace. Failed capture and baseline runs cannot replace it.
  runs.push({...voice,id:'failed-capture',status:'failed',finished_at:'2026-12-02T20:00:00Z'},
    {...voice,id:'baseline',mode:'baseline',finished_at:'2026-12-02T21:00:00Z'});
  await run('refresh()');assert.match(source(),/new-w2/);
  const nextGpt={...voice,id:'gpt-follow',status:'recording',created_at:'2026-12-02T22:00:00Z',finished_at:null};
  runs.push(nextGpt);await run('refresh()');assert.match(source(),/new-w2/);
  nextGpt.status='analyzing';await run('refresh()');assert.match(source(),/new-w2/);
  nextGpt.status='complete';nextGpt.finished_at='2026-12-02T22:01:00Z';await run('refresh()');
  assert.match(source(),/gpt-foll/,'the GPT view must automatically follow a new GPT completion');
  element('visualization-agent').value='gemini';await element('visualization-agent').onchange();
  assert.match(source(),/new-w1.*Latest completed run for this agent/);
  const completedLater={...old,id:'finished-later',created_at:'2026-11-27T20:00:00Z',finished_at:'2026-12-03T20:00:00Z'};
  runs.push(completedLater);await run('refresh()');
  assert.match(source(),/new-w1/,'an explicit agent filter must remain selected');
  element('visualization-agent').value='gpt';await element('visualization-agent').onchange();
  assert.match(source(),/finished/,'latest completion must win over creation order');
  const unknown={...completedLater,id:'other-agent',target_package:'com.example.agent',finished_at:'2026-12-04T20:00:00Z'};
  runs.push(unknown);await run('refresh()');
  assert.match(source(),/finished/,'other packages must not replace the selected GPT result');
  runs=[];await run('refresh()');
  assert.equal(element('visualization-content').hidden,true);
  assert.match(element('visualization-empty').textContent,/No completed trace data for GPT\. Complete an experiment first/);
  console.log('PASS: Gemini and GPT independently follow their latest completed experiment, retain prior results through analysis, preserve history, exclude other agents and invalid captures, and order by completion time.');
}
main().catch(error=>{console.error(error);process.exitCode=1;});
