# Tasks: M1 — фундамент демона

> Plan: ./plan.md · Spec AC referenced inline as AC-N (`docs/specs/2026-11-30-platform-foundation-secure-api.md`)
>
> Статус: T-1…T-15 выполнены (`progress.md`), веха закрыта в эмуляторе; HW-M1 открыт.
>
> Порядок строго последовательный: T-1 → T-2 → T-3 → T-4 → T-5 → T-6 → T-7 → T-8a → T-8b → T-9 → T-10 → T-11 → T-12a → T-12b → T-13 → T-14 → T-15. Запуски агента R1…R8 — `plan.md` §Execution order.
>
> **Общий «зелёный» критерий каждой задачи (DoD-ветки):**
> - host: `cmake -S daemon -B daemon/build-host -DOPENSTATION_BUILD_TESTS=ON -DOPENSTATION_ENABLE_SANITIZERS=ON && cmake --build daemon/build-host -j && ctest --test-dir daemon/build-host --output-on-failure` — падают только `alsa_card_discovery_test`, `timezone_db_test` (известные, `docs/plans/m0-network-lockdown/progress.md`);
> - Python: `python3 -m unittest discover -s scripts/tests -t . -p "test_*.py"` и `-s tools/api_baseline/tests -t .`;
> - задачи, меняющие `daemon/src`: NDK x86_64 dev-сборка (`-DANDROID_ABI=x86_64 -DOPENSTATION_SIM=ON -DOPENSTATION_ALLOW_ANON_LOOPBACK=ON`, рецепт — шапка `m0_e2e.sh`), NDK arm64 release-сборка + `python3 scripts/check_release_binary.py daemon/build-ndk/openstationd`, затем в AVD `os28`: `tools/api_baseline/m0_e2e.sh --daemon <x86_64> --expect-anon 1 --skip-perf` зелёный и `python3 -m tools.api_baseline.replay --deltas daemon/tests/contract/m0-deltas.json --deltas daemon/tests/contract/m1-deltas.json` — 0 расхождений (после прогрева ≥ 60 с).
> - Learnings задачи — одной строкой в `progress.md`.

## T-1 — Политика маршрутов, экстрактор по `a78d326`, генератор C++-таблицы
- status: done (R1; ревью политики — R1-review)
- after: none
- files:
  - `docs/api/legacy-route-policy.json` (new)
  - `docs/api/legacy-routes.md` (перегенерация)
  - `tools/api_baseline/extract_routes.py`, `tools/api_baseline/tests/test_extract_routes.py`
  - `tools/api_baseline/gen_route_table.py` (new), `tools/api_baseline/tests/test_gen_route_table.py` (new)
- acceptance:
  - GIVEN `a78d326` WHEN `extract_routes.py --rev a78d326 --markdown` THEN вывод байт-в-байт равен `docs/api/legacy-routes.md` (97 строк: 95 exact + 2 prefix), а чтение идёт через `git show`, не из рабочего дерева
  - THE SYSTEM SHALL иметь в `legacy-route-policy.json` запись ровно для каждого `route_id` таблицы (лишняя или недостающая запись → ненулевой код экстрактора и генератора)
  - THE SYSTEM SHALL заполнять у каждой записи `scope` (`read|control|config|admin|internal|spotter|predicate:<имя>`), `step_up` (`no|yes|predicate:<имя>`), `local_token`, `web_token` (+ `web_message` для `403-with-message`), `local_admin`, `body_limit`, `body_file` по §5 спецификации; `body_limit/body_file`: `post_apps_install` 160 МБ/`true`, `post_bootanim_upload` 24 МБ/`false`, остальные 2 МБ/`false` (прежние лимиты `http_ws_server.cpp:691-701`)
  - THE SYSTEM SHALL помечать каждый мутирующий `admin`-маршрут `step_up: yes|predicate:*`, кроме явного списка исключений §5 (инверсия AC-29 на уровне данных)
  - GIVEN политика WHEN `gen_route_table.py --out <dir>/legacy_route_table.inc` THEN заголовок содержит 97 записей `{method, path, kind, route_id, scope, step_up, body_limit, body_file}`, строки C++ экранированы, порядок детерминирован (повторный запуск — тот же sha256)
  - AND в `legacy-routes.md` нет ни одного «M1-plan»
- check:
  - `python3 -m unittest discover -s tools/api_baseline/tests -t .` (`test_extract_routes`: `--rev`, полнота политики, отсутствие «M1-plan»; `test_gen_route_table`: число записей, экранирование, детерминизм, ошибка на лишний/недостающий `route_id`)
  - **ревью security-expert** (запуск R1-review, один агент Opus) таблицы `scope/step_up/local_token/web_token`; замечания BLOCK/MAJOR исправлены до T-3; итог — строка в `progress.md`
  - (prereq спецификации «legacy-routes.md»; AC-9, AC-12, AC-13; данные для AC-29/31a M2a)

