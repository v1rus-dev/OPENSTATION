import json
import os
import tempfile
import unittest

from tools.api_baseline import replay


def write(d, name, obj):
    p = os.path.join(d, name)
    with open(p, "w", encoding="utf-8") as fh:
        json.dump(obj, fh)
    return p


class MultiDeltasTest(unittest.TestCase):
    def test_union_of_files_and_concatenation_per_route(self):
        with tempfile.TemporaryDirectory() as d:
            a = write(d, "a.json", {"r1": [{"path": "x"}], "r2": [{"path": "y"}]})
            b = write(d, "b.json", {"r1": [{"path": "z"}]})
            got = replay.load_deltas([a, b])
            self.assertEqual([{"path": "x"}, {"path": "z"}], got["r1"])
            self.assertEqual([{"path": "y"}], got["r2"])

    def test_single_file_unchanged_and_empty_or_missing(self):
        with tempfile.TemporaryDirectory() as d:
            a = write(d, "a.json", {"r1": [{"path": "x"}]})
            self.assertEqual({"r1": [{"path": "x"}]}, replay.load_deltas([a]))
            self.assertIsNone(replay.load_deltas([write(d, "empty.json", {})]))
            self.assertIsNone(replay.load_deltas([os.path.join(d, "missing.json")]))
            self.assertIsNone(replay.load_deltas(None))

    def test_merged_deltas_allow_differences_of_both_files(self):
        base = {"r1": {"status": 200, "content_type": "application/json", "body": {"a": 1, "b": 1}}}
        cur = {"r1": {"status": 200, "content_type": "application/json", "body": {"a": 2, "b": 2}}}
        cfg = {"volatile": [], "per_route": {}, "unstable": {}}
        with tempfile.TemporaryDirectory() as d:
            m0 = write(d, "m0.json", {"r1": [{"path": "a"}]})
            m1 = write(d, "m1.json", {"r1": [{"path": "b"}]})
            self.assertEqual([], replay.compare(base, cur, cfg, replay.load_deltas([m0, m1])))
            self.assertEqual(1, len(replay.compare(base, cur, cfg, replay.load_deltas([m0]))))

    def test_cli_accepts_repeated_deltas(self):
        with tempfile.TemporaryDirectory() as d:
            base_dir, cur_dir = os.path.join(d, "base"), os.path.join(d, "cur")
            for dd, val in ((base_dir, 1), (cur_dir, 2)):
                os.makedirs(dd)
                write(dd, "r1.json", {"status": 200, "content_type": "application/json", "body": {"a": val, "b": val}})
            m0 = write(d, "m0.json", {"r1": [{"path": "a"}]})
            m1 = write(d, "m1.json", {"r1": [{"path": "b"}]})
            args = ["--baseline", base_dir, "--from-dir", cur_dir]
            with self.assertRaises(SystemExit) as one:
                replay.main(args + ["--deltas", m0])
            self.assertEqual(1, one.exception.code)
            with self.assertRaises(SystemExit) as both:
                replay.main(args + ["--deltas", m0, "--deltas", m1])
            self.assertEqual(0, both.exception.code)


if __name__ == "__main__":
    unittest.main()
