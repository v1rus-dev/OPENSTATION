---
type: plan
slug: m0-network-lockdown
date: 2026-11-30
status: approved
spec: docs/specs/2026-11-30-platform-foundation-secure-api.md
risk_areas: [auth, pii, data-migration]
review_verdict: conditional
review_blockers: []
---

# Plan: M0 — baseline и закрытие сетевой поверхности

## Context & Decision

Утверждённая спецификация `docs/specs/2026-11-30-platform-foundation-secure-api.md` (ревизия 4) задаёт веху M0: AC-1…AC-8 и AC-41a. M0 снимает baseline legacy-API до любых правок и закрывает сетевую поверхность root-демона:
- root-shell у LLM;
- принудительный `agentMode`;
- ADB по TCP;
- `0.0.0.0:8080`;
- секреты в `config.json`;
- `ota.repo`;
- Wyoming;
- ссылки на веб-пульт в лаунчере.

Что строить, уже решено. Этот план описывает, как. Ветка — `feature/openstation-platform`. Сборки из ветки не публикуются до `closed-hw` (Constraints спецификации); M0 может выйти отдельным релизом только после HW-4 и только вместе с настройкой «Отладка по сети (ADB)» в лаунчере (T-12b): станция без ТВ и без ADB до приложения (M2a) не имеет пути конфигурации — это принято (решение пользователя) и записано в Risks.

## Technical Approach

Ниже цитируются места в коде (инвентаризация 2026-11-30, `a78d326`; строки перепроверены при ревизии плана).

### 1. Baseline (AC-1) — до любой правки кода

1. **`tools/api_baseline/extract_routes.py`** парсит `daemon/src/main.cpp` и `daemon/src/net/spotify_music.cpp`:
   - точные пути `req.path == "…"`;
   - префиксные `starts_with/rfind(...,0)`;
   - метод.

   Выдаёт JSON `[{method, path, kind: exact|prefix, line}]`.
2. **`docs/api/legacy-routes.md`** генерируется из вывода скрипта. Колонки:
   - `callers` — из инвентаризации 2026-11-30;
   - `baseline` — список из §1 спецификации; значение `yes`, `no` или `no (unstable: <причина>)`;
   - `route_id`;
   - `scope`, `step_up`, `local token behavior`, `web token behavior` — для M0 помечены «M1-plan». Они нужны начиная с M1 (AC-12/13/29/31) и заполняются планом M1 с ревью security-expert, это prerequisite M1, а не M0.
3. **`tools/api_baseline/capture.py`** (Python stdlib, без зависимостей) ходит через `adb forward tcp:18080 tcp:8080`:
   - пишет нормализованные ответы `baseline: yes` в `daemon/tests/contract/baseline/<route_id>.json`;
   - нормализация — `daemon/tests/contract/normalize.json`: JSONPath-подобные ключи изменчивых полей (время, uptime, температура, IP, seq, счётчики, RMS, `weather.*`);
   - perf — `daemon/tests/contract/perf-baseline.json`: 5 прогонов, медиана и разброс:
     - p95 `/api/status` за 200 запросов;
     - VmRSS (`/proc/<pid>/status`);
     - CPU% за 60 с (`/proc/<pid>/stat`) при 0 и 1 WS-клиенте (WS-клиент — минимальный handshake на `socket`).
4. **Источник baseline.** Снимается на чистом демоне из `a78d326`. Текущий HEAD ветки содержит только docs, поэтому код идентичен. Сборка x86_64 с флагами из спайка: `android.toolchain.cmake`, `ANDROID_ABI=x86_64`, `android-28`, `c++_static`, Release. Перед захватом файл `/data/local/openstation/sim_mode` удаляется. Сразу после захвата baseline коммитится — до T-3 и любых правок `daemon/`.
5. **Smoke перед захватом.** Чистый демон работает ≥ 60 с и отвечает на `/api/status` (`capture.py` проверяет это сам и падает, если нет). Из спайка известно: v1.6.47 в эмуляторе запускается без модификаций, отличается только misc-popup в лаунчере; он не влияет на HTTP-контракт.
6. **Нестабильные маршруты.** Два захвата подряд сравниваются; поле, отличающееся между ними, предлагается в `normalize.json` и подтверждается вручную. Если маршрут нестабилен и нормализовать нечего (например, ответ зависит от внешней сети), он помечается в `legacy-routes.md` как `baseline: no (unstable: <причина>)` и исключается из replay явно, а не скрыто нормализуется.
7. **`tools/api_baseline/replay.py`** сравнивает ответы с baseline с учётом `normalize.json` и (после M0) `m0-deltas.json`. Код выхода 0 означает 0 расхождений.
8. **`m0-deltas.json` наполняется инкрементально.** Каждая задача, меняющая ответ API, сама добавляет запись с ссылкой на AC и запускает `replay.py --deltas`:
   - T-4: `assistant.systemPrompt` (AC-2; дефолтный промпт в `/api/config`); setup-JSON — не ответ API;
   - T-4b: изменений нет;
   - T-5: поля `security`/`ui` в `/api/config`, `agentMode`;
   - T-6: `network.wifiAdbEnabled` (AC-4);
   - T-7b: `security.vendorRw`, `security.adbTcpResidual` в `/api/status` (AC-4);
   - T-8: `wyoming.enabled`; для `host_check` записи не нужны (baseline-запросы шлют `Host: 127.0.0.1:8080`), если replay найдёт расхождение — запись добавляется;
   - T-9: маскирование секретов и форма конфига (флаги `…Set`);
   - T-10: `ota.repo`, `ota.repoTrusted`;
   - T-12a: `upgradeNotice`.

   T-13 только проверяет, что файл не менялся с последней задачи и replay проходит.

### 1b. Spike режима каталога (T-2b) — сразу после baseline

Цель: проверить эмпирически, что `0711` на каталоге и `0600` на файлах не ломает установку APK и скрипты (см. Decisions и Risks).
- В эмуляторе: `chmod 711 /data/local/openstation`, файлы `secrets.json`/`config.json`/`audit.log`/`clients` — `0600`.
- `pm install -r -g -d` (через root-shell, как делает демон) APK из `pending_apks/` и `ota_tmp/`.
- Доступ shell-uid (`adb shell` без `su`), нужный `deploy.ps1`/`rollback.ps1`: подтвердить, что скрипты работают от root: оба требуют `uid=0` до любых чтений (`deploy.ps1:700-711`, `:724`; `rollback.ps1:192-193`).
- Записать в `progress.md` текущие владельца и режим каталога `/data/local/openstation` в эмуляторе — вход для теста владения каталогом (M-2, T-9).
- Результаты — в `progress.md`. Если `pm install` ломается и при `0711`, задача останавливает план (scope-эскалация).

### 2. Sim-флаг и флаги сборки (prerequisite спецификации)

- CMake-опция `OPENSTATION_SIM` (по умолчанию OFF), определяет `OPENSTATION_SIM=1`.
- **Источник sim-патча.** В спайке был НЕЗАКОММИЧЕННЫЙ diff на 21 строку (`os-sim-spike.patch`, лежит в scratchpad сессии, ни в одной ветке не сохранён): он добавляет `#include <unistd.h>` и проверку `access("/data/local/openstation/sim_mode", F_OK)` в `build_misc_repair_json` (`daemon/src/hw/hardvol_policy.cpp`, `show_popup` на `:171`). T-3 **переписывает** это как новый код под `#if OPENSTATION_SIM`, используя патч как справку; патч напрямую не применяется.
- В `main()` sim-сборка при `ro.kernel.qemu != 1` пишет ошибку и выходит с кодом 2.
- **`daemon/src/build_flags.hpp`** — чистый заголовок с константой `OPENSTATION_BUILD_FLAGS=SIM:<0|1>;SHELL:<0|1>;ANON:<0|1>;SAS:<n>`, собираемой из макросов CMake. Строка попадает в бинарь (`inline constexpr char` с внешней связью/`volatile`-ссылкой, чтобы не быть вырезанной оптимизацией — проверяется `strings` в T-14).
- CLI-проба `--list-build-flags` печатает эту строку и построчные значения `SIM`, `DEV_AGENT_SHELL`, `ALLOW_ANON_LOOPBACK`, `SAS_DIGITS`. Пробы добавляются в цикл argv в `main.cpp:132-215` после коммита baseline (AC-1 п. 4).
- Тест `build_flags_test` (host, header-only) проверяет строку-маркер для дефолтных опций (`SIM:0;SHELL:0;ANON:0`). Сам `--list-build-flags` проверяется в эмуляторном e2e (T-13), потому что `openstationd` на хосте не собирается.

### 3. Root-shell у LLM (AC-2)

- CMake-опция `OPENSTATION_DEV_AGENT_SHELL` (OFF). Под `#ifdef` уходят:
  - блок деклараций `assistant_manager.cpp:1537-1563` (`if (c.agent_mode)` с `shell_exec` и `adb_exec`);
  - текст промпта `:1089-1095`;
  - ветки исполнителя `main.cpp:2297-2400` (`shell_exec`, `adb_exec`).
