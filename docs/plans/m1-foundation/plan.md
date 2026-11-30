---
type: plan
slug: m1-foundation
date: 2026-11-30
status: draft
spec: docs/specs/2026-11-30-platform-foundation-secure-api.md
risk_areas: [auth, perf-critical]
review_verdict: PASS   # панель multiexpert-review пропущена по решению владельца; ревью — единый сводный ревьюер (2026-11-30): 1 BLOCK, 2 MAJOR исправлены, см. § Review
review_blockers: []
---

# Plan: M1 — фундамент демона (роутер, единственный писатель, шина, `/api/v1`, OpenAPI, perf, приоритеты аудио)

## Context & Decision

Утверждённая спецификация `docs/specs/2026-11-30-platform-foundation-secure-api.md` (ревизия 4) задаёт веху M1: AC-9…AC-19. Roadmap (`docs/plans/roadmap.md`, этап 1) добавляет к M1 «приоритеты аудиопотоков» — в спецификации это не отдельный AC, а следствие AC-14 («без инверсии приоритетов») и HW-3 (счётчик xrun не растёт); здесь оно оформлено задачей T-13 с проверяемой приёмкой.

M0 закрыт на эмуляторе (`docs/plans/m0-network-lockdown/progress.md`): 8080 только на loopback, host/origin-проверка в `http_ws_server.cpp`, baseline контракта и производительности (`daemon/tests/contract/`), replay с `m0-deltas.json`, e2e `tools/api_baseline/m0_e2e.sh`. M1 опирается на эти артефакты как на источник правды и не ломает их (или явно перечисляет дельты, §9).

Что строить, решено спецификацией. Этот план описывает, как. M2a (TLS :8443, сопряжение, токены, scopes по токенам, WS v1, `DaemonClient`) — вне M1; M1 оставляет для него швы (§8). Ветка — `feature/openstation-platform`; сборки не публикуются до `closed-hw` (Constraints спецификации).

## Technical Approach

Ссылки на код — HEAD ветки (`57b8588`, после M0).

### 1. Исходная точка (инвентаризация)

- Все legacy-маршруты — одна лямбда `ApiHandler` в `http.start(...)`: `daemon/src/main.cpp:4175` … `:5898` (`404 {"error":"unknown endpoint"}`), 88 веток `req.path ==` плюс два префикса (`/api/music/spotify/` `:4219`, `/api/plugins/` `:4457`). Захват `[&]` всех локальных переменных `main()`. Вторая лямбда — команды legacy WS (`:5900-5922`: `key`, `mouse_*`, `mute_toggle`).
- `docs/api/legacy-routes.md` — 97 строк (95 exact + 2 prefix), генерируется `tools/api_baseline/extract_routes.py --markdown` из **рабочего дерева** `main.cpp`; колонки `scope`, `step_up`, `local token behavior`, `web token behavior` = «M1-plan». Тест `tools/api_baseline/tests/test_extract_routes.py:73` сравнивает таблицу с выводом экстрактора по текущему `main.cpp` — после переноса маршрутов в таблицу роутера (T-6) он перестанет находить `req.path ==`, поэтому экстрактор переводится на чтение `a78d326` через `git show` (так AC-9 и сформулирован).
- `HttpWsServer` (`daemon/src/web/http_ws_server.{hpp,cpp}`): поток на соединение (64 слота, `:236-244`), `Connection: close` всегда (`:133` в `write_http_response`). Порядок в `handle_connection`: заголовки → host/origin (M0, `:548-569`) → WS-апгрейд `/ws` (`:571`) → chunked `501` (`:685`) → лимит тела по пути (`:691-701`: 160 МБ `apps/install`, 24 МБ `bootanim/upload`, иначе 2 МБ; `413`) → чтение тела (в файл только для `/api/apps/install`, `:707`; `bootanim/upload` читается в память) → `OPTIONS` `204` (`:780`) → `api_cb_` для `/api/*` → статика веб-UI.
- WS-рассылка: `broadcast_ws_frame` (`http_ws_server.cpp:298`) пишет в сокеты из потока издателя под `send_mu`; PCM (`broadcast_ws_audio`, `:382`) — из capture-потока с `MSG_DONTWAIT` и **аллокацией `std::vector` на каждый кадр** (`:330`). 12 вызовов `http.broadcast_ws_text` в `main.cpp` (`:1126` weather, `:1754` timer, `:1791` alarm, `:2178` assistant, `:4168` log-sink, `:4907/:4919/:4937/:5080` telemetry из обработчиков, `:5945` ota, `:6089` heartbeat telemetry главного цикла) и `broadcast_ws_audio` `:3847`.
- Logger: `utils/logger.hpp:49` `set_sink`, sink вызывается синхронно в потоке, который логирует (в том числе аудио-потоки `hw/audio_engine.cpp`), и сейчас делает `broadcast_ws_text` (`main.cpp:4163-4170`).
- Главный цикл: telemetry раз в ≥ 200 мс при изменении и heartbeat каждые 5 тиков (`main.cpp:6078-6091`); `build_status_json()` вызывается при `ws_client_count() > 0`.
- Потоки: нигде нет `setpriority`/`sched_setscheduler`/имён потоков (`grep` по `daemon/src` пуст). Аудио: `AudioEngine::capture_loop`/`playback_loop` (`hw/audio_engine.cpp:330-331`); xrun захвата обрабатывается (`EPIPE/ESTRPIPE` `:1006-1008`), но не считается.
- Единственный клиент legacy `/ws` — веб-UI (`daemon/web_ui/app.js:2317`, переподключение в `onclose` `:2326`). Лаунчер `/ws` не использует. Ни один клиент демона не шлёт `Authorization` (grep по `launcher/app/src/main`, `daemon/web_ui`, `daemon/spotter`: совпадения только к серверам Яндекса).

### 2. Источник политики маршрутов — один файл, из которого генерируются и документ, и C++

- **`docs/api/legacy-route-policy.json`** (новый, правится вручную, ревью security-expert — prerequisite спецификации): ключ — `route_id`; поля `scope` (`read|control|config|admin|internal|spotter` или `predicate:<имя>`), `step_up` (`no|yes|predicate:<имя>`), `local_token` (`allowed|step-up|403`), `web_token` (`allowed|403-with-message`), `web_message` (путь «Настройки → …» для `403-with-message`), `local_admin` (bool, вход AC-31a), `body_limit`, `body_file` (bool). Значения — по §5 спецификации (scopes, список admin, step-up-инверсия, исключения `local_admin`).
- **`extract_routes.py`** получает `--rev <sha>` (по умолчанию `a78d326`, чтение `git show <rev>:daemon/src/main.cpp` и `spotify_music.cpp`) и подмешивает политику при `--markdown`: колонки «M1-plan» заменяются значениями. Таблица по-прежнему только генерируется. Проверки: каждый `route_id` таблицы есть в политике и наоборот; у каждого `scope` есть значение (default-deny на уровне данных).
- **`tools/api_baseline/gen_route_table.py`** (новый, stdlib) генерирует `generated/legacy_route_table.inc` (CMake custom command по образцу `rc_local_block.inc`/`web_assets.hpp`, не хранится в репозитории): массив `{method, path, kind, route_id, scope, step_up, body_limit, body_file}`. Обработчики в C++ привязываются по `route_id`; таблица сопоставления путей — только из генератора. Так `legacy-routes.md`, политика и C++ не могут разойтись.
- **Предикаты** (`predicate:<имя>`) — код в `daemon/src/api/scope_predicates.{hpp,cpp}` (чистые функции по `HttpRequest` с разобранным телом): `config_keys` (`POST /api/config`: admin-ключи §5 — `ota.*`, `network.*`, `security.*`, `assistant.agentMode`, `assistant.geminiApiKey`, `assistant.geminiProxyHost`, `mqtt.*`, `homeAssistant.*`, `wyoming.enabled` → `admin` + step-up, иначе `config`), `ota_check_repo` (`repo`/`branch` в теле → `admin` + step-up), `receivers_install` (`action=install` → step-up). Полный генератор `tools/config_keys.py` и `config_keys_scope_test` — M2a (AC-29/31a); M1 фиксирует список одной константой, которую M2a будет сверять.

### 3. Роутер и трёхшаговая диспетчеризация (AC-10, AC-12)

