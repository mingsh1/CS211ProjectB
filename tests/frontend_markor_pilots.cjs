const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createHarness,walk} = require('./frontend_harness.cjs');
const {sandbox,element,run} = createHarness();
const root=process.env.MARKOR_PILOT_RUNS || path.join(__dirname,'..','runs');
const ids=['57e4cd0d768f4d7ab37073a64dc3b3ec','12db0527fb45423ca279eec2c6d029c7','f5a557757fcd42b3b82080f6812ddef8'];
const runs=ids.map(id=>JSON.parse(fs.readFileSync(path.join(root,id,'metadata.json'),'utf8')));
const summaries=Object.fromEntries(ids.map(id=>[id,JSON.parse(fs.readFileSync(path.join(root,id,'summary.json'),'utf8'))]));
let delayCreate=false,resolveCreate;
sandbox.fetch=async url=>{
  const [,,,id,name]=url.split('/');
  if(name==='summary.json'&&delayCreate&&id===ids[0])return new Promise(resolve=>{resolveCreate=()=>resolve({ok:true,json:async()=>summaries[id]});});
  return {ok:true,json:async()=>name==='artifacts'?['summary.json','capture.pftrace','phone_timeline.json']:summaries[id]};
};
sandbox.runs=runs;run('visualizationRuns=runs');
async function chooseTask(task){element('visualization-task').value=task;await element('visualization-task').onchange();}
async function main(){
  assert.equal(element('visualization-task-control').hidden,true);
  element('visualization-agent').value='androidworld';await element('visualization-agent').onchange();
  assert.equal(element('visualization-task-control').hidden,false);
  assert.match(element('visualization-context').textContent,/MarkorMoveNote/);
  assert.equal(element('phone-workload-timeline').hidden,false);
  for(let i=0;i<runs.length;i++){
    await chooseTask(runs[i].task_name);
    const panel=element('phone-workload-timeline');
    const model=summaries[ids[i]].phone_workload;
    assert.match(element('visualization-source').textContent,new RegExp(ids[i].slice(0,8)+'.*Latest completed run for this task'));
    assert.ok(panel.textContent.includes(model.task));assert.match(panel.textContent,/SUCCESS/);
    const spans=walk(panel).filter(n=>n.attrs.role==='button');
    assert.equal(spans.length,model.spans.length);
    const j=model.spans.findIndex(s=>s.binder_examples?.length);
    assert.ok(j>=0);spans[j].handlers.click();
    assert.ok(panel.textContent.includes(model.spans[j].binder_examples[0].id),'real trace slice IDs must be available in interval details');
    assert.match(panel.textContent,/Temporal overlap does not establish causality/);
  }
  await chooseTask('');assert.match(element('visualization-context').textContent,/MarkorMoveNote/);
  delayCreate=true;element('visualization-task').value='MarkorCreateNote';const slow=element('visualization-task').onchange();
  await new Promise(resolve=>setImmediate(resolve));assert.ok(resolveCreate);
  await chooseTask('MarkorEditNote');resolveCreate();await slow;
  assert.match(element('visualization-context').textContent,/MarkorEditNote/,'a late Create result must not replace Edit');
  delayCreate=false;
  element('visualization-agent').value='gpt';await element('visualization-agent').onchange();
  assert.equal(element('visualization-task-control').hidden,true);
  assert.equal(element('phone-workload-timeline').hidden,true);
  element('visualization-agent').value='androidworld';await element('visualization-agent').onchange();
  assert.match(element('visualization-context').textContent,/MarkorEditNote/);
  console.log('PASS: all three saved Markor pilot timelines render real intervals and Binder slice details, task filtering, latest-task fallback, race protection and agent isolation.');
}
main().catch(error=>{console.error(error);process.exitCode=1;});
