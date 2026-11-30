#!/usr/bin/env python3
"""Extract the legacy HTTP route inventory from the daemon sources (stdlib only).

Parses daemon/src/main.cpp and daemon/src/net/spotify_music.cpp for
  * exact routes:   <req|request>.path == "/api/..."
  * prefix routes:  <req|request>.path.rfind("/api/...", 0) == 0
and the HTTP method found on the same source line.

Output: JSON [{method, path, kind: exact|prefix, line, file}].
`--markdown` renders docs/api/legacy-routes.md.

Method resolution (the C++ router does not always spell the method next to the path):
  1. a `method == "X"` on the same line wins;
  2. METHOD_OVERRIDES (explicit, for handlers that branch on the method inside the block);
  3. spotify_music.cpp: everything after `request.method != "POST"` is POST;
  4. a path nested under a prefix route that carries a method inherits it (plugins/*);
  5. exact paths on the line of / nested after a method-less prefix route are delegated
     (spotify_music.cpp lists them) and skipped;
  6. a path already registered with a method is a nested re-check, not a new route (skipped);
  7. otherwise ANY.
"""
import argparse
import json
import os
import re
import sys

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SOURCES = ["daemon/src/main.cpp", "daemon/src/net/spotify_music.cpp"]

# main.cpp branches on req.method inside these blocks; one entry per accepted method.
METHOD_OVERRIDES = {
    "/api/timers": ["GET", "POST"],
    "/api/timers/cancel": ["POST"],
}

EXACT_RE = re.compile(r'\b(?:req|request)\.path\s*==\s*"(/api/[^"]*)"')
PREFIX_RE = re.compile(r'\b(?:req|request)\.path\.rfind\(\s*"(/api/[^"]*)"\s*,\s*0\s*\)\s*==\s*0')
METHOD_RE = re.compile(r'\b(?:req|request)\.method\s*==\s*"([A-Z]+)"')
POST_ONLY_GUARD_RE = re.compile(r'\b(?:req|request)\.method\s*!=\s*"POST"')


def extract_text(text, file_label):
    routes = []
    seen = {}  # path -> set(methods) for exact routes
    prefixes = []  # (path, method) of prefix routes with a method
    any_prefixes = []  # method-less prefix routes: dispatch to another handler (spotify_music)
    post_only = False
    for lineno, line in enumerate(text.splitlines(), 1):
        if POST_ONLY_GUARD_RE.search(line):
            post_only = True
        found = [(m.start(), m.group(1), "exact") for m in EXACT_RE.finditer(line)]
        found += [(m.start(), m.group(1), "prefix") for m in PREFIX_RE.finditer(line)]
        if not found:
            continue
        methods = METHOD_RE.findall(line)
        line_method = methods[0] if len(methods) == 1 else None
        for _, path, kind in sorted(found):
            if kind == "prefix":
                method = line_method or "ANY"
                routes.append(dict(method=method, path=path, kind=kind, line=lineno, file=file_label))
                if line_method:
                    prefixes.append((path, line_method))
                else:
                    any_prefixes.append(path)
                continue
            same_line_prefix = any(k == "prefix" for _, _, k in found)
            if not line_method and (same_line_prefix or any(path.startswith(p) for p in any_prefixes)):
                continue  # delegated to the handler behind a method-less prefix route
            if line_method:
                ms = [line_method]
            elif path in METHOD_OVERRIDES:
                ms = METHOD_OVERRIDES[path]
            elif post_only:
                ms = ["POST"]
            else:
                inherited = [m for p, m in prefixes if path.startswith(p)]
                if inherited:
                    ms = [inherited[-1]]
                elif path in seen:
                    continue  # nested re-check of an already registered route
                else:
                    ms = ["ANY"]
            for method in ms:
                if method in seen.get(path, set()):
                    continue
                seen.setdefault(path, set()).add(method)
                routes.append(dict(method=method, path=path, kind="exact", line=lineno, file=file_label))
    return routes


def extract(repo=REPO):
    out = []
    for rel in SOURCES:
        with open(os.path.join(repo, rel), encoding="utf-8") as fh:
            out.extend(extract_text(fh.read(), rel))
    # The same (method, path) may appear in both files (music/provider); keep the first.
    uniq, keys = [], set()
    for r in out:
        k = (r["method"], r["path"])
        if k in keys:
            continue
        keys.add(k)
        uniq.append(r)
    return uniq


def route_id(r):
    p = r["path"][len("/api/"):].strip("/").replace("/", "_")
    if r["kind"] == "prefix":
        p += "_prefix"
    return "%s_%s" % (r["method"].lower(), p)


# ---- callers --------------------------------------------------------------
TOKEN_RE = re.compile(r'/?api/[A-Za-z0-9_/]+')


def _tokens(root, exts):
    toks = set()
    for d, _, files in os.walk(root):
        for f in files:
            if f.endswith(exts):
                try:
                    with open(os.path.join(d, f), encoding="utf-8", errors="replace") as fh:
                        for t in TOKEN_RE.findall(fh.read()):
                            toks.add("/" + t.lstrip("/").rstrip("/"))
                except OSError:
                    pass
    return toks