- **`daemon/src/api/router.{hpp,cpp}`** (host-собираемый, без зависимостей от `hw/*`):
  - `RouteSpec{route_id, method (или ANY), path, kind exact|prefix, required_scope(req), needs_step_up(req), body_limit, body_file, handler}`. `required_scope` обязателен: регистрация без него → `fatal` при старте (`std::abort` с логом; AC-12, `default_deny_test`). Для `predicate:*` функция берётся из `scope_predicates`.
  - Сопоставление: точный путь, затем самый длинный префикс; метод `ANY` совпадает с любым. **Несовпадение метода на известном пути → тот же legacy-`404 {"error":"unknown endpoint"}`, не `405`** — так сейчас ведёт себя if-цепочка.
  - `Mount{prefix, listener, chain}`: один и тот же объект `RouteSpec` (указатель) монтируется под несколькими префиксами (`/api/...` на loopback; `/api/v1/compat/...` на TLS — в M2a). В M1 `compat` не монтируется: монтирование запрещено, пока `AuthMode` не `tokens` (флаг рантайма) — проверка в `Router::mount`; тест сравнивает указатели при принудительно разрешённом монтировании в тестовой сборке (AC-12).
- **Цепочка middleware** — `daemon/src/api/middleware/{audit,rate_limit_ip,host_check,auth,scope,step_up,rate_limit_token}.{hpp,cpp}`, порядок по §2 спецификации. Шаг 1 (после заголовков): `audit`-обёртка → `rate_limit_ip` → `host_check` (только loopback) → `auth` → `scope` (грубо: по `RouteSpec`, без тела). Шаг 2: чтение тела (≤ `body_limit`; для `body_file` — не читается). Шаг 3: `scope` (тонко, предикат по телу) → `needs_step_up` → `rate_limit_token` → `step_up` → handler.
- **Порты** (в `daemon/src/core/ports.hpp`, новый; в M1 только то, что нужно M1): `IClock`, `IPropertyStore` (`ro.serialno` для `/info`), `IAuthenticator` (`authenticate(req) -> AuthContext{kind: anonymous|anonymous_local|token, scopes, client_id}`), `IStepUpGate` (`check(ctx, req) -> allow|428(confirmId,expires)|403`), `IAuditSink`, `IRateLimiter`. Порты `IFeedback`, `IInputEvents`, `IRandom` — M2a.
- **Продакшн-реализации M1 (швы для M2a, §8):**
  - `auth`: `NoTokenAuthenticator` — нет заголовка `Authorization` → `anonymous_local` только при `OPENSTATION_ALLOW_ANON_LOOPBACK=1` **и** legacy-маршруте **и** loopback-слушателе **и** `security.legacyLoopbackAuth == "off"`; иначе `anonymous`, который проходит только маршруты без аутентификации (`/api/v1/info`). Заголовок `Authorization` присутствует → `401 unauthorized` (хранилища токенов ещё нет; fail closed). Сейчас ни один клиент демона `Authorization` не шлёт (§1).
  - `step_up`: `UnavailableStepUp` → `403 confirmation_rejected`; в M1 недостижим в продакшне (нет токенов, `anonymous_local` step-up не проходит — AC-13 «как сейчас»), достижим только с фейками в тестах.
  - `rate_limit_ip`/`rate_limit_token`: `PassThroughLimiter` (лимиты AC-27 — M2a); `audit`: обёртка с `NullAuditSink` в продакшне и записывающим sink в тестах (полный аудит — M2b, AC-33; запись в `audit.log` на каждый `403` loopback сейчас — лишний износ флеша без потребителя).
- **`host_check`** — перенос M0-логики из `http_ws_server.cpp:548-569` в middleware 1:1 (включая принятые в M0 отличия от текста AC-13: HTTP/1.0 без `Host` или с голым `127.0.0.1`/`localhost` допустим — спотер; `Sec-Fetch-Site: cross-site` → `403 origin_forbidden`). **Инвариант M0 сохраняется: ни один ответ (статика, `OPTIONS`, chunked `501`, `404`, WS-апгрейд) не отдаётся без проверки Host/Origin.** Общая чистая функция `host_origin_decision(...)` в `api/middleware/host_check.hpp` вызывается сервером сразу после разбора заголовков для **всех** запросов (как `http_ws_server.cpp:548-569` в M0, до WS/статики/`OPTIONS`/маршрутов), а middleware `host_check` повторяет её первым шагом цепочки в порядке AC-13 (идемпотентно; нужен для теста порядка цепочки и для M2a-слушателей). Порядок `rate_limit_ip` и серверной проверки для запросов, отклонённых до цепочки, — вопрос M2a (Risks).
- **Формы ошибок.** Legacy-маршруты и отказы legacy-цепочки — прежняя форма `{"error":"<code>"}` (так M0 уже отвечает `host_forbidden`/`origin_forbidden`/`bad_request`); `/api/v1/*` — конверт AC-17 (§5). Выбор формы — по монтированию (`Mount::error_style`).

### 4. Интеграция с `HttpWsServer` и поэтапная миграция обработчиков (AC-9, AC-11)

- **Сервер** получает интерфейс `IRequestRouter { Phase1Result on_headers(HttpRequest&); HttpResponse on_body(HttpRequest&); }` вместо `ApiHandler` (лямбда `ws_cb` для legacy-WS-команд остаётся). `Phase1Result` = отказ (ответ) | продолжить(`body_limit`, `body_file`). Порядок в `handle_connection` после задачи: заголовки → **host/origin-проверка для всех запросов (`host_origin_decision`, как в M0)** → WS-апгрейд `/ws` → chunked `501` → `OPTIONS` `204` без CORS (прежнее поведение, теперь до чтения тела) → статика веб-UI (не `/api/`) → `on_headers` (маршрут, `413 body_too_large` по `Content-Length` до чтения тела, шаг 1) → чтение тела по `RouteSpec` → `on_body` (шаг 3). `HttpRequest` дополняется `peer_ip`, `authorization`, `http_version`, `sec_fetch_site`, сырыми заголовками.
- **После любого отказа до полного чтения тела соединение закрывается** — сейчас это выполняется тривиально (всегда `Connection: close`), но инвариант кодируется явно (`must_close=true` в `Phase1Result`), потому что keep-alive появится в M2a (AC-21).
- **Счётчик прочитанных байт тела** (`body_bytes_read` на соединение) — компилируется только в тестовых целях (`OPENSTATION_TEST_COUNTERS`, define только тестовых целей, как `OPENSTATION_VENDOR_ROOT` в M0; release-проверка `check_release_binary.py` расширяется маркером `openstation-test-counters`).
- **`X-Content-SHA256`** для `body_file`: если заголовок есть — хэш считается на лету при стриминге (mbedcrypto, уже линкуется), несовпадение → `400 body_hash_mismatch` и удаление файла; если нет — поведение как сейчас (обязательным его сделает step-up в M2b). Ни один текущий клиент заголовок не шлёт.
- **Миграция без большого взрыва** (трёхшаговая миграция §2 спецификации, каждый шаг — отдельная задача и коммит, после каждого: ctest, replay `--deltas`, `m0_e2e.sh`):
  - **T-4 (сервер).** `HttpWsServer` переводится на `IRequestRouter`; перегрузка `start(port, ApiHandler, ws_cb)` временно сохраняется и внутри оборачивает лямбду в `LegacyLambdaRouter` с прежними тремя лимитами, поэтому `main.cpp` в T-4 не меняется.
  - **T-5 (переходный роутер).** В `main.cpp` создаются `Router` и цепочка middleware и регистрируется **временная таблица из трёх маршрутов**, вызывающих старую лямбду целиком: exact `POST /api/apps/install` (160 МБ, `body_file`), exact `POST /api/bootanim/upload` (24 МБ, в память), prefix `/api/` (2 МБ). Это 1:1 повторяет прежние лимиты и пути; все старые маршруты продолжают работать. Scope временных маршрутов — `admin` (строже всего; `anonymous_local` их проходит, как сейчас). Перегрузка `start(…, ApiHandler, …)` и `LegacyLambdaRouter` удаляются.
  - **T-6 (шаг 1).** Каждая ветка `if (req.path == …)` становится именованной функцией внутри `main.cpp` с прежним захватом `[&]` (`auto h_get_status = [&](const HttpRequest& req) -> HttpResponse {…};`); if-цепочка вызывает функции. Тело функций — дословный перенос (`git diff --color-moved=plain`).
  - **T-7 (шаг 2).** If-цепочка и временная таблица заменяются регистрацией по `route_id` из `generated/legacy_route_table.inc`; `main.cpp` больше не содержит `req.path ==` (AC-9 grep). При старте: у каждого `route_id` таблицы есть обработчик и у каждого обработчика есть строка таблицы, иначе `fatal` (default-deny, AC-12). Особые случаи: `ANY /api/music/spotify/` — один префиксный маршрут, вызывающий `spotify_music.handle(req)` (внутренняя диспетчеризация `spotify_music.cpp` не трогается; `req.path ==` внутри `spotify_music.cpp` не нарушает AC-9, который говорит о `main.cpp`); `POST /api/plugins/` — **не обработчик, а охранник поддерева** (`main.cpp:4457-4464`: JSON + same-origin, иначе `403` с русским текстом), поэтому моделируется как `route_guard` у всех маршрутов `post_plugins_*` плюс префиксный fallback для неизвестных подпутей с прежним ответом; точное поведение неизвестного подпути задача читает из кода и фиксирует тестом.
  - **T-8a/T-8b (шаг 3).** Обработчики переносятся по доменам в `daemon/src/api/legacy/<domain>_routes.cpp`, у каждого домена узкая `XxxDeps` (ссылки/колбэки только на то, что домен использует). Перечень захваченных переменных каждого обработчика генерируется скриптом `tools/api_baseline/list_captures.py` (поиск идентификаторов локальных переменных `main()` в теле функции) и прикладывается к описанию коммита. Логика обработчиков не меняется (Technical Constraints спецификации); проверка — `git diff --color-moved=plain` + replay + e2e. Домены (по `legacy-routes.md`, 97 строк):

    | Домен (файл) | Префиксы | Строк |
    |---|---|---|
    | `status_config` | `status`, `capabilities`, `config`, `logs`, `location`, `weather` | 6 |
    | `setup_system` | `setup`, `system` | 10 |
    | `ota_apps_plugins` | `ota`, `apps`, `plugins` | 17 |
    | `device_misc` | `misc`, `bootanim`, `led`, `leds`, `screen` | 12 |
    | `music_audio` | `music`, `audio` | 23 |
    | `assistant` | `assistant`, `timers`, `alarms`, `wyoming`, `ha` | 16 |
    | `input_bt` | `remote`, `bluetooth` (+ legacy-WS-команды) | 13 |

    Итоговый `main.cpp` — композиционный корень: создание объектов, `XxxDeps`, регистрация доменов, главный цикл.

