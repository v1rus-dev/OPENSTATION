import unittest

from tools.launcher_nav import recomp_check as rc

BRIEF = """--------- beginning of main
I/RecompProbe( 4242): home.root=1
I/RecompProbe( 4242): home.row.hero=1
D/Other( 4242): not ours home.root=99
I/RecompProbe( 4242): home.tile.a1=1
12-01 10:00:00.123  4242  4242 I RecompProbe: home.clock.draw=3
I/RecompProbe( 4242): home.clock.draw=4
"""


class ParseTest(unittest.TestCase):
    def test_parses_brief_and_threadtime_and_skips_foreign_lines(self):
        ev = rc.parse_log(BRIEF)
        self.assertEqual(ev, [("home.root", 1), ("home.row.hero", 1), ("home.tile.a1", 1), ("home.clock.draw", 3), ("home.clock.draw", 4)])

    def test_last_counts_and_deltas(self):
        after = rc.last_counts(rc.parse_log(BRIEF))
        self.assertEqual(after["home.clock.draw"], 4)
        self.assertEqual(rc.deltas({"home.root": 1}, after)["home.root"], 0)
        self.assertEqual(rc.deltas({}, after)["home.tile.a1"], 1)  # нового тега в «до» не было


def clock_counts(root=1, hero=1, text=1, draw=1):
    return {"home.root": root, "home.row.hero": hero, "home.row.apps": 1, "home.row.quick": 1, "home.clock.text": text, "home.clock.draw": draw, "home.tile.a1": 1}


class ClockCheckTest(unittest.TestCase):
    def test_pass(self):
        self.assertEqual(rc.check_clock(clock_counts(), clock_counts(draw=11)), [])

    def test_draw_tolerance(self):
        self.assertEqual(rc.check_clock(clock_counts(), clock_counts(draw=10)), [])
        self.assertEqual(rc.check_clock(clock_counts(), clock_counts(draw=12)), [])
        self.assertEqual(len(rc.check_clock(clock_counts(), clock_counts(draw=13))), 1)
        self.assertEqual(len(rc.check_clock(clock_counts(), clock_counts(draw=8))), 1)

    def test_root_row_and_text_recompositions_fail(self):
        errs = rc.check_clock(clock_counts(), clock_counts(root=2, hero=3, text=2, draw=11))
        self.assertEqual(len(errs), 3)
        self.assertTrue(any("home.root" in e for e in errs))
        self.assertTrue(any("home.row.hero" in e for e in errs))
        self.assertTrue(any("home.clock.text" in e for e in errs))

    def test_tile_recomposition_is_not_part_of_clock_metric(self):
        after = clock_counts(draw=11)
        after["home.tile.a1"] = 5
        self.assertEqual(rc.check_clock(clock_counts(), after), [])

    def test_missing_probe_data_is_an_error(self):
        errs = rc.check_clock({}, {})
        self.assertEqual(len(errs), 4)  # три обязательных тега + 0 отрисовок вместо 10


def snap(**tiles):
    s = {"home.root": 1, "home.row.apps": 1, "home.row.hero": 1}
    s.update({"home.tile." + k: v for k, v in tiles.items()})
    return s


class DpadCheckTest(unittest.TestCase):
    def test_two_tiles_per_press_pass(self):
        shots = [snap(a1=2, a2=1, a3=1), snap(a1=3, a2=2, a3=1), snap(a1=3, a2=3, a3=2)]
        self.assertEqual(rc.check_dpad(shots), [])

    def test_three_tiles_fail(self):
        errs = rc.check_dpad([snap(a1=1, a2=1, a3=1), snap(a1=2, a2=2, a3=2)])
        self.assertEqual(len(errs), 1)
        self.assertIn("3 плиток", errs[0])

    def test_root_or_row_growth_fails(self):
        after = snap(a1=2)
        after["home.root"] = 2
        after["home.row.apps"] = 2
        errs = rc.check_dpad([snap(a1=1), after])
        self.assertEqual(len(errs), 2)

    def test_no_presses(self):
        self.assertEqual(rc.check_dpad([snap(a1=1)]), [])


class LaunchTest(unittest.TestCase):
    def test_start_args(self):
        self.assertEqual(rc.start_args("root")[:3], ["am", "start", "-W"])
        self.assertEqual(rc.start_args("run-as")[:2], ["run-as", "com.openstation.launcher"])
        self.assertIn("home-clock-fast", rc.start_args("run-as"))


if __name__ == "__main__":
    unittest.main()
