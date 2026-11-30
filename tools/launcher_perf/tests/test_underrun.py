import unittest
from pathlib import Path

from tools.launcher_perf import measure as m

FX = Path(__file__).parent / "fixtures"
PLAYING = """Output thread 0xf0983700, name AudioOut_D, tid 3130, type 0 (MIXER):
  Normal mixer raw underrun counters: partial=3 empty=4
  2 Tracks of which 1 are active
    T Name Active Client Session S  Flags   Format Chn mask  SRate ST  L dB  R dB  VS dB   Server FrmCnt  FrmRdy F Underruns  Flushed   Latency
    A    1    yes   3195    1377 A  0x600 00000001 00000003  48000  1  -12.0 -12.0     0  00009713  38675       0 f         7        0  118.93 k
    S    2     no   3195    1297 S  0x600 00000001 00000003  48000  1  -inf  -inf     0  0002F35F  38675       0 f         2        0  107.04 k
  1 Effect Chains
Input thread 0xf1, name AudioIn_X, tid 1, type 2 (RECORD):
  Normal mixer raw underrun counters: partial=100 empty=100
"""


class UnderrunTest(unittest.TestCase):
    def test_idle_real_sample(self):
        th = m.parse_audio_flinger((FX / "audio_flinger_idle_api28.txt").read_text())
        self.assertEqual(th[0]["name"], "AudioOut_D")
        self.assertEqual(len(th[0]["tracks"]), 4)
        self.assertEqual(th[0]["tracks"][0]["session"], 1377)
        self.assertEqual(m.underrun_count(th), ("thread_raw_underruns", 0))

    def test_track_counter_by_session(self):
        th = m.parse_audio_flinger(PLAYING)
        self.assertEqual(m.underrun_count(th, 1377), ("track_counter", 7))

    def test_fallback_when_session_absent(self):
        th = m.parse_audio_flinger(PLAYING)
        self.assertEqual(m.underrun_count(th, 999), ("thread_raw_underruns", 7))  # только выходные потоки

    def test_input_thread_ignored(self):
        th = m.parse_audio_flinger(PLAYING)
        self.assertEqual(len(th), 1)


if __name__ == "__main__":
    unittest.main()