### 5. Каркас `/api/v1` (AC-13 частично, AC-17)

- **Маршруты M1:** только `GET /api/v1/info` (без аутентификации; на loopback-слушателе; TLS-слушатель — M2a). Прочие v1-пути на loopback → v1-`404 not_found` (кейсы `clients*`, `state`, `ws` → `401`, `pair/*`, `identify`, `cert/*` → `404` добавляются в `legacy_chain_it` вместе с маршрутами в M2a, как разрешает AC-13).
- **`anonymous_local` никогда не применяется к `/api/v1/*`** (кроме `info`, который вообще без аутентификации): проверка в `NoTokenAuthenticator` по монтированию + тест в сборке с `OPENSTATION_ALLOW_ANON_LOOPBACK=ON` (несуществующий в M1 защищённый v1-маршрут регистрируется тестом как фикстура со `scope=read` → `401`).
- **`/api/v1/info`** (`daemon/src/api/v1/info_routes.cpp`), источник — порт `IStationInfo`:
  - `id` — алгоритм AC-22 (первые 8 hex SHA-256(`ro.serialno`); при пустом/`unknown` — 16 случайных байт из `/data/local/openstation/station_id`, `0600`, через `save_atomic` из M0). Реализуется в M1 в `security/station_identity.{hpp,cpp}` (только часть `id`; ключи и сертификат — M2a), потому что `/info` без `id` не выполняет AC-17. Это закрывает AC-22 досрочно.
  - `name` — `mdns` hostname (`station-max` по умолчанию), `model` `"yandexstation_2"`, `fw` = `kFirmwareVersion`, `apiVersion` 1;
  - `tls` = `"initializing"`, `spkiSha256` = `""` до M2a (сертификата нет; клиент по контракту ждёт `tls=ready`); `pairing` = `{windowOpen:false, clients:0, maxClients:8}`; `provisioning.bleAvailable` = `null`; `ota.repoTrusted` — из M0 (`ota_repo_trusted`).
- **Ошибки v1** — `daemon/src/api/v1/errors.{hpp,cpp}`: `enum class ErrorCode` со всеми кодами таблицы §Error codes, `http_status(code)`, `v1_error(code, extras)` → `{"ok":false,"error":{"code","message",...extras}}` (extras внутри `error`; `429` добавляет заголовок `Retry-After`); `daemon/src/api/error_messages.hpp` — русские `message` для каждого кода. Тест на каждый код (форма + статус + сообщение непустое). Порождают коды `pairing_*`, `confirmation_*`, `clients_limit` маршруты M2a — в M1 проверяется построитель.

### 6. OpenAPI (AC-18)

- `docs/api/openapi-v1.yaml` — OpenAPI 3.0.3, вручную. В M1: `GET /api/v1/info` (полная схема ответа AC-17), `components.schemas.Error` (конверт + перечисление `code`), `components.responses` для `400/401/403/404/409/410/413/428/429/500`, у `GET /api/v1/info` явный `security: []` (маршрут без аутентификации; иначе `security-defined` из `recommended`), `servers` (`https://{host}:8443`, `http://127.0.0.1:8080`), `securitySchemes.bearer` (описан, применяется к маршрутам M2a), протокол WS v1 — расширение верхнего уровня `x-websocket` (op `subscribe|snapshot|event|resync`, коды закрытия `1008`), а не путь: путь `/api/v1/ws` появится в YAML вместе с маршрутом в M2a, иначе `openapi_routes_test` расходится с реестром. Это означает: AC-18 в M1 закрывается для маршрутов M1 и повторно проверяется в M2a.
- `docs/api/redocly.yaml` — `extends: [recommended]`, `telemetry: off`; правила, конфликтующие с контрактом, отключаются явно с комментарием (а не `--skip-rule` в CI).
- `tools/openapi/{package.json,package-lock.json}` — единственная dev-зависимость `@redocly/cli` с точной версией `2.79.0` (§Dependencies); `node_modules/` в `.gitignore`.
- **`openapi_routes_test`**: host-цель `v1_routes_dump` (линкует `api/router.cpp` + `api/v1/*_routes.cpp` с фейковыми портами) печатает JSON `[(method, path)]` зарегистрированных v1-маршрутов без `/compat/*`; `redocly bundle docs/api/openapi-v1.yaml --ext json` даёт JSON спецификации; `tools/openapi/openapi_routes_test.py` (stdlib) сравнивает множества. Нет входа (нет бинаря/JSON) → ненулевой код, не пропуск. Скрипт `tools/openapi/check.sh` запускает lint + bundle + сверку локально и в CI.

### 7. IConn, единственный писатель, EventBus, адаптер legacy WS (AC-14, AC-15, AC-16)

- **`daemon/src/core/mpsc_ring.hpp`** — lock-free MPSC-кольцо фиксированного размера (4096 слотов, степень двойки), запись POD, `try_push` без аллокаций и блокировок, `pop` только у диспетчера. Две записи: `CriticalEvent` (64 байта: `type_id`, до 6 числовых полей, указатель на статическую строку) и `LogEvent` (256 байт: уровень, усечённый текст строки). Память: 4096×64 + 4096×256 ≈ 1.3 МБ (обе кольца целиком «касаются» за цикл, поэтому это RSS; укладывается в пол AC-19 +8 МБ, см. Risks).
- **`daemon/src/core/event_bus.{hpp,cpp}`** — правила AC-14:
  - топики M1: `status` (объединяемый), `assistant`, `timers`, `alarms`, `ota`, `weather`, `log` (`log` в v1 только `admin`; в legacy — всем клиентам `/ws`, как сейчас);
  - мьютекс на топик, глобальный `atomic<uint64_t> seq`, назначение `seq` и доставка под мьютексом топика;
  - `subscribe_with_snapshot(topic, cb)` атомарна относительно `publish` (снимок + только `seq > snapshot.seq`);
  - re-entrancy: `thread_local` флаг «внутри колбэка», повторная публикация → отложенная очередь, доставка после выхода;
  - `publish(topic, json::Value)` — обычные потоки (сериализация один раз на публикацию, `std::shared_ptr<const std::string>` раздаётся подписчикам);
  - `try_publish(record)` — аудио/capture-потоки и sink Logger: кольцо critical или best-effort; при переполнении `false` и `bus.dropped++` (атомарно); диспетчер — один поток `os-bus`, пробуждение через `eventfd`, JSON строит он;
  - `bus.dropped` (и `bus.droppedLog`) попадает в снимок топика `status` → поле `/api/status.bus` (дельта M1, §9).
