import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout

from tools.launcher_perf import compare as c


def res(start=1000, slow=5.0, p95=20.0, pss=100000, over=0, period=16_666_667):
    return {"period_ns": period, "startup": {"median_ms": start, "p90_ms": start},
            "frames": {"median_slow_pct": slow, "median_p95_ms": p95, "over150ms": over},
            "pss": {"total_median_kb": pss}, "idle": {"median_share": 0.1}, "underrun": {"delta": 0}, "apk_bytes": 1000}


class CompareTest(unittest.TestCase):
    def test_not_worse_boundary(self):
        self.assertTrue(c.not_worse(100, 110))
        self.assertFalse(c.not_worse(100, 110.01))
        self.assertTrue(c.not_worse(0, 0))
        self.assertFalse(c.not_worse(0, 1))

    def test_pass(self):
        rows = c.compare(res(), res(start=1100), ac144=True)
        self.assertTrue(all(r[3] for r in rows), rows)

    def test_startup_regression(self):
        rows = {r[0]: r[3] for r in c.compare(res(), res(start=1101))}
        self.assertFalse(rows["холодный старт, мс (медиана)"])

    def test_ac144_thresholds(self):
        bad = c.compare(res(), res(slow=10.5), ac144=True)
        self.assertFalse([r for r in bad if r[0].startswith("AC-144: медленных")][0][3])
        bad = c.compare(res(), res(p95=34.0), ac144=True)  # > 2 * 16.67
        self.assertFalse([r for r in bad if r[0].startswith("AC-144: p95")][0][3])
        ok = c.compare(res(), res(p95=33.3), ac144=True)
        self.assertTrue([r for r in ok if r[0].startswith("AC-144: p95")][0][3])
        bad = c.compare(res(), res(over=1), ac144=True)
        self.assertFalse([r for r in bad if "150" in r[0]][0][3])

    def test_missing_metric_skipped(self):
        rows = c.compare({"startup": {"median_ms": 1}}, {"startup": {"median_ms": 1}})
        self.assertTrue(all(r[3] for r in rows))

    def test_main_exit_codes(self):
        with tempfile.TemporaryDirectory() as d:
            for n, r in (("b", res()), ("g", res()), ("x", res(pss=200000))):
                with open("%s/%s.json" % (d, n), "w") as f:
                    json.dump(r, f)
            with redirect_stdout(io.StringIO()):
                self.assertEqual(c.main(["%s/b.json" % d, "%s/g.json" % d, "--ac144"]), 0)
                self.assertEqual(c.main(["%s/b.json" % d, "%s/x.json" % d]), 1)


if __name__ == "__main__":
    unittest.main()
