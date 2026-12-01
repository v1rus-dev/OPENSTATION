#!/usr/bin/env python3
"""Метрика рекомпозиций главного экрана (plan §6, AC-110) по записи каталога `home-clock-fast` (часы с секундами).

debug-сборка пишет в logcat (тег `RecompProbe`) строки `<tag>=<счётчик>` при каждой рекомпозиции (`home.root`,
`home.row.<ключ>`, `home.tile.<id>`, `home.clock.text`) и отрисовке (`home.clock.draw`). Скрипт сравнивает счётчики:
  1. за N тиков часов (10): рекомпозиции корня, всех рядов и текста часов — прирост 0; отрисовок часов N ± 1;
  2. при 5 нажатиях → по ряду «Приложения»: на нажатие меняются ≤ 2 плиток (уходящая и получающая фокус),
     корень и все ряды — прирост 0.
Запуск: python3 tools/launcher_nav/recomp_check.py --serial 192.168.1.141:5555 [--mode run-as|root]
Устройство: debug-APK установлен; Back/HOME не используются.
"""
import argparse
import re
import subprocess
import sys
import time

PACKAGE = "com.openstation.launcher"
COMPONENT = PACKAGE + "/.catalog.CatalogActivity"
ENTRY = "home-clock-fast"
# `I/RecompProbe( 1234): tag=5` (brief) и `... I RecompProbe: tag=5` (threadtime).
LOG_RE = re.compile(r"RecompProbe(?:\(\s*\d+\))?:\s+([\w.\-]+)=(\d+)\s*$")

ROOT_TAG = "home.root"
ROW_PREFIX = "home.row."
TILE_PREFIX = "home.tile."
CLOCK_TEXT = "home.clock.text"
CLOCK_DRAW = "home.clock.draw"


def parse_log(text):
    """[(тег, счётчик)] по порядку строк; чужие строки игнорируются."""
    events = []
    for line in text.splitlines():
        m = LOG_RE.search(line.rstrip())
        if m:
            events.append((m.group(1), int(m.group(2))))
    return events


def last_counts(events):
    """Последнее (максимальное) значение счётчика по тегам."""
    counts = {}
    for tag, n in events:
        counts[tag] = max(n, counts.get(tag, 0))
    return counts


def deltas(before, after):
    """Прирост счётчиков; тег, которого не было в `before`, считается с нуля."""
    return {tag: n - before.get(tag, 0) for tag, n in after.items()}


def _structural(tag):
    return tag == ROOT_TAG or tag.startswith(ROW_PREFIX)


def check_clock(before, after, ticks=10, draw_tolerance=1):
    """Ошибки метрики часов (пусто — норма): корень, ряды, текст часов — 0; отрисовок часов ticks ± tolerance."""
    d = deltas(before, after)
    errors = []
    for tag in (ROOT_TAG, CLOCK_TEXT, CLOCK_DRAW):
        if tag not in after:
            errors.append("нет данных по %s (probe не сработал: не debug-сборка или запись не открылась)" % tag)
    for tag, n in sorted(d.items()):
        if (_structural(tag) or tag == CLOCK_TEXT) and n != 0:
            errors.append("%s: +%d рекомпозиций за %d тиков, ожидалось 0" % (tag, n, ticks))
    draws = d.get(CLOCK_DRAW, 0)
    if abs(draws - ticks) > draw_tolerance:
        errors.append("%s: %d отрисовок часов за %d тиков, ожидалось %d ± %d" % (CLOCK_DRAW, draws, ticks, ticks, draw_tolerance))
    return errors


