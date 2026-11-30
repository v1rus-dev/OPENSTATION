# Progress: M1 — фундамент демона

> Plan: ./plan.md · Tasks: ./tasks.md

## Status

Порядок (строго последовательный, один агент за раз): T-1 → T-2 → T-3 → T-4 → T-5 → T-6 → T-7 → T-8a → T-8b → T-9 → T-10 → T-11 → T-12a → T-12b → T-13 → T-14 → T-15. Запуски: R1 (T-1, T-2) · R1-review (security-expert, политика) · R2 (T-3, T-4) · R3 (T-5…T-7) · R4 (T-8a, T-8b) · R5 (T-9, T-10) · R6 (T-11, T-12a) · R7 (T-12b, T-13) · R8 (T-14, T-15).

- [x] T-1 — Политика маршрутов, экстрактор по `a78d326`, генератор C++-таблицы
- [x] R1-review — ревью `legacy-route-policy.json` (security-expert); решения владельца применены (см. ниже)
- [x] T-2 — Baseline legacy WS, perf HEAD M0, инструменты проверки M1
- [x] T-3 — Ядро роутера, middleware, порты, предикаты (host-only)
- [x] T-4 — `HttpWsServer`: `IRequestRouter`, три фазы, тестовые счётчики
- [x] T-5 — Переходный роутер в `main.cpp`
- [x] T-6 — Миграция, шаг 1: именованные функции
- [x] T-7 — Миграция, шаг 2: таблица роутера вместо if-цепочки
- [ ] T-8a — Миграция, шаг 3: `status_config`, `setup_system`, `ota_apps_plugins`
- [ ] T-8b — Миграция, шаг 3: `device_misc`, `music_audio`, `assistant`, `input_bt`
- [ ] T-9 — `/api/v1/info`, ошибки v1, идентичность станции
- [ ] T-10 — OpenAPI 3.0.3, Redocly CLI, `openapi_routes_test`
- [x] T-11 — EventBus и MPSC-кольца
- [x] T-12a — `IConn`, единственный писатель, очередь клиента, адаптер legacy WS
- [ ] T-12b — Издатели → шина, Logger, PCM
- [ ] T-13 — Приоритеты аудиопотоков, имена потоков, счётчики xrun
- [ ] T-14 — CI-сводка, e2e и perf закрытия вехи
- [ ] T-15 — Документация и спецификация
- [ ] Quality gate (`/finalize`)
- [ ] Acceptance gate (`test-runner`)

## R1-review (security-expert, политика маршрутов)
Вердикт: ESCALATE (BLOCK/MAJOR в таблице нет; открыты 3 вопроса политики владельцу). Правок в `legacy-route-policy.json` не внесено: механических несоответствий AC-31a/§5 не найдено (local_admin-набор = AC-31a; admin-POST все со step-up; лимиты тел: 2 МиБ, bootanim/upload 24 МиБ, apps/install 160 МиБ body_file).
- misc/status: read корректно (нативный токен имеет `read`); AC-31a перечисляет его в local_admin избыточно — поправить текст спецификации в T-15.
- spotify/callback: `finish` проверяет `state`; в M3 маршрут должен быть исключением из auth только при одноразовом `state`, выданном login (control).
- assistant/trigger: T-3 `required_scope` = `control` ИЛИ `spotter` (в JSON это только в `note`).
- remote/pair|forget: оставить `control` (рекомендация), дописать в §5.
- bootanim/preview: исключение из step-up не нужно (закрытый явный список §5), остаётся admin+step-up.
- Низкий риск: bootanim/upload читается в память (24 МиБ) до step-up (AC-10 шаг 2) — при желании сделать body_file.
- Открыто владельцу: system/dns и system/wifi_adb для нативного токена (см. отчёт ревью); решение блокирует M2a, не T-3.
- Ограничение сессии: у ревьюера не было Bash — генератор/тесты/коммит не запускались.

