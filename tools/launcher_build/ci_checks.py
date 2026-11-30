#!/usr/bin/env python3
"""Единая точка проверок launcher-next/ для CI (шаг в ci.yml один; новые проверки добавляются сюда, D-10)."""
import subprocess
import sys
from pathlib import Path

# Запуск как `python3 tools/launcher_build/ci_checks.py` из корня репозитория.
sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from tools.launcher_build import check_dex, check_isolation, check_modules, check_parity

ROOT = Path(__file__).resolve().parents[2]
RELEASE_APK = ROOT / "launcher-next/app/build/outputs/apk/release/app-release.apk"


def _dex():
    # Нужна собранная release-сборка; без неё (локальный запуск до сборки) — пропуск, в CI APK уже собран.
    if not RELEASE_APK.is_file():
        print(f"пропуск: нет {RELEASE_APK.relative_to(ROOT)} (проверка dex — после assembleRelease)")
        return 0
    return check_dex.main(["--apk", str(RELEASE_APK)])


def _unittests():
    return subprocess.call([sys.executable, "-m", "unittest", "discover", "-s", "tools/launcher_build/tests", "-t", "."], cwd=ROOT)


CHECKS = [
    ("isolation", lambda: check_isolation.main([])),
    # Без --require-contract, пока нет daemon-contract.md (T-2); после T-2 включить строгий режим.
    ("parity", lambda: check_parity.main([])),
    # Граф модулей запускает Gradle (нужны ANDROID_HOME/JAVA_HOME, как для сборки); литералы демона — только grep.
    ("modules", lambda: check_modules.main([])),
    ("dex", _dex),
    ("unittest", _unittests),
]


def main():
    failed = []
    for name, run in CHECKS:
        print(f"== {name}")
        if run() != 0:
            failed.append(name)
    if failed:
        print("FAILED: " + ", ".join(failed), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