- **Эталоны до правок (T-3, шаг 0).** Хостовой гарнесс для `build_setup_json` невозможен (приватный метод `AssistantManager`, много зависимостей, `assistant_manager.hpp:114`), поэтому эталоны снимаются в эмуляторе: T-3 первым коммитом добавляет публичный проб-метод `AssistantManager::debug_setup_json` и CLI-пробу `--dump-setup-json <config.json> [--plugin-tools <file>]` (печатает отсортированные имена инструментов и setup-JSON; конфиг с пустым ключом, секретов нет; проба остаётся в коде). Снимаются 4 конфигурации (agent on/off × плагины пусто/есть) в `daemon/tests/vectors/setup_json/*.json`. Setup-JSON содержит текущие дату и время (`assistant_manager.cpp`, `snprintf(dt_buf, …)`), поэтому строка `YYYY-MM-DD HH:MM (<день>)` нормализуется маркером `<DT>` и в эталонах, и в тесте. Коммит с эталонами предшествует любой правке ассистента.
- Вне флага существующий fallback `main.cpp:3570` возвращает `"unknown tool"`.
- Из дефолтного `system_prompt` (`config.hpp:114-119`) и `launcher/.../AssistantPersonalities.kt:5` удаляются упоминания `shell_exec` и «полный root-доступ».
- Упоминания в `:1076` и `:1196` («никогда не перезапускай через shell_exec») переносятся под `#ifdef`.
- **Вынос деклараций — дословный перенос.** `build_tool_declarations(const AssistantConfig&, const json::Value& plugin_tools)` и вспомогательные `make_prop`/`make_func_decl` (`assistant_manager.cpp:200`, `:219`) переезжают в `assistant/tool_declarations.{hpp,cpp}`. Проверка переноса: `git diff --color-moved=plain` не показывает изменённых строк, кроме места вызова в `build_setup_json` и `#ifdef`. `build_setup_json` вызывает функцию, поведение не меняется.
- Проба `--list-tools` вызывает функцию с дефолтным конфигом и пустыми плагинами и печатает имена по одному в строке.
- **Что проверяет тест и что нет.** `tool_declarations_test` сверяет **множество имён** инструментов (с эталонами T-3, снятыми до правки) и текст setup-JSON (с нормализацией `<DT>`) для 4 конфигураций. Unit-теста на исполнитель нет: удаление веток `shell_exec`/`adb_exec` в исполнителе проверяется grep/`strings` по бинарю и эмуляторным e2e, который проверяет только `--list-tools` (вызов инструмента через мок Gemini недоступен — честно: ответ `unknown tool` на живом вызове не проверяется автоматически).

**Инвентаризация оставшихся LLM-инструментов** (`build_tool_declarations`, после удаления `shell_exec`/`adb_exec`; по именам и описаниям из кода, точные тексты сверяются в T-4):

| Инструмент | Возможность |
|---|---|
| `web_search` | поиск в интернете |
| `get_weather` | прогноз погоды |
| `fetch_url` | чтение любой страницы/RSS/JSON из интернета и LAN; **после T-4b — без loopback и адресов самой станции (SSRF-guard)** |
| `http_request` | произвольный HTTP/HTTPS-запрос и webhook в интернет и LAN; **после T-4b — без loopback и адресов самой станции (SSRF-guard)** |
| `get_device_status` | статус станции |
| `system_info` | системная информация |
| `device_power` | сон/пробуждение экрана, перезапуск демона |
| `bluetooth_control` | вкл/выкл Bluetooth, режим обнаружения |
| `set_volume` | громкость |
| `set_eq_preset` | пресет эквалайзера |
| `set_assistant_voice` | голос ассистента |
| `set_assistant_name` | имя ассистента |
| `set_styles` | стили ответов |
| `set_location` | город/локация |
| `manage_memory` | сохранить/удалить факты о пользователе |
| `set_audio_route` | маршрут аудио |
| `play_sound` | воспроизвести звук |
| `set_mic_mute` | выключить микрофон |
| `set_mic_sensitivity` | чувствительность микрофона |
| `set_led_ring` | LED-кольцо |
| `set_led_screen` | LED-экран |
| `show_screen_banner` | баннер на экране |
| `manage_timer` | таймеры |
| `tv_hdmi_cec` | команды ТВ по HDMI-CEC |
| `remote_control` | кнопки пульта Android TV, включая питание |
| `find_remote` | поиск пульта |
| `setup_remote` | экран привязки пульта |
| `type_text` | ввод текста в поле на ТВ |
| `music_control` | управление Яндекс Музыкой |
| `manage_apps` | список, запуск, закрытие приложений ТВ, открытие URL на ТВ |
| `mqtt_publish` | публикация в любой топик MQTT |
| `draw_led_icon` | рисование пиктограммы на LED |
| `stop_assistant` | завершение сессии |

Плюс динамические инструменты плагинов (`plugin_tools`). **Остающиеся пути к чувствительным действиям** (вне scope M0 по спецификации, Phase 2/3): инструменты плагинов, запуск приложений (`manage_apps`), `http_request`/`fetch_url` к внешним и LAN-адресам (доступ к loopback и адресам станции закрыт SSRF-guard в T-4b), `mqtt_publish`, `remote_control`/`device_power`. M0 убирает только прямой root-shell.

**SSRF-guard (T-4b)** — отдельная задача после T-4 (обоснование — запись Change log спецификации от 2026-11-30, дополнение AC-2). Дизайн: чистая функция проверки адреса/имени в `net/ssrf_guard.{hpp,cpp}` с портами (резолвер, перечень адресов интерфейсов станции); opt-in поле `HttpClientRequest::forbid_local_destinations` (`http_client.hpp:11-22`, по умолчанию `false`), потому что `http_perform` используют и плагины, и погода, и поиск (`web_tools.cpp:121-646`); проверка резолвленных IP — внутри `connect_tcp` (`http_client.cpp:212`, `getaddrinfo` `:224`, `::connect` `:258`) перед `connect`, цель каждого редиректа — в цикле `http_perform` (`:795`, `:810`). Вызовы инструментов — `main.cpp:2179` (`tool_fetch_url`, ветка `:2174`) и `:2188` (`tool_http_request`, ветка `:2182`); в `web_tools.cpp` это `:766` и `:827`. Таблица тестов включает `::ffff:127.0.0.1`, десятичную/восьмеричную/шестнадцатеричную формы IPv4 (`2130706433`, `0177.0.0.1`, `0x7f.1`), `localhost.`, IPv6 `::1`, `fe80::1%eth0`, DNS-rebinding через фейковый резолвер и редирект на `127.0.0.1`.

### 4. Конфиг: миграции, признак обновления, agentMode (AC-3, AC-8)

- **Новые поля `DaemonConfig`:**
  - `SecurityConfig { std::vector<std::string> migrations; std::string legacy_loopback_auth = "off"; int rc_local_migration_attempts = 0; }` — JSON `security` (`rcLocalMigrationAttempts`);
  - `UiConfig { std::string last_run_version; bool security_notice_shown=false; }` — JSON `ui`.
- **Признак обновления.** `existing_install = loaded_cfg || exists(secrets.json) || exists(/data/local/openstation/.last_booted_fw_ver)` (`loaded_cfg` — результат `cfg.load()`, `main.cpp:300`; маркер `kLastBootedFwPath`, `main.cpp:69`, пишется на `:339-343`, поэтому `existing_install` вычисляется ДО этой записи). Повреждённый `config.json` на живой станции поэтому считается обновлением, а не свежей установкой (тест в T-5). `is_upgrade = existing_install && (ui.last_run_version.empty() || version_lt(ui.last_run_version, kFirmwareVersion))`. Функции `is_upgrade(...)` и `version_lt` — чистые, в `config.cpp`.
- **Миграции** — функция `run_security_migrations(DaemonConfig&, bool is_upgrade) -> std::vector<std::string> applied`:
  - выполняются только при `is_upgrade`;
  - каждая идемпотентна по наличию id в `security.migrations`;
  - список: `agent_mode_reset_v1`, `system_prompt_default_v1`, `wifi_adb_reset_v1` (добавлена по итогам T-6, реализуется в T-8), `wyoming_disable_v1`, `ota_repo_fork_v1` (каждая задача добавляет свой id в `security_migration_ids()` вместе с самой миграцией; в T-5 — первые два);
  - `system_prompt_default_v1`: если `assistant.systemPrompt` (после trim) побайтово равен старому дефолту демона из `a78d326` («полный root-доступ» / `shell_exec`) или старому тексту пресета «universal» лаунчера (`AssistantPersonalities.kt`, менялся только он) — заменяется новым дефолтом / новым текстом пресета (таблица точных строк в `config.cpp`); кастомизированный промпт не трогается; `rc_local_adb_gate_v1` вызывается отдельно (§5a: требует файловой системы и отметки только при успехе).
- **Порядок в `main()` после `cfg.load()`:**
  1. Миграция секретов (§7).
  2. `run_security_migrations`.
  3. Существующие миграции-маркеры, кроме удаляемой.
  4. `ui.last_run_version = kFirmwareVersion`.
  5. `cfg.save()`.
- **Удаляется** блок `main.cpp:330-337` и константа `kStockAgentMigratedPath`.
- **Дефолт** `config.hpp:127` `agent_mode=false`.
- **Свежая установка:** миграции не применяются, но в `security.migrations` записываются все id (включая `rc_local_adb_gate_v1`, так как деплой уже пишет новый блок), чтобы будущее обновление их не повторило.

### 5. ADB по TCP (AC-4)

- **Политика.** Чистый `net/adb_policy.hpp`:
  - `AdbAction decide(bool wifi_adb_enabled, std::string svc_port, std::string persist_port, bool tcp_listening)` → `None | ClearPropsAndRestart | EnsureEnabled`;
  - `bool tcp_enable_allowed(bool wifi_adb_enabled)` и `bool marker_expected(bool wifi_adb_enabled)` — маркер есть тогда и только тогда, когда `wifi_adb_enabled`.
