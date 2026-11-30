"""T-14: release-binary check (scripts/check_release_binary.py) and firmware version bump."""
import importlib.util
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "check_release_binary.py"
spec = importlib.util.spec_from_file_location("check_release_binary", SCRIPT)
crb = importlib.util.module_from_spec(spec)
spec.loader.exec_module(crb)

OK = b"\x00junk\x00OPENSTATION_BUILD_FLAGS=SIM:0;SHELL:0;ANON:0;SAS:6\x00/vendor\x00"


def run(data=None, path=None):
    with tempfile.TemporaryDirectory() as d:
        p = Path(d) / "openstationd"
        if data is not None:
            p.write_bytes(data)
        target = str(path if path is not None else p)
        return subprocess.run([sys.executable, str(SCRIPT), target], capture_output=True, text=True)


class CheckTest(unittest.TestCase):
    def test_clean_binary_passes(self):
        self.assertEqual(crb.check(OK), [])
        self.assertEqual(run(OK).returncode, 0)

    def test_sim_build_fails(self):  # build with -DOPENSTATION_SIM=ON
        r = run(OK.replace(b"SIM:0", b"SIM:1"))
        self.assertEqual(r.returncode, 1)
        self.assertIn("SIM:1", r.stderr)

    def test_shell_and_anon_flags_fail(self):
        self.assertTrue(crb.check(OK.replace(b"SHELL:0", b"SHELL:1")))
        self.assertTrue(crb.check(OK.replace(b"ANON:0", b"ANON:1")))

    def test_missing_marker_fails(self):
        self.assertTrue(crb.check(b"no marker here"))
        self.assertTrue(crb.check(b"OPENSTATION_BUILD_FLAGS=SIM:0;SHELL:0"))

    def test_forbidden_strings_fail(self):
        for s in ("shell_exec", "adb_exec", "полный ADB и root-доступ", "root-доступ"):
            with self.subTest(s=s):
                self.assertEqual(run(OK + s.encode("utf-8")).returncode, 1)

    def test_test_vendor_root_fails(self):  # openstationd built with -DOPENSTATION_VENDOR_ROOT=<...>
        r = run(OK + b"/build/openstation-test-vendor\x00")
        self.assertEqual(r.returncode, 1)
        self.assertIn("openstation-test-vendor", r.stderr)

    def test_test_counters_marker_fails(self):  # binary built with OPENSTATION_TEST_COUNTERS
        r = run(OK + b"openstation-test-counters\x00")
        self.assertEqual(r.returncode, 1)
        self.assertIn("openstation-test-counters", r.stderr)

    def test_cannot_run_fails_not_skips(self):
        self.assertNotEqual(run(path="/nonexistent/openstationd").returncode, 0)
        self.assertNotEqual(run(b"").returncode, 0)  # empty file
        self.assertNotEqual(subprocess.run([sys.executable, str(SCRIPT)], capture_output=True).returncode, 0)

    def test_does_not_look_for_sim_macro_name(self):
        self.assertEqual(crb.check(OK + b"OPENSTATION_SIM"), [])


class VersionBumpTest(unittest.TestCase):
    """M0 migrations run only on is_upgrade (lastRunVersion < kFirmwareVersion): the version must be
    above the last pre-M0 release, otherwise stations already on it never get the migrations."""
    LAST_PRE_M0 = (1, 6, 47)

    @staticmethod
    def ver(s):
        return tuple(int(x) for x in s.split("."))

    def test_firmware_version_bumped_and_consistent(self):
        main = (ROOT / "daemon" / "src" / "main.cpp").read_text(encoding="utf-8")
        v = re.search(r'kFirmwareVersion = "([0-9.]+)"', main).group(1)
        self.assertGreater(self.ver(v), self.LAST_PRE_M0)
        ps = (ROOT / "scripts" / "build_firmware.ps1").read_text(encoding="utf-8")
        self.assertEqual(re.search(r'\$Version = "([0-9.]+)"', ps).group(1), v)
        gradle = (ROOT / "launcher" / "app" / "build.gradle.kts").read_text(encoding="utf-8")
        self.assertEqual(re.search(r'versionName = "([0-9.]+)"', gradle).group(1), v)


if __name__ == "__main__":
    unittest.main()
