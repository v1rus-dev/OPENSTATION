import tempfile
import unittest
from pathlib import Path

from tools.launcher_perf import nav_scenario as n

SCEN = Path(__file__).resolve().parents[1] / "scenarios"


class FakeAdb:
    def __init__(self):
        self.cmds = []

    def shell(self, c, timeout=0):
        self.cmds.append(c)


class NavScenarioTest(unittest.TestCase):
    def test_parse_short_names_and_comments(self):
        self.assertEqual(n.parse_scenario("DPAD_UP # a\n\n# c\nKEYCODE_BACK\n23", expected=3),
                         ["KEYCODE_DPAD_UP", "KEYCODE_BACK", "23"])

    def test_home_forbidden(self):
        for bad in ("KEYCODE_HOME", "HOME", "3"):
            with self.assertRaises(n.ScenarioError):
                n.parse_scenario(bad, expected=None)

    def test_count_enforced(self):
        with self.assertRaises(n.ScenarioError):
            n.parse_scenario("DPAD_UP\n" * 59)
        self.assertEqual(len(n.parse_scenario("DPAD_UP\n" * 60)), 60)

    def test_bad_token(self):
        with self.assertRaises(n.ScenarioError):
            n.parse_scenario("DPAD_UP; rm -rf /", expected=None)

    def test_run_pauses_400ms(self):
        a, slept = FakeAdb(), []
        n.run(a, ["KEYCODE_A", "KEYCODE_B"], sleep=slept.append)
        self.assertEqual(a.cmds, ["input keyevent KEYCODE_A", "input keyevent KEYCODE_B"])
        self.assertEqual(slept, [0.4, 0.4])

    def test_shipped_scenarios_valid(self):
        files = sorted(SCEN.glob("*.txt"))
        self.assertTrue(files)
        for f in files:
            self.assertEqual(len(n.load_scenario(f)), 60, f.name)


if __name__ == "__main__":
    unittest.main()
