const assert = require('node:assert/strict');
const {createHarness} = require('./frontend_harness.cjs');
function bridge(overrides = {}) {
  return {loadState:()=>'',saveState(){},floatingMarkersEnabled:()=>true,
    floatingMarkerSettings(){throw Error('Settings must not open');},...overrides};
}
async function main() {
  const controls=[];
  const native=bridge({recording(...args){controls.push(args);}});
  const {element,sandbox,run,html}=createHarness({native});
  const markerForm=html.match(/<form id="marker-form"[\s\S]*?<\/form>/)[0];
  assert.doesNotMatch(markerForm,/id="stop"/,'Stop recording must remain outside the hidden marker form');
  assert.equal(element('floating-settings').hidden,true);
  assert.equal(element('floating-settings').disabled,true);
  assert.equal(element('floating-status').hidden,true);
  assert.equal(element('marker-form').hidden,true);
  assert.equal(element('markers').hidden,true);
  assert.equal(element('marker').disabled,true);
  assert.deepEqual(controls[0],['','','',0]);
  element('floating-settings').onclick();
  const id='a'.repeat(32);
  let status='recording';
  const calls=[];
  sandbox.fetch=async(url,options)=>{
    calls.push({url,options});
    let value;
    if(url==='/api/runs' && options.method==='POST') value={id};
    else if(url==='/api/runs') value=[{id,status,workload:'W1',mode:'trace',target_package:'com.openai.chatgpt',markers:[],duration_seconds:90}];
    else if(url.endsWith('/stop')) {status='complete';value={id,status};}
    else if(url.endsWith('/artifacts')) value=['capture.pftrace','summary.json'];
    else if(url.endsWith('/quality')) value={valid:false,issues:['Expected exactly one prompt_submitted marker']};
    else throw Error('Unexpected request: '+url);
    return {ok:true,json:async()=>value};
  };
  element('marker').value='prompt_submitted';await element('marker-form').onsubmit();
  assert.equal(calls.length,0,'marker submissions must be blocked');
  element('device').value='phone';element('package').value='com.openai.chatgpt';
  element('seconds').value='90';element('repetition').value='1';
  await element('setup').onsubmit();
  const start=calls.find(c=>c.url==='/api/runs'&&c.options.method==='POST');
  assert.ok(start,'trace creation must remain available');
  assert.equal(JSON.parse(start.options.body).mode,'trace');
  assert.equal(run('active'),id);
  assert.equal(element('add-marker').disabled,true);
  assert.equal(element('stop').disabled,false);
  assert.ok(controls.every(args=>args[0]===''),'recording polls must not re-enable native marker controls');
  await element('stop').onclick();
  assert.ok(calls.some(c=>c.url===`/api/runs/${id}/stop`));
  assert.ok(element('exports').children.length===2);
  assert.match(element('quality').textContent,/Trace capture and analysis still run/);
  assert.ok(!calls.some(c=>c.url.endsWith('/markers')));
  // A single flag restores all UI entry points with the existing APK bridge.
  let opened=0;
  const enabled=createHarness({native:bridge({floatingMarkerSettings(){opened++;}}),
    sourceTransform:source=>source.replace('const TASK_MARKERS_ENABLED = false;','const TASK_MARKERS_ENABLED = true;')});
  assert.equal(enabled.element('floating-settings').hidden,false);
  assert.equal(enabled.element('marker-form').hidden,false);
  assert.equal(enabled.element('marker').disabled,false);
  assert.equal(enabled.element('markers').hidden,false);
  enabled.element('floating-settings').onclick();assert.equal(opened,1);
  console.log('PASS: Floating/manual/notification marker controls disabled; no marker POSTs; trace start/stop and exports preserved; one flag restores controls.');
}
main().catch(error=>{console.error(error);process.exitCode=1;});
