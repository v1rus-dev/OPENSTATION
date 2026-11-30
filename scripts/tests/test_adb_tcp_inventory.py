"""T-7 / AC-4: every ADB-over-TCP mention (5555, adb.tcp.port, adb_tcp) is either inside the gated block of the
canonical rc_local template or explicitly allow-listed in adb_tcp_allowlist.txt."""
import re
import unittest
from pathlib import Path

from scripts.tests._rc_template import ROOT, TEMPLATE, gate_line_numbers

PATTERN = re.compile(r"5555|adb.tcp.port|adb_tcp")
ALLOWLIST = Path(__file__).with_name("adb_tcp_allowlist.txt")
SCAN_ROOTS = ["scripts", "daemon/src", "daemon/web_ui"]
SCAN_FILES = ["README.md", "FLASH_OPENSTATION.bat"]
SKIP_DIRS = {"__pycache__", "tests"}  # scripts/tests holds this scanner and its allowlist
SKIP_SUFFIXES = {".pyc", ".png", ".jpg", ".ico", ".svg", ".woff", ".woff2", ".zip", ".gz"}


def load_allowlist():
    entries = []
    for raw in ALLOWLIST.read_text(encoding="utf-8").splitlines():
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        path, _, frag = raw.partition("\t")
        assert frag, f"bad allowlist line: {raw!r}"
        entries.append((path.strip(), frag))
    return entries


def scan_files():
    for r in SCAN_ROOTS:
        for p in sorted((ROOT / r).rglob("*")):
            if p.is_file() and not (set(p.relative_to(ROOT).parts[1:-1]) & SKIP_DIRS) and p.suffix not in SKIP_SUFFIXES:
                yield p
    for f in SCAN_FILES:
        yield ROOT / f


class AdbTcpInventoryTest(unittest.TestCase):
    def test_all_mentions_are_gated_or_allowlisted(self):
        entries = load_allowlist()
        used = set()
        template_gate = gate_line_numbers(TEMPLATE.read_text(encoding="utf-8").splitlines())
        unlisted = []
        for p in scan_files():
            rel = p.relative_to(ROOT).as_posix()
            text = p.read_text(encoding="utf-8-sig", errors="replace")
            for n, line in enumerate(text.splitlines(), 1):
                if not PATTERN.search(line):
                    continue
                if p == TEMPLATE and n in template_gate:
                    continue
                hit = False
                for i, (path, frag) in enumerate(entries):
                    if path == rel and (frag == "*" or frag in line):
                        used.add(i)
                        hit = True
                if not hit:
                    unlisted.append(f"{rel}:{n}: {line.strip()[:120]}")
        self.assertEqual(unlisted, [], "ADB TCP mention neither gated nor in adb_tcp_allowlist.txt")
        stale = [f"{entries[i][0]}\t{entries[i][1]}" for i in range(len(entries)) if i not in used]
        self.assertEqual(stale, [], "stale allowlist entries")

    def test_scanner_covers_expected_files(self):
        rels = {p.relative_to(ROOT).as_posix() for p in scan_files()}
        for must in ("scripts/deploy.ps1", "scripts/build_service_images.ps1", "scripts/templates/rc_local_block.sh",
                     "daemon/src/net/adb_manager.cpp", "README.md"):
            self.assertIn(must, rels)
        self.assertNotIn("scripts/tests/adb_tcp_allowlist.txt", rels)


if __name__ == "__main__":
    unittest.main()