## T-2 — Baseline legacy WS, perf HEAD M0, инструменты проверки M1
- status: done (R1)
- after: T-1
- files:
  - `tools/api_baseline/ws_capture.py` (new), `tools/api_baseline/tests/test_ws_normalize.py` (new)
  - `daemon/tests/contract/ws-baseline/*.json`, `daemon/tests/contract/ws-normalize.json` (new)
  - `tools/api_baseline/replay.py` (несколько `--deltas`), `tools/api_baseline/tests/test_replay_multi_deltas.py` (new)
  - `tools/api_baseline/perf.py` (`--compare`), `tools/api_baseline/tests/test_perf_compare.py` (new)
  - `tools/api_baseline/m0_e2e.sh` (`--expect-anon 0|1`)
  - `tools/api_baseline/m1_e2e.sh` (new, каркас), `daemon/tests/contract/m1-deltas.json` (new, `{}`), `daemon/tests/contract/perf-m0-head.json` (new)
- acceptance:
  - GIVEN демон x86_64 SIM из HEAD M0 (`57b8588`, без правок `daemon/`) в AVD `os28` WHEN `ws_capture.py` подключается к legacy `/ws` (`Host: 127.0.0.1:8080`) и триггерит события (telemetry — ожидание; `log` — любое действие; `weather_event` — `GET /api/weather` без `silent`; `timer_fired` — таймер 2 с через `POST /api/timers`; `alarm_fired` — будильник на ближайшую минуту; `ota` — `POST /api/ota/check`; событие ассистента — `POST /api/assistant/text` без ключа) THEN в `ws-baseline/` лежат нормализованные образцы каждого полученного типа + статистика telemetry (минимальный интервал, доля «без изменений», интервал heartbeat)
  - AND тип, который в эмуляторе не триггерится, явно перечислен в `ws-normalize.json` как `untriggerable: <причина>` (не пропущен молча); для него T-12a пишет host-golden-тест адаптера
  - AND два захвата подряд дают 0 расхождений после нормализации
  - THE SYSTEM SHALL принимать в `replay.py` `--deltas` несколько раз (объединение), поведение с одним файлом не меняется
  - THE SYSTEM SHALL в `perf.py --compare <baseline.json>` считать порог `max(median×1.2, median+пол)` (полы: p95 `/api/status` +5 мс; CPU ws0/ws1 +1 п.п.; RSS +8 МБ = 8192 КБ) и возвращать 0, если для каждой метрики ≥ 4 из 5 прогонов ≤ порога (AC-19)
  - THE SYSTEM SHALL в `m0_e2e.sh --expect-anon N` ожидать `ANON:N` в маркере и `ALLOW_ANON_LOOPBACK=N`; без флага — `0` (прежнее поведение); прочие проверки не меняются
  - AND `perf-m0-head.json` снят `perf.py` на HEAD M0 (5 прогонов, 60 с CPU) — информативно
  - AND коммит с WS-baseline предшествует любому коммиту T-3+ с изменениями `daemon/src`
- check:
  - `test_ws_normalize`, `test_replay_multi_deltas`, `test_perf_compare` (синтетические прогоны: 4/5 проходят → 0; 3/5 → 1; пол доминирует при малом baseline)
  - `m0_e2e.sh --daemon <M0 x86_64> --skip-perf` (без `--expect-anon`) — по-прежнему 68 PASS
  - `bash -n tools/api_baseline/m1_e2e.sh`
  - (AC-16 baseline, AC-19 инструмент; дельты проверок M0 — `plan.md` §9)

## T-3 — Ядро роутера, middleware, порты, предикаты (host-only)
- status: done (R2)
- after: T-2
- files:
  - `daemon/src/api/router.{hpp,cpp}`, `daemon/src/api/route_context.hpp`
  - `daemon/src/api/middleware/{audit,rate_limit_ip,host_check,auth,scope,step_up,rate_limit_token}.{hpp,cpp}`
  - `daemon/src/api/scope_predicates.{hpp,cpp}`
  - `daemon/src/core/ports.hpp`
  - `daemon/CMakeLists.txt` (генерация `legacy_route_table.inc` в общей части `if(ANDROID OR OPENSTATION_BUILD_TESTS)`, цель `legacy_route_table_gen`; новые тесты)
  - `daemon/tests/{router_dispatch_test,three_step_dispatch_test,default_deny_test,scope_predicates_test,host_check_test}.cpp`
- acceptance:
  - THE SYSTEM SHALL сопоставлять маршрут: точный путь → самый длинный префикс; метод `ANY` совпадает с любым; несовпадение метода → «нет маршрута» (legacy-404)
  - GIVEN каждая строка `docs/api/legacy-routes.md` WHEN роутер с таблицей из `legacy_route_table.inc` сопоставляет `(method, path)` (для префиксов — путь `<prefix>x`) THEN результат — ожидаемый `route_id` (AC-9)
  - THE SYSTEM SHALL завершать регистрацию `fatal`, если у `RouteSpec` нет `required_scope` или `route_id` нет в таблице политики (AC-12; тест — death-test через `fork`)
  - THE SYSTEM SHALL монтировать один `RouteSpec` под несколькими префиксами (тест сравнивает указатели) и отказывать в монтировании `compat`, пока `AuthMode != tokens` (AC-12)
  - GIVEN фейковые порты (аутентификатор с токенами, step-up, лимитеры, аудит-sink) WHEN выполняется цепочка THEN порядок шагов ровно `audit → rate_limit_ip → host_check (loopback) → auth → scope(грубо)` | тело | `scope(тонко) → needs_step_up → rate_limit_token → step_up → handler`, `audit` видит и отказы, `rate_limit_ip` вызывается до `auth` (AC-10, AC-13)
  - THE SYSTEM SHALL в `NoTokenAuthenticator`: без `Authorization` → `anonymous_local` только если скомпилировано `OPENSTATION_ALLOW_ANON_LOOPBACK=1`, маршрут legacy, слушатель loopback и `legacyLoopbackAuth=="off"`; иначе `anonymous`; с `Authorization` → `401 unauthorized`; `anonymous_local` никогда для `/api/v1/*` (AC-13)
  - THE SYSTEM SHALL в `host_check` повторять M0 1:1: `Host` `127.0.0.1:<port>|localhost:<port>`, HTTP/1.0 — также пустой/голый, HTTP/1.1 без `Host` → `400 bad_request`, чужой `Origin` или `Sec-Fetch-Site: cross-site` → `403 origin_forbidden`, иначе `403 host_forbidden`
  - THE SYSTEM SHALL в `scope_predicates`: `config_keys` (admin-ключи §5 → `admin`+step-up, иначе `config`), `ota_check_repo`, `receivers_install` — по разобранному телу