- **`daemon/src/web/conn.hpp`, `plain_conn.cpp`** — `IConn{read(buf, timeout), write(buf), poll(events, timeout), close()}`; `PlainConn` над fd. `TlsConn`/`tls_listener` — M2a (шов: `handle_connection` работает только через `IConn`).
- **Единственный писатель.** Поток WS-соединения выполняет цикл `poll({fd, eventfd})`: читает входящие кадры неблокирующе, сливает исходящую очередь, `POLLOUT` только пока запись не завершена, частично записанный кадр никогда не отбрасывается. `eventfd` сигналится только на переходе «пусто → не пусто». Никакой другой поток не пишет в сокет: `broadcast_ws_frame` и `send_mu` удаляются. При старте проверка `RLIMIT_NOFILE ≥ 4 × 64`.
- **`daemon/src/web/ws_queue.{hpp,cpp}`** — очередь клиента: лимит 256 КБ; `status` объединяется (хранится последнее значение); PCM — отдельный тип элемента во **предвыделенном кольце кадров** на клиента (capture-поток кладёт под `try_lock`; при переполнении отбрасывается самый старый целый кадр, при неудаче `try_lock` — новый кадр; без `malloc`); прочие топики при переполнении → состояние `ResyncNeeded`; второй `ResyncNeeded` за 10 с → `Disconnect(1008)`; нет прогресса записи > 2 с → `Disconnect(1008)`.
- **`daemon/src/web/ws_bus_adapter.{hpp,cpp}`** — шина → очереди legacy `/ws`: топики отображаются в прежние JSON 1:1 (`status`→`{"type":"telemetry","data":…}`, `assistant`→событие ассистента как есть, `timers`→`timer_fired`, `alarms`→`alarm_fired`, `ota`→`{"type":"ota","data":…}`, `weather`→`weather_event`, `log`→`{"type":"log","line":…}`). В legacy-протоколе нет `resync`, поэтому для legacy `ResyncNeeded` = очистка ожидающих необъединяемых событий и постановка свежего снимка `telemetry` (эквивалент `resync` для веб-UI; правило «не чаще 1 раза за 10 с, иначе 1008» сохраняется). Адаптер подписывается на `status` только пока есть хотя бы один legacy-клиент — тогда главный цикл вызывает `build_status_json()` (AC-15: не вызывать без подписчиков). Частота telemetry: прежняя (≥ 200 мс при изменении, heartbeat 1 с) — переносится из `main.cpp:6078-6091` в издателя `status`.
- **Миграция издателей (T-12b).** Все 12 `http.broadcast_ws_text` в `main.cpp` → `bus.publish(...)`; Logger sink → `try_publish(LogEvent)` (sink только ставит запись в кольцо; полный редактирующий писатель — M2b, AC-33); `broadcast_ws_audio` → адаптер PCM (вне шины, только legacy `/ws`, AC-16). Grep-правило CI: `broadcast_ws_text` вне `daemon/src/web/ws_bus_adapter.cpp` — 0.

### 8. Швы для M2a (что M1 оставляет готовым)

| Шов | В M1 | M2a подставляет |
|---|---|---|
| `IAuthenticator` | `NoTokenAuthenticator` | `TokenAuthenticator` над `token_store` |
| `IStepUpGate` | `UnavailableStepUp` | `step_up` с `ModalArbiter` |
| `IRateLimiter` ×2 | `PassThroughLimiter` | лимиты AC-27 |
| `IAuditSink` | `NullAuditSink` | `audit_log` (M2b полный) |
| `IConn` | `PlainConn` | `TlsConn` (один `mbedtls_ssl_context` на поток) |
| `Mount` / `compat` | монтирование `compat` запрещено при `AuthMode != tokens` | включает `compat` на TLS тем же `RouteSpec` |
| `ws_queue` (`ResyncNeeded`) | legacy-адаптер | WS v1 (`{"op":"resync"}`) |
| топики шины | 7 топиков M1 | `clients`, `pairing`, `provisioning`, `tv`, `tv_toast` |
| `IStationInfo` | `tls:"initializing"`, `spkiSha256:""` | реальные значения `cert_manager` |
| `legacy-route-policy.json` | `scope`/`step_up`/`local_token`/`web_token` | `scope_table_test`, `config_keys.py` |
| `Phase1Result.must_close` | всегда `Connection: close` | keep-alive v1 (AC-21) |

### 9. Сохранение контракта M0 и новые дельты

- **Replay.** `replay.py` принимает `--deltas` несколько раз; новый файл `daemon/tests/contract/m1-deltas.json`, `m0-deltas.json` **не меняется** (проверка `m0_e2e.sh` «unchanged vs HEAD» остаётся зелёной). Ожидаемые дельты M1 (каждая задача добавляет свою с AC):
  - `get_status.bus` (`dropped`, `droppedLog`) — AC-14 (T-12b);
  - `get_status.audio.xruns` (`capture`, `playback`) — HW-3/roadmap (T-13);
  - других изменений ответов legacy-маршрутов M1 не вносит; любое расхождение replay вне этого списка — дефект.
- **Сборка для проверок.** С T-5 `auth` реально применяет охрану компиляции AC-13: при `OPENSTATION_ALLOW_ANON_LOOPBACK=OFF` legacy-запрос без токена получает `401` — так и задумано спецификацией (выпуск запрещён до M3). Поэтому **эмуляторная dev-сборка M1** = `-DOPENSTATION_SIM=ON -DOPENSTATION_ALLOW_ANON_LOOPBACK=ON`; release-проверка (`check_release_binary.py`, CI arm64) по-прежнему требует `ANON:0`.
  - **Что именно ломается в default-сборке (`ANON=OFF`) до M3:** любой `/api/*` без токена → `401` (текущий лаунчер, веб-UI, спотер не шлют токен — они не работают); legacy `/ws` и статика веб-UI **не** проходят цепочку `auth` (как в M0: только host/origin) и остаются доступными — `/ws` отдаёт telemetry/log без токена, это прежнее поведение, а не новая дыра; ужесточение — M3. Это затрагивает приёмку на эмуляторе: лаунчер (спецификация лаунчера, L1–L3 «на текущем API») и любые ручные/скриптовые прогоны эмулятора обязаны использовать dev-сборку `ANON=ON`; все рецепты сборки эмуляторного демона (`m0_e2e.sh`, `progress.md`, README, deploy-скрипты) получают флаг явно (T-15, не «если описывает»).
  - **Громкий маркер dev-сборки:** при `ANON=ON` демон пишет на старте `WARN anonymous loopback auth ENABLED (dev build, not for release)`; `--list-build-flags` показывает `ANON:1`.
- **Изменения проверок M0 (явные дельты):**
  - `m0_e2e.sh` получает `--expect-anon 0|1` (по умолчанию 0 — прежнее поведение); проверки маркера (`:95-98`) ожидают `ANON:<значение>`; M1 запускает `--expect-anon 1`. Остальные 68 проверок не меняются;
  - `test_extract_routes.py`: таблица сравнивается с экстрактором по `a78d326` (`--rev`), а не по рабочему дереву (T-1);
  - `legacy-routes.md`: колонки «M1-plan» заполняются политикой (T-1); множество маршрутов не меняется;
  - поведение, не покрытое baseline, меняющееся в M1: запрос к неизвестному `/api/…` с `Content-Length` > 2 МБ отвечал `413`, теперь `404` (маршрут ищется до проверки лимита — по AC-10 шаг 1); `OPTIONS` отвечает `204` до чтения тела (раньше после). Оба фиксируются тестами T-4 (`http_server_router_it`).
