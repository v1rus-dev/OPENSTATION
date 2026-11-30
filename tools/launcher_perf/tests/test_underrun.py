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

    def test_real_playing_sample_blank_type_column(self):
        th = m.parse_audio_flinger((FX / "audio_flinger_playing_api28.txt").read_text())
        playing = [t for th_ in th for t in th_["tracks"] if t["active"]]
        self.assertEqual(len(playing), 1)
        self.assertEqual((playing[0]["client"], playing[0]["session"], playing[0]["underruns"]), (26318, 1473, 0))
        self.assertEqual(m.underrun_count(th, 1473), ("track_counter", 0))

    def test_media_player_sessions_by_pid(self):
        sess = m.parse_media_player_sessions((FX / "media_player_playing_api28.txt").read_text())
        self.assertEqual(sess, {26318: [1473]})

    def test_snapshot_resolves_session_from_pid(self):
        class A:
            def shell(self, cmd, timeout=0):
                p = FX / ("media_player_playing_api28.txt" if "media.player" in cmd else "audio_flinger_playing_api28.txt")
                return p.read_text()

        self.assertEqual(m.underrun_snapshot(A(), pids=[26318]), ("track_counter", 0, 1473))
        # процесс без MediaPlayer -> запасной метод
        self.assertEqual(m.underrun_snapshot(A(), pids=[1])[0], "thread_raw_underruns")

    def test_input_thread_ignored(self):
        th = m.parse_audio_flinger(PLAYING)
        self.assertEqual(len(th), 1)


if __name__ == "__main__":
    unittest.main()
