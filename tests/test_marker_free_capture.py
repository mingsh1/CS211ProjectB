"""Exercise the real run lifecycle and analyzers without manual task markers."""
import json
import os
from pathlib import Path
import tempfile
import time
import unittest
from unittest.mock import patch
from backend import analyzer, sequence, server


class MarkerFreeCaptureTests(unittest.TestCase):
    def test_trace_stop_analysis_and_exports_without_markers(self):
        class Recorder:
            def __init__(self, run, folder):
                self.path = folder / "capture.pftrace"
            def start(self):
                pass
            def running(self):
                return True
            def collect(self, stop):
                if not stop:
                    raise AssertionError("Expected explicit stop")
                self.path.write_bytes(b"trace-fixture")
                return self.path

        def analyze(trace, run):
            self.assertEqual(run["markers"], [])
            self.assertEqual(trace.read_bytes(), b"trace-fixture")
            tx = {"id":"slice:1", "run_id":run["id"], "ts_ns":20,
                  "sender":{"upid":1,"pid":10,"tid":10,"process":"org.agent"},
                  "receiver":{"upid":2,"pid":20,"tid":20,"process":"system_server"},
                  "type":"async", "reply_observed":False, "latency_ns":None,
                  "server_ts_ns":None,"server_duration_ns":None,
                  "interface":"IActivityTaskManager","method":"startActivity","code":1}
            selected, summary = analyzer.summarize([tx], {1}, 0, 10**9, [], [])
            summary["action_sequence"] = sequence.build([tx], [], {1}, run, 0)
            return selected, summary

        temp_root = os.environ.get("PROJECTB_TEST_TMP")
        with tempfile.TemporaryDirectory(dir=temp_root) as temp, \
                patch.object(server.collector, "devices", return_value=["phone"]), \
                patch.object(server.collector, "packages", return_value={"org.agent":123}), \
                patch.object(server.collector, "adb", return_value="35"), \
                patch.object(server.collector, "Recording", Recorder), \
                patch.object(server.analyzer, "analyze", side_effect=analyze):
            if temp_root:
                self.assertTrue(Path(temp).resolve().is_relative_to(Path(temp_root).resolve()))
            runs = server.Runs(Path(temp))
            result = runs.start({"serial":"phone","target_package":"org.agent","workload":"W1"})
            run_id = result["id"]

            def wait_for(expected):
                deadline = time.monotonic() + 5
                while time.monotonic() < deadline:
                    run = runs.get(run_id)
                    if run["status"] == expected:
                        return run
                    self.assertNotEqual(run["status"], "failed", run.get("error"))
                    time.sleep(.01)
                self.fail("Run did not reach " + expected)

            wait_for("recording")
            runs.stop(run_id)
            complete = wait_for("complete")
            self.assertEqual(complete["markers"], [])
            self.assertGreater(complete["trace_bytes"], 0)
            summary = json.loads((runs.folder(run_id) / "summary.json").read_text())
            self.assertEqual(summary["transaction_count"], 1)
            self.assertFalse(summary["action_sequence"]["task_window_valid"])
            self.assertEqual(summary["action_sequence"]["time_origin_ns"], 0)
            self.assertIn("capture.pftrace", runs.artifacts(run_id))
            self.assertIn("transactions.csv", runs.artifacts(run_id))
            self.assertIsNone(runs.quality(run_id)["task_duration_seconds"])


if __name__ == "__main__":
    unittest.main()
