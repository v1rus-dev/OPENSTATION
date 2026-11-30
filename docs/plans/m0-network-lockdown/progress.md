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
- [x] T-8 — Loopback-bind, host/origin-проверка, mDNS, Wyoming, клиенты 8080
- [x] T-9 — Секреты: хранилище, миграция, привязка, права, владение каталогом, аудит, канарейки
- [x] T-7 — Единый шаблон `rc_local`, образы без ADB TCP, права `config.json`, инвентаризация 5555
- [x] T-7b — Миграция `rc_local` на существующих установках (+ завершение старого сторожа)
- [x] T-10 — OTA с форка
- [x] T-12a — Уведомление после обновления: часть демона
- [x] T-11 — Лаунчер без веб-пульта в LAN
- [x] T-12b — Уведомление после обновления: часть лаунчера, переключатель ADB, баннер `adbTcpResidual`
- [x] T-13 — `m0-deltas.json` (проверка), эмуляторный e2e
- [x] T-14 — CI и release-проверки (включая проверку тестового vendor-корня)
- [x] T-15 — Документация и спецификация
- [x] Quality gate (2026-11-30, экономный /finalize: один ревьюер Sonnet, без панели) — PASS: 0 BLOCK / 0 MAJOR / 4 MINOR, код не менялся. Открыт MINOR-1 (ждёт решения владельца): завершение старого сторожа `rc_local` по «листу» может выбрать подоболочку `$(...)` (~1% на цикл фазы B) — тогда `adbTcpResidual=false`, а TCP 5555 живёт до перезагрузки.
- [x] Acceptance gate (2026-11-30, test-runner) — PASS: host ctest 42/44 (только известные падения ниже), Python 37+23 OK, лаунчер 50/50 unit + assembleDebug, release arm64 `check_release_binary.py` OK, `m0_e2e.sh --skip-perf` 68/68, replay `--deltas` 0 расхождений.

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
- [ ] MINOR-1 (принято владельцем 2026-11-30 как известное ограничение): после миграции без перезагрузки несколько раз проверить, что `:5555` не слушает и `adb.tcp.port` пуст в течение ≥ 5 мин; если сторож выжил (выбрана подоболочка `$(...)`) — оценить частоту и решить, менять ли алгоритм «листа»
- [ ] `/vendor` перемонтирован `ro` после миграции
- [ ] фактическая форма cmdline `rc_local` (`/proc/<pid>/cmdline`: `sh\0/vendor/bin/rc_local.sh` или `/system/bin/sh\0…`)
- [ ] `pm install` из `pending_apks`/`ota_tmp` при каталоге 0711; OTA APK
- [ ] доступность USB ADB на Station Max
- [ ] корректное определение HDMI HPD (ТВ есть/нет)
- [ ] переключатель «Отладка по сети (ADB)» работает