- check:
  - ctest: `router_dispatch_test` (все 97 строк таблицы), `three_step_dispatch_test`, `default_deny_test`, `scope_predicates_test` (таблица ключей, вложенные объекты, пустое тело), `host_check_test` (таблица случаев M0 T-8)
  - `daemon/src/api/*` не включает `hw/*`, `main.cpp`-символы (grep `#include` в CI-правиле T-14)
  - (AC-9 часть, AC-10 логика, AC-12, AC-13 логика)

## T-4 — `HttpWsServer`: `IRequestRouter`, три фазы, тестовые счётчики
- status: done (R2)
- after: T-3
- files:
  - `daemon/src/web/http_ws_server.{hpp,cpp}`
  - `daemon/CMakeLists.txt` (`OPENSTATION_TEST_COUNTERS` — define только тестовых целей)
  - `daemon/tests/http_server_router_it.cpp` (new), `daemon/tests/http_bind_test.cpp` (обновить)
  - `scripts/check_release_binary.py`, `scripts/tests/test_check_release_binary.py` (маркер `openstation-test-counters` запрещён)
- acceptance:
  - THE SYSTEM SHALL обрабатывать соединение в порядке: заголовки → **`host_origin_decision` для всех запросов (как M0, до любых ответов)** → WS-апгрейд `/ws` → chunked `501` → `OPTIONS` `204` без CORS-заголовков → статика (не `/api/`) → `on_headers` (маршрут, `413 body_too_large` по `Content-Length` > `body_limit` до чтения тела, шаг 1) → тело по `RouteSpec` → `on_body`
  - THE SYSTEM SHALL помечать любой отказ до полного чтения тела `must_close` и закрывать соединение
  - THE SYSTEM SHALL сохранять перегрузку `start(port, ApiHandler, ws_cb)` через `LegacyLambdaRouter` с прежними лимитами (160 МБ `body_file` для `/api/apps/install`, 24 МБ в память для `/api/bootanim/upload`, 2 МБ остальные), поэтому `main.cpp` не меняется и replay = 0
  - THE SYSTEM SHALL при наличии `X-Content-SHA256` у `body_file` считать SHA-256 на лету и отвечать `400 body_hash_mismatch` с удалением файла при несовпадении
  - GIVEN тестовый роутер с фейковым аутентификатором (integration, реальный сокет):
    - `body_file`: `POST /api/apps/install`, `Content-Length: 100000000`, без нужного scope → `401` или `403`, прочитано ≤ 64 КБ тела (счётчик), соединение закрыто (AC-10);
    - не-`body_file` без токена → `401`, прочитано 0 байт (AC-10);
    - токен без `admin`, `POST /api/config` с admin-ключом → `403` после чтения тела ≤ `body_limit` (AC-10);
    - `Content-Length` > `body_limit` → `413` до чтения тела (AC-10);
    - стриминг 160 МБ в `body_file` и 24 МБ `bootanim/upload` в память проходят; прочие маршруты до 2 МБ; chunked → `501`; неизвестный legacy-путь → `404 {"error":"unknown endpoint"}`; `OPTIONS` → `204` без CORS (AC-11)
  - GIVEN чужой `Host` (DNS-rebinding) или чужой `Origin` WHEN запрос на статику веб-UI, `OPTIONS`, chunked-POST, неизвестный `/api/…`, `/ws`-апгрейд THEN `403 host_forbidden|origin_forbidden` во всех пяти случаях (инвариант M0), тело не читается
  - AND release-бинарь не содержит маркера тестовых счётчиков
- check:
  - ctest `http_server_router_it` (в т. ч. под TSan), `http_bind_test`; `test_check_release_binary`
  - DoD-ветки (replay 0, `m0_e2e.sh --expect-anon 1` зелёный; на этой задаче ANON ещё ни на что не влияет)
  - (AC-10, AC-11)