# Web-UI helper `spotify("<name>")` builds /api/music/spotify/<name>.
SPOTIFY_HELPER_RE = re.compile(r'\bspotify\(\s*"([a-z_]+)"')
# Callers that live outside this repo (inventory of 2026-11-30); not verifiable by grep here.
EXTERNAL_CALLERS = {
    "/api/assistant/trigger": ["spotter"],
    "/api/music/spotify/callback": ["browser (OAuth redirect)"],
}


def callers(routes, repo=REPO):
    launcher = _tokens(os.path.join(repo, "launcher"), (".kt", ".java", ".xml", ".json", ".sh"))
    web = _tokens(os.path.join(repo, "daemon", "web_ui"), (".js", ".html"))
    spot = set()
    with open(os.path.join(repo, "daemon/web_ui/spotify.js"), encoding="utf-8") as fh:
        spot = {"/api/music/spotify/" + n for n in SPOTIFY_HELPER_RE.findall(fh.read())}
    web |= spot
    res = {}
    for r in routes:
        if r["kind"] == "prefix":
            res[(r["method"], r["path"])] = ["web"] if any(t.startswith(r["path"]) for t in web) else []
            continue
        c = []
        if r["path"] in launcher:
            c.append("launcher")
        if r["path"] in web:
            c.append("web")
        c += EXTERNAL_CALLERS.get(r["path"], [])
        res[(r["method"], r["path"])] = c
    return res


# ---- markdown --------------------------------------------------------------
BASELINE_YES = {  # (method, path) -> baseline column value
    ("GET", "/api/status"), ("GET", "/api/capabilities"), ("GET", "/api/weather"),
    ("GET", "/api/plugins"), ("GET", "/api/timers"), ("GET", "/api/alarms"),
    ("GET", "/api/ota/status"), ("GET", "/api/misc/status"), ("GET", "/api/apps"),
    ("GET", "/api/bluetooth/status"), ("GET", "/api/bootanim/status"),
    ("GET", "/api/music/receivers"), ("GET", "/api/music/spotify/status"),
    ("GET", "/api/music/provider"),
}
M1 = "M1-plan"
HEADER = ["method", "path", "kind", "route_id", "callers", "baseline", "scope", "step_up",
          "local token behavior", "web token behavior"]


def render_markdown(routes, caller_map, baseline_overrides=None):  # baseline_overrides: route_id -> value
    baseline_overrides = baseline_overrides or {}
    lines = [
        "# Legacy HTTP routes (a78d326)",
        "",
        "Generated by `tools/api_baseline/extract_routes.py --markdown` from "
        "`daemon/src/main.cpp` and `daemon/src/net/spotify_music.cpp`; do not edit by hand "
        "(a route listed under `unstable` in `daemon/tests/contract/normalize.json` gets `no (unstable: <reason>)` in the baseline column).",
        "",
        "`scope`, `step_up`, `local token behavior`, `web token behavior` are filled by the M1 plan "
        "(prerequisite of M1, not M0). The WebSocket upgrade `/ws` and static web-UI file serving live in `daemon/src/web/http_ws_server.cpp`, are not `/api/` routes and are not listed.",
        "",
        "| " + " | ".join(HEADER) + " |",
        "|" + "|".join("---" for _ in HEADER) + "|",
    ]
    for r in routes:
        key = (r["method"], r["path"])
        cs = caller_map.get(key, [])
        base = baseline_overrides.get(route_id(r)) or ("yes" if key in BASELINE_YES else "no")
        row = [r["method"], "`%s`" % r["path"], r["kind"], "`%s`" % route_id(r),
               ", ".join(cs) if cs else "none", base, M1, M1, M1, M1]
        lines.append("| " + " | ".join(row) + " |")
    lines.append("")
    lines.append("Unknown path: `GET /api/__unknown__` -> 404 `{\"error\":\"unknown endpoint\"}` "
                 "(baseline: yes, route_id `get_unknown`).")
    lines.append("")
    return "\n".join(lines)


def load_unstable(repo=REPO):
    """route_id -> `no (unstable: <reason>)` from daemon/tests/contract/normalize.json."""
    path = os.path.join(repo, "daemon", "tests", "contract", "normalize.json")
    if not os.path.exists(path):
        return {}
    with open(path, encoding="utf-8") as fh:
        unstable = json.load(fh).get("unstable", {})
    return {rid: "no (unstable: %s)" % reason for rid, reason in unstable.items()}


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--markdown", action="store_true")
    ap.add_argument("--repo", default=REPO)
    a = ap.parse_args(argv)
    routes = extract(a.repo)
    if a.markdown:
        sys.stdout.write(render_markdown(routes, callers(routes, a.repo), load_unstable(a.repo)))
    else:
        json.dump(routes, sys.stdout, ensure_ascii=False, indent=1)
        sys.stdout.write("\n")


if __name__ == "__main__":
    main()