## Заметки по ревизии (red-team, 2026-11-30)
- Выпуск без HW-4 запрещён; эффект T-7b на реальных станциях подтверждается только HW-4.
- Результат diff двух блоков `rc_local` (T-7, шаг 1): общая часть — подоболочка автозапуска `openstationd` и сторож USB-ADB (`is_usb_adb_ok`, `is_tcp_adb_listening`, `ensure_adb_props_and_gadget`, `apply_setting_if_needed`) идентичны. Отличия: `deploy.ps1` ждёт бинарь до 30 с и не сидирует /data, сторож — фаза A (60×2 с до `boot_completed`, только `settings`) + фаза B; `build_service_images.ps1` (ROM) — сид из `/system/openstation` с `ver_gt` (бинарь, libs, модели, `ym_app`, `config.default.json`), `repair_wireless_hardware`, провижининг (DNS-сид, `pm grant`, IME/Home, `.rom_boot_configured`), 90×2 с; `adb_enabled 1` в ROM — по маркеру `wifi_adb_disabled`, в deploy — тоже. Шаблон = ROM-блок + ожидание бинаря до 30 с (из deploy), сид уже под `[ -d "$OS_SYS" ]`, весь TCP-код в `if [ -f …/adb_tcp_enabled ]`, `adb_enabled 1` безусловно, `config.json` 0600.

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
- T-8: HTTP/WS слушает `127.0.0.1` (`INADDR_LOOPBACK`); `HttpWsServer::listen_address()/port()` (getsockname; порт 0 разрешается после bind) нужны тесту. Host/origin-проверка в `handle_connection` после разбора заголовков, до WS и маршрутов; HTTP/1.0 допускает отсутствующий и голый `127.0.0.1`/`localhost` Host (спотер), `Sec-Fetch-Site: cross-site` -> 403 `origin_forbidden`. `net/mdns_services.hpp` (pure `mdns_services(wyoming_port, adb_port)`, `mdns_answer_count`): `_http._tcp` больше не анонсируется, `_wyoming._tcp` только при порте >0 (`main.cpp` передаёт 0 при `wyoming.enabled=false`; добавлен `MdnsResponder::update_wyoming_port`, вызывается при применении конфига; при выключении goodbye-пакета нет, записи истекают по TTL 120 с), `_adb._tcp` только при порте >0 (`main.cpp` `mdns.start` по-прежнему без `adb_port`, порт приходит через `update_adb_port`). Дефолт `wyoming.enabled=false`; миграции `wyoming_disable_v1` и `wifi_adb_reset_v1` в `security_migration_ids()`, обе действуют только при `upgrade`. ВАЖНО для разработчика: установка, уже запускавшаяся на текущей версии (`lastRunVersion == kFirmwareVersion`), НЕ считается обновлением, поэтому новые ids просто записываются без действия; чтобы проверить миграцию в эмуляторе, нужно убрать ids из `security.migrations` и поставить `ui.lastRunVersion` ниже. Релизный бамп версии обязателен, иначе станции, уже стоявшие на T-5-сборке с той же версией, не получат миграции. `CMakeLists.txt`: генерация `web_assets.hpp` под `ANDROID OR OPENSTATION_BUILD_TESTS` + `web_assets_gen`; `http_bind_test`, `mdns_services_test` в ctest; `wyoming_handshake_test` уже ставил `cfg.enabled=true` явно. `tools/api_baseline/{capture,replay,perf}.py` уже слали `Host: 127.0.0.1:8080` (правка не потребовалась). Дельты: `wyoming.enabled`, `config.wyoming.enabled` (AC-5). Эмулятор (x86_64 SIM): `ss -ltn` — `127.0.0.1:8080` единственный слушатель 8080; `Host: evil.example` -> 403 `host_forbidden`, чужой `Origin` -> 403; миграции на старом конфиге (wyoming on, wifiAdb on, lastRunVersion ниже) -> оба false, события `migration_applied` в `audit.log`, после рестарта значения не трогаются; replay --deltas = 0 расхождений. mDNS на эмуляторе не снимался (нет multicast-захвата) — покрыт `mdns_services_test`. Инвентаризация клиентов 8080: спотер (`run_spotter*.sh`) — HTTP/1.0 `Host: 127.0.0.1` без порта, порт из `web_port`; лаунчер — только `http://127.0.0.1:8080/...` (OTA/Setup/Audio/Yandex/Spatial/Alice), WebView `127.0.0.1:8080/spotify.html`, `YandexMusicServer` слушает свой 18080 (другая служба); web_ui — относительные URL и `location.host`/`location.origin`; `media_receivers.cpp` сам 8080 не вызывает; Spotify redirect `http://127.0.0.1:8080/...`; репо-скрипты `adb forward ... 8080` не используют, кроме `tools/api_baseline` (`Host: 127.0.0.1:8080`). Ни один клиент не использует LAN-IP и чужой Host. ЗАМЕЧЕНИЕ: `scripts/deploy.ps1:1971-1972` печатает пользователю `http://<ip>:8080/#wizard` и `station-max.local:8080` — теперь недостижимо с LAN (файл T-7, текст подсказки нужно убрать/заменить там).
- T-9: `secrets_store` (Secrets, secrets_read Absent/Valid/Corrupt, `save_atomic` через dirfd/renameat, `secure_data_dir`, quarantine), полный `audit_log` (O_NOFOLLOW), `config.cpp`: `to_json()` без секретов, `to_public_json()`, `to_json_with_secrets()`, `save()` пишет secrets.json (только при изменении) затем config.json, `migrate_secrets` запускается на КАЖДОМ старте (двигает данные, не политику; не зависит от is_upgrade) до `run_security_migrations`, флаги `mqtt.clearPassword`/`assistant.clearGeminiApiKey`, `apply_secret_bindings` (повторно переданное то же значение секрета считается переданным), `gemini_probe_requires_key` (400 `proxy_requires_key`; тот же хранимый прокси разрешён). Проверка владельца/режима каталога включается только для root и ровно `/data/local/openstation` (иначе тест от root менял бы /tmp). Эмулятор: каталог uid 2000/0777 -> `0 711`, config/secrets/audit `0 600`, `apps/install_path` APK Success, replay 0 расхождений (дельты не понадобились: status не менялся). Не сделано: записи в `m0-deltas.json`, README-предупреждение, Parser-проверка `rollback.ps1` (нет pwsh); `deploy.ps1` пишет ключ в config.json (при valid secrets.json игнорируется) и `chmod 644` — для T-7.
- T-7: шаблон `scripts/templates/rc_local_block.sh` читают оба `.ps1`; `deploy.ps1` доставляет его `Push-DeviceFile` (adb push / ssh cat), а не base64 в командной строке (ADB-команда ~50 КБ упёрлась бы в лимит CreateProcess). `daemon/tools/embed_text.py` пишет `// sha256:` + raw-string `R"OSRC(…)OSRC"` (CR и терминатор в шаблоне запрещены), `rc_local_block_gen` — `ALL`-цель в общей части CMake. Образы больше не пишут `adb.tcp.port`; строки базового образа с этими ключами отбрасываются. `deploy.ps1`: добавлен `-KeepWifiAdb` (seed/существующий конфиг получают `network.wifiAdbEnabled=true`, маркер `adb_tcp_enabled`; без ключа маркеры удаляются), Gemini-ключ пишется в `secrets.json` (читается, мёрджится, tmp+`mv`, `umask 077`+`chmod 600`; повреждённый `secrets.json` не трогается, предупреждение), `config.json` 0600, все принудительные `setprop *.adb.tcp.port 5555` в деплое удалены (TCP ведут демон и шаблон), `tcp5555_ok` только при `-KeepWifiAdb`, подсказка 8080/mDNS заменена, `adb connect` в итоге — только при `-KeepWifiAdb`. `FLASH_OPENSTATION.bat` режим Wi-Fi передаёт `-KeepWifiAdb` (иначе деплой по 5555 сам отрежет себе соединение). Тесты: `test_rc_local_templates` (в т. ч. поведение сторожа под заглушками `getprop/setprop`: без маркера 5555 не выставляется), `test_adb_tcp_inventory` (+ allowlist с проверкой «протухших» записей; сканирует и `FLASH_OPENSTATION.bat`). pwsh в окружении нет: `.ps1` парсером НЕ проверены, только текстовые тесты и ревью; сделать `[Parser]::ParseFile` на Windows перед релизом.
- T-7b: `system/rc_local_migration.{hpp,cpp}` — чистые части (замена блока между маркерами, генерация скрипта, план попыток, поиск листьев сторожа по поддельному `/proc`) + оркестрация с инжектируемыми `shell/kill/sleep/props`. Скрипт под `/bin/sh` с заглушками в тесте: `chown/chmod/restorecon` на `.new` до `mv`, ro-ремонт ровно 3 попытки (заглушка `mount` считает попытки, не вызовы; переменные заглушки не должны затирать переменные скрипта — `n`). `rc_local_adb_gate_v1` добавлен в `security_migration_ids()`: на свежей установке/без отложенной попытки записывается как остальные, на `upgrade` и при `rcLocalMigrationAttempts>0` `run_security_migrations` его пропускает; запускает миграцию `main.cpp` (счётчик увеличивается до `cfg.save()`, т.е. до запуска; новый upgrade начинает цикл заново; на следующих загрузках повтор идёт, пока `attempts>0` и <3). Эмулятор: `/vendor/bin/rc_local.sh` нет → `failed(read)`, попытки 1→2→3, затем `attempts_exhausted`, `/api/status.security` есть, replay 0 расхождений; сам сценарий замены/убийства сторожа в эмуляторе не проверяем (только HW-4). Добавлено `security.rebootHint` (ADB TCP был включён) — канал для подсказки T-12a/T-12b; правки `m0-deltas.json`: `security` (родитель — replay сообщает целую новую секцию по родителю) + три поля. Тестовый vendor-корень `…/openstation-test-vendor` в release-бинаре не найден (`strings`), в T-14 проверку добавить. Остаточное окно описано в README. Хвосты: миграция идёт только при `is_upgrade` — в T-14 поднять `kFirmwareVersion`; NDK x86_64-сборка (`-DOPENSTATION_SIM=ON`) проходит.
- T-10: `kTrustedOtaRepo`/`kLegacyOtaRepo`/`ota_repo_trusted` в `config.hpp` (inline, чтобы `ota_manager.cpp` не тянул `config.cpp`); `repoTrusted` добавлен в `OtaManager::get_status_json` (виден и в `/api/status.ota`, и в `/api/ota/status`, дельты в обоих ключах `m0-deltas.json`); фолбэк `sanitize_github_repo` теперь форк, не upstream. Предупреждение `OTA: ota.repo ... is not the trusted fork` пишется на старте.
- T-12a: план §9 (`pending = is_upgrade_this_boot && !shown`) терял флаг при перезапуске до подтверждения (на втором старте `lastRunVersion` уже текущий) — добавлено сохраняемое `ui.upgradeNoticeArmed` (`arm_upgrade_notice` на upgrade, если не `shown`; `upgrade_notice_pending = armed && !shown`). HPD: в `hdmi_route_worker` источника HPD нет (он только применяет маршрут AudioPolicy), поэтому отдельная проба sysfs `hw/hdmi_hpd.hpp` (amhdmitx hpd_state, switch/hdmi, drm card0-HDMI-A-1, extcon/hdmi; точный узел Station Max — HW-4); нечитаемо = `Unknown` = «ТВ нет» (фраза проигрывается). Фразы `web_remote_disabled.wav` и `reboot_required.wav` (второй при `rebootHint||adbTcpResidual`, поток ждёт конец миграции `rc_local` до 120 с); WAV разбирает `hw/wav_pcm.hpp` (PCM16 моно/стерео, чисто, под тестом), `AudioEngine::play_wav_asset` -> `Played/Missing/Invalid`. LED: сразу при старте, `kLockGlyph25x16` через `trigger_task_icon("custom", …)`. Эмулятор: upgrade -> pending=true, перезапуск до ack -> true, после POST -> false; свежая установка -> false; со своим repo `repoTrusted=false`; с реальным WAV `phrase_missing` нет. Сэмплов фраз в репозитории нет (`SAMPLES-1`).
- T-12b: `SecurityNoticePolicy` (чистые решения: показ диалога = pending && нет диалога && нет ack в полёте; баннер: `adbTcpResidual` приоритетнее `rebootHint`; действие переключателя) + `SecurityNoticeController` (диалог AC-8, «О безопасности», баннер, подтверждение переключателя с фокусом на «Отмена»); `onStatus` вызывается из `pollDaemonStatus` (опрос стартует в `onResume`, отдельного чтения в `onResume` нет). Подтверждение держит «ack в полёте» до статуса `pending=false` (опрос, начатый до POST, мог вернуть `true`); при неудаче POST диалог вернётся на следующем опросе. Баннер показывается и при одном `rebootHint` (другой текст, из §9). Добавлена строка «О безопасности» и чип «Отладка по сети (ADB)» под рядом сервисных чипов страницы «Станция». Тесты лежат в `launcher/app/src/test` (в tasks.md путь `launcher/src/test` неточен): `SecurityNoticePolicyTest` 10/10. Сборка лаунчера: AGP 8.2.2 несовместим с gradle 9.x в кэше, использован gradle 8.5 (скачан в чужой scratchpad), онлайн; `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug` зелёные (lint по новым файлам чист). Эмулятор: демон остановлен, `adb reverse tcp:8080` на хост-заглушку со статусом основного демона и подменой `upgradeNotice/security/wifiAdb` — диалог, баннер, «О безопасности», подтверждение (DPAD_CENTER по умолчанию отменяет), `POST /api/config {ui.securityNoticeShown}` и `POST /api/system/wifi_adb {action}` уходят; шаг 5 мастера не сломан. Не сделано: добавление в текст диалога про возврат Wyoming (демон не отдаёт, изменила ли миграция значение) — нужен флаг в `upgradeNotice`; реальное включение ADB в эмуляторе не проверялось (T-2: роняет adb), проверена только отправка запроса.
- T-13: `tools/api_baseline/m0_e2e.sh --daemon <x86_64 SIM openstationd>` (сборка NDK и параметры — в шапке скрипта); деструктивен для станции эмулятора (прежний бинарь -> `openstationd.m0e2e.bak`), заканчивается состоянием «свежая установка» (дефолтный конфиг), чтобы `replay --deltas` был осмыслен. Сценарии: флаги/`--list-tools`/setup-JSON (разбор по T-4: из эталона T-3 вычитаются только удаления `shell_exec`/`adb_exec` и фрагменты промпта, остальное равно после `<DT>`); обновление со старого конфига (миграции, секреты, права, ADB-свойства, порты, Host/Origin, ack уведомления, ручное включение переживает рестарт); mDNS; APK из `pending_apks`/`ota_tmp`; perf (информативно); свежая установка + replay. Находки: (1) демон при очистке ADB TCP перезапускает adbd -> эмулятор на несколько секунд offline и теряется `adb forward`, скрипт делает `adb_sync` (ожидание, `adb root`, forward). (2) «Свежая установка» = нет `config.json`, `secrets.json` И `.last_booted_fw_ver` (`detect_existing_install`, легаси-маркер): без удаления маркера демон считает установку обновлением. (3) mDNS: nc не умеет REUSEPORT, поэтому скрипт собирает NDK-clang зонд (multicast 224.0.0.251:5353, запрос `_services`); системный mdnsd эмулятора сам отвечает с `_adb._tcp`, поэтому считаются только ответы, содержащие hostname станции; контроль — `_wyoming` при включённом Wyoming. (4) `GET /api/config` не существует (404) — конфиг читается через `/api/status.config`. (5) ХВОСТ T-14: в release-бинаре `strings` находит `shell_exec` — это точный текст старого дефолтного промпта в `config.cpp` (миграция `system_prompt_default_v1`, строки 147+), поэтому проверка T-14 «`shell_exec` отсутствует» упадёт; нужно либо сравнивать с хешем старого промпта вместо литерала, либо исключить из проверки (фразы `adb_exec`, «полный ADB и root-доступ», `root-доступ` в бинаре не найдены). (6) Сборка лаунчера: в `launcher/` добавлен gradle wrapper 8.5 (коммит `9a9b52e`), AGP 8.2.2 несовместим с gradle 9.x: `cd launcher && JAVA_HOME=/usr/lib/jvm/java-21-openjdk ANDROID_HOME=$HOME/Android/Sdk ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` (wrapper сгенерирован `gradle wrapper --gradle-version 8.5`; дистрибутив скачивается в `~/.gradle/wrapper/dists`; через wrapper проверена только `:app:assembleDebug`). Вывод `m0_e2e.sh` (exit 0, 66 проверок, perf — информативно):

