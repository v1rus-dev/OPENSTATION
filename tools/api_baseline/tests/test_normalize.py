import json
import os
import unittest

from tools.api_baseline import normalize_lib as nl
from tools.api_baseline import replay


class NormalizeTest(unittest.TestCase):
    def test_simple_and_nested_keys(self):
        body = {"uptimeSec": 5, "a": {"b": 1, "c": 2}}
        out = nl.normalize(body, ["uptimeSec", "a.b"])
        self.assertEqual({"uptimeSec": nl.VOLATILE, "a": {"b": nl.VOLATILE, "c": 2}}, out)
        self.assertEqual(5, body["uptimeSec"])  # input untouched

    def test_array_and_wildcards(self):
        body = {"items": [{"t": 1, "k": "x"}, {"t": 2, "k": "y"}], "m": {"p": {"s": 1}, "q": {"s": 2}}}
        out = nl.normalize(body, ["items[].t", "m.*.s"])
        self.assertEqual([{"t": nl.VOLATILE, "k": "x"}, {"t": nl.VOLATILE, "k": "y"}], out["items"])
        self.assertEqual({"p": {"s": nl.VOLATILE}, "q": {"s": nl.VOLATILE}}, out["m"])

    def test_array_elements_and_double_star(self):
        body = {"r": [[1, 2], [3, 4]], "x": {"y": {"installedAt": 1}}, "installedAt": 2, "l": [{"installedAt": 3}]}
        out = nl.normalize(body, ["r[][]", "**.installedAt"])
        self.assertEqual([[nl.VOLATILE] * 2] * 2, out["r"])
        self.assertEqual(nl.VOLATILE, out["installedAt"])
        self.assertEqual(nl.VOLATILE, out["x"]["y"]["installedAt"])
        self.assertEqual(nl.VOLATILE, out["l"][0]["installedAt"])

    def test_missing_key_stays_missing(self):
        out = nl.normalize({"a": 1}, ["b", "a.c"])
        self.assertEqual({"a": 1}, out)

    def test_whole_subtree_masked(self):
        out = nl.normalize({"ring": [[1, 2, 3]] * 3, "k": 1}, ["ring"])
        self.assertEqual({"ring": nl.VOLATILE, "k": 1}, out)


class DiffTest(unittest.TestCase):
    def test_equal(self):
        self.assertEqual([], nl.diff({"a": [1, {"b": "x"}]}, {"a": [1, {"b": "x"}]}))

    def test_reports_changes(self):
        d = nl.diff({"a": 1, "b": [1, 2], "c": "x"}, {"a": 2, "b": [1], "d": 1})
        text = "\n".join(d)
        self.assertIn("a: 1 != 2", text)
        self.assertIn("b: length 2 != 1", text)
        self.assertIn("c: only in first", text)
        self.assertIn("d: only in second", text)

    def test_type_change_and_bool_vs_int(self):
        self.assertTrue(nl.diff({"a": True}, {"a": 1}))
        self.assertTrue(nl.diff({"a": "1"}, {"a": 1}))
        self.assertEqual([], nl.diff({"a": 1}, {"a": 1.0}))

    def test_generalize(self):
        self.assertEqual("a.b[].c", nl.generalize("a.b[3].c"))


class ReplayCompareTest(unittest.TestCase):
    CFG = {"volatile": ["ts"], "per_route": {}, "unstable": {}}

    def snap(self, body, status=200):
        return {"route_id": "r", "status": status, "content_type": "application/json", "body": body}

    def test_volatile_ignored_and_diff_found(self):
        base = {"r": self.snap({"ts": nl.VOLATILE, "v": 1})}
        self.assertEqual([], replay.compare(base, {"r": self.snap({"ts": 99, "v": 1})}, self.CFG))
        probs = replay.compare(base, {"r": self.snap({"ts": 99, "v": 2})}, self.CFG)
        self.assertEqual(1, len(probs))
        self.assertIn("v:", probs[0])

    def test_status_and_missing(self):
        base = {"r": self.snap({}), "s": self.snap({})}
        probs = replay.compare(base, {"r": self.snap({}, 500)}, self.CFG)
        self.assertTrue(any("status" in p for p in probs))
        self.assertTrue(any("s: missing" in p for p in probs))

    def test_deltas_allow_listed_path(self):
        base = {"r": self.snap({"v": 1})}
        deltas = {"r": [{"path": "v", "ac": "AC-1"}]}
        self.assertEqual([], replay.compare(base, {"r": self.snap({"v": 2})}, self.CFG, deltas))


class CommittedConfigTest(unittest.TestCase):
    def test_normalize_json_loads_and_is_wellformed(self):
        cfg = nl.load_config(nl.DEFAULT_CONFIG)
        for p in cfg["volatile"] + [x for v in cfg["per_route"].values() for x in v]:
            self.assertTrue(nl.parse_pattern(p), p)
        for rid, reason in cfg["unstable"].items():
            self.assertTrue(reason)

    def test_committed_baseline_has_no_unmasked_volatile(self):
        cfg = nl.load_config(nl.DEFAULT_CONFIG)
        d = os.path.join(replay.CONTRACT, "baseline")
        if not os.path.isdir(d):
            self.skipTest("no baseline yet")
        for rid, snap in replay.load_dir(d).items():
            again = nl.normalize(snap["body"], nl.patterns_for(cfg, rid))
            self.assertEqual(snap["body"], again, rid)  # idempotent: baseline is already normalised


if __name__ == "__main__":
    unittest.main()
