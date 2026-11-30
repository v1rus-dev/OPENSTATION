#!/usr/bin/env python3
"""openapi_routes_test: the (method, path) set of docs/api/openapi-v1.yaml (bundled to JSON by Redocly) must equal
the /api/v1 routes the daemon registers (v1_routes_dump, without /compat/*). AC-18.

usage: openapi_routes_test.py <v1_routes_dump binary> <bundled openapi.json>

A missing/unrunnable binary, missing or malformed JSON, or an empty route set is a failure, never a skip.
"""
import json
import subprocess
import sys

METHODS = {"get", "put", "post", "delete", "options", "head", "patch", "trace"}


def spec_routes(doc):
    return {(m.upper(), p) for p, item in doc.get("paths", {}).items() for m in item if m in METHODS
            and not p.startswith("/api/v1/compat/")}


def daemon_routes(raw):
    return {(r["method"], r["path"]) for r in json.loads(raw)}


def main(argv):
    if len(argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    try:
        dump = subprocess.run([argv[1]], capture_output=True, text=True, check=True, timeout=30).stdout
        code = daemon_routes(dump)
        with open(argv[2], encoding="utf-8") as f:
            spec = spec_routes(json.load(f))
    except (OSError, subprocess.SubprocessError, ValueError, KeyError) as e:
        print(f"openapi_routes_test: FAIL cannot collect routes: {e}", file=sys.stderr)
        return 1
    if not code:
        print("openapi_routes_test: FAIL the daemon registers no /api/v1 routes", file=sys.stderr)
        return 1
    only_code, only_spec = sorted(code - spec), sorted(spec - code)
    for m, p in only_code:
        print(f"openapi_routes_test: FAIL registered but not in openapi-v1.yaml: {m} {p}", file=sys.stderr)
    for m, p in only_spec:
        print(f"openapi_routes_test: FAIL in openapi-v1.yaml but not registered: {m} {p}", file=sys.stderr)
    if only_code or only_spec:
        return 1
    print(f"openapi_routes_test: OK ({len(code)} routes)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
