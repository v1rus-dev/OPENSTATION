#!/usr/bin/env python3
"""Единая точка проверок launcher-next/ для CI (шаг в ci.yml один; новые проверки добавляются сюда, D-10)."""
import sys
from pathlib import Path

# Запуск как `python3 tools/launcher_build/ci_checks.py` из корня репозитория.
sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from tools.launcher_build import check_isolation, check_parity

CHECKS = [
    ("isolation", lambda: check_isolation.main([])),
    # Без --require-contract, пока нет daemon-contract.md (T-2); после T-2 включить строгий режим.
    ("parity", lambda: check_parity.main([])),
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