```
== 0. preconditions
PASS  adb root shell (uid 0)
PASS  emulator (ro.kernel.qemu=1)
== 1. build flags / tools / setup-JSON
PASS  --list-build-flags marker (SIM:1 emulator build, SHELL:0, ANON:0)
PASS  --list-build-flags: DEV_AGENT_SHELL=0, ALLOW_ANON_LOOPBACK=0
PASS  strings: build flags marker with SHELL:0;ANON:0
PASS  --list-tools has no shell_exec/adb_exec (33 tools)
3 files pushed, 0 skipped. 0.0 MB/s (402 bytes in 0.043s)
PASS agent_on_plugins_none tools=33 removed=['adb_exec', 'shell_exec']
PASS agent_on_plugins_some tools=34 removed=['adb_exec', 'shell_exec']
PASS agent_off_plugins_none tools=33 removed=[]
PASS agent_off_plugins_some tools=34 removed=[]
PASS  setup-JSON vs T-3 vectors: 4 configs differ only by the T-4 removals
== 2. upgrade from a pre-M0 install
PASS  agentMode reset (AC-3)
PASS  wyoming disabled (AC-5)
PASS  wifiAdbEnabled reset (AC-4)
PASS  ota.repo replaced by the fork (AC-7)
PASS  ota.repoTrusted (AC-7)
PASS  migration ids recorded
PASS  lastRunVersion = current firmware
PASS  upgradeNotice.pending after upgrade (AC-8)
INFO  rc_local gate (emulator has no /vendor/bin/rc_local.sh): attempts=1 migrations=['agent_mode_reset_v1', 'system_prompt_default_v1', 'wyoming_disable_v1', 'wifi_adb_reset_v1', 'ota_repo_fork_v1']
PASS  audit.log has migration_applied events
-- permissions / secrets (AC-6)
PASS  dir mode+owner
PASS  config.json mode+owner
PASS  secrets.json mode+owner
PASS  audit.log mode+owner
PASS  secrets.json holds E2E-CANARY-GEMINI-KEY
PASS  config.json has no E2E-CANARY-GEMINI-KEY
PASS  GET /api/status has no E2E-CANARY-GEMINI-KEY
PASS  logs have no E2E-CANARY-GEMINI-KEY
PASS  secrets.json holds E2E-CANARY-MQTT-PASS
PASS  config.json has no E2E-CANARY-MQTT-PASS
PASS  GET /api/status has no E2E-CANARY-MQTT-PASS
PASS  logs have no E2E-CANARY-MQTT-PASS
PASS  secrets.json holds E2E-CANARY-HA-TOKEN
PASS  config.json has no E2E-CANARY-HA-TOKEN
PASS  GET /api/status has no E2E-CANARY-HA-TOKEN
PASS  logs have no E2E-CANARY-HA-TOKEN
PASS  geminiApiKeySet flag
PASS  no stray *.tmp in data dir
-- ADB (AC-4)
PASS  service.adb.tcp.port empty
PASS  persist.adb.tcp.port empty
PASS  adb connection survived the ADB TCP cleanup
PASS  no listener on :5555
-- ports / Host check (AC-5)
PASS  8080 listens on 127.0.0.1
PASS  no wildcard :8080 listener
PASS  Wyoming port 10700 not listening (disabled)
INFO  listeners: 127.0.0.1:5037 127.0.0.1:8080 
PASS  LAN address 192.168.232.2:8080 refuses connections (from the station)
PASS  Host: evil.example -> 403
PASS  foreign Origin -> 403
PASS  loopback Host -> 200
-- upgrade notice ack (AC-8)
PASS  upgradeNotice.pending false after ack
PASS  upgradeNotice stays false after restart
-- manual re-enable survives restart (AC-3, AC-5)
PASS  agentMode kept after restart
PASS  wyoming kept after restart
== 3. mDNS
PASS  mDNS control: _wyoming announced while Wyoming is enabled
PASS  mDNS: station answers a _services query (2 responses)
PASS  mDNS: no _http._tcp
PASS  mDNS: no _wyoming._tcp (Wyoming off)
PASS  mDNS: no _adb._tcp (ADB TCP off)
== 4. APK install
PASS  pending_apks APK installed via /api/apps/install_path (dir 0711)
PASS  ota_tmp APK re-install as root (pm install -r -g -d)
== 5. perf (informative, AVD)
INFO  perf metrics.p95_status_ms.median = 1.029 (baseline 0.907)
INFO  perf metrics.vmrss_kb.median = 11884 (baseline 12096)
INFO  perf metrics.cpu_pct_ws0.median = 0.55 (baseline 0.75)
INFO  perf metrics.cpu_pct_ws1.median = 0.7 (baseline 0.97)
== 6. fresh install + contract replay
PASS  fresh: upgradeNotice not pending (AC-8)
PASS  fresh: agentMode false (AC-3)
PASS  fresh: wyoming off, wifiAdb off
PASS  fresh: ota.repo = fork
PASS  fresh: lastRunVersion = current
PASS  fresh: all migration ids recorded without action
PASS  fresh: no migration_applied events
PASS  fresh: config.json 0600
PASS  m0-deltas.json unchanged vs HEAD (last change: 0e245a8)
   waiting for uptime >= 65 s (replay smoke + OTA background check settle)
replay: 15 routes, 0 differences
PASS  replay --deltas m0-deltas.json: 0 differences

m0_e2e: 66 passed, 0 failed
exit=0
```
- T-14: `kFirmwareVersion` 1.6.47 -> 1.6.48 (+ `build_firmware.ps1 -Version`, launcher `versionName`/`versionCode` 56, бейдж `index.html`); `m0-deltas.json` получил дельты версии (`firmwareVersion`, `ota.installedVersion`, `get_ota_status.installedVersion`, `get_capabilities.firmwareVersion`); тест `upgrade_detection_test`: 1.6.47 -> 1.6.48 даёт `is_upgrade` и миграции применяются, при той же версии только записываются; `scripts/tests/test_check_release_binary.py` проверяет, что версия выше 1.6.47 и совпадает в main.cpp/ps1/gradle. `firmware/manifest.json` и `firmware/openstationd` (предсобранные артефакты v1.6.47) не менялись: их пересоздаёт `build_firmware.ps1` при релизе. `scripts/check_release_binary.py` (stdlib, без `strings`): читает байты бинаря, потому что `strings` видит только ASCII и никогда не найдёт кириллические фразы (`root-доступ`, `полный ADB и root-доступ`); проверяет маркер (SIM/SHELL/ANON = 0), запрещённые строки и `openstation-test-vendor`, не выполнимая проверка (нет файла/пустой файл/нет маркера/нет Python) = ненулевой код. Подключена в CI (`ci.yml`, шаг после NDK-сборки; CI дополнительно гоняет `scripts/tests` и `tools/api_baseline/tests`), `build_firmware.ps1` (после strip) и `build_service_images.ps1` (по `firmware/openstationd`); PowerShell-части не запускались (нет pwsh). Находки: (1) `shell_exec` в бинаре был из `kOldDaemonDefaultPrompt`, а `root-доступ` — из `kOldLauncherUniversalPrompt` и из `web_ui/app.js` (пресет `universal` и распознавание старого текста вшиваются в бинарь через `web_assets.hpp`; e2e T-13 это пропустил из-за `strings`). Оба старых промпта в `config.cpp` теперь сравниваются по SHA-256 обрезанного текста (mbedcrypto, `mbedtls_sha256`; `config.cpp`-тесты линкуют `mbedcrypto`), поведение миграции 1:1, покрыто существующими тестами `upgrade_detection_test` (литералы там набраны независимо). `app.js`: пресет `universal` без «полный root-доступ», распознавание по префиксу «Ты — девушка, голосовая помощница ». (2) `scripts/tests/test_adb_tcp_inventory.py` падал с T-12a (`upgrade_notice.hpp` упоминает `adb_tcp_residual`) — файл добавлен в `adb_tcp_allowlist.txt`. Проверки: release arm64 NDK-бинарь проходит; x86_64 `-DOPENSTATION_SIM=ON` -> `SIM:1`, код 1; arm64 с `-DCMAKE_CXX_FLAGS=-DOPENSTATION_VENDOR_ROOT=…openstation-test-vendor` -> код 1; ctest 42/44 (кроме двух известных), Python 37+23 тестов OK, `m0_e2e.sh --skip-perf`: 66 passed, 0 failed, replay 0 расхождений. Не проверено: PowerShell-скрипты, сборка лаунчера с versionCode 56, CI на GitHub.
- T-15: README получил раздел «Безопасность» (порты, веб-пульт только локально, секреты, сломанные интеграции, как вернуть Wyoming/ADB командами через `adb forward`, граница M0 до M3, пути восстановления, даунгрейд, прокси) и поправлены упоминания `:8080`/QR/`station-max.local`; `docs/capabilities/02,04` — блок «Обновление M0» и правки строк про порт/аутентификацию/mDNS; спецификация: AC-6 0711 и Change log уже были, добавлена запись про `wyomingDisabledByMigration`. Хвосты (вне AC T-15, закрыты): (1) предупреждение про прокси и даунгрейд — в README; (2) мёртвый `setSpotifySetupQr` и QR-заглушка в `spotify.html/js/css` удалены, подсказка заменена; (3) `ui.wyomingDisabledByMigration` (пишет `wyoming_disable_v1` только если Wyoming был включён) -> `/api/status.upgradeNotice.wyomingDisabledByMigration` (= флаг && Wyoming всё ещё выключен), дельта в `m0-deltas.json`, строка `security_notice_wyoming` в диалоге через `SecurityNoticePolicy.noticeParts`, тесты `upgrade_detection_test`/`config_defaults_test`/`SecurityNoticePolicyTest` и две проверки в `m0_e2e.sh`; (4) подсказки `http://<ip>:8080` в `deploy.ps1` и других скриптах нет, а баннер/манифест `deploy.ps1` показывали 1.6.47 — исправлено на 1.6.48 (`flash_service_port.ps1` с именем ROM-архива 1.6.47 не тронут: это имя релизного артефакта); (5) `./gradlew :app:testDebugUnitTest :app:assembleDebug` (ANDROID_HOME=~/Android/Sdk) собирается с versionCode 56. `adb_tcp_allowlist.txt` дополнен тремя фрагментами README. Проверка: host ctest 42/44 (падают только `alsa_card_discovery_test`, `timezone_db_test`), `m0_e2e.sh --skip-perf` 68 passed / 0 failed, replay `--deltas` 0 differences, `scripts/tests` 37 OK.
