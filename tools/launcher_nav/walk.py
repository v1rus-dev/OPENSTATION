#!/usr/bin/env python3
"""Проход маршрутов `routes.json` клавишами; экран и фокус проверяются по `uiautomator dump` (AC-109).

testTag приходит как `resource-id` (корень `NavHost` включает `testTagsAsResourceId`). Статусная строка и баннеры не
фокусируются — это проверяется отсутствием их тегов среди узлов с `focused="true"`.
KEYCODE_HOME не используется: на Mi Box он вызывает выбор HOME-приложения.
Запуск: python3 tools/launcher_nav/walk.py --serial 192.168.1.141:5555 [--routes tools/launcher_nav/routes.json]
Перед запуском приложение должно быть на главном экране (am start -n com.openstation.launcher/.MainActivity).
"""
import argparse
import json
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

ROUTES = Path(__file__).with_name("routes.json")
FORBIDDEN_KEYS = {"HOME", "KEYCODE_HOME", "3"}
DUMP_PATH = "/sdcard/openstation_walk.xml"


def ids_in_dump(xml_text):
    """(все resource-id без пакета, resource-id узлов с focused=true)."""
    root = ET.fromstring(xml_text)
    ids, focused = set(), set()
    for node in root.iter("node"):
        rid = node.get("resource-id", "")
        if not rid:
            continue
        rid = rid.rsplit("/", 1)[-1]
        ids.add(rid)
        if node.get("focused") == "true":
            focused.add(rid)
    return ids, focused


def check_expect(xml_text, expect):
    """Список расхождений (пусто — всё совпало)."""
    ids, focused = ids_in_dump(xml_text)
    errors = []
    if "screen" in expect and expect["screen"] not in ids:
        errors.append("нет экрана %s (есть: %s)" % (expect["screen"], sorted(i for i in ids if i.startswith("screen-"))))
    if "focus" in expect and expect["focus"] not in focused:
        errors.append("фокус не на %s (в фокусе: %s)" % (expect["focus"], sorted(focused)))
    return errors


def validate_routes(data):
    for r in data["routes"]:
        for i, step in enumerate(r["steps"], 1):
            key = step.get("key") or step.get("longpress")
            if key and key.replace("KEYCODE_", "") in FORBIDDEN_KEYS:
                raise ValueError("%s шаг %d: клавиша HOME запрещена" % (r["name"], i))
    return data


def key_command(step):
    """Аргументы `adb shell` для шага или None (шаг только проверяет)."""
    if "longpress" in step:
        return ["input", "keyevent", "--longpress", "KEYCODE_" + step["longpress"].replace("KEYCODE_", "")]
    if "key" in step:
        return ["input", "keyevent", "KEYCODE_" + step["key"].replace("KEYCODE_", "")]
    return None


def adb(serial, *args):
    cmd = ["adb"] + (["-s", serial] if serial else []) + list(args)
    return subprocess.run(cmd, check=True, capture_output=True, text=True).stdout


def dump(serial):
    adb(serial, "shell", "uiautomator", "dump", DUMP_PATH)
    return adb(serial, "exec-out", "cat", DUMP_PATH)


def wait_expect(serial, expect, timeout_s, poll_s=0.7):
    """Ждёт совпадения до [timeout_s]: на слабой приставке (Mi Box 4, debug) реакция на клавишу доходит до секунд;
    uiautomator во время анимации иногда отдаёт пустой корень — такая попытка просто повторяется."""
    deadline = time.monotonic() + timeout_s
    while True:
        try:
            errors = check_expect(dump(serial), expect)
        except (ET.ParseError, subprocess.CalledProcessError):
            # uiautomator на Mi Box иногда убивается (rc 137) или отдаёт пустой корень — повтор до таймаута.
            errors = ["пустой dump"]
        if not errors or time.monotonic() >= deadline:
            return errors
        time.sleep(poll_s)


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("--serial")
    p.add_argument("--routes", default=str(ROUTES))
    p.add_argument("--only", help="имя одного маршрута")
    p.add_argument("--with-hold", action="store_true", help="включить маршруты с настоящим удержанием клавиши")
    p.add_argument("--timeout", type=float, default=8.0, help="ожидание ожидаемого состояния после клавиши, с")
    p.add_argument("--pause", type=float, default=1.2, help="пауза после клавиши, с")
    a = p.parse_args(argv)
    data = validate_routes(json.loads(Path(a.routes).read_text(encoding="utf-8")))
    failed = 0
    for route in data["routes"]:
        if a.only and route["name"] != a.only:
            continue
        if route.get("needs_hold") and not a.with_hold:
            print("skip %s (нужно удержание клавиши, см. routes.json)" % route["name"])
            continue
        # Каждый маршрут начинается с чистого главного: сбой предыдущего не должен тянуть за собой остальные.
        adb(a.serial, "shell", "am", "start", "-W", "-f", "0x10008000", "-n", "com.openstation.launcher/.MainActivity")
        time.sleep(4)
        for i, step in enumerate(route["steps"], 1):
            cmd = key_command(step)
            if cmd:
                adb(a.serial, "shell", *cmd)
                time.sleep(a.pause)
            if "expect" in step:
                errors = wait_expect(a.serial, step["expect"], a.timeout)
                if errors:
                    failed += 1
                    print("FAIL %s шаг %d: %s" % (route["name"], i, "; ".join(errors)), file=sys.stderr)
                    break
        else:
            print("ok   %s" % route["name"])
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