- **Старт.** `adb_manager.cpp` при старте вызывает политику. При выключенном флаге и выставленных свойствах — путь отключения `:563-564` (очистка обоих свойств, перезапуск adbd), независимо от `tcp_active` и 15 с.
- **Пути включения в демоне** (`adb_manager.cpp:426-441` `ensure_android_settings`, `:508-510` и `:540-543` скрипты с `setprop … 5555` и `start adbd`; `apply_enable_props_if_needed`) достижимы только при `tcp_enable_allowed(wifi_adb_enabled)`. Проверяется тестом (чистая функция + эмулятор: при выключенном флаге свойства остаются пустыми после 60 с работы).
- **Маркер — один положительный:** `/data/local/openstation/adb_tcp_enabled`. Демон создаёт его при `wifi_adb_enabled=true` и удаляет при `false`: при старте и при `POST /api/system/wifi_adb` (`main.cpp:4784`).
  - **Legacy-маркер `wifi_adb_disabled`** (`adb_manager.cpp:27` `kDisabledMarkerPath`) удаляется из кода: демон удаляет старый файл при старте, `sync_disabled_marker` (`:355`, вызовы `:668`, `:703`, `:720`) заменяется синхронизацией нового маркера.
- **Дефолт** `config.hpp:164` `wifi_adb_enabled=false`.
- **Единый шаблон `rc_local` (T-7).** Сегодня блоков два и они различаются: heredoc в `deploy.ps1` (удалённый скрипт `:1202-1428`; блок между маркерами `:1217-1385`, вставка `:1394-1411`, `sh -n` `:1420`) и `$rcBlock` в `build_service_images.ps1` (`:346-765`, запись `rc_block.sh` `:766`; вариант ROM: копирование seed из `/system/openstation`, `[ -f wifi_adb_disabled ] || apply_setting_if_needed global adb_enabled 1` на `:697`/`:720`, маркер `:501`). T-7 первым шагом диффит оба блока (результат в `progress.md`) и создаёт ОДИН канонический `scripts/templates/rc_local_block.sh` — надмножество: копирование seed защищено проверкой существования, шлюз ADB TCP — по маркеру `adb_tcp_enabled`. Оба `.ps1` читают этот файл вместо heredoc; демон встраивает тот же файл при сборке (CMake custom command → `generated/rc_local_block.inc`, как `web_assets.hpp`), `rc_local_block.inc` не хранится в репозитории. Тест: оба скрипта ссылаются на шаблон, sha256 встроенного заголовка равен sha256 шаблона.
- **Права `config.json` в скриптах (T-7):** `build_service_images.ps1:450-452` (init копирует `config.default.json` с `chmod 644`) → 600; `deploy.ps1:1002` (`chmod 644`) → 600. Чтения `config.json` в `deploy.ps1` (`:733`, `:957`) идут от root: скрипт требует `uid=0` (`:700-711`, `:724`) до любых чтений, замена на `su -c`/`adb root` не нужна.
- **`scripts/deploy.ps1`:**
  - все места, принудительно включающие 5555 внутри шаблона `rc_local` (`:1294-1298`, `:1318-1319`, `:1334-1335`) и в блоках `:1439-1446`, `:1607-1648`, `:1761-1777`, оборачиваются в `if [ -f /data/local/openstation/adb_tcp_enabled ]; then … fi`; сторож `while true … sleep 10` (`:1379-1382`) тоже под условием;
  - проверка `tcp5555_ok` (`:1738-1746`; сейчас засчитывает отсутствие `wifi_adb_disabled`) становится условной: выполняется только при `-KeepWifiAdb`, иначе не требует 5555;
  - новый параметр `-KeepWifiAdb` создаёт маркер и выставляет `network.wifiAdbEnabled=true` в seed-конфиге: нужен для повторной установки по Wi-Fi (режим [2] батника);
  - `FLASH_OPENSTATION.bat` режим [2] передаёт `-KeepWifiAdb`.
- **`scripts/build_service_images.ps1`:**
  - `$rcBlock` (`:525-529`, `:548-549`, `:564-565`) — то же условие (после T-7 — через общий шаблон);
  - удаляются записи `service.adb.tcp.port=5555` в `vendor/build.prop` (`:881-882`, `:906`) и `persist.adb.tcp.port=5555` в `prop_default` (`:1241-1242`, `:1245-1246`, `:1271-1272`).
- **Полная инвентаризация 5555.** CI-тест `scripts/tests/test_adb_tcp_inventory.py` сканирует `scripts/**`, `daemon/src/**`, `daemon/web_ui/**`, `README.md` по `5555|adb.tcp.port|adb_tcp`. Каждое совпадение вне блока `if [ -f …adb_tcp_enabled ]` обязано быть в явном allowlist `scripts/tests/adb_tcp_allowlist.txt` (строка: путь, шаблон, причина). В allowlist попадают клиентские `adb connect` (`deploy.ps1:170,490,498`, `post_fix_misc.ps1:46,60`, `rollback.ps1:79,179,186`), `FLASH_OPENSTATION.bat:46`, строки документации (`README.md:182`, `daemon/web_ui/index.html:1079,1085`, `app.js:555`) и легитимные константы демона (`adb_manager.cpp`, порт по умолчанию). Новое совпадение вне allowlist роняет тест.
- **Проверка генератора.** `scripts/tests/test_rc_local_templates.py` читает канонический шаблон и проверяет, что каждая строка с `5555` или `adb.tcp.port` находится внутри блока `if [ -f …adb_tcp_enabled ]`, а записей `adb.tcp.port` в build.prop нет. Тест также проверяет, что оба скрипта используют `scripts/templates/rc_local_block.sh`, а sha256 генерируемого заголовка демона равен sha256 шаблона (§5a).
- **PowerShell-проверки (Parser-синтаксис, запуск скриптов) выполняются только локально** — CI на ubuntu; Python-тесты, читающие `.ps1` как текст, в CI работают.

### 5a. Миграция `rc_local` на существующих установках (CRITICAL)

Проблема: на уже установленных станциях `/vendor/bin/rc_local.sh` содержит сторож из старого `deploy.ps1` (`:1379-1382`, `while true … ensure_adb_props_and_gadget; sleep 10`), который каждые 10 с заново выставляет 5555. Без миграции AC-4 на обновлённых станциях не выполняется: демон очистит свойства, а сторож вернёт их.

- **Единый источник блока.** `scripts/templates/rc_local_block.sh` (§5) — текст блока OpenStation между маркерами `# --- OPENSTATION DAEMON START ---` и `# --- OPENSTATION DAEMON END ---`. Демон встраивает его через сгенерированный `generated/rc_local_block.inc`.
- **Механизм (T-7b).** Демон читает `/vendor/bin/rc_local.sh`, собирает новый текст (замена между маркерами), кладёт его во временный файл в `/data/local/openstation` и запускает сгенерированный shell-скрипт по существующему образцу `hw/hardvol_policy.cpp` (raw-string `:252-309`, `mount -o rw,remount /vendor` … `mount -o ro,remount /vendor` `:269-278`, запуск `run_shell_with_timeout(cmd, 25, …)` `:310`). `run_shell_with_timeout` находится в `station_helpers.cpp` (`:578`), поэтому миграция принимает инжектируемый `ShellRunner`; тест подставляет свой. Таймаут всего скрипта — 30 с.
- **Шаги скрипта:**
  1. `mount -o rw,remount /vendor`;
  2. записать `rc_local.sh.new`;
  3. `sh -n` (на устройстве это mksh);
  4. бэкап `rc_local.sh.openstation.bak` (только если его не было);
  5. на `.new` ДО переименования: `chown root:shell`, `chmod 755`, `restorecon`;
  6. `rename` `.new` → `rc_local.sh`, `sync`;
  7. `mount -o ro,remount /vendor` с ≤ 3 повторами с паузой 1 с.
- **Условие запуска:** `is_upgrade`, отдельный поток после старта сервисов; нет маркеров → no-op и аудит `rc_local_migration_skipped`.
- **Ошибки.** При сбое до `rename`: удаление `.new`, возврат `ro`, лог, аудит `rc_local_migration_failed`, миграция НЕ отмечается применённой; повтор на следующих загрузках ≤ 3 раз (`security.rcLocalMigrationAttempts`). Если `ro` не вернулся за 3 попытки: лог, аудит `vendor_left_rw`, `/api/status.security.vendorRw=true`.
- **Работающий старый сторож (M-1).** После успешной замены файла демон завершает старую оболочку `rc_local`: обходит `/proc/<pid>/cmdline`, совпадение — ровно `/system/bin/sh\0/vendor/bin/rc_local.sh\0` или `sh\0/vendor/bin/rc_local.sh\0` (фактическая форма проверяется на HW-4), шлёт `SIGTERM`, ждёт до 2 с и перепроверяет; затем очищает свойства ADB TCP (повторно — через 30 с и 60 с). Новый блок вступает в силу со следующей загрузки.
  - **Отклонение от первоначального решения («SIGTERM группе процессов»).** Проверено по коду: `--daemon` (`main.cpp:209-216`: `fork`, `setsid`, `fork`) действительно выводит демона в новую сессию, но `rc_local` запускает демона БЕЗ `--daemon` (`build_service_images.ps1:458`, шаблон `deploy.ps1:1227`: `openstationd … &` внутри подоболочки; `--daemon` встречается только в `deploy.ps1:1821`). Значит демон остаётся в той же группе процессов, что и сторож, и `kill(-pgid)` убил бы самого демона; исключение «собственного pgid» сводит групповой kill к нулю. Поэтому сигнал шлётся по pid каждому совпавшему процессу, кроме собственного pid демона. Верхнеуровневую оболочку `rc_local` (родитель которой не совпадает по cmdline) не трогаем — её могут держать оригинальные команды вендора (не проверено, как init перезапускает сервис при выходе оболочки); завершаются только её подоболочки-сторожа (форк сохраняет cmdline). Подтверждается на HW-4.
  - Правило отбора (R-1, ревью безопасности цикл 3): целью считается только «лист» среди совпавших — совпадающий процесс, у которого нет потомков с совпадающим cmdline (дерево строится по `PPid` из `/proc/<pid>/status`). Так верхнеуровневая оболочка, если жива, исключается (у неё есть совпадающий потомок-сторож), а если она уже вышла и сторож усыновлён init, сторож остаётся листом и завершается. Перепроверка после `SIGTERM` считает неудачей только оставшиеся листья. Собственный pid демона всегда исключён.
  - **Побочный эффект.** Завершённый сторож `ensure_adb_props_and_gadget` заодно держал USB-гаджет ADB; до перезагрузки гаджет остаётся в состоянии на момент остановки. HW-4: USB ADB остаётся доступным после завершения сторожа.
  - **Если завершение или миграция не удались** (включая `skipped`/`failed` при выставленных ранее свойствах ADB TCP): `/api/status.security.adbTcpResidual=true`, аудит события; лаунчер показывает постоянный баннер «Сетевая отладка ещё не отключена — перезагрузите станцию» (T-12b). Закрытие гарантируется после перезагрузки (запись Change log спецификации от 2026-11-30).
  - Подсказка «Перезагрузите станцию для применения настроек безопасности» (ТВ/LED) — только если ADB был включён; демон перезагрузку не планирует.
