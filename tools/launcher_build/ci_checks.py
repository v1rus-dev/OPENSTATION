#!/usr/bin/env python3
"""Единая точка проверок launcher-next/ для CI (шаг в ci.yml один; новые проверки добавляются сюда, D-10)."""
import subprocess
import sys
from pathlib import Path

# Запуск как `python3 tools/launcher_build/ci_checks.py` из корня репозитория.
sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from tools.launcher_build import check_dex, check_isolation, check_manifest, check_modules, check_parity, check_ui_rules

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


def _perf_tests():
    # Тесты инструментов замеров (T-1) и согласованность контракта демона (T-2); устройств не требуют.
    rc = subprocess.call([sys.executable, "-m", "unittest", "discover", "-s", "tools/launcher_perf/tests", "-t", "."], cwd=ROOT)
    return rc or subprocess.call([sys.executable, "tools/launcher_perf/daemon_stub.py", "--self-test"], cwd=ROOT)


def _nav_tests():
    # Тесты инструментов каталога/навигации (T-10, T-12); устройств не требуют.
    return subprocess.call([sys.executable, "-m", "unittest", "discover", "-s", "tools/launcher_nav/tests", "-t", "."], cwd=ROOT)


CHECKS = [
    ("isolation", lambda: check_isolation.main([])),
    # daemon-contract.md есть (T-2): его отсутствие или несверенные UDP-команды/ключи — ошибка.
    ("parity", lambda: check_parity.main(["--require-contract"])),
    # Граф модулей запускает Gradle (нужны ANDROID_HOME/JAVA_HOME, как для сборки); литералы демона — только grep.
    ("modules", lambda: check_modules.main([])),
    # Объединённый манифест release/debug: экспорт компонентов, BootReceiver (AC-143); собирает манифесты Gradle.
    ("manifest", lambda: check_manifest.main([])),
    # Правила UI (AC-107, AC-108): цвета/sp только в :design, без тяжёлых эффектов.
    ("ui_rules", lambda: check_ui_rules.main([])),
    ("dex", _dex),
    ("unittest", _unittests),
    ("launcher_perf", _perf_tests),
    ("launcher_nav", _nav_tests),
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
