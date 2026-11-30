import unittest
from pathlib import Path

from tools.launcher_perf import measure as m

FX = Path(__file__).parent / "fixtures"


class ProcStatTest(unittest.TestCase):
    def test_real_sample(self):
        # utime=637, stime=97
        self.assertEqual(m.parse_proc_stat_ticks((FX / "proc_stat_api28.txt").read_text()), 734)

    def test_name_with_spaces_and_paren(self):
        s = "12 (we ird) name) S 1 1 0 0 -1 0 0 0 0 0 10 5 0 0 20 0 1 0 1 1 1"
        self.assertEqual(m.parse_proc_stat_ticks(s), 15)

    def test_cpu_share(self):
        self.assertAlmostEqual(m.cpu_share(100, 160, 60), 0.01)  # 60 тиков / (100*60)


if __name__ == "__main__":
    unittest.main()