## T-5 — Переходный роутер в `main.cpp`
- status: done (R3)
- after: T-4
- files:
  - `daemon/src/main.cpp` (создание `Router`, цепочки, портов; три временных маршрута вокруг старой лямбды)
  - `daemon/src/web/http_ws_server.{hpp,cpp}` (удаление перегрузки `ApiHandler` и `LegacyLambdaRouter`)
  - `daemon/tests/legacy_chain_it.cpp` (new)
  - `daemon/src/api/legacy_chain.hpp` (new, фактически: `ChainRequestRouter` — адаптер `IRequestRouter` над Router+Chain, общий для `main.cpp` и теста)
  - `tools/api_baseline/m1_e2e.sh` (проверки цепочки)
- acceptance:
  - THE SYSTEM SHALL обслуживать все legacy-маршруты через `Router` тремя временными `RouteSpec`: exact `POST /api/apps/install` (160 МБ, `body_file`), exact `POST /api/bootanim/upload` (24 МБ), prefix `/api/` (2 МБ), все со `scope=admin`, вызывающими прежнюю лямбду без изменений
  - GIVEN dev-сборка `ALLOW_ANON_LOOPBACK=ON` WHEN legacy-запрос с loopback без токена THEN поведение как раньше (`anonymous_local`), replay 0 (AC-13)
  - GIVEN сборка `ALLOW_ANON_LOOPBACK=OFF` WHEN legacy-запрос без токена THEN `401 {"error":"unauthorized"}` до чтения тела (AC-13, охрана компиляции)
  - GIVEN запрос с `Authorization` WHEN любой маршрут THEN `401` (M1: токенов нет)
  - AND legacy `/ws` и статика веб-UI работают как раньше **в обеих сборках** (`ANON=ON` и `OFF`): они не проходят `auth`, только host/origin (§9 плана)
  - AND при `ANON=ON` демон пишет на старте `WARN anonymous loopback auth ENABLED (dev build, not for release)`
- check:
  - ctest `legacy_chain_it` (host: `Host`/`Origin`-правила, `anonymous_local` вкл/выкл на двух сборках тестовой цели, `Authorization` → `401`, legacy `/ws` апгрейд)
  - DoD-ветки; `m1_e2e.sh`: `/api/status` без токена `200` (ANON=ON), в `ANON=OFF`-прогоне `401`, а `/ws` и `/` отвечают, `Authorization: Bearer x` → `401`, установка APK через `/api/apps/install_path` проходит
  - (AC-13 loopback-часть)

## T-6 — Миграция, шаг 1: именованные функции в `main.cpp`
- status: done (R3)
- after: T-5
- files:
  - `daemon/src/main.cpp`
- acceptance:
  - THE SYSTEM SHALL иметь каждую ветку `if (req.path == …)` старой лямбды оформленной как именованная функция `h_<route_id>` внутри `main()` с прежним захватом `[&]`; if-цепочка вызывает функции в прежнем порядке
  - AND тела функций перенесены дословно: `git diff --color-moved=plain` не показывает изменённых строк, кроме объявлений функций и вызовов
  - AND `POST /api/plugins/` (охранник `main.cpp:4457-4464`) оформлен как функция-охранник, вызываемая перед вложенными маршрутами
- check:
  - `git diff --color-moved=plain HEAD~1 -- daemon/src/main.cpp` приложен к описанию коммита (сводка: только объявления/вызовы)
  - DoD-ветки (replay 0, `m0_e2e.sh`, `m1_e2e.sh`)
  - (AC-9, шаг 1 трёхшаговой миграции §2)

## T-7 — Миграция, шаг 2: таблица роутера вместо if-цепочки
- status: done (R3)
- after: T-6
- files:
  - `daemon/src/main.cpp`
  - `daemon/src/api/router.{hpp,cpp}` (`bind_handler(route_id, fn)`, `route_guard`, проверка полноты при старте, `--list-routes`)
  - `daemon/tests/router_dispatch_test.cpp` (охранник плагинов, fallback префикса)
  - `tools/api_baseline/m1_e2e.sh`
- acceptance:
  - THE SYSTEM SHALL регистрировать legacy-маршруты по `route_id` из `generated/legacy_route_table.inc` и `bind_handler`; временные три маршрута T-5 удалены
  - THE SYSTEM SHALL при старте завершаться `fatal`, если у строки таблицы нет обработчика или у обработчика нет строки (default-deny, AC-12)
  - THE SYSTEM SHALL не содержать `req.path ==` в `daemon/src/main.cpp` (AC-9)
  - THE SYSTEM SHALL обслуживать `ANY /api/music/spotify/` одним префиксным маршрутом → `spotify_music.handle(req)` с прежней постобработкой `command` (`main.cpp:4219-4229`)
  - THE SYSTEM SHALL применять охранник `plugins_same_origin` ко всем `post_plugins_*`; неизвестный `POST /api/plugins/<x>` отвечает тем же, что до миграции (поведение считывается из кода и фиксируется тестом)
  - THE SYSTEM SHALL печатать по `openstationd --list-routes` все смонтированные маршруты (`method prefix+path route_id scope`)
- check:
  - `grep -c 'req.path ==' daemon/src/main.cpp` = 0
  - ctest `router_dispatch_test` (+ охранник, fallback)
  - эмулятор: `--list-routes` содержит 97 legacy-строк; DoD-ветки; `m1_e2e.sh`: `POST /api/plugins/install` с `Content-Type: text/plain` → прежний `403`
  - (AC-9, AC-12)

