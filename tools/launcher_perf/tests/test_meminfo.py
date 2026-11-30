import unittest
from pathlib import Path

from tools.launcher_perf import measure as m

FX = Path(__file__).parent / "fixtures"
PS = """USER      PID   PPID  VSZ    RSS WCHAN ADDR S NAME
u0_a84   24830  2996 1173120 135116 0 0 S com.openstation.launcher
u0_a84   24900  2996 1173120 50116 0 0 S com.openstation.launcher:player
u0_a85   25000  2996 1173120 50116 0 0 S com.openstation.launcher2
root         1     0   10 10 0 0 S init
"""


class MeminfoTest(unittest.TestCase):
    def test_total_pss_old_format(self):
        self.assertEqual(m.parse_meminfo_total_pss_kb((FX / "meminfo_api28.txt").read_text()), 48605)

    def test_total_pss_new_format(self):
        self.assertEqual(m.parse_meminfo_total_pss_kb("  TOTAL PSS:   123456    TOTAL RSS: 9"), 123456)

    def test_missing(self):
        with self.assertRaises(ValueError):
            m.parse_meminfo_total_pss_kb("No process found for: 1")

    def test_pids_for_package(self):
        self.assertEqual(m.pids_for_package(PS, "com.openstation.launcher"),
                         {"com.openstation.launcher": 24830, "com.openstation.launcher:player": 24900})


if __name__ == "__main__":
    unittest.main()