- **Тесты.** `rc_local_migration_test` (host; `system/rc_local_migration.cpp` + `security/audit_log.cpp`, без `station_helpers.cpp`) с фиктивным корнем vendor: `OPENSTATION_VENDOR_ROOT` — ТОЛЬКО compile-time define тестовой цели; `openstationd` собирается без него и использует жёстко прописанный `"/vendor"`; release-проверка T-14 следит, что тестового корня в бинаре нет. Раннер теста запускает скрипт через `/bin/sh` с функциями-заглушками `mount`/`chown`/`restorecon`/`sleep`. Случаи: блок заменён; провал `sh -n` → восстановление; нет маркеров → no-op и аудит; бэкап сохранён и не перезаписан; `chown`/`chmod`/`restorecon` до `rename`; ro-ремонт с 1–2 неудачами → успех, с 3 → `vendor_left_rw`; идемпотентность; лимит 3 попытки; поиск процессов на поддельном `proc`-каталоге.
- **Риск брика.** Сломанный `rc_local` останавливает только автозапуск OpenStation, Android грузится; резервная копия лежит рядом. `sh -n` на хосте CI — bash/dash, а не mksh устройства: расхождение синтаксиса видно только на HW-4 (митигация — HW-4). **Эффект миграции на реальных станциях подтверждается ТОЛЬКО HW-4; публикация без HW-4 запрещена.**

### 6. Сетевая поверхность (AC-5)

- **HTTP.** `HttpWsServer::start` получает параметр `bind_ipv4` (по умолчанию `INADDR_LOOPBACK`), строка `http_ws_server.cpp:145` (`INADDR_ANY`). Лог `:162` печатает фактический адрес. `main.cpp:3955` передаёт loopback.
- **Host/Origin-проверка loopback-слушателя (часть AC-13 `host_check`, перенесена в M0, T-8).** Защита loopback-API от браузера на самой станции (CSRF/DNS-rebinding через страницу, которую открыл ассистент). В `http_ws_server.cpp` после разбора заголовков (`req.host`/`req.origin`, `:481-484`), до WS-апгрейда и маршрутов:
  - `Host` — `127.0.0.1:<port>` или `localhost:<port>` (порт слушателя), иначе `403 host_forbidden`;
  - отсутствующий `Host` допустим только для HTTP/1.0 (версия — из request-line `:441-443`); в HTTP/1.1 — `400 bad_request`, как в AC-13;
  - `Origin`, если есть, — `http://127.0.0.1:<port>` или `http://localhost:<port>`, иначе `403 origin_forbidden` (в т. ч. для WS);
  - `Content-Type` в M0 не требуется (лаунчер может его не слать).
  - Спотер: проверено, что он шлёт `POST /api/assistant/trigger HTTP/1.0` с `Host: 127.0.0.1` БЕЗ порта (`daemon/spotter/run_spotter.sh:41`, `run_spotter_yandex.sh:43`) — строгое правило «Host с портом» его отвергло бы. ASSUMPTION: для HTTP/1.0 допустимы также голые `127.0.0.1`/`localhost` (браузер шлёт такой `Host` только на порт 80, для DNS-rebinding на порт станции это не лазейка); откат — править спотер-скрипты, чтобы слали порт.
  - `capture.py`/`replay.py` ходят через `adb forward tcp:18080 tcp:8080`: без правки `Host` был бы `127.0.0.1:18080` → 403. Оба явно шлют `Host: 127.0.0.1:8080`. Существующая проверка `main.cpp:4235-4236` (плагины) не меняется.
- **mDNS.**
  - В `mdns_responder.cpp:309-310`, `:334-352` удаляются записи `_http._tcp` (PTR/SRV/TXT). Сигнатура `start` не меняется, `web_port` не используется.
  - `_wyoming._tcp` анонсируется только при `wyoming.enabled`; `_adb._tcp` — только при `wifi_adb_enabled`: `update_adb_port` (вызов `main.cpp:3735`) получает `0`, если ADB выключен.
  - Решение «какие сервисы анонсировать» вынесено в чистую функцию `announced_services(const MdnsConfig&)` в `net/mdns_services.hpp`; её проверяет `mdns_services_test`. Эмуляторный e2e проверяет, что в ответе mDNS нет `_http._tcp` и нет `_wyoming._tcp`/`_adb._tcp` при выключенных флагах.
- **Wyoming.** Дефолт `config.hpp:139` `enabled=false`, миграция `wyoming_disable_v1`. Привязка Wyoming к LAN при ручном включении сохраняется: он нужен Home Assistant, остаточный риск записан в спецификации. `wyoming_handshake_test` не зависит от дефолта: `cfg.enabled = true` выставляется явно (`tests/wyoming_handshake_test.cpp:39`).
- **Тест bind и host/origin.** `http_bind_test` запускает сервер, берёт `getsockname` серверного сокета и проверяет, что адрес `127.0.0.1` (а не `0.0.0.0`); внешний адрес хоста не пробуется. Проверки host/origin — там же или в новом `legacy_host_check_test`.
- **Сборка `http_bind_test` на хосте (T-8).** Генерация `web_assets.hpp` лежит внутри `if(ANDROID)` (`daemon/CMakeLists.txt:25-37`), на хосте заголовка нет. Генерация (find_package Python3, custom command, `embed_web.py`) выносится в общую часть с условием `if(ANDROID OR OPENSTATION_BUILD_TESTS)` (равно `(NOT ANDROID AND OPENSTATION_BUILD_TESTS) OR ANDROID`; опция объявлена на `:13`), `add_executable(openstationd …)` остаётся под `if(ANDROID)`, добавляется `add_custom_target(web_assets_gen …)`, у `http_bind_test` — `add_dependencies` и include `${CMAKE_CURRENT_BINARY_DIR}/generated`. Python3 уже есть в CI (`ci.yml:33-35`; host-сборка `:22-29`); `embed_web.py` использует только stdlib. **Других Android-зависимостей у `http_ws_server.cpp` нет:** он включает `utils/logger.hpp` (только std + `unistd.h`), `web_assets.hpp` и POSIX-заголовки; ссылок на `ANDROID`/`__ANDROID__`/`android/*` в файле нет (проверено grep; окончательное подтверждение — хостовая сборка теста в T-8).
- **Инвентаризация клиентов порта 8080** (T-8, grep, зафиксирована в `progress.md`): внутренние клиенты — спотер (`main.cpp:1489`, `127.0.0.1`), `spotify_music.cpp:23` (redirect `127.0.0.1:8080`), web_ui (относительные URL), лаунчер (`127.0.0.1:8080` в `MarketInstaller`, `MiscRepairDialogHelper`, `YandexMusic*`, `StationCapabilities`, `SetupWizardActivity` и др.), `media_receivers` (проверить). Подтверждается, что ни один не использует LAN-IP; `YandexMusicServer.PORT=18080` — отдельный порт лаунчера. README: веб-интерфейс только локальный.

### 7. Секреты (AC-6)

- **`security/secrets_store.{hpp,cpp}`:**
  - `struct Secrets { gemini_api_key, mqtt_password, ha_token }`;
  - `load(path) -> {ok, corrupt}`;
  - `save_atomic(path)` — единый примитив, которым пишутся и `secrets.json`, и `config.json` (без зависимости от `station_helpers.cpp`).
- **Примитив `save_atomic`:**
  - каталог открывается `O_DIRECTORY|O_NOFOLLOW` и проверяется `fstat` (не симлинк; владелец не root исправляется `fchown`/`fchmod`, см. «Владение каталогом»);
  - имя временного файла случайное, при `EEXIST` повтор с новым именем;
  - `openat` с `O_CREAT|O_EXCL|O_NOFOLLOW`, режим 0600;
  - `fsync` файла, `renameat`, `fsync` каталога.
- **`audit.log`** открывается `O_APPEND|O_CREAT|O_NOFOLLOW`, режим 0600.
- **Владение каталогом (M-2).** `save_atomic` и инициализация каталога: если `/data/local/openstation` НЕ симлинк, но принадлежит не-root uid или имеет неверный режим, root-демон делает `fchown(0,0)` + `fchmod(0711)` на открытом дескрипторе и продолжает; отказ — только если каталог симлинк или исправление не удалось. Существующие `config.json` и файлы секретов получают `fchmod 0600` и владельца root. Тесты: каталог с uid 2000 → миграция проходит; каталог-симлинк → отказ; инжектированный сбой `fchown` → отказ. T-2b записывает фактические владельца и режим в эмуляторе.
- **Каталог** `/data/local/openstation` создаётся `mkdir` с режимом 0711 до любой записи секрета (а не `chmod` в конце). Защита секретов — права файлов 0600 (`secrets.json`, `config.json`, `audit.log`, `clients`); каталог только закрывает листинг. Решение изменено с 0700 на 0711: 0700 рискует сломать `pm install`/чтение APK из `pending_apks/`, `ota_tmp/` и shell-доступ; в спецификации AC-6 обновлён (запись в `## Change log`).
- **`DaemonConfig`.**
  - Поля секретов в памяти остаются: потребители (`assistant_manager.cpp:422,1654`, `mqtt_client.cpp:77,159,167`, HA `main.cpp:5505-5520`) не меняются.
  - Семантика API конфига: `to_json()` — БЕЗ секретов, используется для сохранения и статуса (маскирование в `build_status_json` остаётся); `load()` подмешивает секреты из `secrets.json` в память; `to_json_with_secrets()` — только для экспорта при миграции и, при необходимости, отката (основной путь отката — слияние в `rollback.ps1`). Тест проверяет, что ответы `/api/status` и `/api/config` не содержат канареек.
  - Явные флаги очистки `mqtt.clearPassword` и `assistant.clearGeminiApiKey` — по образцу существующего `homeAssistant.clearToken` (`config.cpp:746`), потому что пустое значение означает «не передано» (`config.cpp:662`, `:704`).
  - `config.cpp` и `secrets_store.cpp` не зависят от `station_helpers.cpp` (иначе `assistant_personality_config_test` потянет весь `station_helpers` и его зависимости).