## T-8a — Миграция, шаг 3 (часть 1): домены `status_config`, `setup_system`, `ota_apps_plugins`
- status: done (R4)
- after: T-7
- files:
  - `daemon/src/api/legacy/{status_config,setup_system,ota_apps_plugins}_{routes.cpp,deps.hpp}` (new)
  - `daemon/src/main.cpp`, `daemon/CMakeLists.txt`
  - `tools/api_baseline/list_captures.py` (new), `tools/api_baseline/tests/test_list_captures.py` (new)
- acceptance:
  - THE SYSTEM SHALL переносить обработчики домена в `api/legacy/<domain>_routes.cpp` с функцией `register_<domain>_routes(Router&, <Domain>Deps&)`; `<Domain>Deps` содержит только ссылки/указатели/колбэки, которые используют обработчики домена (по перечню `list_captures.py`)
  - AND логика обработчиков не меняется: `git diff --color-moved=plain` — только перенос плюс замена обращений к захваченным переменным на `deps.<имя>`; порядок блокировок (`config_apply_mu` → `cfg_mu`) сохранён
  - AND перечень захватов (`list_captures.py` по каждому обработчику) приложен к описанию коммита
  - AND один домен — один коммит; после каждого коммита DoD-ветки
- check:
  - `test_list_captures` (фикстура лямбды с локальными переменными)
  - DoD-ветки после каждого домена; `m1_e2e.sh` (статус, конфиг, OTA status, установка APK, плагины)
  - (шаг 3 трёхшаговой миграции §2; AC-9)

## T-8b — Миграция, шаг 3 (часть 2): домены `device_misc`, `music_audio`, `assistant`, `input_bt`
- status: done (R4)
- after: T-8a
- files:
  - `daemon/src/api/legacy/{device_misc,music_audio,assistant,input_bt}_{routes.cpp,deps.hpp}` (new)
  - `daemon/src/main.cpp`, `daemon/CMakeLists.txt`
- acceptance:
  - то же, что T-8a, для оставшихся доменов; legacy-WS-команды (`key`, `mouse_*`, `mute_toggle`) переезжают в `input_bt` (`handle_legacy_ws_command(InputBtDeps&, msg)`)
  - THE SYSTEM SHALL после задачи не иметь в `main.cpp` тел legacy-обработчиков: только создание объектов, `XxxDeps`, `register_*_routes`, главный цикл (grep `HttpResponse::json(` в `main.cpp` — 0; каждое оставшееся вхождение объясняется в описании коммита)
- check:
  - `grep -c 'HttpResponse::json(' daemon/src/main.cpp` = 0 (или перечень с объяснением в коммите)
  - DoD-ветки; `m1_e2e.sh` (музыка/громкость, таймер, пульт `key`, Bluetooth status); информативно `perf.py --compare --runs 5` → `progress.md`
  - (AC-9; Affected Modules спецификации: `main.cpp` — композиционный корень)

## T-9 — `/api/v1/info`, ошибки v1, идентичность станции
- status: done (R5)
- after: T-8b
- files:
  - `daemon/src/api/v1/{info_routes.cpp,errors.hpp,errors.cpp}`, `daemon/src/api/error_messages.hpp` (new)
  - `daemon/src/security/station_identity.{hpp,cpp}` (new)
  - `daemon/src/main.cpp` (монтирование v1 на loopback, `IStationInfo`)
  - `daemon/tests/{v1_errors_test,info_routes_test,station_identity_test}.cpp` (new), `daemon/tests/legacy_chain_it.cpp` (v1-кейсы)
- acceptance:
  - GIVEN loopback без аутентификации WHEN `GET /api/v1/info` THEN `200` и `{"ok":true,"data":{"id","name","model":"yandexstation_2","fw","apiVersion":1,"tls":"initializing","pairing":{"windowOpen":false,"clients":0,"maxClients":8},"provisioning":{"bleAvailable":null},"ota":{"repoTrusted":bool},"spkiSha256":""}}` (AC-17; значения `tls`/`spkiSha256` до M2a — `plan.md` §5)
  - THE SYSTEM SHALL вычислять `id` как первые 8 hex SHA-256(`ro.serialno`); при пустом или `unknown` — из 16 случайных байт `/data/local/openstation/station_id` (`0600`, создаётся один раз); значение стабильно между перезапусками (AC-22, фейковый `IPropertyStore`)
  - THE SYSTEM SHALL отвечать на любую ошибку `/api/v1/*` конвертом `{"ok":false,"error":{"code","message",...extras}}` со статусом из таблицы §Error codes; `retryAfterSec` → также заголовок `Retry-After`; `message` — русский текст из `error_messages.hpp` для каждого кода (AC-17)
  - GIVEN сборка тестовой цели с `ALLOW_ANON_LOOPBACK=ON` WHEN фикстурный защищённый v1-маршрут (`scope=read`) без токена THEN `401` (`anonymous_local` к v1 не применяется, AC-13); неизвестный `/api/v1/x` → v1-`404 not_found`
- check:
  - ctest `v1_errors_test` (каждый код: статус, форма, extras внутри `error`, `Retry-After`), `info_routes_test`, `station_identity_test`, `legacy_chain_it` (v1-кейсы M1)
  - эмулятор: `curl -H 'Host: 127.0.0.1:8080' http://127.0.0.1:18080/api/v1/info` в `m1_e2e.sh` (форма, `id` стабилен после рестарта); DoD-ветки
  - (AC-17, AC-13 v1-часть M1, AC-22)

