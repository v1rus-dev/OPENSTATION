# Progress: M0 — baseline и закрытие сетевой поверхности

> Plan: ./plan.md · Tasks: ./tasks.md

## Status

Порядок (демонная цепочка строго последовательная): T-3 → T-4 → T-4b → T-5 → T-6 → T-8 → T-9 → T-7 → T-7b → T-10 → T-12a; T-11 параллельно после T-3; T-12b после T-11 и T-12a.

- [x] T-1 — Инвентаризация маршрутов
- [x] T-2 — Baseline контракта и производительности (со smoke ≥ 60 с)
- [x] T-2b — Spike режима каталога 0711 (+ владелец и режим каталога в эмуляторе)
- [x] T-3 — Эталоны setup-JSON (до правок ассистента), sim-флаг и флаги сборки
- [x] T-4 — Удаление root-shell у LLM
- [x] T-4b — SSRF-guard для `fetch_url` и `http_request`
- [x] T-5 — Конфиг: `security`/`ui`, признак обновления, `agentMode` (+ минимальные `secrets_store`/`audit_log`)
- [x] T-6 — Политика ADB в демоне
- [ ] T-8 — Loopback-bind, host/origin-проверка, mDNS, Wyoming, клиенты 8080
- [ ] T-9 — Секреты: хранилище, миграция, привязка, права, владение каталогом, аудит, канарейки
- [ ] T-7 — Единый шаблон `rc_local`, образы без ADB TCP, права `config.json`, инвентаризация 5555
- [ ] T-7b — Миграция `rc_local` на существующих установках (+ завершение старого сторожа)
- [ ] T-10 — OTA с форка
- [ ] T-12a — Уведомление после обновления: часть демона
- [ ] T-11 — Лаунчер без веб-пульта в LAN
- [ ] T-12b — Уведомление после обновления: часть лаунчера, переключатель ADB, баннер `adbTcpResidual`
- [ ] T-13 — `m0-deltas.json` (проверка), эмуляторный e2e
- [ ] T-14 — CI и release-проверки (включая проверку тестового vendor-корня)
- [ ] T-15 — Документация и спецификация

## Pre-existing test failures (tracked)
Подтверждено на чистом `a78d326` (worktree, ASan+UBSan, host): падают независимо от M0, не чинятся в M0.
- `alsa_card_discovery_test`: AddressSanitizer global-buffer-overflow, READ of size 154 в `daemon/tests/alsa_card_discovery_test.cpp:90` (ошибка в самом тесте).
- `timezone_db_test`: `Assertion timezone_in_db("Europe/Moscow", db) failed` (`daemon/tests/timezone_db_test.cpp:7`; в хост-окружении нет tz-базы).

## Milestone status
- closed-emulator: no (AC-8 для станций без ТВ остаётся открытым до SAMPLES-1)
- closed-hw: no (needs HW-4)

## Spike T-2b (результаты)
**Итог: 0711/0600 не ломает `pm install` и root-доступ; эскалация не нужна.** Эмулятор AVD `os28`, демон из `a78d326` (чистый), `adb root`.

- **До** (вход для теста M-2 в T-9): `stat -c '%u %a' /data/local/openstation` -> `0 777` (root:root, 0777). `config.json` `0 666`; почти все файлы в каталоге `0666`/`0644`, `oat` `0711`, `plugins` `0755`; `secrets.json`, `audit.log`, `clients`, `pending_apks/`, `ota_tmp/` в эмуляторе не существуют (созданы на время спайка, затем удалены).
- **Применено**: каталог `0711`, `config.json`/`secrets.json`/`audit.log`/`clients` `0600`, `pending_apks/` и `ota_tmp/` `0700` (`stat`: `0 711`, `0 600` x4, `0 700` x2, владелец uid 0).
- **`pm install`** (root-shell, как демон: `/system/bin/pm install -r -g -d <apk>`), APK = `firmware/OpenStationIME.apk` (пакет в эмуляторе не был установлен; после спайка удалён `pm uninstall`):
  - `pending_apks/ime.apk` -> `Success`, rc=0;
  - `ota_tmp/ime.apk` -> `Success`, rc=0 (это уже `-r`-переустановка).
  - Причина, по которой каталог не мешает: `pm install` читает файл через fd процесса root-shell, режим каталога для root не важен.
