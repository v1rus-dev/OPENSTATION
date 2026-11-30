"""AC-41a: the launcher must not link to the LAN web remote (port 8080 is loopback-only)."""
import re
import unittest
from pathlib import Path

MAIN = Path(__file__).resolve().parents[2] / "launcher" / "app" / "src" / "main"
SOURCES = [p for p in MAIN.rglob("*") if p.suffix in (".kt", ".xml", ".java")]
FORBIDDEN = ("station-max.local", "webUrl(", "wizardUrl(", "QrGenerator")
# IPv4 literal / placeholder / helper-call followed by :8080 (AC-41a regexp, adapted to real names).
LAN_8080 = re.compile(r"(\b\d{1,3}(\.\d{1,3}){3}|<ip>|\$ip|detectLocalIp\w*\(\))[^\"]*:8080")


class LauncherNoLanRemoteTest(unittest.TestCase):
    def test_sources_found(self):
        self.assertTrue(SOURCES, f"no launcher sources under {MAIN}")

    def test_no_8080_outside_loopback(self):
        bad = []
        for p in SOURCES:
            for n, line in enumerate(p.read_text(encoding="utf-8").splitlines(), 1):
                if ":8080" in line and "127.0.0.1:8080" not in line:
                    bad.append(f"{p}:{n}")
        self.assertEqual(bad, [])

    def test_no_lan_url_pattern(self):
        bad = []
        for p in SOURCES:
            for n, line in enumerate(p.read_text(encoding="utf-8").splitlines(), 1):
                m = LAN_8080.search(line)
                if m and not m.group(1).startswith("127."):
                    bad.append(f"{p}:{n}")
        self.assertEqual(bad, [])

    def test_no_forbidden_tokens(self):
        bad = [f"{p}: {t}" for p in SOURCES for t in FORBIDDEN if t in p.read_text(encoding="utf-8")]
        self.assertEqual(bad, [])

    def test_resources_present(self):
        xml = (MAIN / "res" / "values" / "strings.xml").read_text(encoding="utf-8")
        for name in ("remote_moved_to_app", "setup_skip_later", "setup_skip_consequence"):
            self.assertIn(f'name="{name}"', xml)


if __name__ == "__main__":
    unittest.main()
