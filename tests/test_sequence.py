import unittest
from backend.sequence import build


def tx(sid, ts, sender, receiver, thread=1, server_thread=2, server_ts=None, dur=0, method=None):
    return {'id': f'slice:{sid}', 'ts_ns': ts, 'sender': {'upid':sender, 'utid':thread},
            'receiver': {'upid':receiver, 'utid':server_thread}, 'method':method, 'interface':None,
            'server_ts_ns':server_ts, 'server_duration_ns':dur, 'type':'async', 'reply_observed':False, 'latency_ns':None}


class SequenceTests(unittest.TestCase):
    def setUp(self):
        self.run={'id':'r','workload':'W1','markers':[{'label':'prompt_submitted','boottime_ns':100},
                                                   {'label':'browser_launched','boottime_ns':1000}]}

    def test_nested_relation_requires_serving_thread_and_excludes_end(self):
        rows=[tx(1,110,1,2,server_ts=120,dur=30,method='startActivity'),
              tx(2,125,2,3,thread=2),tx(3,130,2,3,thread=99),tx(4,150,2,3,thread=2)]
        m=build(rows,[],{1},self.run,0)
        self.assertEqual(m['counts']['core'],1)
        self.assertEqual(m['counts']['related'],1)
        self.assertEqual({r['id'] for r in m['requests']},{'slice:1','slice:2'})

    def test_global_command_seed_uses_descendant_with_missing_cmdline(self):
        processes=[{'upid':5,'cmdline':'/system/bin/sh -c am start -d https://example.org'},
                   {'upid':6,'cmdline':None,'parent_upid':5}]
        m=build([tx(1,110,6,2)],processes,{1},self.run,0)
        self.assertEqual(m['counts']['core'],1)
        self.assertEqual(m['core_status'],'candidate')

    def test_reviewed_counts_and_background_sample_are_separate(self):
        rows=[tx(i,110+i,1,2) for i in range(300)]
        annotation={'run_id':'r','core_ids':['slice:1'],'selected_ids':['slice:1','slice:2']}
        m=build(rows,[],{1},self.run,0,reviewed=annotation)
        self.assertEqual(m['counts']['action_requests'],2)
        self.assertEqual(m['counts']['context'],298)
        self.assertEqual(m['counts']['context_shown'],200)
        self.assertEqual(len(m['requests']),202)
        self.assertEqual(m['core_status'],'reviewed')
        with self.assertRaises(ValueError):
            build(rows,[],{1},self.run,0,reviewed=dict(annotation,run_id='wrong'))

    def test_accessibility_controls_are_candidates_but_queries_are_context(self):
        rows=[tx(1,110,1,2,method='dispatchGesture'),tx(2,120,1,2,method='findAccessibilityNodeInfoByAccessibilityId'),
              tx(3,1000,1,2,method='performAccessibilityAction')]
        for row in rows: row['interface']='IAccessibilityServiceConnection'
        result=build(rows,[],{1},self.run,0)
        core=[row for row in result['requests'] if row['role']=='core']
        self.assertEqual([row['id'] for row in core],['slice:1'])

    def test_missing_markers_keep_trace_origin_and_unknown_task_count(self):
        m=build([tx(1,110,1,2)],[],{1},dict(self.run,markers=[]),10)
        self.assertIsNone(m['counts']['task_requests'])
        self.assertEqual(m['time_origin_ns'],10)
        self.assertFalse(m['task_window_valid'])


if __name__=='__main__':
    unittest.main()