- **Демон при 0711**: перезапуск на чистом каталоге (config.json удалён) — стартует, создаёт `config.json`, отвечает, replay baseline 0 расхождений после прогрева.
- **Находка для T-9**: сохранение конфига демоном (`POST /api/config`, `save_cfg`) пересоздаёт `config.json` с режимом `0666` (вручную выставленный `0600` -> `0666` после сохранения). Значит `fchmod(0600)` в `save_atomic` обязателен (как и предусмотрено планом), иначе 0600 не удержится.
- **Доступ shell-uid** (`adb unroot`): каталог `0711` -> `ls` и `cat config.json` и `cat openstationd.ready` дают `Permission denied`; `stat` по прямому пути и запуск `openstationd` (0755) работают; `su -c` в эмуляторе недоступен (`su: invalid uid/gid '-c'`). При прежнем 0777 shell-uid всё читал. Следствие: любой сценарий деплоя под shell-uid перестанет читать `config.json`.
- **`deploy.ps1` / `rollback.ps1`**: `su -c` не используется ни в одном из них (grep по `scripts/*.ps1`). Оба требуют `uid=0` до любых чтений (`deploy.ps1:699-711`, SSH-ветка `:720-724`; `rollback.ps1:192-193`); `Invoke-AdbSh` = `adb shell "echo <b64> | base64 -d | sh"` (транспорт adb от root через `adb root`/adbd, либо SSH Dropbear root). Эмпирически: `Invoke-AdbSh`-эквивалент на AVD при 0711 как root — `id` = uid=0, `cat config.json` читает, `ls`, запись в каталог и `adb push` APK в каталог работают. Требование «adbd от root» у скриптов уже есть, 0711 его не меняет.
- **Восстановлено**: каталог `0 777`, `config.json` `0 666`, временные файлы/каталоги и `/data/local/tmp/ime.apk` удалены, IME удалён; демон работает (чистый конфиг с `wifiAdbEnabled=false`), replay 0 расхождений. Исходный конфиг лежит как `config.json.spike`.

## HW-4 чек-лист
- [ ] ADB 5555 выключен после старта и после перезагрузки
- [ ] миграция `rc_local` на станции со старым сторожем + перезагрузка; бэкап `rc_local.sh.openstation.bak` на месте
- [ ] старый сторож `rc_local` завершён без перезагрузки (и USB ADB остаётся доступным)
- [ ] `/vendor` перемонтирован `ro` после миграции
- [ ] фактическая форма cmdline `rc_local` (`/proc/<pid>/cmdline`: `sh\0/vendor/bin/rc_local.sh` или `/system/bin/sh\0…`)
- [ ] `pm install` из `pending_apks`/`ota_tmp` при каталоге 0711; OTA APK
- [ ] доступность USB ADB на Station Max
- [ ] корректное определение HDMI HPD (ТВ есть/нет)
- [ ] переключатель «Отладка по сети (ADB)» работает

## Заметки по ревизии (red-team, 2026-11-30)
- Выпуск без HW-4 запрещён; эффект T-7b на реальных станциях подтверждается только HW-4.
- Результат diff двух блоков `rc_local` (T-7, шаг 1): <!-- заполняется в T-7 -->

