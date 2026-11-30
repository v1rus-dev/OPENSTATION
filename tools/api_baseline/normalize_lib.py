"""Normalisation and diffing of JSON API responses (stdlib only).

Volatile-field patterns (normalize.json) are dotted paths over the decoded JSON:
  name        object key
  name[]      every element of the array stored under key `name` (also a bare `[]` segment)
  *           any single key / array element
  **          zero or more levels of any key / array element
A matching value is replaced with the VOLATILE marker; a missing key stays missing, so a
field that appears/disappears is still reported as a diff.
"""
import copy
import json
import os

VOLATILE = "<volatile>"


def parse_pattern(pattern):
    segs = []
    for part in pattern.split("."):
        n = 0
        while part.endswith("[]"):
            part, n = part[:-2], n + 1
        if part:
            segs.append(part)
        segs.extend(["[]"] * n)
    return segs


def _apply(node, segs):
    """Replace matching leaves in place."""
    if not segs:
        return
    head, rest = segs[0], segs[1:]
    if head == "**":
        _apply(node, rest)  # zero levels
        for child in _children(node):
            _apply(child[1], segs)  # one more level, keep `**`
        return
    if head == "[]":
        if isinstance(node, list):
            for i, item in enumerate(node):
                if rest:
                    _apply(item, rest)
                else:
                    node[i] = VOLATILE
        return
    if isinstance(node, dict):
        keys = list(node.keys()) if head == "*" else ([head] if head in node else [])
        for k in keys:
            if rest:
                _apply(node[k], rest)
            else:
                node[k] = VOLATILE
    elif isinstance(node, list) and head == "*":
        for i, item in enumerate(node):
            if rest:
                _apply(item, rest)
            else:
                node[i] = VOLATILE


def _children(node):
    if isinstance(node, dict):
        return list(node.items())
    if isinstance(node, list):
        return list(enumerate(node))
    return []


def normalize(body, patterns):
    """Return a deep copy of `body` with every pattern's matches masked."""
    out = copy.deepcopy(body)
    for p in patterns:
        _apply(out, parse_pattern(p))
    return out


def diff(a, b, path=""):
    """Human-readable list of differences between two decoded JSON values."""
    res = []
    if type(a) is not type(b) and not (isinstance(a, (int, float)) and isinstance(b, (int, float))
                                       and not isinstance(a, bool) and not isinstance(b, bool)):
        res.append("%s: type %s != %s (%s != %s)" % (path or "$", type(a).__name__, type(b).__name__,
                                                    _short(a), _short(b)))
    elif isinstance(a, dict):
        for k in sorted(set(a) | set(b)):
            p = "%s.%s" % (path, k) if path else k
            if k not in a:
                res.append("%s: only in second" % p)
            elif k not in b:
                res.append("%s: only in first" % p)
            else:
                res.extend(diff(a[k], b[k], p))
    elif isinstance(a, list):
        if len(a) != len(b):
            res.append("%s: length %d != %d" % (path or "$", len(a), len(b)))
        for i, (x, y) in enumerate(zip(a, b)):
            res.extend(diff(x, y, "%s[%d]" % (path, i)))
    elif a != b:
        res.append("%s: %s != %s" % (path or "$", _short(a), _short(b)))
    return res


def _short(v, n=80):
    s = json.dumps(v, ensure_ascii=False)
    return s if len(s) <= n else s[:n] + "..."


def generalize(path):
    """`a.b[3].c` -> `a.b[].c` (turn a concrete diff path into a pattern)."""
    out, i = [], 0
    while i < len(path):
        if path[i] == "[":
            j = path.index("]", i)
            out.append("[]")
            i = j + 1
        else:
            out.append(path[i])
            i += 1
    return "".join(out)


def load_config(path):
    with open(path, encoding="utf-8") as fh:
        cfg = json.load(fh)
    cfg.setdefault("volatile", [])
    cfg.setdefault("per_route", {})
    cfg.setdefault("unstable", {})
    return cfg


def patterns_for(cfg, route_id):
    return list(cfg.get("volatile", [])) + list(cfg.get("per_route", {}).get(route_id, []))


DEFAULT_CONFIG = os.path.join(os.path.dirname(__file__), "..", "..", "daemon", "tests", "contract", "normalize.json")
