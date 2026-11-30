import unittest

from tools.api_baseline import perf


def base(p95=1.0, rss=12000, cpu0=0.75, cpu1=1.0):
    return {"p95_status_ms": {"median": p95}, "vmrss_kb": {"median": rss},
            "cpu_pct_ws0": {"median": cpu0}, "cpu_pct_ws1": {"median": cpu1}}


def runs(**kw):
    d = {"p95_status_ms": [1.0] * 5, "vmrss_kb": [12000] * 5, "cpu_pct_ws0": [0.75] * 5, "cpu_pct_ws1": [1.0] * 5}
    d.update(kw)
    return d


class PerfCompareTest(unittest.TestCase):
    def test_threshold_is_max_of_relative_and_floor(self):
        self.assertAlmostEqual(6.0, perf.threshold(1.0, 5.0))      # floor dominates a tiny baseline
        self.assertAlmostEqual(120.0, perf.threshold(100.0, 5.0))  # 20% dominates a big baseline
        self.assertAlmostEqual(12000 + 8192, perf.threshold(12000, 8192))

    def test_four_of_five_pass(self):
        ok, _ = perf.compare(base(), runs(p95_status_ms=[1.0, 1.0, 1.0, 1.0, 50.0]))
        self.assertTrue(ok)

    def test_three_of_five_fail(self):
        ok, lines = perf.compare(base(), runs(p95_status_ms=[1.0, 1.0, 1.0, 50.0, 50.0]))
        self.assertFalse(ok)
        self.assertTrue(any(l.startswith("FAIL p95_status_ms") for l in lines))

    def test_floor_dominates_small_baseline(self):
        # 5.9 ms is 5.9x the 1.0 ms median but inside median + 5 ms
        ok, _ = perf.compare(base(), runs(p95_status_ms=[5.9] * 5))
        self.assertTrue(ok)
        ok, _ = perf.compare(base(), runs(p95_status_ms=[6.1] * 5))
        self.assertFalse(ok)

    def test_each_metric_is_checked_independently(self):
        self.assertFalse(perf.compare(base(), runs(vmrss_kb=[12000 + 8193] * 5))[0])
        self.assertFalse(perf.compare(base(), runs(cpu_pct_ws0=[0.75 + 1.01] * 5))[0])
        self.assertFalse(perf.compare(base(), runs(cpu_pct_ws1=[2.5] * 5))[0])
        self.assertTrue(perf.compare(base(), runs(cpu_pct_ws1=[1.99] * 5))[0])


if __name__ == "__main__":
    unittest.main()
