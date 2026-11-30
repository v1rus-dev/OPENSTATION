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
import subprocess
import sys

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SOURCES = ["daemon/src/main.cpp", "daemon/src/net/spotify_music.cpp"]
DEFAULT_REV = "a78d326"
POLICY_PATH = "docs/api/legacy-route-policy.json"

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


def read_source(repo, rel, rev):
    """Source text of `rel` at git revision `rev` (never the working tree: M1 moves the routes out of main.cpp)."""
    return subprocess.run(["git", "-C", repo, "show", "%s:%s" % (rev, rel)], check=True,
                          capture_output=True, text=True, encoding="utf-8").stdout


def extract(repo=REPO, rev=DEFAULT_REV):
    out = []
    for rel in SOURCES:
        out.extend(extract_text(read_source(repo, rel, rev), rel))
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


def _git(repo, *args, data=None):
    return subprocess.run(["git", "-C", repo] + list(args), check=True, capture_output=True, input=data).stdout


def _tokens(repo, rev, root, exts):
    """`/api/...` tokens in the files under `root` at git revision `rev`."""
    names = [n for n in _git(repo, "ls-tree", "-r", "--name-only", rev, "--", root).decode("utf-8").splitlines()
             if n.endswith(exts)]
    toks = set()
    if names:
        blobs = _git(repo, "cat-file", "--batch", data="".join("%s:%s\n" % (rev, n) for n in names).encode("utf-8"))
        pos = 0
        while pos < len(blobs):  # `<oid> blob <size>\n<content>\n` per object
            eol = blobs.index(b"\n", pos)
            size = int(blobs[pos:eol].split()[2])
            body = blobs[eol + 1:eol + 1 + size].decode("utf-8", errors="replace")
            pos = eol + 1 + size + 1
            for tok in TOKEN_RE.findall(body):
                toks.add("/" + tok.lstrip("/").rstrip("/"))
    return toks


# Web-UI helper `spotify("<name>")` builds /api/music/spotify/<name>.
SPOTIFY_HELPER_RE = re.compile(r'\bspotify\(\s*"([a-z_]+)"')
# Callers that live outside this repo (inventory of 2026-11-30); not verifiable by grep here.
EXTERNAL_CALLERS = {
    "/api/assistant/trigger": ["spotter"],
    "/api/music/spotify/callback": ["browser (OAuth redirect)"],
}


def callers(routes, repo=REPO, rev=DEFAULT_REV):
    launcher = _tokens(repo, rev, "launcher", (".kt", ".java", ".xml", ".json", ".sh"))
    web = _tokens(repo, rev, "daemon/web_ui", (".js", ".html"))
    spotify_js = _git(repo, "show", "%s:daemon/web_ui/spotify.js" % rev).decode("utf-8")
    spot = {"/api/music/spotify/" + n for n in SPOTIFY_HELPER_RE.findall(spotify_js)}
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
# `a,b` = any-of (a token needs one of them), e.g. assistant/trigger: control,spotter.
_SCOPE_NAME = r"(?:read|control|config|admin|internal|spotter)"
SCOPE_RE = re.compile(r"^(%s(?:,%s)*|predicate:[a-z_]+)$" % (_SCOPE_NAME, _SCOPE_NAME))
STEP_UP_RE = re.compile(r"^(no|yes|predicate:[a-z_]+)$")
LOCAL_TOKEN_RE = re.compile(r"^(allowed|step-up|403|predicate:[a-z_]+)$")
WEB_TOKEN_VALUES = ("allowed", "403-with-message")
POLICY_FIELDS = ("scope", "step_up", "local_token", "web_token", "local_admin", "body_limit", "body_file")


class PolicyError(ValueError):
    pass


def load_policy(repo=REPO):
    with open(os.path.join(repo, POLICY_PATH), encoding="utf-8") as fh:
        return json.load(fh)