### Решения владельца по R1-review (2026-11-30, применены в коммите `feat(api): M1 scope policy — owner decisions R1-review`)
- `POST system/dns`: нативному токену лаунчера разрешено, local_admin БЕЗ step-up (`local_token: allowed`, `local_admin: true`; `step_up: yes` для остальных токенов).
- `POST system/wifi_adb`: нативному токену лаунчера разрешено, но ВСЕГДА со step-up на станции, как `agent_mode` (`local_token: step-up`, `local_admin: true`).
- ОТКЛОНЕНИЕ от AC-31a (список local_admin дополнен `system/dns` и `system/wifi_adb`): пойдёт в Change log спецификации в T-15 вместе с остальными пунктами R1-review: `misc/status` в тексте AC-31a (read, не local_admin), `remote/pair|forget` в §5 (scope `control`), `spotify/callback` — одноразовый `state`, выданный login, к M3.
- `assistant/trigger`: `required_scope` = `control` ИЛИ `spotter` — машиночитаемо делается в T-3.

## Pre-existing test failures (tracked, из M0)
- `alsa_card_discovery_test` — ASan global-buffer-overflow в самом тесте (`daemon/tests/alsa_card_discovery_test.cpp:90`).
- `timezone_db_test` — нет tz-базы в хост-окружении (`daemon/tests/timezone_db_test.cpp:7`).

## Milestone status
- closed-emulator: no
- closed-hw: no (needs HW-M1; вход HW-3)

## Рецепты (из M0, актуальны для M1)
- Эмулятор: AVD `os28`, `adb root`, `adb forward tcp:18080 tcp:8080`; запросы с `Host: 127.0.0.1:8080`.
- Dev-сборка M1 для эмулятора (ОБЯЗАТЕЛЬНО с ANON=ON, иначе лаунчер/веб-UI получают 401 до M3): NDK x86_64 + `-DOPENSTATION_SIM=ON -DOPENSTATION_ALLOW_ANON_LOOPBACK=ON` (рецепт NDK — шапка `tools/api_baseline/m0_e2e.sh`); release-проверка — arm64 + `scripts/check_release_binary.py` (`ANON:0`).
- Replay: после рестарта демона ждать ≥ 60 с (фоновая проверка OTA); `--deltas` для M0 и M1.
- «Свежая установка» в эмуляторе = нет `config.json`, `secrets.json` и `.last_booted_fw_ver`.
- Демон при очистке ADB TCP перезапускает adbd — `m0_e2e.sh` делает `adb_sync`.
- Лаунчер: `cd launcher && JAVA_HOME=/usr/lib/jvm/java-21-openjdk ANDROID_HOME=$HOME/Android/Sdk ./gradlew :app:assembleDebug` (в M1 лаунчер не меняется).
- Redocly: `cd tools/openapi && npm ci --ignore-scripts && REDOCLY_TELEMETRY=off npx --no-install redocly lint --config ../../docs/api/redocly.yaml ../../docs/api/openapi-v1.yaml`.

## HW-M1 чек-лист
- [ ] демон (dev-сборка `ANON=ON`) стартует; лаунчер и веб-UI работают через loopback (главный экран, музыка, настройки, установка APK из лаунчера)
- [ ] `/api/v1/info`: `id` стабилен между перезапусками и равен SHA-256(`ro.serialno`)[0:8]
- [ ] `os-audio-cap`/`os-audio-play` имеют `nice −16`, в логе нет ошибок `setpriority`
- [ ] `audio.xruns` не растёт за 10 мин музыки при 8 legacy-WS-клиентах и потоке логов
- [ ] голосовой ассистент (wake word → ответ) работает при 8 WS-клиентах
- [ ] записаны CPU в простое и RSS демона (без порога; пороги — HW-3)

