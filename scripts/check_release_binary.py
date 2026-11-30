#!/usr/bin/env python3
"""Release check of an openstationd binary (M0 T-14). Stdlib only; exit 0 = clean, non-zero = fail.

  check_release_binary.py <path/to/openstationd>

Fails (never silently passes) when the file is missing/unreadable/empty, the build-flags marker is
absent or malformed, SIM/SHELL/ANON is 1, or a forbidden string is present. Works on raw bytes (UTF-8),
not on `strings` output: `strings` only sees ASCII runs, so it can never find the Cyrillic phrases.
Deliberately does NOT look for the OPENSTATION_SIM macro name (it need not be in the binary; the
marker carries the SIM state).
"""
import re
import sys

MARKER_RE = re.compile(rb"OPENSTATION_BUILD_FLAGS=SIM:([01]);SHELL:([01]);ANON:([01]);SAS:([0-9]+)")

# OPENSTATION_VENDOR_ROOT is a compile-time define of the rc_local_migration_test target only; the
# release binary hard-codes /vendor, so the test root (path contains this marker) must not appear.
FORBIDDEN = [
    "shell_exec",
    "adb_exec",
    "полный ADB и root-доступ",
    "root-доступ",
    "openstation-test-vendor",
    # Marker of OPENSTATION_TEST_COUNTERS (test-only body-byte counter in http_ws_server.cpp, M1 T-4).
    "openstation-test-counters",
]


def check(data):
    """Return a list of problems for the binary content (empty list = OK)."""
    problems = []
    if not data:
        return ["binary is empty"]
    markers = MARKER_RE.findall(data)
    if not markers:
        problems.append("build flags marker OPENSTATION_BUILD_FLAGS=SIM:<0|1>;SHELL:<0|1>;ANON:<0|1>;SAS:<n> not found")
    for sim, shell, anon, _sas in markers:
        for name, val in (("SIM", sim), ("SHELL", shell), ("ANON", anon)):
            if val != b"0":
                problems.append("build flags marker has %s:1 (release build must have %s:0)" % (name, name))
    for s in FORBIDDEN:
        if s.encode("utf-8") in data:
            problems.append("forbidden string present: %r" % s)
    return problems


def main(argv):
    if len(argv) != 2:
        print("usage: check_release_binary.py <openstationd>", file=sys.stderr)
        return 2
    try:
        with open(argv[1], "rb") as f:
            data = f.read()
    except OSError as e:
        print("check_release_binary: cannot read %s: %s" % (argv[1], e), file=sys.stderr)
        return 2
    problems = check(data)
    for p in problems:
        print("FAIL: " + p, file=sys.stderr)
    if problems:
        return 1
    print("check_release_binary: OK (%s)" % argv[1])
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