## T-10 — OpenAPI 3.0.3, Redocly CLI, `openapi_routes_test`
- status: done (R5)
- after: T-9
- files:
  - `docs/api/openapi-v1.yaml`, `docs/api/redocly.yaml` (new)
  - `tools/openapi/{package.json,package-lock.json,check.sh,openapi_routes_test.py}` (new), `.gitignore`
  - `daemon/CMakeLists.txt` (host-цель `v1_routes_dump`), `daemon/tests/v1_routes_dump.cpp` (new)
  - `.github/workflows/ci.yml` (job `openapi-lint`)
- acceptance:
  - THE SYSTEM SHALL описывать в `openapi-v1.yaml` (OpenAPI 3.0.3) все не-compat v1-маршруты M1 (`GET /api/v1/info`), схему ошибок (`code` — перечисление всех кодов §Error codes), ответы `400…500`, `securitySchemes.bearer`, протокол WS v1 в `x-websocket`; у `GET /api/v1/info` явный `security: []` (AC-18)
  - THE SYSTEM SHALL пинить `@redocly/cli` точно `2.79.0` (решение оркестратора: не моложе ~14 дней; `npm audit` = 0, `plan.md` §Dependencies) в `package.json` и `package-lock.json` с `integrity` `sha512-MbaH+fA0…DLHlg==` (сверить с `npm view @redocly/cli@2.79.0 dist.integrity`)
  - GIVEN CI job `openapi-lint` (Node 22, `npm ci --ignore-scripts`, `REDOCLY_TELEMETRY=off`) WHEN `redocly lint --config docs/api/redocly.yaml --format github-actions docs/api/openapi-v1.yaml` THEN код 0; `npm audit --audit-level=moderate` — код 0
  - GIVEN `v1_routes_dump` и `redocly bundle --ext json` WHEN `openapi_routes_test.py` THEN множества `(method, path)` совпадают; отсутствие входа → ненулевой код
- check:
  - `tools/openapi/check.sh` локально (lint + audit + bundle + сверка) — код 0; негативная проба: удалить путь из YAML → тест падает (проверено вручную, записано в `progress.md`)
  - (AC-18 для маршрутов M1; Dependencies-блок плана)

## T-11 — EventBus и MPSC-кольца (host-only)
- after: T-10
- status: done (R6)
- files:
  - `daemon/src/core/{event_bus.hpp,event_bus.cpp,mpsc_ring.hpp}` (new)
  - `daemon/CMakeLists.txt` (`OPENSTATION_ENABLE_TSAN`, взаимоисключающая с ASan; цель `event_bus_flood_test` без санитайзеров)
  - `daemon/tests/{event_bus_test,event_bus_flood_test,mpsc_ring_test}.cpp` (new)
- acceptance:
  - THE SYSTEM SHALL назначать `seq` (глобальный `atomic<uint64_t>`) и доставлять событие под мьютексом топика; внутри топика порядок доставки = порядок `seq` (AC-14)
  - THE SYSTEM SHALL в `subscribe_with_snapshot(topic)` выдавать снимок и затем только события с `seq > snapshot.seq`, без потерь и дублей (AC-14)
  - THE SYSTEM SHALL откладывать публикацию из колбэка подписчика (`thread_local` флаг) и доставлять её после выхода из колбэка, без deadlock (AC-14)
  - THE SYSTEM SHALL сериализовать событие один раз на публикацию и раздавать подписчикам общий буфер
  - THE SYSTEM SHALL в `try_publish` не блокироваться и не вызывать `malloc`; два кольца по 4096 (critical 64 Б, log 256 Б), при переполнении `false` и `bus.dropped++` / `bus.droppedLog++`; диспетчер `os-bus` просыпается через `eventfd` (AC-14)
  - THE SYSTEM SHALL объединять топик `status` (гарантия — последнее значение, пропуски `seq` допустимы)
- check:
  - TSan (`-DOPENSTATION_ENABLE_TSAN=ON`): `event_bus_test` — 4 издателя × 10 000 событий в не объединяемый топик (порядок, без потерь), гонка subscribe/publish (без дублей/пропусков), re-entrancy; `mpsc_ring_test` — 4 производителя × 100 000
  - `event_bus_flood_test` (перехват `malloc`/`operator new` с `thread_local` флагом «запрещено»): 50 000 событий/с из «аудио-потока» 5 с — 0 аллокаций и 0 блокировок (ожидание мьютекса меряется), `bus.dropped` растёт при переполнении (AC-14)
  - (AC-14)

## T-12a — `IConn`, единственный писатель, очередь клиента, адаптер legacy WS (host-only)
- after: T-11
- status: done (R6)
- files:
  - `daemon/src/web/{conn.hpp,plain_conn.cpp,ws_queue.hpp,ws_queue.cpp,ws_bus_adapter.hpp,ws_bus_adapter.cpp}` (new)
  - `daemon/src/web/http_ws_server.{hpp,cpp}` (поток соединения: `poll({fd, eventfd})`, удаление `broadcast_ws_frame`/`send_mu` при сохранении временных `broadcast_ws_text/audio` как обёрток над адаптером до T-12b)
  - `daemon/tests/{ws_queue_test,ws_legacy_adapter_it,ws_stalled_client_it}.cpp` (new)
