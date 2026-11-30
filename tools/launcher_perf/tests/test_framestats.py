import unittest
from pathlib import Path

from tools.launcher_perf import measure as m

FX = Path(__file__).parent / "fixtures"
HDR = "---PROFILEDATA---\nFlags,IntendedVsync,Vsync,FrameCompleted,\n%s---PROFILEDATA---\n"


def dump(*rows):
    return HDR % "".join("%d,%d,%d,%d,\n" % r for r in rows)


class FrameStatsTest(unittest.TestCase):
    def test_parse_real_api28_sample(self):
        rows = m.parse_framestats((FX / "gfxinfo_framestats_api28.txt").read_text())
        self.assertGreater(len(rows), 100)
        self.assertTrue(all(r["Flags"] == 0 for r in rows))

    def test_flags_and_pending_frames_skipped(self):
        rows = m.parse_framestats(dump((1, 10, 10, 50), (0, 20, 20, 30), (0, m.INT64_MAX, 1, 1), (0, 40, 40, 0)))
        self.assertEqual([r["IntendedVsync"] for r in rows], [20])

    def test_no_profile_block(self):
        self.assertEqual(m.parse_framestats("nothing here"), [])

    def test_dedupe_across_polls(self):
        fc = m.FrameCollector()
        a = m.parse_framestats(dump((0, 100, 100, 110), (0, 200, 200, 230)))
        b = m.parse_framestats(dump((0, 200, 200, 230), (0, 300, 300, 310)))
        self.assertEqual(fc.add(a), 2)
        self.assertEqual(fc.add(b), 1)
        self.assertEqual(len(fc.durations_ns), 3)

    def test_slow_is_strictly_over_period(self):
        fc = m.FrameCollector()
        P = 16_666_667
        fc.add(m.parse_framestats(dump(
            (0, 1_000_000_000, 0, 1_000_000_000 + P),          # ровно период — не медленный
            (0, 2_000_000_000, 0, 2_000_000_000 + P + 1),      # медленный
            (0, 3_000_000_000, 0, 3_000_000_000 + 200_000_000))))  # > 150 мс
        s = fc.summary(P)
        self.assertEqual((s["frames"], s["slow"], s["over150ms"]), (3, 2, 1))
        self.assertEqual(s["slow_pct"], 66.67)
        self.assertEqual(s["max_ms"], 200.0)

    def test_empty_summary(self):
        self.assertEqual(m.FrameCollector().summary(1)["frames"], 0)

    def test_refresh_period_active_mode(self):
        p = m.parse_refresh_period_ns((FX / "display_api28.txt").read_text())
        self.assertAlmostEqual(p / 1e6, 16.6667, places=3)  # modeId 19 = 60 fps, а не 59.94/50

    def test_refresh_period_fallback_physical(self):
        p = m.parse_refresh_period_ns("PhysicalDisplayInfo{1920 x 1080, 50.0 fps, density 2.0}")
        self.assertEqual(p, 20_000_000)

    def test_refresh_period_missing(self):
        with self.assertRaises(ValueError):
            m.parse_refresh_period_ns("пусто")

    def test_percentile_median(self):
        self.assertEqual(m.median([3, 1, 2]), 2)
        self.assertEqual(m.median([1, 2, 3, 4]), 2.5)
        self.assertEqual(m.percentile(list(range(1, 11)), 90), 9)
        self.assertEqual(m.percentile([5], 95), 5)

    def test_start_total_time(self):
        t = (FX / "am_start_w_api28.txt").read_text()
        ms, act = m.parse_start_total_time(t)
        self.assertEqual(ms, 2657)
        self.assertEqual(act, "com.openstation.launcher/.MainActivity")
        with self.assertRaises(ValueError):
            m.parse_start_total_time("Error: Activity class does not exist")


if __name__ == "__main__":
    unittest.main()