def validate_policy(routes, policy):
    """The policy must cover exactly the route table and every entry must be fully specified
    (default-deny at the data level: a route without a scope is an error, not a fallback)."""
    ids = {route_id(r) for r in routes}
    problems = ["no policy entry for route_id %s" % i for i in sorted(ids - policy.keys())]
    problems += ["policy entry %s has no route in the table" % i for i in sorted(policy.keys() - ids)]
    for rid, e in sorted(policy.items()):
        missing = [f for f in POLICY_FIELDS if f not in e]
        if missing:
            problems.append("%s: missing %s" % (rid, ", ".join(missing)))
            continue
        checks = [(SCOPE_RE.match(str(e["scope"])), "scope"), (STEP_UP_RE.match(str(e["step_up"])), "step_up"),
                  (LOCAL_TOKEN_RE.match(str(e["local_token"])), "local_token"),
                  (e["web_token"] in WEB_TOKEN_VALUES, "web_token"),
                  (isinstance(e["local_admin"], bool), "local_admin"), (isinstance(e["body_file"], bool), "body_file"),
                  (isinstance(e["body_limit"], int) and not isinstance(e["body_limit"], bool) and e["body_limit"] > 0,
                   "body_limit")]
        problems += ["%s: invalid %s" % (rid, name) for ok, name in checks if not ok]
        if e["web_token"] == "403-with-message" and "web_message" not in e:
            problems.append("%s: web_token 403-with-message needs web_message" % rid)
    if problems:
        raise PolicyError("legacy-route-policy.json: " + "; ".join(problems))


def web_cell(e):
    return "%s (%s)" % (e["web_token"], e["web_message"]) if e["web_token"] == "403-with-message" and e["web_message"] \
        else e["web_token"]


HEADER = ["method", "path", "kind", "route_id", "callers", "baseline", "scope", "step_up",
          "local token behavior", "web token behavior"]


def render_markdown(routes, caller_map, baseline_overrides=None, policy=None):  # baseline_overrides: route_id -> value
    baseline_overrides = baseline_overrides or {}
    validate_policy(routes, policy)
    lines = [
        "# Legacy HTTP routes (a78d326)",
        "",
        "Generated by `tools/api_baseline/extract_routes.py --markdown` from "
        "`daemon/src/main.cpp` and `daemon/src/net/spotify_music.cpp`; do not edit by hand "
        "(a route listed under `unstable` in `daemon/tests/contract/normalize.json` gets `no (unstable: <reason>)` in the baseline column).",
        "",
        "`scope`, `step_up`, `local token behavior`, `web token behavior` come from "
        "`docs/api/legacy-route-policy.json` (edited by hand; `403-with-message` carries the launcher settings path). The WebSocket upgrade `/ws` and static web-UI file serving live in `daemon/src/web/http_ws_server.cpp`, are not `/api/` routes and are not listed.",
        "",
        "| " + " | ".join(HEADER) + " |",
        "|" + "|".join("---" for _ in HEADER) + "|",
    ]
    for r in routes:
        key = (r["method"], r["path"])
        cs = caller_map.get(key, [])
        base = baseline_overrides.get(route_id(r)) or ("yes" if key in BASELINE_YES else "no")
        e = policy[route_id(r)]
        row = [r["method"], "`%s`" % r["path"], r["kind"], "`%s`" % route_id(r),
               ", ".join(cs) if cs else "none", base, "`%s`" % e["scope"], e["step_up"], e["local_token"], web_cell(e)]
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
    ap.add_argument("--rev", default=DEFAULT_REV, help="git revision to read main.cpp/spotify_music.cpp from")
    a = ap.parse_args(argv)
    routes = extract(a.repo, a.rev)
    if a.markdown:
        try:
            md = render_markdown(routes, callers(routes, a.repo, a.rev), load_unstable(a.repo), load_policy(a.repo))
        except PolicyError as exc:
            sys.exit(str(exc))
        sys.stdout.write(md)
    else:
        json.dump(routes, sys.stdout, ensure_ascii=False, indent=1)
        sys.stdout.write("\n")


if __name__ == "__main__":
    main()