- **Новые v1-контракты** — не в replay (его baseline — legacy): `/api/v1/info` проверяется `info_routes_test` (host) и `m1_e2e.sh` (эмулятор), формат — OpenAPI.
- **WS-контракт legacy** — до миграции на шину снимается baseline сообщений `/ws` (T-2, `ws_capture.py`) и сверяется после T-12b (AC-16).

### 10. Производительность (AC-19) и приоритеты аудиопотоков

- **`perf.py --compare <baseline> --runs 5`**: для каждой метрики порог = `max(baseline_median × 1.2, baseline_median + пол)`; полы: p95 `/api/status` +5 мс, CPU в простое +1 п.п. (0 и 1 WS-клиент), RSS +8 МБ; проходит, если ≥ 4 из 5 прогонов ≤ порога; вывод JSON + код выхода. Baseline — `perf-baseline.json` AC-1 (`a78d326`). Дополнительно (информативно) T-2 снимает perf на HEAD M0 (`perf-m0-head.json`), чтобы отличать регрессию M1 от M0.
- **AC-15 на хосте.** `ws_stalled_client_it` — реальный `HttpWsServer` на loopback, реальная шина и адаптер, синтетический «главный цикл» (поток, который каждые 10 мс публикует `status` и меряет длительность итерации `steady_clock`), 8 клиентов, один не читает 10 с; прогон ≥ 60 с и ≥ 300 итераций. Настоящий главный цикл `main.cpp` на хосте не собирается — это честное ограничение; в эмуляторе нагрузку покрывает `perf.py --compare` с WS-клиентом и проверка `m1_e2e.sh` (8 legacy-клиентов, 1 остановленный → отключён, демон отвечает).
- **Приоритеты (T-13).** `daemon/src/core/thread_priority.{hpp,cpp}`: `enum class ThreadRole {AudioCapture, AudioPlayback, Bus, Http, Background}` → `nice`: аудио −16 (`ANDROID_PRIORITY_AUDIO`), остальные 0; `apply_current_thread(role)` = `setpriority(PRIO_PROCESS, gettid(), nice)` + `prctl(PR_SET_NAME, "os-audio-cap"|…)`. Ошибка `setpriority` — лог и продолжение (не фатально). `SCHED_FIFO` не используется (см. Decisions). Порядок важен: приоритет аудио поднимается **после** того, как аудио-потоки перестали брать блокирующие мьютексы WS/лога (T-12b) — иначе повышение создаёт инверсию приоритетов.
- **Счётчики xrun** — `AudioEngine`: `capture_xruns` (ветка `EPIPE/ESTRPIPE` `hw/audio_engine.cpp:1006`), `playback_xruns` (ALSA-путь — ошибки записи `EPIPE`; AAudio-путь — `AAudioStream_getXRunCount` через уже используемый `dlsym`, если символ есть, иначе `null`) → `/api/status.audio.xruns`. Нужны HW-3 («счётчик xrun ALSA не растёт при 8 WS-клиентах и потоке логов»).

## Affected Modules & Files

| Path | Change | Note |
|---|---|---|
| `docs/api/legacy-route-policy.json` | New | Единый источник scope/step-up/поведения токенов (§2), ревью security-expert |
| `docs/api/legacy-routes.md` | Modified (генерация) | Колонки «M1-plan» заполнены из политики |
| `tools/api_baseline/extract_routes.py`, `tests/test_extract_routes.py` | Modified | `--rev a78d326`, подмешивание политики, проверка полноты |
| `tools/api_baseline/gen_route_table.py`, `tests/test_gen_route_table.py` | New | `generated/legacy_route_table.inc` |
| `tools/api_baseline/list_captures.py` | New | Перечень захватов для шага 3 |
| `tools/api_baseline/ws_capture.py`, `tests/test_ws_normalize.py`, `daemon/tests/contract/ws-baseline/*.json` | New | WS-baseline legacy (AC-16) |
| `tools/api_baseline/replay.py`, `perf.py`, `m0_e2e.sh` | Modified | несколько `--deltas`; `--compare`; `--expect-anon` |
| `tools/api_baseline/m1_e2e.sh` | New | эмуляторный e2e M1 |
| `daemon/tests/contract/m1-deltas.json`, `perf-m0-head.json` | New | §9, §10 |
| `daemon/CMakeLists.txt` | Modified | новые исходники/тесты, генерация таблицы, `OPENSTATION_ENABLE_TSAN`, `OPENSTATION_TEST_COUNTERS` (только тестовые цели), `v1_routes_dump` |
| `daemon/src/main.cpp` | Modified (сильно) | T-5…T-8b: перевод на роутер, домены, композиционный корень; T-12b: издатели → шина; T-13: роли потоков |
| `daemon/src/api/router.{hpp,cpp}`, `api/route_context.hpp` | New | §3 |
| `daemon/src/api/middleware/{audit,rate_limit_ip,host_check,auth,scope,step_up,rate_limit_token}.{hpp,cpp}` | New | §3 |
| `daemon/src/api/scope_predicates.{hpp,cpp}` | New | §2 |
| `daemon/src/api/legacy/{status_config,setup_system,ota_apps_plugins,device_misc,music_audio,assistant,input_bt}_{routes.cpp,deps.hpp}` | New | §4 шаг 3 |
| `daemon/src/api/v1/{info_routes.cpp,errors.hpp,errors.cpp}`, `daemon/src/api/error_messages.hpp` | New | §5 |
| `daemon/src/security/station_identity.{hpp,cpp}` | New | `id` по AC-22 |
| `daemon/src/core/{ports.hpp,event_bus.hpp,event_bus.cpp,mpsc_ring.hpp,thread_priority.hpp,thread_priority.cpp}` | New | §3, §7, §10 |
| `daemon/src/web/http_ws_server.{hpp,cpp}` | Modified | `IRequestRouter`, `IConn`, единственный писатель, удаление `broadcast_ws_*`, перенос host-check в общую функцию |
| `daemon/src/web/{conn.hpp,plain_conn.cpp,ws_queue.hpp,ws_queue.cpp,ws_bus_adapter.hpp,ws_bus_adapter.cpp}` | New | §7 |
| `daemon/src/utils/logger.hpp` | Modified | sink → `try_publish` (без синхронной рассылки) |
| `daemon/src/hw/audio_engine.{hpp,cpp}` | Modified | роли потоков, счётчики xrun, PCM-сток без аллокации |
| `daemon/tests/{router_dispatch_test,three_step_dispatch_test,default_deny_test,scope_predicates_test,v1_errors_test,info_routes_test,station_identity_test,event_bus_test,event_bus_flood_test,ws_queue_test,mpsc_ring_test,thread_priority_test}.cpp` | New | unit |
| `daemon/tests/{http_server_router_it,legacy_chain_it,ws_stalled_client_it,ws_legacy_adapter_it}.cpp` | New | integration (host, реальные сокеты) |
| `daemon/tests/http_bind_test.cpp` | Modified | новый интерфейс сервера |
| `docs/api/openapi-v1.yaml`, `docs/api/redocly.yaml` | New | §6 |
| `tools/openapi/{package.json,package-lock.json,check.sh,openapi_routes_test.py}` | New | §6, Dependencies |
| `.gitignore` | Modified | `tools/openapi/node_modules/` |
| `.github/workflows/ci.yml` | Modified | job `openapi-lint`, job TSan, grep-правило AC-16, `m1` Python-тесты |
| `scripts/check_release_binary.py`, `scripts/tests/test_check_release_binary.py` | Modified | маркер `openstation-test-counters` запрещён в release |
| `docs/capabilities/02-api-reference.md`, `docs/plans/roadmap.md` | Modified | v1/info, роутер; статус M1 |
| `docs/specs/2026-11-30-platform-foundation-secure-api.md` | Modified (только `## Change log`) | отклонения M1 (§Decisions, помечены) |

`docs/specs/2026-11-30-tv-launcher-rewrite.md` и лаунчер не меняются: legacy-контракт на loopback сохраняется 1:1.

## Decisions Made