- **Таблица состояний миграции** (`secrets.json` × `config.json`):

| `secrets.json` | `config.json` | Действие |
|---|---|---|
| valid | с секретами (например, после даунгрейда) | `secrets.json` главный; legacy-значения игнорируются и удаляются из `config.json` |
| absent | с секретами | импорт в `secrets.json`, затем сохранение `config.json` без секретов |
| corrupt | с секретами | повреждённый файл переименовывается в `secrets.json.corrupt` (0600, хранится не более одного), импорт из `config.json`, сохранение; аудит `secrets_corrupt` |
| corrupt | без секретов | переименование, старт без секретов, аудит, `/api/status` показывает «ключи не заданы» |
| absent | без секретов | ничего не делается |

- **Порядок записи при импорте:** `secrets.json` (`save_atomic`) → `config.json` без секретов (`save_atomic`) → удаление `config.json.tmp` и `*.tmp.*`. Сбой после любого шага (secrets записан / config записан / fsync каталога) даёт на следующей загрузке согласованное состояние без потери секретов — **тест с инъекцией сбоя после каждого шага**.
- **Минимальный `security/{secrets_store,audit_log}.{hpp,cpp}`** создаётся в T-5 (нужен для линковки `config.cpp`), полная логика — T-9. `append(event, fields)` в `/data/local/openstation/audit.log`: JSON Lines, режим 0600, с экранированием. В M0 события `secrets_corrupt`, `rc_local_migration_failed`, `rc_local_migration_skipped`, `vendor_left_rw`, события завершения сторожа (M-1). Остальной аудит — M2b.
- **Привязка к назначению.** Чистая функция `apply_secret_bindings(const DaemonConfig& before, DaemonConfig& after, const json::Value& incoming)` в `config.cpp`.
  - `before` — копия `cfg`, взятая под `cfg_mu` **до** `from_json`; привязка применяется под той же блокировкой до `apply_hw_config`.
  - Сравниваются нормализованные значения: `trim`, хост в нижнем регистре, завершающая точка отброшена, порт по умолчанию подставлен (1883 для MQTT).
  - Для поля секрета различаются «отсутствует / пусто / то же значение»: отсутствует или пусто = не передан (как в `from_json`: `config.cpp:662,704` игнорируют пустые).
  - Правила:
    - смена `mqtt.host`/`mqtt.port` без `mqtt.password` в том же запросе → пароль стирается;
    - смена `homeAssistant.url` без `token` → токен стирается;
    - `assistant.geminiProxyHost` не из встроенного списка без `geminiApiKey` в запросе → ключ стирается (AC-6 «соединение блокируется до повторного ввода ключа»).
  - **Встроенный список прокси** `{"", "smart-auto", "ai-pool.comss.one"}` — одна константа, общая для `config.cpp` и пробы Gemini. Значения взяты из `proxy_selector.cpp`: `""` — прямое подключение (`if (host.empty()) return {}`, `:70`), `smart-auto` (`:82`, `:125`), `ai-pool.comss.one` (запасной хост, `:125`). Списка как константы в `proxy_selector.cpp` нет — значения выведены из ветвлений.
  - **Инвентаризация мест записи** `mqtt.host/port`, `homeAssistant.url`, `assistant.geminiProxyHost` (grep по присваиваниям и вызовам `from_json`: единственный вызов, меняющий эти поля, — `main.cpp:4027`):
    - `POST /api/config` (`main.cpp:4016-4040`): `from_json` на `:4027`, привязка — до `apply_hw_config` (`:4036`) под теми же блокировками; порядок `config_apply_mu` (`:4021`) → `cfg_mu` сохраняется;
    - `POST /api/assistant/test` (`main.cpp:4590-4609`): проба берёт `geminiProxyHost` из тела и сохранённый ключ — правило `proxy_requires_key`;
    - **не** места привязки: `main.cpp:5435` (`POST /api/alarms`, `from_json` только с патчем `alarms`); `main.cpp:314-315` (миграция `ai-pool.comss.one` → `smart-auto`, не пользовательская смена, исключается явно); `config.cpp:664,701-702,745` (разбор внутри `from_json`).
    - **Каждое место проходит через привязку, по одному тесту на место.**
  - **Принятый риск.** Существующие установки с пользовательским не встроенным `geminiProxyHost` сохраняют ключ и прокси (прошлый выбор пользователя): привязка действует только на изменения после миграции.
- **Проба Gemini** (`main.cpp:4590-4609`). Если в теле есть `geminiProxyHost` не из встроенного списка, а `geminiApiKey` в теле нет, сохранённый ключ не используется: ответ `400 {"error":"proxy_requires_key"}`.
- **Канарейки.** `daemon/tests/vectors/canaries.json` (ключ Gemini, пароль MQTT, токен HA, тело `POST /api/config`). Тест `canary_logs_test` прогоняет загрузку, сохранение, миграцию и привязку с канареечными значениями, перехватывает sink `Logger` и файлы и проверяет, что ни одного значения нет.
- **Даунгрейд и откат.** `scripts/rollback.ps1` перед восстановлением стока сливает `secrets.json` обратно в `config.json` (от root). README предупреждает: даунгрейд демона ниже этой версии без `rollback.ps1` оставляет старый демон без ключей. `rollback.ps1` входит в затронутые файлы и проверяется тестом шаблонов/allowlist.
- **Тесты и линковка** (каждый тест = перечисленные `.cpp`; `utils/logger.hpp`, `utils/json_min.hpp` — заголовки, без `.cpp`):
  - `secrets_store_test` = `security/secrets_store.cpp`;
  - `audit_log_test` = `security/audit_log.cpp`;
  - `config_defaults_test` = `config.cpp` + `security/secrets_store.cpp` + `security/audit_log.cpp`;
  - `secret_binding_test`, `upgrade_detection_test`, `canary_logs_test` = `config.cpp` + `security/secrets_store.cpp` + `security/audit_log.cpp`;
  - `assistant_personality_config_test` = обновляется: `config.cpp` + `security/secrets_store.cpp` + `security/audit_log.cpp`;
  - `adb_policy_test`, `mdns_services_test`, `build_flags_test` = header-only (`OPENSTATION_HEADER_ONLY_TESTS`);
  - `tool_declarations_test` = `assistant/tool_declarations.cpp` + `config.cpp` + `security/…` (если `AssistantConfig` лежит в `config.hpp`); эталоны — `daemon/tests/vectors/setup_json/*.json`;
  - `http_bind_test` = `web/http_ws_server.cpp` + сгенерированный `web_assets.hpp` (зависимость от `web_assets_gen`, include `${CMAKE_CURRENT_BINARY_DIR}/generated`; см. §6);
  - `ssrf_guard_test` = `net/ssrf_guard.cpp` + `net/http_client.cpp` (+ `mbedtls mbedx509 mbedcrypto Threads::Threads`, как `plugin_manager_test`);
  - `rc_local_migration_test` = `system/rc_local_migration.cpp` + `security/audit_log.cpp` (без `station_helpers.cpp`; `OPENSTATION_VENDOR_ROOT` — define только этой цели).
  - Изменение `write_text_file_atomic(mode)` в `station_helpers` **отменено**: у `secrets_store` собственный примитив (минимальный diff); `station_helpers.{hpp,cpp}` в M0 не меняются.

### 8. OTA (AC-7)

- **Дефолт.** `config.hpp:160` `repo="v1rus-dev/OPENSTATION"`, фолбэки `config.cpp:104,118`.
- **Миграция** `ota_repo_fork_v1`: `Olegu621/OPENSTATION` → `v1rus-dev/OPENSTATION`, иначе без изменений.
- **Статус.** `/api/status` → `ota.repoTrusted` (`repo ∈ {"v1rus-dev/OPENSTATION"}`) и предупреждение в лог при старте, если `false`. Поле `/info` появится в M1 (AC-17).

### 9. Уведомление после обновления (AC-8)

**Демон (T-12a).**
- `/api/status.upgradeNotice = {pending: is_upgrade_this_boot && !ui.security_notice_shown}`. `POST /api/config {"ui":{"securityNoticeShown":true}}` — обычный путь конфига.
- **LED.** Один раз при `is_upgrade`: замок 5 с через `framebuffer_hw.trigger_task_icon(…, custom_pixels)` с пиксель-маской замка в `hw/led_glyphs_m0.hpp`. Полный набор пиктограмм `led_glyphs.hpp` — M2a.
- **Голос (если нет ТВ).**
  - `audio_engine` получает `play_wav_asset(path)`, проигрывание через существующий путь `play_pcm`.
  - Если файла `/system/openstation/phrases/web_remote_disabled.wav` или `/data/local/openstation/phrases/…` нет, событие только логируется (`phrase_missing`).
  - Наличие ТВ определяется по HDMI HPD из `hdmi_route_worker`. Если ТВ нет, после LED-замка проигрывается фраза.
  - Подсказка «Перезагрузите станцию для применения настроек безопасности» (§5a) показывается тем же каналом, если ADB был включён.
  - Сам сэмпл — prerequisite (лицензия), `SAMPLES-1`.