## Learnings
<!-- One line per completed task. -->
- T-1: 97 строк (95 exact + 2 prefix: `music/spotify/`, `plugins/`; 92 уникальных пути, часть с GET+POST). Метод в C++ не всегда рядом с путём — правила выбора метода в докстринге `extract_routes.py`; `callers` считаются grep-ом по `launcher/` и `daemon/web_ui/` (+ внешний `spotter` для `assistant/trigger`, не проверяем в репо); добавлен `plugins/run` (legacy-алиас, callers: none) и `music/spotify/callback` (редирект браузера).
- T-1: `tools/` был в .gitignore (скачанные портативные инструменты) — добавлены исключения для `tools/__init__.py` и `tools/api_baseline/`, плюс `__pycache__/`.
- T-2: baseline = демон x86_64 из `a78d326` (`git diff a78d326 -- daemon launcher scripts` пуст) в AVD `os28`, smoke: uptimeSec >= 60 проверяет `capture.py`. Предусловие baseline: `sim_mode` удалён, свежий дефолтный конфиг (старый -> `config.json.spike`), затем ТОЛЬКО `POST /api/config {"network":{"wifiAdbEnabled":false}}` — при дефолтном true WiFiADB-сторож в эмуляторе роняет adb (спайк); то же записано в `normalize.json.notes`. 15 маршрутов `baseline: yes` (14 + unknown 404), все стабильны, `unstable` пуст. Нормализация: uptime, ip, socTempC, ringPixels, RMS/agcGain/noiseFloor/lux, music.seq/updatedMs, lastWeather.*, resolved location, wifiAdb repair-счётчики, installedAt/lastRunAt, ota-поля из удалённого манифеста и localSha8. `get_apps` и `audio.mixer.cardId` НЕ маскируются — baseline привязан к AVD os28. Перф (AVD, не устройство): p95 /api/status 0.84-1.04 мс (мед. 0.907), VmRSS 11960-12224 КБ (мед. 12096), CPU% за 60 с: 0 WS 0.67-0.78 (мед. 0.75), 1 WS 0.90-1.08 (мед. 0.97). Полный 60 с CPU-прогон, сокращения не было. `/ws` и статика web-UI (`daemon/src/web/http_ws_server.cpp`) — не `/api/`-маршруты, в инвентаре не учтены. Добавлены `tools/api_baseline/perf.py` (в плане не перечислен).
- T-2 (доработка, найдено в T-2b): replay после рестарта демона давал расхождения (apps — кэш лаунчера, громкость — состояние аудио эмулятора, lat/lon — геолокация по IP, lastWeather — появляется после первого запроса погоды). Добавлены маски и warm-up `GET /api/weather?silent=1` в capture/replay; baseline переснят, capture-vs-capture 0 расхождений.
- T-2b: 0711 на каталоге и 0600 на файлах не ломают `pm install` из `pending_apks/`/`ota_tmp/` (root); сохранение конфига демоном сбрасывает режим `config.json` в 0666 — нужен `fchmod 0600` в `save_atomic` (T-9); исходный режим каталога в эмуляторе 0777 root:root.
- T-3: `--dump-setup-json` печатает `{"tools":[sorted],"setup":{"setup":{...}}}` (build_setup_json сам возвращает обёртку `setup`); 4 эталона: agent on/off = 35/33 инструмента без плагинов, +1 с `fixture_plugin_echo`; повтор пробы в эмуляторе байт-в-байт идентичен после `<DT>`. Маркер SAS по умолчанию 6 (в плане значение не задано; CMake `OPENSTATION_SAS_DIGITS`), опции `OPENSTATION_DEV_AGENT_SHELL`/`OPENSTATION_ALLOW_ANON_LOOPBACK` добавлены уже сейчас (OFF), флаги идут как `=0/1` через `target_compile_definitions`. Sim: файл `sim_mode` проверяется на каждый вызов (showPopup true -> false без рестарта); выход с кодом 2 вне qemu покрыт только host-тестом `sim_target_allowed` (в эмуляторе `ro.kernel.qemu` не переопределить). Replay сразу после рестарта демона даёт расхождения в ota/bootanim.remote* (фоновая проверка OTA) — 0 расхождений через ~30-60 с после старта. Хост-ctest: `alsa_card_discovery_test` (ASan, global-buffer-overflow в тесте) и `timezone_db_test` падают независимо от T-3; `wake_word_tokens.hpp` не собирался на новом GCC без `<cstdint>` — добавлен include.
- T-4: `build_tool_declarations` (+`make_prop`/`make_enum_prop`/`make_func_decl`) вынесены в `assistant/tool_declarations.{hpp,cpp}` дословно (495 строк перенесены, добавлены только обёртка и вызов). Флаги сборки всегда определены как 0/1 (`build_flags.hpp`), поэтому вместо `#ifdef` используется `#if OPENSTATION_DEV_AGENT_SHELL` (иначе `#ifdef` был бы всегда истинным). `--list-tools` печатает имена статических инструментов при принудительном `agent_mode=true`. Setup-JSON в эмуляторе vs эталоны T-3: только удалены `shell_exec`/`adb_exec`, "РЕЖИМ АГЕНТА", подсказки "никогда не перезапускай через shell_exec/adb_exec" (системный промпт и описание `device_power`) и фрагменты дефолтного `system_prompt` ("полный root-доступ и ", " shell_exec,"). Строка "У тебя ЕСТЬ полный root-доступ ко всей колонке…" в `build_setup_json` оставлена без изменений (вне плана; общий текст про доступ к колонке, а не про shell-инструмент). Replay после T-4 требует свежий дефолтный конфиг (в сохранённом `config.json` остаётся старый промпт и дельты `systemPrompt` не видно); старый конфиг эмулятора лежит как `config.json.pre-t4`. В launcher `gradle testDebugUnitTest` офлайн недоступен (нет junit в кэше), проверена только `assembleDebug`; распознавание сохранённых старых промптов в `AssistantPersonalities.keyForPrompt` сохранено.
- T-4b: `net/ssrf_guard.{hpp,cpp}` — чистые проверки (`parse_ip_literal` через `inet_aton`/`inet_pton`, `is_forbidden_hostname`, `is_forbidden_address`, `resolve_checked`) + порт `Environment` (резолвер, адреса интерфейсов через `getifaddrs`). Opt-in `HttpClientRequest::forbid_local_destinations` выставляют только `tool_fetch_url`/`tool_http_request` (`web_tools.cpp`); `main.cpp` не менялся (инструменты сами возвращают `{"ok":false,"error":"destination_forbidden"}`). В `connect_tcp` в режиме флага адреса резолвятся один раз, проверяются и берутся для `connect` напрямую (без второго `getaddrinfo`) — rebinding между проверкой и подключением невозможен; цель редиректа проверяется без DNS (имя/литерал) в `http_perform`, резолвленные IP — при подключении следующего хопа. Один запрещённый ответ DNS отклоняет всё имя (fail closed). Тестовый шов `Environment::exempt_for_test` (в `system_environment()` всегда false) нужен, чтобы первый хоп фикстуры мог быть на loopback, а цель редиректа — проверяться. `ssrf_guard_test` линкует `http_client.cpp` и требует заглушку `ensure_sntp_time` (как `plugin_manager_test`). Вызвать tool-executor в эмуляторе напрямую нельзя (нет внутреннего пути: `--probe-http`/`--probe-web` не идут через `tool_fetch_url`), проверка = host-тест (ASan/UBSan, реальный `http_perform` против loopback-фикстур) + ревью путей вызова; прочие `http_perform` флаг не выставляют. Доп. пункт: фраза «У тебя ЕСТЬ полный root-доступ ко всей колонке…» в `build_setup_json` переформулирована удалением «полный root-» (перечень инструментов сохранён, `#if` не нужен); setup-JSON vs эталоны — только удаления (в слое T-4) и это слово; `m0-deltas.json` не менялся (setup-JSON не часть API-эталона). AC-2 grep в tasks.md/plan.md расширен на «root-доступ»; строка 97 спецификации (одна фраза «полный ADB и root-доступ») оставлена как есть. Эмулятор: x86 демон заменён, replay `--deltas` после прогрева — 0 расхождений; host ctest — падают только `alsa_card_discovery_test`, `timezone_db_test` (известные).
- T-5: `config.{hpp,cpp}`: `SecurityConfig`/`UiConfig`, `version_lt`, `detect_existing_install`, `is_upgrade`, `security_migration_ids()`, `run_security_migrations` (в T-5 ids: `agent_mode_reset_v1`, `system_prompt_default_v1`; остальные ids добавляют T-6/T-8/T-9 вместе со своими миграциями — иначе свежая установка записала бы id, которого ещё нет, а обновление пропустило бы его). Миграции пишут аудит `migration_applied` (`audit_append`; в тестах путь `audit_set_path`). Старые промпты (дефолт демона и пресет «universal» лаунчера) — точные строки в `config.cpp`, сравнение после trim; остальные пресеты лаунчера не менялись. Через `POST /api/config` пока можно править `security`/`ui` (общий `from_json`) — ограничение за HTTP-auth задачей. Эмулятор: старый конфиг (agentMode=true, старый промпт, маркер) → agentMode=false, промпт новый, ids записаны; ручное включение + рестарт сохраняется; replay --deltas = 0 после прогрева (~60 с).
- T-6: `net/adb_policy.hpp` (header-only: `decide`, `tcp_enable_allowed`, `marker_expected`, `adb_tcp_prop_set`, `sync_adb_marker`); значение свойства «выставлено» только если >0 (`-1` и пусто = нет), путь отключения теперь ставит `service.adb.tcp.port` в пустую строку (раньше `-1`) и считает переход успешным только при пустых свойствах; новых id миграции T-6 не вводит, а сохранённый `wifiAdbEnabled=true` на существующих установках остаётся (дефолт `false` действует только для нового конфига). `main.cpp` не менялся (mDNS-порт ADB уже 0 при выключенном флаге). Эмулятор: свойства 5555/5555 + legacy-маркер → после рестарта (sim-сборка) оба пусты, adb-связь осталась, через 60 с пусто, 1 переход; режим «включено» в эмуляторе не проверялся (T-2: роняет adb) — покрыт только host-тестом `adb_policy_test`. Replay: добавлены дельты `wifiAdb.servicePort/persistPort` и `config.network.wifiAdbEnabled`.