| Decision | Rationale | Alternatives rejected |
|---|---|---|
| Политика маршрутов — `legacy-route-policy.json`, из него генерируются и `legacy-routes.md`, и C++-таблица | Документ, ревью безопасности и код не могут разойтись; правится один файл | Ручная правка `legacy-routes.md` (файл помечен «do not edit by hand»); таблица в C++ + тест сравнения — две копии |
| Экстрактор читает `a78d326` через `git show` | AC-9 так и сформулирован; после T-7 в `main.cpp` нет `req.path ==` | Сравнивать с рабочим деревом — тест падает после шага 2 |
| Переходный роутер с тремя маршрутами вокруг старой лямбды (T-5) до трёх шагов миграции | Сервер меняется отдельно от обработчиков; ветка зелёная на каждом коммите; лимиты 1:1 | Сразу таблица из 97 маршрутов вместе с переделкой сервера — один огромный непроверяемый коммит |
| Несовпадение метода → legacy-`404 unknown endpoint` | Так ведёт себя текущая if-цепочка; replay `unknown` и клиенты не меняются | `405` — дельта контракта без потребителя |
| `POST /api/plugins/` — охранник поддерева, а не маршрут | Код `main.cpp:4457-4464` — общая проверка JSON + same-origin для вложенных маршрутов | Отдельный обработчик-префикс — поведение вложенных маршрутов изменилось бы |
| `/api/bootanim/upload` остаётся «в память ≤ 24 МБ», `body_file` только у `apps/install` | Так работает код (`http_ws_server.cpp:707`); AC-11 требует сохранить прежнее поведение, а текст AC-11 перечисляет bootanim в `body_file` ошибочно — запись в Change log спецификации | Перевести bootanim на файл — изменение логики обработчика вне AC |
| `X-Content-SHA256` опционален в M1 | Ни один клиент его не шлёт; обязательность придёт со step-up M2b | Обязателен сразу — ломает установку APK из веб-UI и лаунчера |
| `NoTokenAuthenticator`: `Authorization` → `401` | Хранилища токенов нет; fail closed; клиентов с заголовком нет | Игнорировать заголовок — молчаливый обход будущей проверки |
| Step-up, лимиты, аудит в M1 — порты с заглушками | Цепочка и порядок проверяются тестами с фейками; реализации — M2a/M2b по спецификации | Реализовать лимиты/аудит сейчас — объём M2a/M2b, без потребителя |
| Форма ошибок по монтированию: legacy `{"error":…}`, v1 — конверт AC-17 | Legacy-клиенты разбирают старую форму; M0 уже отвечает так | Конверт везде — дельта legacy-контракта |
| `id` станции (AC-22) реализуется в M1 | `/api/v1/info` (AC-17, M1) обязан отдавать `id`; алгоритм чистый | Временный `id` — пришлось бы мигрировать клиентов |
| До M2a `tls:"initializing"`, `spkiSha256:""` | Сертификата нет; контракт клиента «ждать `tls=ready`» уже есть в спецификации | Поле отсутствует — нарушает схему AC-17; фиктивный хэш — ложный пин |
| WS v1 в OpenAPI — расширение `x-websocket`, путь `/api/v1/ws` — с маршрутом в M2a | `openapi_routes_test` сверяет YAML с реестром; маршрута в M1 нет | Путь с пометкой «planned» и исключением из теста — ослабляет проверку |
| `openapi_routes_test` — скрипт в CI-job `openapi-lint` (`redocly bundle` → JSON + `v1_routes_dump`) | Без YAML-парсера в C++/stdlib; новых зависимостей нет | PyYAML или YAML-парсер в C++ — новая зависимость |
| Legacy `/ws`: `ResyncNeeded` = очистка + свежий снимок `telemetry` | В legacy-протоколе нет `resync`; веб-UI получает полное состояние в каждом `telemetry` | Немедленный `1008` — веб-UI переподключается без нужды |
| PCM: предвыделенное кольцо кадров на клиента, `try_lock` из capture-потока | Сейчас capture-поток аллоцирует `std::vector` на кадр (`http_ws_server.cpp:330`); AC-14/15: без блокировок и `malloc` в аудио-потоке | Общая байтовая очередь с аллокацией |
| `LogEvent` с усечённым текстом 256 байт в кольце | Строки лога динамические, а кольцо несёт только POD фиксированного размера (AC-14) | Указатель на строку в куче — аллокация в аудио-потоке |
| Приоритет аудио — `nice −16` (`setpriority` по tid), не `SCHED_FIFO` | Демон root, `nice` безопасен: зациклившийся поток не «съест» CPU намертво; −16 = `ANDROID_PRIORITY_AUDIO` | `SCHED_FIFO`: ошибка в цикле блокирует ядро и watchdog; ничего не менять — roadmap требует |
| Поднимать приоритет аудио только после T-12b | До миграции аудио-потоки берут блокирующие мьютексы WS/лога → инверсия приоритетов | Сначала приоритеты — ухудшение до исправления |
| Эмуляторная dev-сборка M1 — с `ALLOW_ANON_LOOPBACK=ON`; release-проверка — `ANON:0` | Охрана компиляции AC-13; legacy без токена в default-сборке — `401` по спецификации, выпуск запрещён до M3 | Включить ANON по умолчанию — нарушает AC-13 |
| AC-15 на хосте — синтетический «главный цикл» | `main.cpp` на хосте не собирается; издатели в главном цикле вызывают тот же `publish` | Тест только в эмуляторе — нет TSan и детерминизма |
| Redocly CLI — `package.json` + lockfile в `tools/openapi/`, `npm ci --ignore-scripts`, Node 22 | Воспроизводимость и `npm audit` в CI; `engines` пакета: Node ≥ 20.19 / ≥ 22.12, Node 20 — EOL | `npx @redocly/cli@X` без lockfile — без проверки целостности |
| Complexity 9 | Root-демон, путь авторизации всех маршрутов, конкурентность (шина, единственный писатель), perf-критичный аудио-путь | — |

## Dependencies

**Dependency: npm `@redocly/cli`** — только CI (dev), одобрено владельцем при условии проверки (roadmap, «Решения от владельца» п. 2; prerequisite спецификации «Redocly CLI для `openapi-lint`»).

- **Identity / роль:** `@redocly/cli` (npm registry, `github.com/Redocly/redocly-cli`, лицензия MIT). Линтер OpenAPI 3.0.3 для CI-шага `openapi-lint` (AC-18) и `bundle` в JSON для `openapi_routes_test`. В проекте нет JS-зависимостей и линтера OpenAPI; писать свой — дороже и хуже.
- **Freshness (выполнено 2026-11-30, `npm view @redocly/cli time --json`):** latest stable — 2.85.0 (опубликован в день планирования, 2026-11-30), затем 2.84.0 (2026-11-26), 2.83.0 (2026-11-24), 2.82.0/2.81.0 (2026-11-19), 2.80.0 (2026-11-18). **Решение оркестратора: не пинить версию моложе ~14 дней.** Пин — **точно `2.79.0`** (опубликован 2026-11-16 08:18 UTC, ровно 14 суток на дату выбора; последний стабильный релиз не позже этого окна; 2.78.0 — 2026-11-12). `"@redocly/cli": "2.79.0"` без `^`, `package-lock.json` с `integrity` (`sha512-MbaH+fA0KqUoGPm82vc/MBhY9D097QK8vSQbZJGzHUcYl3evwnVL9c9hAe5J9C0BenlKTSDPe70YCRGZ/DLHlg==`). Пре-релизы — только `0.0.0-snapshot.*`, не используются. У релиза SLSA provenance (`https://slsa.dev/provenance/v1`). Агент реализации повторяет `npm view @redocly/cli@2.79.0 dist.integrity` и сверяет с lockfile; вопрос повышения версии — не его решение (правило `dependencies.md`: не менять молча).
- **Vulnerabilities (выполнено 2026-11-30, scratchpad, не в репозитории):** `npm install --ignore-scripts --save-exact @redocly/cli@2.79.0` + `npm audit --json` — `info 0, low 0, moderate 0, high 0, critical 0` (advisories нет). Пакет **без зависимостей** (`npm ls --all`: только сам пакет), без `postinstall`. CI-job повторяет `npm audit --audit-level=moderate`.
- **API / CLI-поверхность (проверено на установленной 2.79.0: `lint --format github-actions`, `bundle --ext json -o` отработали на пробном 3.0.3-документе; `engines` те же):**
  - `redocly lint [apis...] --config <redocly.yaml> --format github-actions` — код выхода ≠ 0 при ошибках правил; формат `github-actions` даёт аннотации в PR;
  - `redocly bundle <api> --ext json -o <file>` — для `openapi_routes_test`;
  - `redocly.yaml`: `extends: [recommended]`, секция `rules:` для точечного отключения с комментарием, `telemetry: off`; дополнительно переменная `REDOCLY_TELEMETRY=off` (проверено в коде пакета: `REDOCLY_TELEMETRY!=="off"`), `REDOCLY_SUPPRESS_UPDATE_NOTICE=true`;
  - `engines`: `node >=22.12.0 || >=20.19.0 <21`, `npm >=10` → в job используется `actions/setup-node@v4` с `node-version: "22"`;
  - пробный прогон 2.79.0: `lint` на минимальном документе сработал правилом `security-defined` (операция без `security`) — маршрут `GET /api/v1/info` без аутентификации описывается явным `security: []` (не отключением правила); `bundle --ext json` код 0.