**Лаунчер (T-12b).**
- Новый `SecurityNoticeController.kt`. В `MainActivity.onResume` (`:498`) читает `/api/status.upgradeNotice.pending` и показывает модальный диалог с текстом AC-8: «Понятно», без автозакрытия, крупный шрифт, фокус на кнопке. После нажатия — `POST /api/config` с `securityNoticeShown=true`.
- Пункт настроек «О безопасности» в разделе «Станция» с тем же текстом.
- **Баннер остаточного ADB TCP.** При `/api/status.security.adbTcpResidual=true` (§5a) постоянный баннер «Сетевая отладка ещё не отключена — перезагрузите станцию».
- **Переключатель «Отладка по сети (ADB)»** (Настройки → Станция) с диалогом подтверждения (фокус по умолчанию на «Отмена»); вызывает `POST /api/system/wifi_adb`. Это путь восстановления для станции без доступа к ПК. Показывает текущее состояние из `/api/status`.

**Закрытие AC-8 для станций без ТВ остаётся ОТКРЫТЫМ для `closed-emulator` до `SAMPLES-1`** (см. Verification).

### 10. Лаунчер без веб-пульта в LAN (AC-41a)

- **Удаляются QR и подписи веб-пульта:**
  - `MainActivity.kt:1886-1958` (блок «Веб-пульт»), `:3258-3274` (`ip:8080` в шапке — остаётся только IP), `:252`, `:337`;
  - `SetupWizardActivity.kt:58-90`, `:204`, `:1665-1669`, `:1782`, `:1912-1981` (QR), тексты `:639`, `:710`;
  - `YandexMusicActivity.kt`: QR Spotify `:354-360`, панель «Быстрая отправка токена с телефона» `:1025-1064`, `:1048`, `:1466` (текст диалога), `:1746-1755`, toast `:347`.
- **Удаляются** `SetupAddress.webUrl`/`wizardUrl` и тест `SetupAddressTest`. `LocalNetworkAddress.find()` остаётся: IP в шапке.
- **Новые строки** в `res/values/strings.xml`:
  - `remote_moved_to_app` = «Часть настроек доступна здесь, остальные появятся в приложении OpenStation»;
  - `setup_skip_later` = «Настроить позже: Настройки → Ассистент»;
  - `setup_skip_consequence` = «Без ключа ассистент не будет отвечать».
- **Мастер.** У шагов «Ключ Gemini» и «Яндекс Музыка» есть кнопка «Пропустить» с этими строками.
- **Проверка в CI.** `scripts/tests/test_launcher_no_lan_remote.py` ищет по `launcher/app/src/main`:
  - `:8080` в строках, где нет `127.0.0.1:8080`;
  - `station-max.local`;
  - `webUrl(`, `wizardUrl(`;
  - использование `QrGenerator` (сам файл может остаться, если не используется — тогда удаляется).

  Ожидается 0 совпадений. Регэксп спецификации (`getLocalIp\w*\(\)`) адаптирован к фактическим именам (`detectLocalIp`, `webUrl`), формальное правило AC-41a сохранено.

### 11. CI и release-проверки

- **Что идёт в CI (ubuntu):** Python-тесты (`scripts/tests`, `tools/api_baseline/tests`), ctest с новыми тестами, проверка `strings` по артефакту NDK. **Что только локально:** проверки PowerShell-скриптов (Parser, запуск `deploy.ps1`/`rollback.ps1`) — CI на ubuntu их не выполняет.
- **`.github/workflows/ci.yml`:**
  - `python3 -m unittest discover -s scripts/tests -t . -p "test_*.py"` и `-s tools/api_baseline/tests -t .` (в каталогах тестов добавляются `__init__.py`: `scripts/tests/__init__.py`, `tools/__init__.py`, `tools/api_baseline/__init__.py`, `tools/api_baseline/tests/__init__.py`; каталоги `scripts/tests` и `tools` сейчас не существуют);
  - в job `daemon-ndk-build`: собранный бинарь не запускается (arm64), проверка через `strings`.
- **Проверка маркера в бинаре** (CI и release-скрипты): `strings` находит `OPENSTATION_BUILD_FLAGS=SIM:0;SHELL:0;ANON:0;SAS:<n>` с ожидаемыми значениями и **не** находит строк `shell_exec`, `adb_exec`, `полный ADB и root-доступ`, `root-доступ`. Проверка наличия `OPENSTATION_SIM` через `strings` не используется (макрос не обязан попадать в бинарь); состояние SIM определяется маркером.
- **Тестовый корень vendor.** `OPENSTATION_VENDOR_ROOT` — compile-time define только тестовой цели `rc_local_migration_test`; `openstationd` использует жёстко прописанный `"/vendor"`. CI и release-скрипты проверяют `strings` по release-бинарю: тестового корня (маркер `openstation-test-vendor`) в нём нет.
- **Если проверка не может выполниться** (нет `strings`, нет бинаря), release-скрипт ПАДАЕТ, а не пропускает молча.
- **`scripts/build_firmware.ps1`, `build_service_images.ps1`:** после сборки запуск `--list-build-flags` и `--list-tools` на станции или в эмуляторе, если доступен, и в любом случае проверка `strings`. Fail-fast, если `SIM:1`, `SHELL:1` или найдена запрещённая строка.

## Affected Modules & Files

| Path | Change | Note |
|---|---|---|
| `tools/api_baseline/{extract_routes,capture,replay,normalize_lib}.py`, `tools/api_baseline/tests/test_*.py`, `__init__.py` | New | Baseline, replay, извлечение маршрутов |
| `docs/api/legacy-routes.md` | New | Таблица маршрутов (scope-колонки — M1) |
| `daemon/tests/contract/{baseline/*,normalize.json,perf-baseline.json,m0-deltas.json}` | New | AC-1 |
| `daemon/tests/vectors/canaries.json` | New | AC-6 |
| `daemon/CMakeLists.txt` | Modified | Опции `OPENSTATION_SIM`, `OPENSTATION_DEV_AGENT_SHELL`; новые исходники и тесты; генерация `web_assets.hpp` и `rc_local_block.inc` в общей части (`if(ANDROID OR OPENSTATION_BUILD_TESTS)`) |
| `daemon/src/build_flags.hpp` | New | Маркер флагов сборки |
| `daemon/src/main.cpp` | Modified | CLI-пробы; удаление `:330-337`; порядок миграций; привязка секретов в `/api/config` и `:5435`; проба Gemini; `bind` loopback; маркер ADB; `upgradeNotice`; `ota.repoTrusted`; `#ifdef` для `shell_exec`/`adb_exec`; миграция `rc_local` |
| `daemon/src/assistant/assistant_manager.cpp` | Modified | `#ifdef`, промпт; вызов `build_tool_declarations` |
| `daemon/src/assistant/tool_declarations.{hpp,cpp}` | New | Дословный перенос деклараций |
| `daemon/src/config.{hpp,cpp}` | Modified | `security`, `ui`, дефолты, миграции, `is_upgrade`, `apply_secret_bindings`, общий список прокси, сохранение без секретов |
| `daemon/src/security/{secrets_store,audit_log}.{hpp,cpp}` | New | §7 |
| `daemon/src/net/adb_policy.hpp` | New | §5 |
| `daemon/src/net/adb_manager.cpp` | Modified | Очистка при старте, один маркер, удаление `wifi_adb_disabled`, гейт путей включения |
| `daemon/src/net/mdns_services.hpp`, `daemon/src/net/mdns_responder.cpp` | New / Modified | Удаление `_http._tcp`, условные `_wyoming`/`_adb` |
| `daemon/src/web/http_ws_server.{hpp,cpp}` | Modified | `bind_ipv4`, host/origin-проверка (T-8) |
| `daemon/src/hw/hardvol_policy.cpp` | Modified | sim-проверка под `#if OPENSTATION_SIM` (новый код по патчу-справке) |
| `daemon/src/hw/led_glyphs_m0.hpp`, `daemon/src/hw/audio_engine.{hpp,cpp}` | New / Modified | Замок, `play_wav_asset` |
| `scripts/templates/rc_local_block.sh`, `daemon/tools/embed_text.py` | New | Единый шаблон блока `rc_local` и генератор `generated/rc_local_block.inc` (не хранится в репозитории) |
| `daemon/src/system/rc_local_migration.{hpp,cpp}` | New | §5a |
| `daemon/src/net/ssrf_guard.{hpp,cpp}`, `daemon/src/net/http_client.{hpp,cpp}`, `daemon/src/net/web_tools.cpp` | New / Modified | SSRF-guard (T-4b) |
| `daemon/tests/vectors/setup_json/*.json` (+ `plugin_tools.fixture.json`) | New | Эталоны setup-JSON до правок (T-3) |
| `daemon/src/assistant/assistant_manager.{hpp,cpp}` | Modified | `debug_setup_json` (проба, T-3) |
| `tools/api_baseline/{capture,replay}.py` | Modified (T-8) | Явный `Host: 127.0.0.1:8080` |
| `daemon/tests/{config_defaults_test,secrets_store_test,secret_binding_test,adb_policy_test,audit_log_test,canary_logs_test,tool_declarations_test,ssrf_guard_test,build_flags_test,upgrade_detection_test,mdns_services_test,http_bind_test,rc_local_migration_test}.cpp` | New | Unit-тесты |
| `daemon/tests/assistant_personality_config_test.cpp` (+ линковка в CMake) | Modified | Новые зависимости `config.cpp` |
| `scripts/deploy.ps1`, `scripts/build_service_images.ps1`, `scripts/build_firmware.ps1`, `scripts/rollback.ps1`, `FLASH_OPENSTATION.bat` | Modified | §5 (шаблон, `config.json` 0600), §7, §11 |
| `scripts/tests/{__init__.py,test_rc_local_templates,test_adb_tcp_inventory,test_launcher_no_lan_remote}.py`, `scripts/tests/adb_tcp_allowlist.txt` | New | CI-проверки |
| `launcher/.../{MainActivity,SetupWizardActivity,YandexMusicActivity,SetupAddress,AssistantPersonalities}.kt`, `res/values/strings.xml` | Modified | §3, §10 |
| `launcher/.../SecurityNoticeController.kt` (+ `SecurityNoticePolicy`), переключатель ADB, `launcher/src/test/.../SecurityNoticePolicyTest.kt` | New | §9 |
| `launcher/src/test/.../SetupAddressTest.kt` | Deleted | Функции удалены |
| `README.md`, `daemon/web_ui/index.html`, `docs/capabilities/02-api-reference.md`, `docs/capabilities/04-mobile-app-implications.md` | Modified | AC-8, актуализация, пути восстановления |
| `docs/specs/2026-11-30-platform-foundation-secure-api.md` | Modified | AC-6: каталог 0711; `## Change log` |
| `.github/workflows/ci.yml` | Modified | §11 |