- acceptance:
  - THE SYSTEM SHALL писать в WS-сокет только из потока этого соединения; `POLLOUT` только при незавершённой записи; частично записанный кадр не отбрасывается; `eventfd` сигналится на переходе «пусто → не пусто» (AC-15, §3 спецификации)
  - THE SYSTEM SHALL ограничивать очередь клиента 256 КБ; клиент без прогресса записи > 2 с отключается `1008`; `status` объединяется; PCM — предвыделенное кольцо кадров, переполнение отбрасывает самый старый целый кадр; прочие топики → `ResyncNeeded`, второй за 10 с → `1008` (AC-15)
  - THE SYSTEM SHALL в адаптере legacy отображать топики в прежние JSON 1:1 и при `ResyncNeeded` ставить свежий снимок `telemetry`; PCM уходит только клиентам с `want_audio`, вне шины (AC-16)
  - THE SYSTEM SHALL проверять при старте `RLIMIT_NOFILE ≥ 4 × 64`
  - GIVEN 8 legacy-клиентов, один не читает 10 с, синтетический главный цикл публикует `status` каждые 10 мс, прогон ≥ 60 с и ≥ 300 итераций THEN p99 итерации ≤ (прогон без клиентов) + 5 мс; p99 «publish → send» у 7 читающих ≤ 300 мс; остановленный отключён; второй `ResyncNeeded` за 10 с → `1008`; пороги p99 — ≥ 4 из 5 прогонов, прочие — в каждом (AC-15)
  - AND для типов из `ws-normalize.json` с `untriggerable` есть host-golden-тест адаптера (JSON байт-в-байт)
- check:
  - TSan: `ws_queue_test`, `ws_legacy_adapter_it`, `ws_stalled_client_it` (режим корректности, 20 с, без порогов p99); ASan: `ws_legacy_adapter_it` (частичная запись, PCM-переполнение, `want_audio`, golden), `ws_stalled_client_it` (полный прогон ≥ 60 с с порогами — в сборке без TSan)
  - DoD-ветки (main.cpp ещё вызывает обёртки; replay 0; WS-сверка с baseline T-2 через `ws_capture.py --compare`)
  - (AC-15, AC-16 часть)

## T-12b — Издатели → шина, Logger, PCM, удаление прямой рассылки
- after: T-12a
- status: done (R7)
- files:
  - `daemon/src/main.cpp` (и `api/legacy/*` — места `broadcast_ws_text` после T-8), `daemon/src/utils/logger.hpp`, `daemon/src/hw/audio_engine.{hpp,cpp}` (PCM-сток)
  - `daemon/src/web/http_ws_server.{hpp,cpp}` (удаление обёрток `broadcast_ws_text/audio`)
  - `daemon/tests/contract/m1-deltas.json` (`get_status.bus`)
- acceptance:
  - THE SYSTEM SHALL публиковать `telemetry`/`assistant`/`timer_fired`/`alarm_fired`/`ota`/`weather_event` через `EventBus`; `broadcast_ws_text` вне `daemon/src/web/ws_bus_adapter.cpp` — 0 (AC-16)
  - THE SYSTEM SHALL в sink Logger только вызывать `try_publish(LogEvent)` (без блокировок сети, без синхронной рассылки) (AC-14)
  - THE SYSTEM SHALL вызывать `build_status_json()` для `status` только при наличии подписчиков; telemetry — ≥ 200 мс при изменении, heartbeat 1 с (AC-15, AC-16)
  - THE SYSTEM SHALL отдавать PCM capture-потока в кольца клиентов без `malloc` и блокирующих мьютексов (AC-14, AC-16)
  - AND `/api/status.bus = {dropped, droppedLog}`, дельта записана в `m1-deltas.json` с `ac: AC-14`
  - AND legacy `/ws` (веб-UI) получает прежние JSON: `ws_capture.py --compare` против `ws-baseline/` — 0 расхождений, статистика telemetry в допусках baseline (AC-16)
- check:
  - `grep -rn 'broadcast_ws_text' daemon/src | grep -v 'web/ws_bus_adapter.cpp'` — пусто
  - DoD-ветки; `ws_capture.py --compare`; информативно `perf.py --compare --runs 5` → `progress.md`; `m1_e2e.sh`: веб-UI `/ws` получает telemetry, `bus.dropped` есть в `/api/status`
  - (AC-14, AC-15, AC-16)

## T-13 — Приоритеты аудиопотоков, имена потоков, счётчики xrun
- after: T-12b
- status: done (R7)
- files:
  - `daemon/src/core/thread_priority.{hpp,cpp}` (new), `daemon/tests/thread_priority_test.cpp` (new)
  - `daemon/src/hw/audio_engine.{hpp,cpp}`, `daemon/src/core/event_bus.cpp`, `daemon/src/web/http_ws_server.cpp` (роли потоков)
  - `daemon/src/main.cpp` (`build_status_json`: `audio.xruns`), `daemon/tests/contract/m1-deltas.json`