## Learnings
<!-- Одна строка на завершённую задачу: неожиданности, решения, принятые в ходе реализации. -->
- T-1: `extract_routes.py` читает и маршруты, и callers через `git show`/`ls-tree` по `a78d326` (иначе таблица плывёт: после M0 лаунчер уже вызывает `wifi_adb`, а в таблице `web`); `local_token` расширен значением `predicate:<имя>` (config, ota/check — смешанное поведение по ключам/полям); спорные места политики — в поле `note` записи (misc/status read vs local_admin, system/dns, wifi_adb, spotify callback, trigger/spotter) — вынесены на R1-review.
- T-2: baseline снят на демоне HEAD M0 (`git diff 57b8588 -- daemon/src` пуст, x86_64 SIM, `ANON:0`) после `m0_e2e.sh --skip-perf` (68 PASS, без `--expect-anon`). WS: захвачены `telemetry`, `log`, `weather_event`, `timer_fired`, `alarm_fired`, `ota`, `assistant_event` (по `kind`: `state`, `error`); `binary_audio` (PCM, opcode 0x02) — `untriggerable` в эмуляторе (нет микрофона), для него T-12a пишет host-golden. Два захвата подряд — 0 расхождений. Telemetry в AVD: min интервал ~190 мс (тик 200 мс), raw-идентичных сообщений 0 (кольцо/аудио меняются каждый тик), поэтому измеренный heartbeat = null; из кода: тик 200 мс, повтор после 5 одинаковых = 1000 мс (`main.cpp` цикл telemetry). Триггеры оставляют след (`assistant.lastError`): после `ws_capture.py` перед `replay` — рестарт демона в fresh-состояние (иначе 1 расхождение в `get_status`). perf HEAD M0 (5×60 с): p95 `/api/status` мед. 1.04 мс, RSS мед. 12332 КБ, CPU ws0 0.55 / ws1 0.80 % — инфо; `perf.py --compare` на нём проходит (5/5 на каждой метрике, прогон с `--cpu-secs 5`).
- T-3: any-of scope в политике записывается через запятую (`control,spotter`; `|` ломает колонки markdown-таблицы) — `assistant/trigger` машиночитаем, тест в `three_step_dispatch_test` и `test_extract_routes`; грубый шаг `config_keys` даёт пол `config|admin` (иначе admin-only токен отсекался бы до чтения тела), тонкий — `admin` при admin-ключах (включая плоские legacy `wifiAdbEnabled|wifiAdbPort|wifiPowerSaveOff`, которые `from_json` читает на верхнем уровне), иначе `config`; нераспознанное/пустое тело `config_keys`/`ota_check_repo`/`receivers_install` — fail closed (admin/step-up); `audit/rate_limit_*/step_up` — header-only (тонкие швы), `legacy_route_table.inc` генерируется из `git show a78d326` (нужна история репозитория при сборке тестов); неизвестный маршрут: аноним → 401, аутентифицированный → 404 (после auth).
- T-4: `host_origin_decision` вызывается сервером для ВСЕХ запросов сразу после заголовков (до WS, chunked 501, OPTIONS, статики, `on_headers`) — тест на пять категорий (статика, OPTIONS, chunked POST, неизвестный `/api`, `/ws`) × (чужой Host, чужой Origin) + `cross-site`, роутер не вызывается и тело не читается; отказ до чтения тела = ответ + `shutdown(SHUT_WR)` + дренаж ≤ 256 КБ/250 мс (иначе `close()` с непрочитанным телом шлёт RST и клиент теряет ответ), дренаж только если тело реально ожидается; `HttpRequest::content_sha256`, `set_upload_dir` (staging-каталог настраиваемый, иначе на хосте нельзя тестировать `body_file`); `413` теперь `{"error":"body_too_large"}` (раньше текст `file too large (max N MB)`); SHA-256 — `mbedtls_sha256` (уже в проекте; хост-тесты линкуют `mbedcrypto`); TSan нашёл гонку `listen_fd_` (`stop()` против `accept_loop`, до M1 тоже) — `std::atomic<int>`; TSan-сборка: `cmake -S daemon -B daemon/build-tsan -DOPENSTATION_BUILD_TESTS=ON -DCMAKE_CXX_FLAGS="-fsanitize=thread -g -O1" -DCMAKE_C_FLAGS=... -DCMAKE_EXE_LINKER_FLAGS=-fsanitize=thread` (`http_bind_test`, `http_server_router_it` чисты); `status_text` дополнен 428/429; маркер `openstation-test-counters` — только в тестовой цели, `check_release_binary.py` его запрещает (arm64 release чист, `ANON:0`). Проверки на AVD `os28`: `m0_e2e.sh --expect-anon 1 --skip-perf` 68 PASS, `replay` с m0+m1 deltas — 0 расхождений.
- T-5 (`6053a25`): ASSUMPTION: prefix `/api/` не имеет строки в таблице политики, `Router::add` фатален для чужих id — id `legacy_api_transitional` добавлен дополнительной строкой в КОПИЮ сгенерированной таблицы, из которой строится `Router` (default-deny цел: `required_scope`=admin обязателен, step-up у трёх временных маршрутов отключён; удалено в T-7) — откат: не нужен, T-7 убрал. Адаптер `ChainRequestRouter` вынесен в `api/legacy_chain.hpp` (header-only, чтобы `legacy_chain_it` гонял тот же код, что и `main.cpp`). `anonymous_local` берёт `security.legacyLoopbackAuth` из живого `cfg` под `cfg_mu`. WARN при старте — только при `ANON=ON` (`#if`); в `ANON=OFF` лог без WARN, `/api/*` без токена 401 до чтения тела, `/ws` и статика 101/200 в обеих сборках (m1_e2e на AVD в обоих режимах). Тело 413 `body_too_large`: в `web_ui` и лаунчере старый текст `file too large` не используется (grep по `daemon/web_ui`, `launcher/app/src` пуст) — для T-15 ничего не требуется.
- T-6 (`9ce9824`): ветки старой лямбды стали `auto h_<route_id> = [&](const HttpRequest& req)` (тело без изменений: мультимножество строк `git diff -U0` — нетто-удалён 1 комментарий; добавлены только объявления, `};`, вызовы, охранник плагинов). Ветка, обслуживавшая несколько маршрутов, получила имя первого `route_id` (`h_get_timers`, `h_post_alarms_stop`, `h_get_ha_states`, `h_any_music_spotify_prefix`). Охранник `POST /api/plugins/` — `plugins_same_origin()` (возвращает `std::optional<HttpResponse>`), вложенные маршруты — `h_post_plugins_*(req, v, json_err)`.
- T-7 (`da52664`): `Router::add_table/bind_handler/route_guard/verify_complete/list_routes`, `run_route` (guard → handler). Общие ветки разделены по `route_id`: `h_timers(req, cancel)`, `h_alarms_stop(req, snooze)`, `h_ha(req, service)` (путь заменён на флаг — единственное изменение тел), `h_post_music_spotify_command` (постобработка `command` вынесена из префиксной ветки; остальные spotify/provider-id привязаны к `h_any_music_spotify_prefix`). Неизвестный `POST /api/plugins/<x>` (код): охранник → 403 (text/plain/чужой Origin), затем парсинг → 400 `invalid json`, иначе 404 `{"ok":false,"error":"Unknown plugin endpoint"}`; зафиксировано `m1_e2e.sh` (эмулятор) и `router_dispatch_test` (порядок guard → handler, fallback на префиксную строку). Метод не из таблицы теперь «нет маршрута» → `404 unknown endpoint` (раньше то же для большинства; для `/api/music/provider` с методом не GET/POST и `/api/timers` с PUT/DELETE раньше отвечал handler — 405/спотифай, теперь 404; клиентов нет). ОТКЛОНЕНИЕ от T-3: `anonymous_local` теперь ПРОПУСКАЕТ step-up (спецификация §2: «все legacy-маршруты, как сейчас»; иначе dev-сборка не может вызвать ни один step-up-маршрут, напр. `/api/apps/install_path`) — исправлено в `Chain::on_body`, комментарии и `three_step_dispatch_test` обновлены; на release (`ANON=0`) контекст не возникает. Нужно отразить в Change log спецификации (T-15) и учесть в R4/M2b. `--list-routes` печатает `<METHOD> <path> <route_id> <scope>` из таблицы (97 строк, без старта демона).
- R3 проверки: host ctest — только известные `alsa_card_discovery_test`, `timezone_db_test`; TSan (`legacy_chain_it`, `http_server_router_it`, `http_bind_test`, `router_dispatch_test`, `three_step_dispatch_test`) без предупреждений; AVD `os28`: `m0_e2e.sh --expect-anon 1 --skip-perf` 68 PASS, `m1_e2e.sh` ANON=ON 22 PASS (replay m0+m1 deltas 0 расхождений), ANON=OFF 14 PASS; release arm64 `check_release_binary.py` OK. Replay покрывает 15 маршрутов — таймеры/будильники/HA/спотифай/плагины проверены вручную (curl) и частично `m1_e2e.sh`.