Других новых зависимостей план не вводит (C++ — только MbedTLS из `third_party`, Python — stdlib).

## Risks & Mitigations

| Risk | Severity | Mitigation |
|---|---|---|
| Шаг 3 миграции меняет поведение обработчика при переносе захватов `[&]` в `XxxDeps` (ссылка на копию вместо оригинала, порядок блокировок `config_apply_mu` → `cfg_mu`) | critical | Шаги 1–2 перед шагом 3; дословный перенос (`--color-moved`), перечень захватов скриптом; `XxxDeps` хранит только ссылки/указатели на объекты `main()`; replay + `m0_e2e.sh` + `m1_e2e.sh` после каждой задачи; домены по одному коммиту |
| Неверная политика `scope`/`step_up` в `legacy-route-policy.json` проявится только в M2a, когда появятся токены | major | Ревью security-expert таблицы — prerequisite (T-1, один ревьюер, не панель); `scope_table_test` в M2a; default-deny на уровне данных и регистрации |
| Тонкая гонка в шине (порядок `seq`, снимок/подписка, re-entrancy) | critical | TSan-тесты AC-14 в отдельной CI-конфигурации; `mpsc_ring_test`; ревью кода шины в `/finalize` |
| Единственный писатель ломает legacy `/ws` веб-UI (частичные кадры, PCM) | major | WS-baseline до миграции (T-2) и сравнение после (T-12b); `ws_legacy_adapter_it` (частичная запись, PCM-переполнение, `want_audio`) |
| Перф-регрессия: поток диспетчера шины, кольца ≈ 1.3 МБ RSS, копирование JSON | major | AC-19 `perf.py --compare` (пол RSS +8 МБ); сериализация один раз на публикацию; `status` только при подписчиках; при превышении — уменьшить `LogEvent` до 160 байт (решение в задаче, не молча) |
| `nice −16` на аудио не применяется на устройстве (SELinux/капабилити) или ухудшает другие потоки | major | Ошибка `setpriority` логируется, не фатальна; эмулятор проверяет `/proc/<pid>/task/*/stat`; на устройстве — HW-M1 (xrun) |
| Default-сборка (`ANON=OFF`) при деплое на станцию ломает лаунчер (`401`) | major (принято спецификацией) | Выпуск запрещён до M3; dev-сборка с `ANON=ON` в `m1_e2e.sh` и инструкции HW-M1; `--list-build-flags` показывает режим |
| `NoTokenAuthenticator` отвергает неизвестного клиента, шлющего `Authorization` | minor | Инвентаризация: таких клиентов нет (§1); `m1_e2e.sh` проверяет, что лаунчер-маршруты работают |
| Изменение порядка проверок (`404` раньше `413`, `OPTIONS` до тела) | minor | Перечислено в §9; тесты T-4; baseline не затронут |
| Redocly 2.79.0 — минимальный возраст 14 суток по решению оркестратора (риск отзыва/цепочки поставок) | minor | SLSA provenance, lockfile с integrity, `--ignore-scripts`, пакет без зависимостей, `npm audit` = 0; сверка `dist.integrity` в T-10 |
| Синтетический главный цикл не равен настоящему | minor | Честно записано; эмуляторные perf и `m1_e2e.sh` с 8 клиентами; на устройстве — HW-M1 |
| Порядок `rate_limit_ip` vs серверная host/origin-проверка для запросов, отклонённых до цепочки (статика, `OPTIONS`, `501`) — в M2a лимит по IP не увидит такие отказы | minor | M1: лимитер — заглушка; при подключении лимитов в M2a решить, переносить ли серверную проверку внутрь цепочки (`on_headers`) |
| Perf-регрессия обнаруживается только в T-14 после всей миграции | minor | Информативные `perf.py --compare` после T-8b и T-12b (не блокируют, ловят дрейф раньше) |
| HW-M1: dev-сборка `ANON=ON` на реальной станции | minor | Только ручной push бинаря для проверок; в образы/OTA не попадает (release-проверка `ANON:0` в `build_*.ps1`/CI); WARN на старте и `ANON:1` в `--list-build-flags` |
| Большой `main.cpp` (6189 строк) — конфликты между задачами | minor | Строго последовательные задачи на `main.cpp`; один агент за раз |

## Verification & Sources

| Source of truth | Type | Status | Sufficient for verification? |
|---|---|---|---|
| `docs/specs/2026-11-30-platform-foundation-secure-api.md` AC-9…AC-19 (+ AC-22 `id`) | spec | present | yes — у каждого AC проверяемый критерий; привязка AC → задача в `tasks.md` |
| `daemon/tests/contract/baseline/*`, `normalize.json`, `m0-deltas.json` | before-state baseline (legacy HTTP) | present (M0, T-2) | yes — replay 0 расхождений с `m0-deltas.json` + `m1-deltas.json` доказывает, что legacy-ответы не изменились, кроме перечисленного |
| `daemon/tests/contract/perf-baseline.json` | perf baseline (AC-1) | present | yes для AC-19 (эмулятор); устройство — HW-3 |
| `tools/api_baseline/m0_e2e.sh` (68 проверок) | e2e baseline M0 | present | yes — зелёный с `--expect-anon 1` после каждой задачи |
| `daemon/tests/contract/ws-baseline/*.json` | before-state baseline (legacy WS) | to-capture-before-impl (T-2, до любой правки `daemon/`) | yes — нормализованные сообщения 7 типов + интервалы telemetry; нетриггерируемые в эмуляторе типы явно помечены и покрыты host-golden-тестом адаптера |
| `daemon/tests/contract/perf-m0-head.json` | perf reference (информативно) | to-capture-before-impl (T-2) | n/a — только для диагностики |
| `docs/api/legacy-route-policy.json` + ревью security-expert | requirements (inventory) | to-capture-before-impl (T-1) | yes — полнота проверяется генератором и тестами |
| HW-M1 (чек-лист на станции, ниже) | hardware check | absent (нужна станция с root) | no — закрывает `closed-hw` M1; до него M1 = `closed-emulator` |

**Complexity score (1–10):** 9 — band: critical (9–10). Тесты пишутся в каждой задаче, изменённые публичные символы покрыты тестами, ревью security-expert — таблица политики (T-1) и `/finalize` по пути авторизации.

**Testing strategy:** L0 (host-сборка тестов; NDK x86_64 SIM+ANON и arm64 release), L1 (`-Wall -Wextra`, `/finalize`, `redocly lint`, grep-правила CI), L2:
- **unit (ctest, ASan/UBSan):** `router_dispatch_test`, `three_step_dispatch_test`, `default_deny_test`, `scope_predicates_test`, `v1_errors_test`, `info_routes_test`, `station_identity_test`, `mpsc_ring_test`, `event_bus_flood_test` (без санитайзеров, перехват `malloc`), `thread_priority_test`;
- **ctest, TSan (отдельная сборка `OPENSTATION_ENABLE_TSAN`):** `event_bus_test`, `ws_queue_test`, `mpsc_ring_test`, а также интеграционные `http_server_router_it`, `ws_legacy_adapter_it` и `ws_stalled_client_it` — последний в TSan-режиме только на корректность (без порогов p99, 20 с, 8 клиентов, 1 остановленный): единственный писатель и PCM-кольцо — именно та конкурентность, где нужен детектор гонок; пороги времени мерятся в сборке без санитайзеров;
- **integration (host, реальные сокеты):** `http_server_router_it` (AC-10, AC-11), `legacy_chain_it` (AC-13, части M1), `ws_stalled_client_it` (AC-15), `ws_legacy_adapter_it` (AC-16), обновлённый `http_bind_test`;
- **Python (CI):** `test_extract_routes` (`a78d326` + политика), `test_gen_route_table`, `test_ws_normalize`, `test_perf_compare`, `test_replay_multi_deltas`, `openapi_routes_test.py`;
- **CI:** `openapi-lint` (Redocly 2.79.0), grep AC-9 (`req.path ==` в `main.cpp` = 0) и AC-16 (`broadcast_ws_text` вне адаптера = 0);
- **эмуляторный e2e (`m1_e2e.sh` + `m0_e2e.sh --expect-anon 1` + replay `--deltas m0 --deltas m1` + WS replay + `perf.py --compare`)** перед закрытием вехи и после задач, меняющих `main.cpp`.

