# tools/launcher_perf — замеры лаунчера (протокол спецификации «Протокол замеров»)

Python stdlib + `adb`. Запуск из корня репозитория.

| Файл | Назначение |
|---|---|
| `measure.py` | кадры, холодный старт, PSS, простой, underrun; разбор `dumpsys` — чистые функции |
| `nav_scenario.py` | 60 нажатий `input keyevent` с паузой 400 мс по файлу из `scenarios/`; `KEYCODE_HOME` запрещён |
| `daemon_stub.py` | HTTP-эмуляция демона на `127.0.0.1` по `daemon/tests/contract/baseline/` + UDP-события |
| `compare.py` | «не хуже» = ≤ 110 % медианы baseline; пороги AC-144 (`--ac144`) |
| `spike/` | спайк счётчика underrun для `MediaPlayer`: `build.sh` -> `mpspike.jar` + тихий `quiet.wav`; запуск `app_process` (файл — на `/sdcard`: `mediaserver` не читает `/data/local/tmp`, SELinux) |

Тесты: `python3 -m unittest discover -s tools/launcher_perf/tests -t .`; `python3 tools/launcher_perf/daemon_stub.py --self-test`.

## Mi Box 4 (нет демона)

1. Хост: `python3 tools/launcher_perf/daemon_stub.py --port 18081` (порт 8080 хоста может быть занят — `adb reverse` разводит порты).
2. `adb -s <ip>:5555 reverse tcp:8080 tcp:18081`.
3. `adb -s <ip>:5555 install -g <apk>`; `cmd package compile -m speed -f com.openstation.launcher`.
4. `python3 tools/launcher_perf/measure.py --serial <ip>:5555 all --scenario tools/launcher_perf/scenarios/legacy_nav.txt --out r.json`.
5. Состояние станции: baseline снят на «чистой» станции (мастер, попап ремонта misc) — для измерений `--set get_status:config.setupCompleted=true --set get_status:miscRepair.showPopup=false --set get_status:miscRepair.needsRepair=false`.
6. UDP-события: `--udp-scenario file.json --udp-mode adb` (пакет шлётся `toybox nc -u` на устройстве в 127.0.0.1:8086; `adb reverse` UDP не умеет).
7. После: `adb reverse --remove-all`, `adb uninstall com.openstation.launcher`, сверить `pm list packages`.

Результат `measure.py` — JSON; два JSON сравнивает `compare.py`. Запускать не одновременно с `perf.py`/`m0_e2e.sh`/`m1_e2e.sh` на эмуляторе.