- T-11: `core/{mpsc_ring.hpp,event_bus.{hpp,cpp}}`. Кольцо — Vyukov bounded (seq на слот); `try_publish` будит диспетчер `os-bus` через `eventfd` только при переходе флага `wake_pending_` (одна запись на цикл диспетчера, а не на событие — иначе 50k syscalls/с). Critical-записи форматируются зарегистрированными `set_critical_formatter(type_id, topic, fn)` (до `start_dispatcher`): указатель `str` обязан быть статическим, поэтому динамические подписи (label таймера) идут через `publish`, а не `try_publish`. `log`-payload — JSON-строка (`Value::escape(line)`), `status`-payload — JSON данных без обёртки. Подписчики вызываются под мьютексом топика (короткие, без `(un)subscribe` внутри); re-entrant `publish` возвращает 0 и получает `seq` при доставке после выхода из колбэка. `subscribe_with_snapshot` отдаёт последнее событие топика (если есть), затем только события с большим `seq`. Объединение `status` — свойство топика (`topic_coalesces`), реализуется в очереди клиента (T-12a). `event_bus_flood_test` перехватывает `malloc/calloc/realloc` и `pthread_mutex_lock` интерпозицией в исполняемом файле (`__libc_*`, `dlsym(RTLD_NEXT)`) с самопроверкой детектора; цель собирается только без ASan/TSan. TSan: `-DOPENSTATION_ENABLE_TSAN=ON` (взаимоисключающе с `OPENSTATION_ENABLE_SANITIZERS`, `FATAL_ERROR`); `mpsc_ring_test`, `event_bus_test` чисты под TSan и ASan; flood: 250 000 событий за 5 с, 0 malloc, 0 блокировок, max `try_publish` ≈ 18 мкс; при медленном потребителе `dropped` растёт.