**HW-M1 чек-лист** (станция с root, dev-сборка `ANON=ON`; результаты — в `progress.md` и `hw-results.md` спецификации):
- демон стартует, лаунчер и веб-UI работают через loopback (главный экран, музыка, настройки, установка APK из лаунчера);
- `/api/v1/info`: `id` стабилен между перезапусками и совпадает с SHA-256(`ro.serialno`)[0:8];
- потоки `os-audio-cap`/`os-audio-play` имеют `nice −16` (`/proc/<pid>/task/*/stat`), `setpriority` без ошибок в логе;
- `audio.xruns` не растёт за 10 мин воспроизведения музыки при 8 legacy-WS-клиентах и потоке логов (вход HW-3);
- голосовой ассистент (wake word → ответ) работает при 8 WS-клиентах;
- CPU в простое и RSS демона — записать (без порога; пороги устройства — HW-3).

## Out of Scope

- TLS :8443, `TlsConn`, квоты, сертификат, `spkiSha256` (AC-20, AC-21), сопряжение, токены, scopes по токенам, лимиты частоты, mDNS `_openstation._tcp`, WS v1, `DaemonClient` — M2a.
- `scope_table_test`, `config_keys.py`, `config_keys_scope_test` (AC-29, AC-31a) — M2a (M1 готовит данные).
- Полный аудит, редактирование в Logger (AC-33), step-up — M2b.
- Обязательная аутентификация на loopback, токены WebView/спотера — M3.
- Пул потоков и неблокирующий сервер — вне спецификации.
- Изменение логики legacy-обработчиков сверх переноса.
- `docs/specs/2026-11-30-tv-launcher-rewrite.md` и код лаунчера.

## Execution order

Строго последовательно (один агент за раз; всё, что трогает `main.cpp`/`http_ws_server.cpp`/`CMakeLists.txt`, — по одной задаче):

T-1 → T-2 → T-3 → T-4 → T-5 → T-6 → T-7 → T-8a → T-8b → T-9 → T-10 → T-11 → T-12a → T-12b → T-13 → T-14 → T-15.

Каждая задача оставляет ветку зелёной: host ctest (кроме двух известных падений M0), Python-тесты, а для задач, меняющих демон, — NDK-сборка, replay `--deltas m0 --deltas m1` 0 расхождений и `m0_e2e.sh --expect-anon 1` зелёный.

Информативные `perf.py --compare --runs 5` (не блокируют, результат в `progress.md`) — после T-8b и после T-12b; обязательный — T-14.

**Запуски агента (один агент за раз, связанные задачи вместе):**

| Запуск | Задачи | Почему вместе | Модель |
|---|---|---|---|
| R1 | T-1, T-2 | Только инструменты, данные и baseline (Python, эмулятор); код демона не меняется | Sonnet |
| R1-review | ревью `legacy-route-policy.json` | prerequisite спецификации: один security-expert, не панель | Opus |
| R2 | T-3, T-4 | Ядро роутера/middleware и интеграция в сервер — один слой, host-тесты; `main.cpp` не трогается (совместимая перегрузка `start`) | Sonnet |
| R3 | T-5, T-6, T-7 | Переходный роутер и шаги 1–2 миграции — один контекст `main.cpp` | Sonnet |
| R4 | T-8a, T-8b | Шаг 3 (домены); при нехватке контекста — два запуска по таблице доменов | Sonnet |
| R5 | T-9, T-10 | `/api/v1/info`, ошибки и OpenAPI/Redocly — один контракт | Sonnet |
| R6 | T-11, T-12a | Шина и транспорт (единственный писатель, очередь, адаптер) — host-only | Sonnet |
| R7 | T-12b, T-13 | Миграция издателей в `main.cpp`, затем приоритеты/xrun (зависят от неё) | Sonnet |
| R8 | T-14, T-15 | CI-сводка, e2e и perf закрытия вехи, документация | Sonnet |
| gates | `/finalize` (экономный, как в M0), acceptance (`test-runner`) | после R8 | по правилам |

## Assumptions

- ASSUMPTION: «приоритеты аудиопотоков» из roadmap = `nice −16` для потоков захвата/воспроизведения + имена потоков + счётчики xrun — так формулировка roadmap становится проверяемой; откат — убрать `apply_current_thread` в аудио-потоках.
- ASSUMPTION: `/api/bootanim/upload` остаётся в памяти (≤ 24 МБ), хотя текст AC-11 называет его `body_file` — сохраняется фактическое прежнее поведение; запись в Change log спецификации; откат — `body_file: true` в политике + правка обработчика.
- ASSUMPTION: `X-Content-SHA256` опционален до M2b; откат — сделать обязательным для `body_file` в политике.
- ASSUMPTION: в M1 `spkiSha256 = ""` и `tls = "initializing"`; откат — убрать поле до M2a (дельта схемы).
- ASSUMPTION: AC-22 (`id`) реализуется в M1 досрочно, т. к. нужен `/info`.
- ASSUMPTION: legacy `/ws` при `ResyncNeeded` получает свежий снимок `telemetry` вместо `resync`.
- ASSUMPTION: в сборке `ANON=OFF` legacy `/ws` и статика веб-UI остаются доступными без токена (только host/origin), как в M0 и в тексте AC-13; откат — требовать токен на `/ws` (поведение M3).
- ASSUMPTION: в M1 `audit`-middleware в продакшне ничего не пишет (`NullAuditSink`); откат — подключить `audit_log` для отказов.

## Open Questions

- [non-blocking] Решения владельца в M1 не требуются: Redocly одобрен (пин `2.79.0`, проверка выполнена, §Dependencies), остальное — технические решения выше.
- [non-blocking] Точное поведение `POST /api/plugins/<неизвестный подпуть>` — читается из кода в T-7 и фиксируется тестом.
- [non-blocking] Наличие `AAudioStream_getXRunCount` в `libaaudio.so` Android 9 эмулятора/станции — если символа нет, `playback` = `null` (T-13, HW-M1).

## Review (единый сводный ревьюер, 2026-11-30)

Вердикт: PASS. Находки: BLOCK 1, MAJOR 2, MINOR 3 — все исправлены в плане.

- BLOCK: порядок T-4 (WS → `501` → `OPTIONS` → статика → цепочка) отдавал статику/`OPTIONS`/`501` без host/origin-проверки — регресс M0 (DNS-rebinding). Исправлено: проверка для всех запросов сразу после заголовков (§3, §4), тест на каждую категорию ответов (T-4).
- MAJOR: поведение default-сборки (`ANON=OFF`) для `/ws`/статики и последствия для эмуляторной приёмки лаунчера до M3 не были описаны явно; рецепты dev-сборки — «если описывает». Исправлено: §9, T-5 (WARN на старте, тест `/ws`/статики), T-15 (обязательный проход по рецептам), Assumptions.
- MAJOR: TSan не покрывал интеграционные тесты единственного писателя (`ws_legacy_adapter_it`, `ws_stalled_client_it`, `http_server_router_it`). Исправлено: Testing strategy, T-4/T-12a/T-14.
- MINOR: `GET /api/v1/info` требует явный `security: []` (проверено на Redocly); perf только в T-14 — добавлены информативные замеры после T-8b/T-12b; HW-M1 с `ANON=ON` на станции — риск и защита записаны. Redocly: пин `2.79.0` по решению оркестратора (§Dependencies).
- Проверено без замечаний: покрытие AC-9…AC-19 (+AC-22 досрочно, с записью в Change log) задачами с тестами; нет TLS/токенов/сопряжения в M1; нет циклов в порядке T-1…T-15; release-защита `ANON:0` уже есть в `check_release_binary.py` (M0) и входит в DoD (arm64).

