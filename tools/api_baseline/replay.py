#!/usr/bin/env python3
"""Replay the baseline against a live daemon (or a saved capture) and report diffs (stdlib only).

  replay.py                              # live daemon vs daemon/tests/contract/baseline
  replay.py --from-dir /tmp/cap2         # saved capture vs baseline (capture-vs-capture check)
  replay.py --discover /tmp/rawA /tmp/rawB   # list volatile-field candidates between two raw captures

Exit code 0 means 0 differences. `--deltas` (repeatable; bare `--deltas` = m0-deltas.json) lists expected,
AC-referenced differences: {"<route_id>": [{"path": "<diff path>", "ac": "AC-N", "note": "..."}]};
several files are merged per route_id.
"""
import argparse
import json
import os
import sys

from tools.api_baseline import capture as cap
from tools.api_baseline import normalize_lib as nl

CONTRACT = os.path.join(cap.REPO, "daemon", "tests", "contract")


def load_dir(d):
    out = {}
    for f in sorted(os.listdir(d)):
        if f.endswith(".json"):
            with open(os.path.join(d, f), encoding="utf-8") as fh:
                out[f[:-5]] = json.load(fh)
    return out


def compare(base, cur, cfg, deltas=None):
    problems = []
    for rid, b in sorted(base.items()):
        c = cur.get(rid)
        if c is None:
            problems.append("%s: missing in current" % rid)
            continue
        c = dict(c, body=nl.normalize(c["body"], nl.patterns_for(cfg, rid)))
        for k in ("status", "content_type"):
            if b[k] != c[k]:
                problems.append("%s: %s %r != %r" % (rid, k, b[k], c[k]))
        allowed = {d["path"] for d in (deltas or {}).get(rid, [])}
        for d in nl.diff(b["body"], c["body"]):
            if d.split(":", 1)[0] not in allowed:
                problems.append("%s: %s" % (rid, d))
    for rid in sorted(set(cur) - set(base)):
        problems.append("%s: not in baseline" % rid)
    return problems


def load_deltas(paths):
    """Union of several deltas files; a missing file is skipped (as before). Entries of one route_id are concatenated."""
    merged = {}
    for path in paths or []:
        if not os.path.exists(path):
            continue
        with open(path, encoding="utf-8") as fh:
            for rid, entries in json.load(fh).items():
                merged.setdefault(rid, []).extend(entries)
    return merged or None


def discover(dir_a, dir_b):
    a, b = load_dir(dir_a), load_dir(dir_b)
    for rid in sorted(set(a) & set(b)):
        for d in nl.diff(a[rid]["body"], b[rid]["body"]):
            print("%s\t%s" % (rid, d))


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--target", default="127.0.0.1:18080")
    ap.add_argument("--baseline", default=os.path.join(CONTRACT, "baseline"))
    ap.add_argument("--normalize", default=nl.DEFAULT_CONFIG)
    ap.add_argument("--from-dir")
    ap.add_argument("--deltas", nargs="?", action="append", const=os.path.join(CONTRACT, "m0-deltas.json"))
    ap.add_argument("--discover", nargs=2, metavar=("RAW_A", "RAW_B"))
    a = ap.parse_args(argv)
    if a.discover:
        return discover(*a.discover)
    cfg = nl.load_config(a.normalize)
    base = load_dir(a.baseline)
    if a.from_dir:
        cur = load_dir(a.from_dir)
    else:
        cur = {}
        cap.warm_up(a.target)
        for route in cap.baseline_routes():
            if route["route_id"] in cfg["unstable"]:
                continue
            cur[route["route_id"]] = cap.snapshot(a.target, route)
    deltas = load_deltas(a.deltas)
    problems = compare(base, cur, cfg, deltas)
    for p in problems:
        print("DIFF", p)
    print("replay: %d routes, %d differences" % (len(base), len(problems)))
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
