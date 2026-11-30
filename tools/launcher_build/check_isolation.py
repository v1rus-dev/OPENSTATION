#!/usr/bin/env python3
"""Изоляция launcher-next/ от launcher/ (AC-141).

1. В launcher-next/**/*.gradle.kts нет includeBuild и ссылок на ../launcher (srcDir, project, file...).
2. С --freeze <hash>: каждый коммит, затронувший launcher/ после заморозки, записан в журнале заморозки
   (раздел «Журнал заморозки» docs/plans/launcher-l0-l1/progress.md).
"""
import argparse
import re
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
PROGRESS = "docs/plans/launcher-l0-l1/progress.md"
JOURNAL_HEADING = "Журнал заморозки"

# "../launcher" как отдельный сегмент пути, но не "../launcher-next".
_LEGACY_REF = re.compile(r"\.\./launcher(?![\w-])")
_INCLUDE_BUILD = re.compile(r"\bincludeBuild\s*\(")


def _strip_comments(text):
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


def check_gradle_text(name, text):
    """Нарушения в одном .gradle.kts: список строк-сообщений."""
    problems = []
    for n, line in enumerate(_strip_comments(text).splitlines(), 1):
        if _INCLUDE_BUILD.search(line):
            problems.append(f"{name}:{n}: includeBuild запрещён")
        if _LEGACY_REF.search(line):
            problems.append(f"{name}:{n}: ссылка на ../launcher")
    return problems


def check_gradle_files(root):
    problems = []
    base = Path(root) / "launcher-next"
    for path in sorted(base.rglob("*.gradle.kts")):
        if "build" in path.relative_to(base).parts[:-1]:
            continue
        problems += check_gradle_text(str(path.relative_to(root)), path.read_text(encoding="utf-8"))
    return problems


def journal_text(progress_text):
    """Текст раздела «Журнал заморозки» до следующего заголовка ##."""
    out, inside = [], False
    for line in progress_text.splitlines():
        if line.startswith("## "):
            inside = JOURNAL_HEADING in line
            continue
        if inside:
            out.append(line)
    return "\n".join(out)


def unlogged_commits(commits, journal):
    """Коммиты (полные хеши), которых нет в журнале (по префиксу от 7 символов)."""
    missing = []
    for full in commits:
        if not any(full.startswith(tok) for tok in re.findall(r"\b[0-9a-f]{7,40}\b", journal)):
            missing.append(full)
    return missing


def commits_after_freeze(root, freeze):
    out = subprocess.run(
        ["git", "log", "--format=%H", f"{freeze}..HEAD", "--", "launcher/"],
        cwd=root, capture_output=True, text=True, check=True,
    ).stdout
    return out.split()


def main(argv=None, root=REPO):
    ap = argparse.ArgumentParser()
    ap.add_argument("--freeze", help="хеш коммита заморозки launcher/")
    args = ap.parse_args(argv)
    problems = check_gradle_files(root)
    if args.freeze:
        journal = journal_text((Path(root) / PROGRESS).read_text(encoding="utf-8"))
        problems += [f"launcher/: коммит {c[:10]} не записан в журнале заморозки"
                     for c in unlogged_commits(commits_after_freeze(root, args.freeze), journal)]
    for p in problems:
        print(p, file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