def check_dpad(snapshots, max_tiles=2):
    """Ошибки метрики D-pad: `snapshots` — счётчики до первого нажатия и после каждого.
    На нажатие — не больше `max_tiles` плиток изменилось; корень и ряды — без прироста."""
    errors = []
    for i in range(1, len(snapshots)):
        d = deltas(snapshots[i - 1], snapshots[i])
        tiles = sorted(t for t, n in d.items() if t.startswith(TILE_PREFIX) and n != 0)
        if len(tiles) > max_tiles:
            errors.append("нажатие %d: рекомпозированы %d плиток (%s), ожидалось ≤ %d" % (i, len(tiles), ", ".join(tiles), max_tiles))
        for tag, n in sorted(d.items()):
            if _structural(tag) and n != 0:
                errors.append("нажатие %d: %s +%d рекомпозиций, ожидалось 0" % (i, tag, n))
    return errors


def start_args(mode):
    """Запуск записи каталога (как в shots.py: без root — через run-as и --user 0)."""
    am = ["am", "start", "-W", "-n", COMPONENT, "--es", "entry", ENTRY]
    if mode == "root":
        return am
    return ["run-as", PACKAGE, "am", "start", "--user", "0"] + am[2:]


def adb(serial, *args):
    cmd = ["adb"] + (["-s", serial] if serial else []) + list(args)
    return subprocess.run(cmd, check=True, capture_output=True, text=True).stdout


def read_counts(serial):
    return last_counts(parse_log(adb(serial, "logcat", "-d", "-s", "RecompProbe:I")))


def wait_draws(serial, baseline, ticks, timeout_s):
    """Ждёт, пока часы отрисуются `ticks` раз после `baseline`; возвращает снимок счётчиков."""
    deadline = time.monotonic() + timeout_s
    while True:
        counts = read_counts(serial)
        if counts.get(CLOCK_DRAW, 0) - baseline.get(CLOCK_DRAW, 0) >= ticks or time.monotonic() >= deadline:
            return counts
        time.sleep(0.5)


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("--serial")
    p.add_argument("--mode", choices=["root", "run-as"], default="run-as")
    p.add_argument("--ticks", type=int, default=10)
    p.add_argument("--presses", type=int, default=5)
    p.add_argument("--settle", type=float, default=4.0, help="пауза после запуска, с")
    p.add_argument("--pause", type=float, default=1.5, help="пауза после клавиши, с (Mi Box реагирует медленно)")
    a = p.parse_args(argv)

    # Счётчики пробы живут в процессе: без остановки пакета baseline включает всё накопленное и дельта врёт.
    adb(a.serial, "shell", "am", "force-stop", "com.openstation.launcher")
    adb(a.serial, "logcat", "-c")
    if a.mode == "root":
        adb(a.serial, "root")
        adb(a.serial, "wait-for-device")
    res = adb(a.serial, "shell", *start_args(a.mode))
    if "Error" in res:
        print("запуск %s: %s" % (ENTRY, res.strip()), file=sys.stderr)
        return 1
    time.sleep(a.settle)

    before = read_counts(a.serial)
    after = wait_draws(a.serial, before, a.ticks, timeout_s=a.ticks * 3 + 10)
    errors = ["часы: " + e for e in check_clock(before, after, a.ticks)]

    # Вниз с «Алисы» — на ряд «Приложения», затем вправо по плиткам.
    adb(a.serial, "shell", "input", "keyevent", "KEYCODE_DPAD_DOWN")
    time.sleep(a.pause)
    snapshots = [read_counts(a.serial)]
    for _ in range(a.presses):
        adb(a.serial, "shell", "input", "keyevent", "KEYCODE_DPAD_RIGHT")
        time.sleep(a.pause)
        snapshots.append(read_counts(a.serial))
    errors += ["D-pad: " + e for e in check_dpad(snapshots)]

    for e in errors:
        print("FAIL " + e, file=sys.stderr)
    if not errors:
        d = deltas(before, after)
        print("ok   часы: %s +%d за %d тиков, корень/ряды/текст часов +0" % (CLOCK_DRAW, d.get(CLOCK_DRAW, 0), a.ticks))
        print("ok   D-pad: %d нажатий, ≤ 2 плиток на нажатие, корень/ряды +0" % a.presses)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
