#!/usr/bin/env python3
"""Правила UI (AC-107, AC-108): запрещённые конструкции в исходниках launcher-next.

- В `launcher-next/app/src` нет `Color(0x…)` и числовых `.sp` (цвета и размеры шрифта — только в `:design`).
- В `app` и `design` нет `blur(`, `RenderEffect`, `shadow(`, `elevation` (глубина — сменой тона).
Комментарии (`//`, `/* */`, KDoc) не проверяются: правило касается кода.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
NEXT = ROOT / "launcher-next"

APP_ONLY = [
    ("Color(0x", re.compile(r"\bColor\s*\(\s*0x", re.I), "цвет-литерал вне :design"),
    ("числовой .sp", re.compile(r"(?<![\w.])\d+(\.\d+)?\s*\.sp\b"), "числовой sp вне :design"),
]
ALL = [
    ("blur(", re.compile(r"\bblur\s*\("), "blur"),
    ("RenderEffect", re.compile(r"\bRenderEffect\b"), "RenderEffect"),
    ("shadow(", re.compile(r"\bshadow\s*\("), "shadow"),
    ("elevation", re.compile(r"elevation", re.I), "elevation"),
]


def strip_comments(text):
    """Убирает блочные и строчные комментарии; строки Kotlin не разбираются (в них токены не ожидаются)."""
    text = re.sub(r"/\*.*?\*/", lambda m: "\n" * m.group(0).count("\n"), text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


def scan_text(text, rules):
    """[(номер строки, правило, строка)] для текста без комментариев."""
    out = []
    for n, line in enumerate(strip_comments(text).splitlines(), 1):
        for name, rx, why in rules:
            if rx.search(line):
                out.append((n, name, line.strip()))
    return out


def kotlin_files(base):
    return [p for p in base.rglob("*.kt") if "/build/" not in p.as_posix()]


def scan_repo(next_root=NEXT):
    problems = []
    for module, rules in (("app", APP_ONLY + ALL), ("design", ALL)):
        for f in kotlin_files(next_root / module / "src"):
            for n, name, line in scan_text(f.read_text(encoding="utf-8"), rules):
                problems.append("%s:%d: %s — %s" % (f.relative_to(next_root.parent), n, name, line))
    return problems


def main(argv=None):
    problems = scan_repo()
    for p in problems:
        print(p, file=sys.stderr)
    if problems:
        print("FAILED: %d нарушений правил UI" % len(problems), file=sys.stderr)
        return 1
    print("ok: правила UI (AC-107, AC-108) соблюдены")
    return 0


if __name__ == "__main__":
    sys.exit(main())
