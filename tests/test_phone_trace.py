import json
from pathlib import Path
import tempfile
import unittest
from backend.phone_trace import build
from backend.sequence import build as sequence
from backend import server, experiments

N = 10**9


class PhoneTraceTests(unittest.TestCase):
    def fixture(self):
        result = dict(task='MarkorEditNote', run_id='aw_1234567890abcdef', seed=30, model='test',
                      status='completed', successful=True, evaluator_success=True,
                      started_elapsed_ns=100*N, finished_elapsed_ns=104*N)
        events = [dict(phase='model_response', elapsed_ns=102*N, data=dict(step=0,duration_ns=N)),
                  dict(phase='action_executed', elapsed_ns=103*N,
                       data=dict(step=0,duration_ns=N//10,action={'action_type':'click','index':0}))]
        return dict(result=result,events=events), dict(start_ts=106*N,end_ts=112*N), [dict(clock_name='BOOTTIME',ts=20*N,clock_value=13*N)]

    def test_nonzero_clock_mapping_and_half_open_counts(self):
        bundle,bounds,clocks=self.fixture()
        requests=[dict(id=str(t),ts_ns=t) for t in (107*N,108*N,109*N,111*N)]
        model=build(bundle,bounds,clocks,requests,[])
        self.assertEqual(model['task_start_ns'],107*N)
        self.assertTrue(model['alignment']['task_fully_covered'])
        self.assertEqual(model['runner_task_requests'],3)
        self.assertEqual(model['spans'][0]['runner_requests'],1)
        self.assertEqual(sum(b['runner'] for b in model['binder_bins']),3)

    def test_observation_pairs_have_their_own_duration(self):
        bundle,bounds,clocks=self.fixture()
        bundle['events'][:0]=[dict(phase='observation_requested',elapsed_ns=100*N+N//5,data=dict(step=0)),
                             dict(phase='observation',elapsed_ns=100*N+3*N//10,data=dict(step=0,ui_elements=[]))]
        model=build(bundle,bounds,clocks,[],[])
        self.assertAlmostEqual(model['observation_wall_s'],.1)
        self.assertEqual(model['spans'][0]['kind'],'observation')

    def test_missing_or_changing_clock_refuses_alignment(self):
        bundle,bounds,clocks=self.fixture()
        with self.assertRaises(ValueError): build(bundle,bounds,[],[],[])
        clocks.append(dict(clock_name='BOOTTIME',ts=20*N+2001,clock_value=13*N))
        with self.assertRaises(ValueError): build(bundle,bounds,clocks,[],[])

    def test_incomplete_trace_does_not_shift_task_to_fit(self):
        bundle,bounds,clocks=self.fixture()
        bounds['end_ts']=110*N
        model=build(bundle,bounds,clocks,[],[])
        self.assertFalse(model['alignment']['task_fully_covered'])
        self.assertEqual(model['task_end_ns'],111*N)

    def test_invalid_duration_is_rejected(self):
        bundle,bounds,clocks=self.fixture()
        bundle['events'][0]['data']['duration_ns']=3*N
        with self.assertRaises(ValueError): build(bundle,bounds,clocks,[],[])

    def test_androidworld_sequence_uses_native_task_window(self):
        run=dict(id='r',workload='ANDROIDWORLD',markers=[dict(label='task_start',boottime_ns=100),dict(label='task_end',boottime_ns=200)])
        result=sequence([],[],set(),run,10)
        self.assertTrue(result['task_window_valid'])
        self.assertEqual(result['time_origin_ns'],100)

    def test_pilot_quality_and_formal_exclusion(self):
        bundle,bounds,clocks=self.fixture()
        phone=build(bundle,bounds,clocks,[],[])
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);folder=root/('a'*32);folder.mkdir()
            metadata=dict(id='a'*32,workload='ANDROIDWORLD',task_name='MarkorEditNote',status='complete',
                          created_at='2026-12-07T00:00:00Z',target_package='edu.cs211.androidworld',outcome='success')
            (folder/'metadata.json').write_text(json.dumps(metadata))
            (folder/'summary.json').write_text(json.dumps(dict(phone_workload=phone)))
            manager=server.Runs(root)
            self.assertTrue(manager.quality(metadata['id'])['valid'])
            manager.runs[metadata['id']]['outcome']='failure'
            self.assertFalse(manager.quality(metadata['id'])['valid'])
            report=experiments.report(root)
            self.assertEqual(len(report['excluded_runs']),1)
            self.assertEqual(len(report['androidworld_pilot_runs']),1)
            self.assertEqual(report['simpleperf_runs'],[])
            self.assertIn('AndroidWorld pilot',report['excluded_runs'][0]['reason'])


if __name__=='__main__': unittest.main()
