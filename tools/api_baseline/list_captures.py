#!/usr/bin/env python3
"""List the main()-local variables each legacy handler (`auto h_<route_id> = [&](...) {...};`) captures.

M1 T-8a/T-8b move the handlers out of main() into api/legacy/<domain>_routes.cpp; every captured local becomes a member
of that domain's XxxDeps. This tool produces the capture list per handler so the Deps structs are built from the code,
not from memory.

  list_captures.py [--source daemon/src/main.cpp] [--json]

A "capture" is an identifier that is (a) declared at the top level of main() or is a k* constant of the source's
file-scope constants, (b) used in the handler body or parameter defaults, and (c) not declared again inside the handler
(parameters and inner declarations shadow it). Names that look shadowed are reported separately as `shadowed?` so a
reviewer can confirm them. Comments and string/char literals are ignored.
"""
import argparse
import json
import re
import sys

KEYWORDS = {
    "return", "if", "else", "for", "while", "do", "switch", "case", "break", "continue", "goto", "throw", "try",
    "catch", "delete", "new", "using", "namespace", "typedef", "static_assert", "co_return", "sizeof", "template",
}
BLOCK_KEYWORDS = {"if", "else", "for", "while", "do", "switch", "try", "catch"}

HANDLER_RE = re.compile(r"^[ \t]*auto\s+(?P<name>(?:h_|plugins_|finalize_)\w*)\s*=\s*\[", re.M)
DECL_RE = re.compile(
    r"^(?:static\s+)?(?:constexpr\s+)?(?:const\s+)?(?:thread_local\s+)?"
    r"(?P<type>[A-Za-z_][\w:<>,\s\*&]*?)[\s\*&]+(?P<name>[A-Za-z_]\w*)\s*(?:=|\{|\(|;|\[|$)"
)


def mask(text):
    """Blank comments, string/char literals and preprocessor lines (keeping newlines and offsets)."""
    out = list(text)
    i, n = 0, len(text)
    while i < n:
        c = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if c == "/" and nxt == "/":
            while i < n and text[i] != "\n":
                out[i] = " "
                i += 1
        elif c == "/" and nxt == "*":
            while i < n and not (text[i] == "*" and i + 1 < n and text[i + 1] == "/"):
                if text[i] != "\n":
                    out[i] = " "
                i += 1
            for k in (i, i + 1):
                if k < n:
                    out[k] = " "
            i += 2
        elif c == "R" and nxt == '"' and (i == 0 or not (text[i - 1].isalnum() or text[i - 1] == "_")):
            m = re.match(r'R"([^(]*)\(', text[i:])
            if m:
                end = text.find(")" + m.group(1) + '"', i)
                end = n if end < 0 else end + len(m.group(1)) + 2
                for k in range(i, end):
                    if text[k] != "\n":
                        out[k] = " "
                i = end
            else:
                i += 1
        elif c in "\"'":
            q = c
            i += 1
            while i < n and text[i] != q:
                if text[i] == "\\":
                    out[i] = " "
                    if i + 1 < n and text[i + 1] != "\n":
                        out[i + 1] = " "
                    i += 2
                    continue
                if text[i] != "\n":
                    out[i] = " "
                i += 1
            i += 1
        else:
            i += 1
    res = "".join(out)
    return re.sub(r"^[ \t]*#[^\n]*", lambda mo: " " * len(mo.group(0)), res, flags=re.M)


def match_close(m, start, open_c, close_c):
    depth = 0
    for i in range(start, len(m)):
        if m[i] == open_c:
            depth += 1
        elif m[i] == close_c:
            depth -= 1
            if depth == 0:
                return i
    raise ValueError("unbalanced %s at %d" % (open_c, start))


def _statements(body):
    """Top-level statements of a block body; nested {...} are collapsed to `{}`."""
    stmts, cur, i, n = [], [], 0, len(body)
    while i < n:
        c = body[i]
        if c == "{":
            close = match_close(body, i, "{", "}")
            cur.append("{}")
            i = close + 1
            head = "".join(cur).strip()
            first = head.split(None, 1)[0] if head.split() else ""
            first = re.match(r"\w*", first).group(0)
            # `if (..) {..}` / `{..}` end at the closing brace; a declarator's `{..}` / lambda body ends at `;`.
            if head == "{}" or first in BLOCK_KEYWORDS:
                if not re.match(r"^\s*(else|catch)\b", body[i:i + 8]):
                    stmts.append(head)
                    cur = []
            continue
        if c == ";":
            stmts.append("".join(cur).strip())
            cur = []
        else:
            cur.append(c)
        i += 1
    return [s for s in stmts if s]


