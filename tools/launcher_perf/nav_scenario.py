#!/usr/bin/env python3
"""Сценарий навигации: 60 нажатий `adb shell input keyevent` с паузой 400 мс по файлу сценария.

Файл: по одному коду клавиши в строке (`KEYCODE_DPAD_DOWN` или `DPAD_DOWN`), `#` — комментарий.
`KEYCODE_HOME` запрещён: на Mi Box он вызывает выбор HOME-приложения.
"""
import re
import sys
import time
from pathlib import Path

EXPECTED_PRESSES = 60
PAUSE_S = 0.4
FORBIDDEN = {"KEYCODE_HOME", "3"}


class ScenarioError(ValueError):
    pass


def parse_scenario(text, expected=EXPECTED_PRESSES):
    keys = []
    for n, raw in enumerate(text.splitlines(), 1):
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        if not re.fullmatch(r"(KEYCODE_)?[A-Z0-9_]+", line):
            raise ScenarioError("строка %d: недопустимый код клавиши %r" % (n, line))
        key = line if line.startswith("KEYCODE_") or line.isdigit() else "KEYCODE_" + line
        if key in FORBIDDEN:
            raise ScenarioError("строка %d: %s запрещён в сценарии" % (n, key))
        keys.append(key)
    if expected is not None and len(keys) != expected:
        raise ScenarioError("в сценарии %d нажатий, нужно %d" % (len(keys), expected))
    return keys


def load_scenario(path, expected=EXPECTED_PRESSES):
    return parse_scenario(Path(path).read_text(encoding="utf-8"), expected)


def run(adb, keys, pause=PAUSE_S, sleep=time.sleep):
    for k in keys:
        adb.shell("input keyevent " + k)
        sleep(pause)


def main(argv=None):
    import argparse
    sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
    from tools.launcher_perf.measure import Adb
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("scenario")
    ap.add_argument("--serial")
    ap.add_argument("--check", action="store_true", help="только проверить файл")
    a = ap.parse_args(argv)
    keys = load_scenario(a.scenario)
    if not a.check:
        run(Adb(a.serial), keys)
    print("OK: %d нажатий" % len(keys))
    return 0


if __name__ == "__main__":
    sys.exit(main())
