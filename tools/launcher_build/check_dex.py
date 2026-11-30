#!/usr/bin/env python3
"""Проверка release APK launcher-next: в dex нет классов из launcher/app/src/main (AC-102).

Запуск: check_dex.py --apk <apk> [--legacy-src launcher/app/src/main] [--apkanalyzer <path>]
Список классов legacy берётся из исходников (package + объявления class/object/interface).
"""
import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
# Имена компонентов остаются теми же намеренно (манифест, AC-143: .MainActivity, .StationAudioService).
ALLOWED_SHARED = {
    "com.openstation.launcher.MainActivity",
    "com.openstation.launcher.StationAudioService",
}

_PKG_RE = re.compile(r"^\s*package\s+([\w.]+)", re.M)
_DECL_RE = re.compile(r"^\s*(?:(?:public|private|internal|protected|data|sealed|enum|abstract|open|final|inner|annotation|fun|value)\s+)*"
                      r"(?:class|object|interface)\s+(\w+)", re.M)


def legacy_classes(src_root):
    """FQN верхнеуровневых и вложенных объявлений (вложенные — по простому имени в пакете, как их видит проверка)."""
    out = set()
    for p in Path(src_root).rglob("*"):
        if p.suffix not in (".kt", ".java"):
            continue
        text = p.read_text(encoding="utf-8", errors="replace")
        m = _PKG_RE.search(text)
        if not m:
            continue
        for d in _DECL_RE.finditer(text):
            out.add(f"{m.group(1)}.{d.group(1)}")
    return out


def dex_classes(packages_output):
    """FQN определённых классов из `apkanalyzer dex packages --defined-only` (строки, начинающиеся с `C`)."""
    out = set()
    for line in packages_output.splitlines():
        tokens = line.split()  # разделители — пробелы и табы; у строк `C` имя класса — последний токен
        if tokens and tokens[0] == "C":
            out.add(tokens[-1])
    return out


def find_apkanalyzer():
    root = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if root and Path(root, "cmdline-tools/latest/bin/apkanalyzer").exists():
        return str(Path(root, "cmdline-tools/latest/bin/apkanalyzer"))
    return "apkanalyzer"


def violations(legacy, dex):
    return sorted((legacy & dex) - ALLOWED_SHARED)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--apk", required=True)
    ap.add_argument("--legacy-src", default=str(ROOT / "launcher/app/src/main"))
    ap.add_argument("--apkanalyzer", default=None)
    args = ap.parse_args(argv)
    try:
        proc = subprocess.run(
            [args.apkanalyzer or find_apkanalyzer(), "dex", "packages", "--defined-only", args.apk],
            capture_output=True, text=True,
        )
    except FileNotFoundError:
        print("ОШИБКА: apkanalyzer не найден (задайте ANDROID_HOME или --apkanalyzer)", file=sys.stderr)
        return 1
    if proc.returncode != 0:
        print(f"apkanalyzer завершился с кодом {proc.returncode}:\n{proc.stderr}", file=sys.stderr)
        return 1
    legacy = legacy_classes(args.legacy_src)
    if not legacy:
        print(f"ОШИБКА: в {args.legacy_src} не найдено классов legacy", file=sys.stderr)
        return 1
    bad = violations(legacy, dex_classes(proc.stdout))
    if bad:
        print("В release APK есть классы legacy launcher/:\n  " + "\n  ".join(bad), file=sys.stderr)
        return 1
    print(f"OK: классов legacy в dex нет (проверено {len(legacy)} имён, исключения: {len(ALLOWED_SHARED)})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
