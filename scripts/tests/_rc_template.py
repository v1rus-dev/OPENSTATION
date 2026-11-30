"""Shared helpers for the rc_local template tests (T-7)."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TEMPLATE = ROOT / "scripts" / "templates" / "rc_local_block.sh"
GATE_HEADER = "if [ -f /data/local/openstation/adb_tcp_enabled ]; then"


def gate_line_numbers(lines):
    """1-based numbers of the lines of every `if [ -f .../adb_tcp_enabled ]; then ... fi` block (header included)."""
    gated = set()
    i = 0
    while i < len(lines):
        if lines[i].strip() == GATE_HEADER:
            depth = 0
            j = i
            while j < len(lines):
                s = lines[j].strip()
                if s.startswith("if "):
                    depth += 1
                if s == "fi" or s.startswith("fi ") or s.startswith("fi;"):
                    depth -= 1
                gated.add(j + 1)
                if depth == 0:
                    break
                j += 1
            else:
                raise AssertionError("unterminated adb_tcp_enabled gate")
            i = j
        i += 1
    return gated