- T-12a: `web/{conn.hpp,plain_conn.cpp,ws_queue.{hpp,cpp},ws_bus_adapter.{hpp,cpp}}`; `HttpWsServer` держит `WsBusAdapter ws_adapter_` (`broadcast_ws_text/audio`, `ws_client_count` — inline-обёртки над ним, `set_event_bus(bus)` для T-12b), `WsClient/send_mu/broadcast_ws_frame/send_ws_frame` удалены; `main.cpp` не тронут. Поток WS-соединения — единственный писатель: цикл `poll({fd, eventfd})`, `POLLOUT` только при неполной записи, входящие кадры разбирает инкрементальный `WsFrameParser` (прежний блокирующий `recv_exact` занял бы поток-писатель). `IConn` пока обслуживает только WS-часть (HTTP-фаза `handle_connection` по-прежнему на fd; перевод — шов M2a). Адаптер подписывается на шину только пока есть legacy-клиент (`bus.subscriber_count(Status)==0` ⇒ главный цикл не зовёт `build_status_json()`); подписка/отписка под `sub_mu_` вне `clients_mu_` (колбэк берёт `clients_mu_` под мьютексом топика — иначе инверсия порядка). Контракт payload шины → legacy JSON (`WsBusAdapter::legacy_message`): `status`/`ota`/`weather` — JSON данных (обёртка `{"data":…,"type":…}`), `log` — JSON-строка, `timers`/`alarms` — объект без `type` (добавляется `timer_fired`/`alarm_fired`), `assistant` — событие целиком; ключи алфавитные, как у `json::Value::dump`, поэтому golden на сэмплах `ws-baseline/*.json` совпадает байт-в-байт. Временная обёртка `broadcast_ws_text` определяет telemetry по суффиксу `,"type":"telemetry"}` (coalescing), остальное — обычные события. Resync: `WsQueue::apply_resync` ставит только если слот `status` пуст (иначе там уже свежее), снимок — последний telemetry адаптера; закрытие 1008 идёт через `begin_close` (Close ставится в очередь за кадром в полёте, ≤ 2 с на сброс), иначе клиент с полным сокетом никогда его не увидит. Тестовый WS-клиент обязан отвечать pong на ping (сервер рвёт клиента, молчавшего 45 с + 15 с без pong — как и раньше). Проверки: TSan — `mpsc_ring/event_bus/ws_queue/http_*/legacy_chain/ws_legacy_adapter_it/ws_stalled_client_it` (20 с, без порогов) чисты; ASan — те же, `ws_stalled_client_it` полный 60 с с порогами. Остановленный клиент отваливается за ≈ 2 с после заполнения сокета (на 8 КБ/10 мс — секунды). `RLIMIT_NOFILE ≥ 4×64` проверяется в `start()` (при необходимости поднимается до 256, иначе отказ). Не проверено здесь (эмулятор): `ws_capture.py --compare` против `ws-baseline/` — до T-12b main.cpp всё ещё идёт через обёртки, поведение на проводе то же, но сверка на AVD остаётся за DoD-веткой.