def main_locals(m):
    """Names declared at the top level of main() -> kind, and file-scope k* constants."""
    mm = re.search(r"^int\s+main\s*\([^)]*\)\s*\{", m, re.M)
    if not mm:
        return {}, {}
    body_start = mm.end() - 1
    body_end = match_close(m, body_start, "{", "}")
    names = {}
    for stmt in _statements(m[body_start + 1:body_end]):
        stmt = re.sub(r"\s+", " ", stmt)
        first = re.match(r"\w*", stmt).group(0)
        if first in KEYWORDS:
            continue
        lam = re.match(r"^auto (\w+) = \[", stmt)
        if lam:
            names[lam.group(1)] = "lambda"
            continue
        sm = re.match(r"^(?:struct|class) (\w+)", stmt)
        if sm:
            names[sm.group(1)] = "type"
            continue
        dm = DECL_RE.match(stmt)
        if dm and dm.group("name") not in KEYWORDS:
            typ = dm.group("type").strip()
            if typ and typ.split()[-1] not in KEYWORDS and not re.search(r"[=(]", typ):
                names[dm.group("name")] = "var"
    consts = {}
    for cm in re.finditer(r"^(?:static\s+)?constexpr\s+[\w:<>\s\*]+?\b(k\w+)\s*(?:=|\[)", m[: mm.start()], re.M):
        consts[cm.group(1)] = "const"
    return names, consts


def handlers(m):
    """Yield (name, params_text, body_text) for each `auto h_x = [..](..) {..};`."""
    for hm in HANDLER_RE.finditer(m):
        lb = m.index("[", hm.start())
        rb = match_close(m, lb, "[", "]")
        pl = m.index("(", rb)
        pr = match_close(m, pl, "(", ")")
        bl = m.index("{", pr)
        br = match_close(m, bl, "{", "}")
        yield hm.group("name"), m[pl + 1:pr], m[bl + 1:br]


def _declared_in(text):
    out = set()
    for dm in re.finditer(r"([\w>]+)\s*[&*]*\s+(\w+)\s*(?:=(?!=)|(?=[;{(\[,)]))", text):
        if dm.group(1) not in KEYWORDS:
            out.add(dm.group(2))
    return out


def captures(source):
    m = mask(source)
    # Only what main() declares BEFORE the first handler is shared state; helper lambdas defined between handlers
    # (finalize_*, plugins_*) move together with their handlers.
    first = HANDLER_RE.search(m)
    names, consts = main_locals(m[:first.start()] + "\n}\n" if first else m)
    known = dict(consts)
    # Handlers (h_*), the route-binding helpers and the plugin guard/wrapper are not data a handler captures.
    known.update({k: v for k, v in names.items() if not re.match(r"(h_|plugins_|bind_route$)", k)})
    result = {}
    for hname, params, body in handlers(m):
        text = params + "\n" + body
        used = set()
        for im in re.finditer(r"(?<![\w.])([A-Za-z_]\w*)\b", text):
            tok = im.group(1)
            if text[max(0, im.start() - 2):im.start()] in ("->", "::"):
                continue
            if tok in known:
                used.add(tok)
        pnames = set(re.findall(r"(\w+)\s*(?:=[^,]*)?(?:,|$)", params))
        inner = _declared_in(body) | pnames
        shadowed = sorted(u for u in used if u in inner)
        result[hname] = {"captures": sorted(u for u in used if u not in inner), "shadowed": shadowed}
    return result, known


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--source", default="daemon/src/main.cpp")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args(argv)
    with open(args.source, encoding="utf-8") as f:
        src = f.read()
    res, known = captures(src)
    if args.json:
        json.dump({"handlers": res, "locals": known}, sys.stdout, indent=1, ensure_ascii=False)
        print()
        return 0
    for h, r in res.items():
        line = "%s: %s" % (h, ", ".join(r["captures"]) or "-")
        if r["shadowed"]:
            line += "  [shadowed? %s]" % ", ".join(r["shadowed"])
        print(line)
    return 0


if __name__ == "__main__":
    sys.exit(main())
