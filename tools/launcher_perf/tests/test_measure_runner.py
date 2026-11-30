import unittest
from pathlib import Path

from tools.launcher_perf import measure as m

FX = Path(__file__).parent / "fixtures"
PKG = "com.openstation.launcher"


class FakeAdb:
    """Отвечает на shell-команды заготовками; фиксирует вызовы."""

    def __init__(self, start_times, ps=None, pss=None, stat=None):
        self.start_times = list(start_times)
        self.calls = []
        self.ps = ps or "u0 100 1 1 1 0 0 S %s\n" % PKG
        self.pss = pss or [1000]
        self.stat = stat or [(10, 5)]
        self.n_stat = 0

    def shell(self, cmd, timeout=0):
        self.calls.append(cmd)
        if cmd.startswith("am start -W"):
            return "Activity: %s/.MainActivity\nTotalTime: %d\nComplete\n" % (PKG, self.start_times.pop(0))
        if cmd == "ps -A":
            return self.ps
        if cmd.startswith("dumpsys meminfo"):
            return "  TOTAL PSS: %d" % self.pss.pop(0)
        if cmd.startswith("cat /proc/"):
            u, s = self.stat[min(self.n_stat, len(self.stat) - 1)]
            self.n_stat += 1
            return "100 (x) S 1 1 0 0 -1 0 0 0 0 0 %d %d 0 0" % (u, s)
        return ""


class RunnerTest(unittest.TestCase):
    def test_startup_drops_first_and_reports_median_p90(self):
        a = FakeAdb([9000] + list(range(1000, 1900, 100)))  # 10 запусков: 9000 (отброшен) и 9 значений
        sleeps = []
        r = m.measure_startup(a, PKG, PKG + "/.MainActivity", sleep=sleeps.append)
        self.assertEqual(sleeps, [5] * 10)
        self.assertEqual(r["median_ms"], 1400)
        self.assertEqual(r["p90_ms"], 1800)
        self.assertEqual(sum(c.startswith("am force-stop") for c in a.calls), 10)

    def test_startup_rejects_foreign_activity(self):
        class A(FakeAdb):
            def shell(self, cmd, timeout=0):
                if cmd.startswith("am start -W"):
                    return "Activity: com.google.android.packageinstaller/.X\nTotalTime: 5\nComplete\n"
                return ""

        with self.assertRaises(RuntimeError):
            m.measure_startup(A([]), PKG, PKG + "/.MainActivity", launches=1, sleep=lambda s: None)

    def test_pss_median_per_process(self):
        a = FakeAdb([], pss=[100, 300, 200])
        r = m.measure_pss(a, PKG, samples=3, settle=30, gap=2, sleep=lambda s: None)
        self.assertEqual(r["per_process"][PKG]["median_kb"], 200)
        self.assertEqual(r["total_median_kb"], 200)

    def test_idle_share(self):
        # за 60 с прирост 60 тиков -> 0.01 ядра; прогревочный прогон отбрасывается
        a = FakeAdb([], stat=[(0, 0), (60, 0), (60, 0), (180, 0)])
        r = m.measure_idle(a, PKG, seconds=60, runs=1, warmup=1, sleep=lambda s: None)
        self.assertEqual(r["runs"], [0.02])

    def test_collect_frames_reads_every_second_and_resets(self):
        raw = (FX / "gfxinfo_framestats_api28.txt").read_text()

        class A(FakeAdb):
            def shell(self, cmd, timeout=0):
                self.calls.append(cmd)
                return raw if "framestats" in cmd else ""

        a = A([])
        s = m.collect_frames(a, PKG, 0.05, 16_666_667, poll=0.01, sleep=lambda x: None)
        self.assertTrue(a.calls[0].endswith("reset"))
        self.assertGreater(s["frames"], 100)  # повторные вычитки дают те же кадры — не удваиваются
        self.assertLess(s["frames"], 130)


if __name__ == "__main__":
    unittest.main()
