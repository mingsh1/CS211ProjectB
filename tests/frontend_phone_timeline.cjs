const assert = require('node:assert/strict');
const {createHarness,walk}=require('./frontend_harness.cjs');
const {run,sandbox,element}=createHarness();
sandbox.model={task:'MarkorMoveNote',successful:true,duration_s:10,decisions:2,actions:1,
 model:'gemini-test',thinking_level:'MEDIUM',seed:30,runner_task_requests:3,markor_task_requests:4,
 alignment:{task_fully_covered:true},model_api_wall_s:2,action_wall_s:.2,limits:['No cloud execution visibility.'],trace_warnings:[],
 spans:[{kind:'model_api',label:'API 1',step:0,start_s:1,duration_s:2,runner_requests:1,markor_requests:0},
 {kind:'action',label:'click',step:0,start_s:4,duration_s:.2,runner_requests:2,markor_requests:3,
 action:{action_type:'click',index:1},target:{text:'<script>untrusted</script>'}}],
 binder_bins:[{second:0,runner:1,markor:2},{second:4,runner:2,markor:2}]};
run('window.PhoneTimeline.render(document.getElementById("phone-workload-timeline"),model)');
const panel=element('phone-workload-timeline');
assert.equal(panel.hidden,false);assert.match(panel.textContent,/MarkorMoveNote.*SUCCESS/);
const actions=walk(panel).filter(n=>n.attrs.role==='button');assert.equal(actions.length,2);
actions[1].handlers.click();assert.match(panel.textContent,/Temporal overlap does not establish causality/);
assert.match(panel.textContent,/<script>untrusted<\/script>/);
assert.equal(walk(panel).filter(n=>n.tagName==='SCRIPT').length,0,'Untrusted labels must remain text');
assert.equal(run('agentForRun({target_package:"edu.cs211.androidworld"})'),'androidworld');
assert.equal(run('agentForRun({target_package:"com.google.android.googlequicksearchbox"})'),'gemini');
run('window.PhoneTimeline.render(document.getElementById("phone-workload-timeline"),null)');
assert.equal(panel.hidden,true);assert.equal(panel.children.length,0);
console.log('PASS: Phone timeline intervals, details, safe text, agent isolation and clearing.');