(`daemon/src/system/station_helpers.{hpp,cpp}` не меняются.)

## Decisions Made

| Decision | Rationale | Alternatives rejected |
|---|---|---|
| Поля секретов остаются в `DaemonConfig` в памяти, меняется только сериализация | Минимальный diff: потребители (Gemini, MQTT, HA) не трогаются | Отдельный объект `Secrets` у всех потребителей — переписывание многих мест без пользы для AC |
| Миграции через `security.migrations` в конфиге, а не файлы-маркеры | Спецификация (AC-3) требует id в конфиге; конфиг переносится миграцией секретов атомарно | Новые маркер-файлы: расходятся с AC-3 |
| Признак обновления — `loaded_cfg` ИЛИ `secrets.json` ИЛИ legacy-маркер `.last_booted_fw_ver` + `ui.lastRunVersion` | Архитектурное ревью спецификации, цикл 3 (Issue E); ревизия 2026-11-30 (red-team): повреждённый `config.json` на живой станции не должен выглядеть свежей установкой. Маркер читается до своей записи (`main.cpp:339-343`), на свежей установке его нет | Только `loaded_cfg`: повреждённый конфиг пропускает миграции безопасности |
| Смена прокси Gemini стирает ключ | AC-6: «соединение блокируется до повторного ввода ключа». Стирание даёт тот же эффект проще и единообразно с MQTT и HA | Флаг «ключ привязан к прокси» — новое состояние без пользы |
| `--list-tools` через вынос `build_tool_declarations` дословным переносом | `build_setup_json` — метод с колбэками; свободная функция тестируется на хосте; `git diff --color-moved` доказывает отсутствие правок | Временный `AssistantManager` в пробе: тянет `audio`/`hw` в CLI-путь |
| LED-замок в M0 через существующий `trigger_task_icon(custom_pixels)` | Полный `ModalOverlay` и пиктограммы — M2a; в M0 нужен один кадр | Делать `ModalOverlay` в M0 — расширение объёма |
| `deploy.ps1 -KeepWifiAdb` для режима установки по Wi-Fi | Иначе повторная установка по Wi-Fi после M0 невозможна; включение осознанное и только для режима [2] | Оставить ADB TCP включённым по умолчанию: нарушает AC-4 |
| Регэксп AC-41a адаптирован к фактическим именам функций | `getLocalIp` в коде нет (`detectLocalIp`, `webUrl`); намерение AC — 0 LAN-ссылок | Буквальный регэксп спецификации — ложное «зелёное» |
| Колонки `scope`/`step_up` в `legacy-routes.md` заполняются в плане M1 | В M0 они ни на что не влияют; им нужен ревью security-expert (prerequisite M1) | Заполнять сейчас — двойная работа и ревью без потребителя |
| Каталог `/data/local/openstation` — 0711, файлы секретов — 0600 | 0700 рискует сломать `pm install`/чтение APK и shell-доступ; защита — права файлов; решение по ревью (security-expert), спека обновлена | 0700: риск поломки установки APK; без проверки в M0 недопустим |
| Один положительный маркер `adb_tcp_enabled`, legacy `wifi_adb_disabled` удаляется | Два маркера противоречивы; маркер — чистая функция `wifi_adb_enabled` | Оставить оба: рассинхронизация и скрытое включение |
| Миграция `rc_local` из демона; старый сторож завершается по pid сразу после замены файла, при неудаче — `adbTcpResidual` и баннер | Иначе старый сторож возвращает 5555 на обновлённых станциях; окно «до перезагрузки» без видимого сигнала неприемлемо (red-team M-1). По pid, а не по группе: демон запускается `rc_local` без `--daemon` и делит группу со сторожем | Только очистка свойств и ожидание перезагрузки; `kill(-pgid)` убил бы демона |
| Один шаблон `scripts/templates/rc_local_block.sh`; демон встраивает его при сборке | Сегодня два расходящихся блока (`deploy.ps1`, `build_service_images.ps1`); сгенерированный заголовок не может разойтись с шаблоном | Две копии + тест сравнения; рукописный `rc_local_block.inc` |
| Миграция `rc_local` — генерируемый shell-скрипт через `run_shell_with_timeout` с инжектируемым раннером | Образец `hardvol_policy.cpp:252-310`; `station_helpers.cpp` не подключается к тесту | Прямые `mount(2)`/`rename(2)` из C++: другая семантика `restorecon`/remount, нет образца |
| `OPENSTATION_VENDOR_ROOT` — только compile-time define тестовой цели | Релизный бинарь не читает env и не содержит тестового корня; проверяется `strings` (T-14) | Env-переменная: подмена корня на станции |
| host/origin-проверка loopback — в M0 (T-8) | Закрывает CSRF/DNS-rebinding через страницу, открытую ассистентом на самой станции; M1 нужна позже | Ждать M1: окно до M1 |
| Эталоны setup-JSON снимаются в эмуляторе пробой `--dump-setup-json` (T-3, шаг 0) | Хостовой гарнесс `AssistantManager` невозможен; проба безвредна и остаётся | Временный патч без коммита: эталоны невоспроизводимы |
| SSRF-guard — отдельная задача T-4b; opt-in поле в `HttpClientRequest` | Плагины/погода/поиск используют тот же `http_perform`; закрытие через общий путь сломало бы их | Глобальный запрет loopback в `http_client`: ломает плагины |
| Sim-патч переписывается, а не применяется | Патч не закоммичен и не в ветке; новый код под `#if OPENSTATION_SIM` проверяется ревью | Коммитить patch как есть: незакоммиченная правка без ревью |
| Release-проверка — по маркеру `OPENSTATION_BUILD_FLAGS` и запрещённым строкам | Макрос `OPENSTATION_SIM` в бинарь не попадает, `strings` его не найдёт | Проверка `strings` на `OPENSTATION_SIM` — ложные срабатывания/пропуски |
| Complexity 9 | Root-демон, секреты, миграция данных, сетевая поверхность, правка `/vendor` | — |

## Risks & Mitigations

