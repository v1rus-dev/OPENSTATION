import json
import os
import tempfile
import unittest

from tools.api_baseline import normalize_lib as nl
from tools.api_baseline import ws_capture as wc

CFG = wc.DEFAULT_CONFIG


class WsNormalizeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with open(CFG, encoding="utf-8") as fh:
            cls.cfg = json.load(fh)
        cls.status_cfg = nl.load_config(nl.DEFAULT_CONFIG)

    def norm(self, mtype, msg):
        return nl.normalize(msg, wc.patterns(self.cfg, mtype, self.status_cfg))

    def test_telemetry_inherits_status_patterns(self):
        a = {"type": "telemetry", "data": {"uptimeSec": 5, "ip": "10.0.0.1", "audio": {"volumePercent": 10}, "keep": 1}}
        b = {"type": "telemetry", "data": {"uptimeSec": 99, "ip": "10.0.0.2", "audio": {"volumePercent": 40}, "keep": 1}}
        self.assertEqual(self.norm("telemetry", a), self.norm("telemetry", b))
        b["data"]["keep"] = 2  # non-volatile change is still a difference
        self.assertNotEqual(self.norm("telemetry", a), self.norm("telemetry", b))

    def test_missing_key_is_still_a_difference(self):
        a = {"type": "log", "line": "x"}
        self.assertNotEqual(self.norm("log", a), self.norm("log", {"type": "log"}))
        self.assertEqual(self.norm("log", a), self.norm("log", {"type": "log", "line": "y"}))

    def test_per_type_patterns(self):
        self.assertEqual(self.norm("timer_fired", {"type": "timer_fired", "id": 3, "label": "a", "totalSec": 2}),
                         self.norm("timer_fired", {"type": "timer_fired", "id": 9, "label": "a", "totalSec": 2}))
        self.assertEqual(self.norm("alarm_fired", {"type": "alarm_fired", "id": 1, "time": "10:01"}),
                         self.norm("alarm_fired", {"type": "alarm_fired", "id": 1, "time": "10:02"}))

    def test_config_expected_and_untriggerable_are_consistent(self):
        exp = set(self.cfg["expected_types"])
        self.assertLessEqual(set(self.cfg["untriggerable"]), exp)
        for reason in self.cfg["untriggerable"].values():
            self.assertTrue(reason.strip())

    def test_untriggerable_check(self):
        sample = {"type": "telemetry", "count": 1, "sample": {}}
        got = wc.check_untriggerable({"telemetry": sample}, {"expected_types": ["telemetry", "log", "x"],
                                                              "untriggerable": {"x": "no hw"}})
        self.assertEqual(["type log not received and not listed under untriggerable"], got)
        got = wc.check_untriggerable({"telemetry": sample}, {"expected_types": ["telemetry"],
                                                              "untriggerable": {"telemetry": "r"}})
        self.assertEqual(["type telemetry is listed as untriggerable but was received"], got)
        got = wc.check_untriggerable({"zzz": {"type": "zzz"}}, {"expected_types": [], "untriggerable": {}})
        self.assertIn("unexpected type zzz", got[0])

    def test_assistant_event_samples_split_by_kind(self):
        msgs = [(0, "assistant_event", {"type": "assistant_event", "kind": "state", "text": "a"}),
                (1, "assistant_event", {"type": "assistant_event", "kind": "transcript", "text": "b"}),
                (2, "assistant_event", {"type": "assistant_event", "kind": "state", "text": "c"})]
        s = wc.build_samples(msgs, self.cfg, self.status_cfg)
        self.assertEqual({"assistant_event.state", "assistant_event.transcript"}, set(s))
        self.assertEqual(2, s["assistant_event.state"]["count"])

    def test_two_captures_compare_equal_after_normalization(self):
        def capture(n, hhmm):
            msgs = [(0.0, "timer_fired", {"type": "timer_fired", "id": n, "label": "l", "totalSec": 2}),
                    (0.1, "alarm_fired", {"type": "alarm_fired", "id": 1, "time": hhmm})]
            return wc.build_samples(msgs, self.cfg, self.status_cfg)
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as b:
            for d, n, hhmm in ((a, 1, "10:01"), (b, 7, "10:09")):
                for key, doc in capture(n, hhmm).items():
                    with open(os.path.join(d, key + ".json"), "w") as fh:
                        json.dump(doc, fh)
            self.assertEqual([], wc.compare_dirs(a, b))
            os.remove(os.path.join(b, "alarm_fired.json"))
            self.assertEqual(["alarm_fired.json: only in first"], wc.compare_dirs(a, b))

    def test_compare_dirs_allows_get_status_deltas_on_telemetry_only(self):
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as b:
            for d, data in ((a, {"x": 1}), (b, {"x": 1, "bus": {"dropped": 0}})):
                for name in ("telemetry", "ota"):
                    with open(os.path.join(d, name + ".json"), "w") as fh:
                        json.dump({"sample": {"type": name, "data": data}}, fh)
            deltas = {"get_status": [{"path": "bus"}]}
            self.assertEqual(["ota.json: sample.data.bus: only in second", "telemetry.json: sample.data.bus: only in second"],
                             wc.compare_dirs(a, b))
            self.assertEqual(["ota.json: sample.data.bus: only in second"], wc.compare_dirs(a, b, deltas))

    def test_telemetry_stats(self):
        msgs = [(i * 0.2, "telemetry", {"type": "telemetry", "data": {"uptimeSec": i // 5, "keep": 1}})
                for i in range(20)]
        st = wc.telemetry_stats(msgs, self.cfg, self.status_cfg)
        self.assertEqual(20, st["messages"])
        self.assertEqual(200.0, st["min_interval_ms"])
        self.assertEqual(1.0, st["normalized_unchanged_ratio"])  # uptimeSec is masked
        self.assertGreater(st["raw_unchanged_ratio"], 0.5)
        self.assertEqual(200.0, st["heartbeat_interval_ms"])


if __name__ == "__main__":
    unittest.main()