- acceptance:
  - THE SYSTEM SHALL выставлять потокам захвата и воспроизведения `nice −16` (`setpriority(PRIO_PROCESS, gettid(), …)`) и имена `os-audio-cap`/`os-audio-play`; диспетчеру шины — `os-bus`, nice 0; потокам соединений — `os-http`, nice 0; ошибка `setpriority` — лог `WARN`, не фатальна
  - THE SYSTEM SHALL не использовать `SCHED_FIFO`/`SCHED_RR`
  - THE SYSTEM SHALL считать xrun захвата (ветка `EPIPE/ESTRPIPE`) и воспроизведения (ALSA `EPIPE`; AAudio `AAudioStream_getXRunCount`, если символ есть, иначе `null`) и отдавать `/api/status.audio.xruns = {capture, playback}`; дельта в `m1-deltas.json`
- check:
  - ctest `thread_priority_test` (таблица ролей; применение к текущему потоку на хосте без root — ожидаемая ошибка обрабатывается)
  - эмулятор (`m1_e2e.sh`): `/proc/<pid>/task/*/comm` содержит `os-audio-cap`, `os-audio-play`, `os-bus`; поле 19 `stat` у аудио-потоков = −16; `audio.xruns` присутствует
  - DoD-ветки; `perf.py --compare` (информативно до T-14)
  - (roadmap M1 «приоритеты аудиопотоков»; AC-14 «без инверсии приоритетов»; вход HW-3)

## T-14 — CI-сводка, e2e и perf закрытия вехи
- after: T-13
- files:
  - `.github/workflows/ci.yml` (job TSan; grep-правила AC-9/AC-16; запрет `#include "hw/` в `daemon/src/api/` и `daemon/src/core/`; Python-тесты `tools/openapi`)
  - `tools/api_baseline/m1_e2e.sh` (финал), `progress.md`
- acceptance:
  - THE SYSTEM SHALL в CI собирать и запускать TSan-набор (`event_bus_test`, `ws_queue_test`, `mpsc_ring_test`, `http_server_router_it`, `ws_legacy_adapter_it`, `ws_stalled_client_it` в режиме корректности) отдельной конфигурацией
  - THE SYSTEM SHALL в CI падать, если `req.path ==` есть в `main.cpp`, `broadcast_ws_text` есть вне адаптера, `api/`/`core/` включают `hw/*`
  - GIVEN эмулятор и dev-сборка x86_64 WHEN `m1_e2e.sh --daemon <x86_64>` THEN все проверки PASS: `--list-routes` (97 legacy + v1), цепочка (Host/Origin, `Authorization` → 401), `/api/v1/info` (форма, стабильный `id`), legacy `/ws` с 8 клиентами и 1 остановленным (остановленный отключён, демон отвечает), WS-сверка, потоки/приоритеты, `audio.xruns`, `bus`
  - AND `m0_e2e.sh --expect-anon 1` — все PASS; replay `--deltas m0 --deltas m1` — 0 расхождений; `m0-deltas.json` не изменён с M0
  - AND `perf.py --compare daemon/tests/contract/perf-baseline.json --runs 5` — код 0 (AC-19), вывод записан в `progress.md`
- check:
  - вывод `m1_e2e.sh`, `m0_e2e.sh`, replay, `perf.py --compare` в `progress.md`
  - (AC-19; сводная проверка AC-9…AC-18)

## T-15 — Документация и спецификация
- after: T-14
- files:
  - `docs/capabilities/02-api-reference.md` (роутер, `/api/v1/info`, конверт ошибок, `bus`, `audio.xruns`)
  - `docs/specs/2026-11-30-platform-foundation-secure-api.md` — только `## Change log` (AC-11 bootanim в памяти; `spkiSha256:""`/`tls:"initializing"` до M2a; AC-22 досрочно; legacy `ResyncNeeded` = снимок `telemetry`; `X-Content-SHA256` опционален до M2b; HTTP/1.0 `Host` из M0)
  - `docs/plans/roadmap.md` (статус M1)
  - `README.md`, `progress.md` (рецепты), `m0_e2e.sh`/`m1_e2e.sh` (шапки), deploy/build-скрипты эмулятора — **обязательный проход** `grep -rn 'OPENSTATION_SIM\|cmake.*ANDROID_ABI'`: каждая эмуляторная/dev-сборка явно получает `-DOPENSTATION_ALLOW_ANON_LOOPBACK=ON` (иначе лаунчер/веб-UI в эмуляторе получат `401` до M3); release-рецепты флаг не получают
- acceptance:
  - THE SYSTEM SHALL не оставлять в документации описаний, расходящихся с кодом (`main.cpp:3956–5667` и «одна лямбда» → роутер)
  - AND `docs/specs/2026-11-30-tv-launcher-rewrite.md` не изменён
- check:
  - `git diff --stat` T-15 — только перечисленные файлы
  - (документация, `code-policies.md`)

## Gates (после T-15)
- Quality gate: `/finalize` (экономный, как в M0: один ревьюер Sonnet по диффу M1 + security-expert по путям `api/middleware/*`, `auth`, `host_check`).
- Acceptance gate: `test-runner` — host ctest (ASan и TSan), Python, `tools/openapi/check.sh`, NDK arm64 + `check_release_binary.py`, `m1_e2e.sh`, `m0_e2e.sh --expect-anon 1`, replay, `perf.py --compare`.