| Risk | Severity | Mitigation |
|---|---|---|
| Режим каталога 0711 не проверен на устройстве: `pm install` APK из `pending_apks`/`ota_tmp`, доступ shell-uid | major | T-2b: эмуляторный spike (установка APK как делает демон, доступ скриптов); в HW-4 — проверка на устройстве. Если ломается и при 0711 — эскалация |
| Старый сторож `rc_local` на существующих установках возвращает 5555 | critical | Миграция `rc_local_adb_gate_v1` (§5a); очистка свойств в 30 с и 60 с; полный эффект после одной перезагрузки; остаточное окно задокументировано |
| Миграция `rc_local` ломает автозапуск | major | Бэкап `rc_local.sh.openstation.bak`, `sh -n`, атомарный rename, `chown/chmod/restorecon` до rename, откат при сбое, ≤ 3 попыток; сломанный `rc_local` не мешает загрузке Android; HW-4 |
| `sh -n` в CI — bash/dash, а не mksh устройства | major | Хостовой `sh -n` не доказывает синтаксис для mksh; закрывается только HW-4 |
| `/vendor` остаётся `rw` после сбоя ремонта | major | ≤ 3 повтора `ro`; иначе аудит `vendor_left_rw` и `/api/status.security.vendorRw=true`; HW-4: `/vendor` снова `ro` |
| Завершение старого сторожа убирает лишнее (USB-гаджет-страж; верхнеуровневая оболочка `rc_local`) | major | Завершаются только дочерние подоболочки по точному cmdline, верхнеуровневая оболочка и демон не трогаются; HW-4: USB ADB доступен, форма cmdline, init не перезапускает сервис; при любой неудаче — `adbTcpResidual` + баннер |
| Старый сторож не завершён (неудача) | major | Видимый флаг `adbTcpResidual`, баннер в лаунчере (T-12b), аудит; закрытие гарантируется после перезагрузки |
| host/origin-проверка ломает спотер (`Host: 127.0.0.1` без порта, HTTP/1.0) или dev-инструменты через `adb forward` | major | Для HTTP/1.0 допустим голый `127.0.0.1`/`localhost`; `capture.py`/`replay.py` шлют `Host: 127.0.0.1:8080`; тесты T-8 |
| Каталог `/data/local/openstation` принадлежит не root | major | `fchown(0,0)` + `fchmod(0711)` на дескрипторе; отказ только при симлинке или неудаче; тесты T-9 |
| Миграция секретов теряет данные при сбое питания | major | Единый `save_atomic`, порядок записи, таблица состояний, тест с инъекцией сбоя после каждого шага |
| Рефакторинг `build_setup_json` меняет setup-JSON для Gemini | major | Дословный перенос (`git diff --color-moved=plain`), эталоны setup-JSON до правки для 4 конфигураций |
| Отключение ADB TCP ломает существующую установку по Wi-Fi и отладку | major | `-KeepWifiAdb`, README, переключатель в лаунчере; ADB по USB не затрагивается |
| **Loopback — не граница доверия**: до M3 любое приложение на станции может вызывать API на `127.0.0.1:8080` с root-последствиями, включая повторное включение ADB через `/api/system/wifi_adb`; LLM-доступ через `http_request`/`fetch_url` закрыт SSRF-guard (T-4) | major (принято для локальных приложений) | M0 закрывает только LAN-поверхность; полное решение — M1–M3 (токены, scope); записано в README |
| Станция без ТВ и без ADB не имеет пути конфигурации до приложения (M2a) | major (принято) | Решение пользователя; отдельный релиз M0 только с переключателем ADB в лаунчере и после HW-4; пути восстановления в README (ТВ-переключатель, USB ADB, повторный деплой с `-KeepWifiAdb`) |
| Доступность USB ADB на Station Max не подтверждена | major | Пункт чек-листа HW-4; в README формулировка «если доступен» |
| Существующие установки с пользовательским не встроенным `geminiProxyHost` сохраняют ключ и прокси | minor (принято) | Привязка работает на изменения после миграции; прошлый выбор пользователя не ломается; записано в README |
| Даунгрейд демона без `rollback.ps1` оставляет старый демон без ключей | minor | `rollback.ps1` сливает `secrets.json` в `config.json`; предупреждение в README |
| Удаление `_http._tcp` ломает обнаружение станции сторонними клиентами | minor | Принятое изменение спецификации (AC-5); упомянуто в README |
| Шум в baseline (погода, время) даёт ложные расхождения | minor | `normalize.json`, двойной захват подряд; нестабильные маршруты явно помечаются `baseline: no (unstable: …)` |
| Эмулятор не выполняет `rc_local` | minor | AC-4 в эмуляторе — через политику демона и тест шаблонов; миграция — unit-тест с фиктивным vendor; на станции — HW-4 |
| Нет сэмпла фразы для станции без ТВ | minor | Проигрывание вызывается и логируется; разборчивость — `SAMPLES-1` |

## Verification & Sources

| Source of truth | Type | Status | Sufficient for verification? |
|---|---|---|---|
| `docs/specs/2026-11-30-platform-foundation-secure-api.md` (AC-1…AC-8, AC-41a) | spec | present | yes — у каждого AC проверяемый критерий |
| `daemon/tests/contract/baseline/*`, `perf-baseline.json` | before-state baseline | to-capture-before-impl (T-2, первая правка кода — только после коммита baseline) | yes — replay с `normalize.json` + `m0-deltas.json` доказывает, что поведение изменилось только как задано AC |
| `docs/api/legacy-routes.md` + `extract_routes.py` | requirements (inventory) | to-capture-before-impl (T-1) | yes для M0 (список маршрутов и baseline-флаги) |
| Результаты spike режима каталога (T-2b, `progress.md`) | empirical | to-capture-before-impl (T-2b) | yes для эмулятора; устройство — HW-4 |
| HW-4 (чек-лист на установленной станции) | hardware check | absent (нужна станция с root) | no — закрывает только `closed-hw` M0; до него M0 закрывается как `closed-emulator`, выпуск запрещён |

**Эффект T-7b на реальных станциях проверяется ТОЛЬКО HW-4; публикация (выпуск) без HW-4 запрещена.**

**HW-4 чек-лист:** ADB 5555 выключен после старта и после перезагрузки; миграция `rc_local` на станции со старым сторожем + перезагрузка; бэкап `rc_local.sh.openstation.bak` на месте; старый сторож `rc_local` завершён без перезагрузки (и USB ADB при этом доступен); `/vendor` перемонтирован `ro`; фактическая форма cmdline `rc_local` (`/proc/<pid>/cmdline`); `pm install` из `pending_apks`/`ota_tmp` при каталоге 0711 и OTA APK; доступность USB ADB на Station Max; корректное определение HDMI HPD (ТВ есть/нет); переключатель «Отладка по сети (ADB)» работает.

**AC-8 для станций без ТВ:** остаётся ОТКРЫТЫМ для `closed-emulator` до `SAMPLES-1` (проверяется только «вызов проигрывания и лог `phrase_missing`», разборчивость фразы — после сэмпла). Наличие ТВ — по HDMI HPD из `hdmi_route_worker`.

**Complexity score (1–10):** 9 — band: critical (9–10).

**Testing strategy:** L0 (host build, NDK x86_64 и arm64), L1 (компиляция с `-Wall -Wextra`, Android lint, ревью через `/finalize`), L2:
- **unit (ctest, ASan/UBSan):** `config_defaults_test`, `upgrade_detection_test`, `secrets_store_test`, `secret_binding_test`, `adb_policy_test`, `audit_log_test`, `canary_logs_test`, `tool_declarations_test`, `build_flags_test`, `mdns_services_test`, `http_bind_test`, `rc_local_migration_test`; обновлённый `assistant_personality_config_test`;
- **Python:** шаблоны `rc_local`, инвентаризация 5555, отсутствие LAN-ссылок, `extract_routes`, нормализация;
- **launcher JUnit:** `SecurityNoticePolicyTest`;
- **эмуляторный e2e (скрипт `tools/api_baseline/m0_e2e.sh`):**
  - replay AC-1 с `m0-deltas.json` (файл не меняется в T-13);
  - `ss -ltn` (AC-5);
  - mDNS: нет `_http._tcp`, нет `_wyoming._tcp`/`_adb._tcp` при выключенных флагах;
  - `--list-build-flags`, `--list-tools` (исполнитель инструментов через Gemini-мок не проверяется);
  - свойства ADB после старта со старыми значениями (AC-4);
  - права файлов и каталога (AC-6);
  - сценарии миграций: старый конфиг с `agentMode=true`, `Olegu621`, `wyoming=true`, секреты в `config.json` (AC-3, AC-5, AC-6, AC-7);
  - установка APK из `pending_apks`/OTA после смены прав каталога;
  - perf AC-19-подобная проверка относительно baseline (информативно; формальный AC-19 начинается в M1).

Без пропусков уровней.

## Out of Scope

- Роутер, middleware, шина событий, `/api/v1` — M1.
- TLS, токены, сопряжение, step-up — M2a/M2b.
- **Loopback не граница доверия:** до M3 любое приложение на станции может вызывать API на `127.0.0.1:8080` с root-последствиями, включая повторное включение ADB через `/api/system/wifi_adb`; M0 закрывает только LAN-поверхность.
- Заполнение колонок `scope`/`step_up`/`local token behavior`/`web token behavior` в `legacy-routes.md` — план M1 (с ревью security-expert).
- Полный аудит и редактирование в `Logger` — M2b (AC-33). В M0 только `secrets_corrupt` и события миграции `rc_local`.
- Пиктограммы `led_glyphs.hpp` и `ModalOverlay` — M2a.
- Инструменты плагинов, запуск приложений, `mqtt_publish` у LLM (а `http_request`/`fetch_url` — только к внешним и LAN-адресам) — остаются путями к чувствительным действиям (Phase 2/3 спецификации).
- `media_receivers.cpp:22` (захардкоженный URL релизов Olegu621 для приёмников с SHA-256) — не OTA демона; отдельная задача, если понадобится.
- Wyoming на LAN при ручном включении — остаточный риск спецификации.
- Автоперезагрузка станции (завершение старого сторожа `rc_local` демоном — в scope, T-7b).

## Execution order

Демонные задачи, меняющие `main.cpp`/`config.cpp`/`CMakeLists.txt`, выполняются строго последовательно: T-3 → T-4 → T-4b → T-5 → T-6 → T-8 → T-9 → T-7 → T-7b → T-10 → T-12a. T-7 (скрипты и общий шаблон) идёт после T-9, а T-7b использует полный `audit_log` из T-9. Лаунчерная T-11 выполняется параллельно после T-3; T-12b — после T-11 и T-12a (и T-6). Минимальные `security/{secrets_store,audit_log}` создаются в T-5.

## Assumptions

- ASSUMPTION: `adb_enabled 1` (USB-отладка) в шаблоне `rc_local` применяется безусловно — раньше подавлялась маркером `wifi_adb_disabled`, которого больше нет; USB ADB M0 не затрагивает. Откат: вернуть условие по маркеру. Проверка — HW-4.
- ASSUMPTION: для HTTP/1.0 host-проверка допускает голые `127.0.0.1`/`localhost` без порта (спотер шлёт `Host: 127.0.0.1`, проверено по `daemon/spotter/run_spotter*.sh`); HTTP/1.1 без `Host` → `400 bad_request` по AC-13. Откат: править спотер-скрипты.
- ASSUMPTION: старый сторож завершается по pid (SIGTERM), а не группой процессов: `rc_local` запускает демона без `--daemon`, группа общая. Верхнеуровневая оболочка `rc_local` не трогается. Откат: только очистка свойств и `adbTcpResidual`.
- ASSUMPTION: поведение init при выходе оболочки `rc_local`, фактическая форма cmdline и влияние остановки сторожа на USB-гаджет не проверены (эмулятор `rc_local` не выполняет) — HW-4.

## Open Questions

- [non-blocking] Источник сэмпла фразы и цифр (лицензия) — решение пользователя, нужно до закрытия разборчивости (`SAMPLES-1`). На M0 не блокирует.
- [non-blocking] Доступность USB ADB на Station Max — проверяется в HW-4.
