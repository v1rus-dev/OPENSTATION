#!/usr/bin/env python3
"""Скриншоты записей каталога (AC-106): по PNG на запись в `docs/plans/tv-launcher-rewrite/shots/<phase>/`.

CatalogActivity не экспортируется, поэтому запуск — `adb root` + `am start` (режим `root`, эмулятор `os28`) либо
`run-as` от uid приложения (режим `run-as`, debug-APK на устройстве без root, например Mi Box 4).
Список записей — `launcher-next/app/src/debug/res/raw/catalog_entries.txt` (экспортируемых точек входа нет).
Пример: python3 tools/launcher_nav/shots.py --phase l0 --serial 192.168.1.141:5555 --mode run-as
"""
import argparse
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ENTRIES = ROOT / "launcher-next/app/src/debug/res/raw/catalog_entries.txt"
PACKAGE = "com.openstation.launcher"
COMPONENT = PACKAGE + "/.catalog.CatalogActivity"
ID_RE = re.compile(r"[a-z0-9-]+")


def parse_entries(text):
    """id записей по строкам; пустые строки и `#` игнорируются, дубли и недопустимые id — ошибка."""
    ids = []
    for n, raw in enumerate(text.splitlines(), 1):
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        if not ID_RE.fullmatch(line):
            raise ValueError("строка %d: недопустимый id %r" % (n, line))
        if line in ids:
            raise ValueError("строка %d: повтор id %r" % (n, line))
        ids.append(line)
    return ids


def phase_entries(ids, phase):
    """Записи фазы: префикс id `<phase>-` (l0-…, l1-…); `all` — все."""
    if phase == "all":
        return list(ids)
    return [i for i in ids if i.startswith(phase + "-")]


def start_args(entry, mode):
    """Аргументы `adb shell` для запуска записи."""
    # -f NEW_TASK|CLEAR_TASK: без него запущенная CatalogActivity получает intent как onNewIntent и экран не меняется
    # (проверено на Mi Box 4: все кадры оказывались одинаковыми).
    am = ["am", "start", "-W", "-f", "0x10008000", "-n", COMPONENT, "--es", "entry", entry]
    if mode == "root":
        return am
    if mode == "run-as":
        # --user 0: без него am от uid приложения падает с INTERACT_ACROSS_USERS_FULL (проверено на Mi Box 4, Android 9).
        return ["run-as", PACKAGE, "am", "start", "--user", "0"] + am[2:]
    raise ValueError("неизвестный режим " + mode)


def adb(serial, *args, binary=False):
    cmd = ["adb"] + (["-s", serial] if serial else []) + list(args)
    return subprocess.run(cmd, check=True, capture_output=True, text=not binary).stdout


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("--phase", required=True, help="l0, l1, … или all")
    p.add_argument("--serial", help="adb -s")
    p.add_argument("--mode", choices=["root", "run-as"], default="root")
    p.add_argument("--out", help="каталог PNG (по умолчанию docs/plans/tv-launcher-rewrite/shots/<phase>)")
    p.add_argument("--entries", help="id записей через запятую (вместо выбора по фазе; --phase всё равно нужен для каталога вывода)")
    p.add_argument("--settle", type=float, default=4.0, help="пауза после запуска, с")
    a = p.parse_args(argv)
    ids = phase_entries(parse_entries(ENTRIES.read_text(encoding="utf-8")), a.phase)
    if a.entries:
        ids = a.entries.split(",")
    if not ids:
        print("нет записей для фазы " + a.phase, file=sys.stderr)
        return 1
    out = Path(a.out) if a.out else ROOT / "docs/plans/tv-launcher-rewrite/shots" / a.phase
    out.mkdir(parents=True, exist_ok=True)
    if a.mode == "root":
        adb(a.serial, "root")
        adb(a.serial, "wait-for-device")
    for entry in ids:
        # Экран ТВ мог уйти в заставку системы (dream): будим, иначе screencap снимает не лаунчер.
        adb(a.serial, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
        res = adb(a.serial, "shell", *start_args(entry, a.mode))
        if "Error" in res:
            print("запуск %s: %s" % (entry, res.strip()), file=sys.stderr)
            return 1
        time.sleep(a.settle)
        png = adb(a.serial, "exec-out", "screencap", "-p", binary=True)
        (out / (entry + ".png")).write_bytes(png)
        print("%s -> %s (%d Б)" % (entry, out / (entry + ".png"), len(png)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
