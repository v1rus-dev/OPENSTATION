# 02. Справочник API демона `openstationd` (v1.6.47)

Источник: `daemon/src/main.cpp` (константа версии), `daemon/src/api/` (роутер и обработчики), `daemon/src/web/http_ws_server.cpp`, подсистемы в `daemon/src/net|assistant|hw|plugins|ota|wyoming`.
Все пути к файлам ниже даны относительно `daemon/src/`. Ссылки вида `main.cpp:4395` — строка начала обработчика **в `main.cpp` до M1 (коммит `a78d326`)**: с M1 обработчики вынесены в `api/legacy/<домен>_routes.cpp` (см. обновление M1), номера строк в `main.cpp` для них больше не действуют; актуальное соответствие «маршрут → `route_id` → scope» даёт `openstationd --list-routes`.

> **Обновление M0 (2026-11-30, firmware 1.6.48).** Текст ниже описывает код 1.6.47; следующие факты его перекрывают:
> - Порт `webPort` (8080) слушает **только `127.0.0.1`**; из LAN API и веб-интерфейс недоступны. Запрос с `Host`, отличным от loopback, получает `403 {"error":"host_forbidden"}`, с чужим `Origin` (или `Sec-Fetch-Site: cross-site`) — `403 {"error":"origin_forbidden"}`. Веб-интерфейс (`web_assets`) — только локальный.
> - mDNS: **нет `_http._tcp`**; `_wyoming._tcp` анонсируется только при `wyoming.enabled`, `_adb._tcp` — только при `network.wifiAdbEnabled` (§15).
> - **Wyoming и ADB по TCP выключены по умолчанию** (`wyoming.enabled=false`, `network.wifiAdbEnabled=false`); при обновлении миграции `wyoming_disable_v1` и `wifi_adb_reset_v1` один раз выключают их, ручное включение сохраняется. Порт Wyoming при ручном включении слушает LAN.
> - Секреты (ключ Gemini, пароль MQTT, токен HA и др.) лежат в **`/data/local/openstation/secrets.json`** (`0600`, root), а не в `config.json`; `GET /api/status` отдаёт только признаки вроде `assistant.geminiApiKeySet`. Каталог `/data/local/openstation` — `0711`.
> - `ota.repoTrusted` (в `/api/status.ota` и `/api/ota/status`): `true` только для доверенного форка; чужой `ota.repo` сохраняется, но помечается `false`.
> - `/api/status.upgradeNotice`: `{pending, wyomingDisabledByMigration}` — `pending=true` после обновления, пока пользователь не подтвердит уведомление (`POST /api/config {"ui":{"securityNoticeShown":true}}`); `wyomingDisabledByMigration=true`, если миграция выключила включённый Wyoming и он всё ещё выключен.
> - Также в `/api/status`: `security.adbTcpResidual` / `security.rebootHint` (итог миграции `rc_local`), `config.security`, `config.ui`.
> - До M3 любое приложение на станции может вызывать API на `127.0.0.1:8080` с root-последствиями (включая `POST /api/system/wifi_adb`); M0 закрывает только LAN-поверхность.

> **Обновление M1 (2026-11-30, фундамент демона).** Перекрывает описания ниже там, где они расходятся:
> - **Роутер вместо одной лямбды.** Все `/api/*` маршруты (97 legacy-строк) описаны таблицей политики (`legacy_route_table.inc`, генерируется `tools/api_baseline/gen_route_table.py` из политики `legacy-route-policy.json` и маршрутов `main.cpp` на `a78d326`) и привязаны к обработчикам по `route_id`: `status_config`, `setup_system`, `ota_apps_plugins`, `device_misc`, `music_audio`, `assistant`, `input_bt` — файлы `api/legacy/<домен>_routes.cpp`. В `main.cpp` веток `req.path ==` нет. Диспетчеризация трёхшаговая: после заголовков (маршрут, лимит тела, `host_check`, `auth`, грубый scope), после тела (тонкий scope, step-up), обработчик. `openstationd --list-routes` печатает `<METHOD> <path> <route_id> <scope>` без старта демона.
> - **Цепочка legacy.** В release-сборке (`ANON=OFF`) любой `/api/*` без `Authorization` получает `401` до чтения тела; токены появятся в M2b/M3 (до них release-вариант для пользователей не предназначен). В dev-сборке (`-DOPENSTATION_ALLOW_ANON_LOOPBACK=ON`, флаг `security.legacyLoopbackAuth`) loopback-клиент получает контекст `anonymous_local`: он проходит scope и **step-up** (иначе dev-сборка не вызвала бы ни один step-up-маршрут). `/ws` и статика в обеих сборках доступны без токена.
> - **Метод вне таблицы** (`PUT /api/timers`, `DELETE /api/timers`, не-GET/POST `/api/music/provider`) — «нет маршрута» → `404 {"error":"unknown endpoint"}` (раньше отвечал обработчик).
> - **Лимит тела**: `413 {"error":"body_too_large"}` (вместо `file too large (max N MB)`). Неизвестный путь с телом > 2 МБ — `404`, а не `413`. `Transfer-Encoding: chunked` по-прежнему `501`, в том числе на `/api/v1/*` (в legacy-форме `{"error":..}`).
> - **`GET /api/v1/info`** (без аутентификации, и на loopback): `{"ok":true,"data":{"id","name","model":"yandexstation_2","fw","apiVersion":1,"tls","pairing":{"windowOpen","clients","maxClients"},"provisioning":{"bleAvailable"},"ota":{"repoTrusted"},"spkiSha256"}}`. `id` — первые 8 hex SHA-256(`ro.serialno`); при пустом/`unknown` serial — SHA-256 от 16 случайных байт, сохранённых в `station_id`. До M2a `tls:"initializing"`, `spkiSha256:""`.
> - **Ошибки `/api/v1/*`**: `{"ok":false,"error":{"code","message",...}}`, коды и HTTP-статусы — таблица §Error codes спецификации и `docs/api/openapi-v1.yaml`; неизвестный `/api/v1/*` — `404 not_found` (после `auth`: без `Authorization` — `401`). Legacy-форма ошибок `/api/*` не менялась.
> - **Шина событий.** Издатели (telemetry, ota, log, weather, таймеры/будильники, ассистент) публикуют в `EventBus`; legacy `/ws` получает прежние JSON через адаптер `web/ws_bus_adapter.cpp`. Отличия: строка `log` режется до 252 байт по границе UTF-8 и приходит без `level`; при переполнении очереди клиента (`ResyncNeeded`) legacy `/ws` получает снимок последнего `telemetry`; один медленный клиент отключается, остальные и демон не блокируются. PCM (`broadcast_ws_audio`) идёт мимо шины.
> - **`/api/status`**: `bus = {dropped, droppedLog}` (потеряно событий / из них строк лога), `audio.xruns = {capture, playback}` (целые; `playback` — `null`, если нет ни ALSA-воспроизведения, ни символа `AAudioStream_getXRunCount`).
> - **Потоки**: `os-audio-cap`, `os-audio-play` (nice −16), `os-bus`, `os-http` (nice 0); отказ `setpriority` — `WARN` в логе, не фатален; `SCHED_FIFO/RR` не используются.
> - `POST /api/bootanim/upload` читается в память (≤ 24 МБ), не во временный файл.

Маркировка достоверности: **[код]** — прочитано в коде; **[?]** — не удалось подтвердить до конца / выведено косвенно.

---

## 0. Транспорт и общие правила

| Аспект | Факт |
|---|---|
| Протокол | HTTP/1.1, **каждое соединение закрывается после ответа** (`Connection: close`) `http_ws_server.cpp:~497`. Keep-alive нет. |
| Порт | `webPort` из конфига, по умолчанию **8080**, слушает `127.0.0.1` с M0 (было `0.0.0.0`; `http_ws_server.cpp:129-160`). Смена порта применяется только после рестарта демона [код]. |
| Лимит соединений | не более **64** одновременных (`http_ws_server.cpp:~220`, `conns_.size() >= 64`). |
| Аутентификация | Release-сборка: `/api/*` без `Authorization` → `401` (токены — M2b/M3). Dev-сборка (`ANON=ON`): loopback-клиент проходит как `anonymous_local`, и любой локальный процесс может вызвать любой эндпоинт (см. обновление M1). |
| CORS | **Нет заголовков CORS.** `OPTIONS` отвечает `204` без `Access-Control-*` (`http_ws_server.cpp:727`). Браузерное приложение с другого origin не сможет вызывать API; нативный мобильный клиент — сможет. |
| Размер тела | по умолчанию **2 МБ**; `POST /api/apps/install` — **160 МБ** (стримится во временный файл); `POST /api/bootanim/upload` — **24 МБ**. Превышение → `413 {"error":"body_too_large"}` (с M1; ранее `file too large (max N MB)`). |
| Chunked | `Transfer-Encoding: chunked` не поддерживается → `501 {"error":"chunked transfer-encoding not supported"}`. Нужен `Content-Length`. |
| Таймаут чтения тела | 15 с (тело ≤256 КБ) / 120 с (больше) → `408`. |
| Статика | Всё, что не `/api/*` и не `/ws`, отдаётся из встроенных `web_assets` (веб-пульт) — `http_ws_server.cpp:732`. Не документируется здесь. |
| Неизвестный `/api/*` | `404 {"error":"unknown endpoint"}` (роутер, после `auth`). Метод вне таблицы маршрутов — тот же 404. |
| Content-Type ответов JSON | `application/json; charset=utf-8`, `Cache-Control: no-store`. |
| CSRF-защита (частичная) | Эндпоинты **плагинов** (`POST /api/plugins/*`), **Spotify** (`POST /api/music/spotify/*`, `POST /api/music/provider`), и `install` для **receivers** требуют `Content-Type: application/json` **и** (`Origin` пуст **или** равен `http(s)://<Host>`), иначе `403` (`main.cpp:4232-4240`, `net/spotify_music.cpp:100`, `net/media_receivers.cpp:~180`). Нативный клиент без заголовка `Origin` проходит. Остальные POST этой защиты не имеют. |

### Форматы ошибок (непоследовательны — см. файл 04)

Встречаются:
1. `{"error":"текст"}` — 400/404/405/409/502 (большинство).
2. `{"ok":false,"error":"текст"}` — плагины, apps, misc, HA, bootanim.
3. `{"ok":false}` — без причины (`/api/assistant/*`, `/api/music/command`).
4. HTTP 200 с `ok:false` — `/api/ha/*` (`not_configured`, `bad_url`), `/api/alarms/stop` (`not_ringing`), `/api/system/dns` (если не применилось), `/api/music/command`.

### Типы значений
- Цвета — строки `#rrggbb`.
- Все «проценты» громкости — целые 0..100.
- Время будильника — строка `HH:MM`, 24 ч, локальное время станции.

---

## 1. Состояние и справочники

### GET `/api/status` — `main.cpp:3957`, сборка в `main.cpp:3803-3940`
Единый «снимок» всей системы (он же приходит по WS как `telemetry.data`). Тяжёлый (внутри: `pm`-подобные вызовы кэшируются, но собирается много данных) — не опрашивать чаще 1 раза/с по HTTP; для live — WS.

Корневые поля:

| Поле | Тип | Смысл |
|---|---|---|
| `hostname` | string | `deviceHostname` из конфига |
| `ip` | string | локальный IPv4 (`MdnsResponder::detect_local_ipv4`) |
| `uptimeSec` | int | аптайм демона (steady clock от старта) |
| `firmwareVersion` | string | `"1.6.47"` |
| `autonomous` | bool | всегда `true` |
| `device` | string | `"Yandex Station Max (yandexstation_2 / S905X2)"` |
| `privateDnsMode` / `privateDnsHost` | string | кэш Android `private_dns_mode`/`private_dns_specifier` (`hostname`/`opportunistic`/`off`/пусто) |
| `hardware` | object | LED-подсистема, см. ниже |
| `audio` | object | см. ниже |
| `assistant` | object | см. §4 |
| `startupShownThisBoot` | bool | показан ли стартовый «показ» (звук+LED) |
| `postOtaWizardVersion` / `postOtaWizardPending` / `postOtaChangelog` | string/bool/string | мастер после OTA (`/data/local/openstation/` флаг-файл, `kPostOtaWizardPath`); changelog только если версия в `firmware_manifest.json` совпала |
| `music` | object | нативный плеер Яндекс Музыки (см. `/api/music/state`) |
| `timers` | array | активные таймеры (см. §8) |
| `wyoming` | object | `{enabled, port, clientConnected, streaming, peerIp, lastTranscript}` (`wyoming/wyoming_server.cpp:499`) |
| `mqtt` | object | `{enabled, connected, host, port}` (`net/mqtt_client.cpp:475`) |
| `ota` | object | см. §10 |
| `plugins` | object | `{schemaVersion:2, installedCount, enabledCount}` (`plugins/plugin_manager.cpp:1633`) |
| `bootanim` | object | см. §10 |
| `wifiAdb` | object | см. §11 |
| `bluetooth` | object | `{enabled, discoverable, discoverableRemainingSec, deviceName:"OpenStation Max"}` — это **намерение демона**, а не реальное состояние адаптера [?] (обновляется `adapter_state`/toggle) |
| `miscRepair` | object | диагностика Wi‑Fi/BT чипа и раздела misc (`hw/hardvol_policy.cpp:153`) |
| `lastWeather` | object | последняя погода (если была запрошена), см. §9 |
| `alarms` | array | копия `config.alarms` |
| `ringingAlarm` | object\|null | `{id,label,time,sound,isTimer,ringingSec}` пока звонит будильник/таймер (`main.cpp:1608`) |
| `config` | object | полный конфиг (формат — файл 03) **с замаскированными секретами**: `assistant.geminiApiKey=""` + `assistant.geminiApiKeySet:bool`; `mqtt.password=""` + `mqtt.passwordConfigured`/`passwordSet:bool`; `homeAssistant.token` удалён + `homeAssistant.tokenSet:bool` (`main.cpp:3926-3935`) |

`hardware` (`hw/framebuffer_hw.cpp:2666`): `fb4Present`, `fb5Present` (bool; fb4 — LED-кольцо, fb5 — LED-матрица 25×16 [код: описания инструментов]), `fb5Recoveries`, `lux` (number, датчик освещённости), `socTempC` (number), `effectiveBrightness` (int), `fb4Device`, `fb4Width`, `fb4Bpp`, `fb4RgbOffsets`, `fb5Width`, `fb5Height`, `fb5Bpp`, `fb5RgbOffsets`, `activeTaskIcon` (string), `voiceVisualState` (`idle|listening|thinking|speaking`), **`ringPixels`** — массив из 24 элементов `[r,g,b]` — живой кадр LED-кольца (удобно для предпросмотра в приложении).

`audio`: `volumePercent` (int 0..100, общая громкость), `volumeMaxSteps` (int, шагов Android-громкости), `hdmiRouteState` (`ready|pending|error`), `mixer` (`hw/alsa_mixer.cpp:379`: `cardReady, hwCardPresent, cardIndex, cardId, cardsSummary, codecFamily, hwRevision, wooferVolume, tweetersVolume, headphoneVolume, wooferSwitch, tweetersSwitch, wooferStandby, tweetersStandby, wooferEq, wooferDrc, tweetersEq, tweetersDrc, headphoneSwitch, headphonesJack, pdmGain, pdmFilter, loopbackEnable` — часть полей присутствует только если контрол ALSA найден), `engine` (`hw/audio_engine.cpp:2092`: `captureEnabled, sampleRate, channels, playingTts, agcGain, noiseFloor, backend, captureError(+Detail), playbackError(+Detail), aaudioCaptureError, aaudioPlaybackError, hwCardIndex, cardsSummary, pcmCardPresent, monoRms, halRecoveries, channelRms[]`), `diag` (`dtId, hwRevision, backupDtId, i2cAudio, cardsSummary` — одноразово кэшируется).

### GET `/api/capabilities` — `main.cpp:3960`
Статические списки допустимых значений: `{firmwareVersion, voices:[{id,label,gender}], audioRoutes[], eqPresets[], ledModes[], screenModes[], clockStyles[], visualizerStyles[], inputActions[]}`.
Расхождения с валидацией: `ledModes` содержит 7 значений без `spectrum`, а `inputActions` не содержит `wyoming` и `push_to_talk` (они допустимы в конфиге для части полей). `voices[].label` — русские описания, например `"Аойда · мягкий, естественный"`.

### GET `/api/logs` — `main.cpp:5660`
`{"logs":["строка",...]}` — последние 150 строк лога демона (ring buffer `utils/logger.hpp`).

---

## 2. Конфигурация

### POST `/api/config` — `main.cpp:4016`
Тело: **частичный патч** конфига (формат — файл 03; можно слать только нужные ветки/ключи). Невалидный JSON → `400 {"error":"invalid json"}`. Значения вне диапазона **молча клампятся/заменяются на дефолт** (`config.cpp:145-361`), ошибки валидации клиенту не возвращаются.
Побочные эффекты: полное применение всех подсистем (`apply_hw_config`, `main.cpp:1018`: LED, ALSA-свитчи, громкость/маршрут, аудио-движок, ассистент, Wyoming, mDNS-имя хоста, ADB, MQTT, OTA, синхронизация EQ/стилей в лаунчер, плагины), сохранение в `config.json`.
Особенности:
- Если пришло новое `assistant.name`, а `assistant.kwsKeywords` не менялось → `kwsKeywords` перезаписывается значением имени (`main.cpp:4026-4030`).
- Секреты: пустые `assistant.geminiApiKey`, `mqtt.password`, `homeAssistant.token` **означают «не менять»**. Очистить Gemini-ключ/MQTT-пароль через API **нельзя**; HA-токен чистится флагом `homeAssistant.clearToken:true` (`config.cpp:~780`).
- Сетевые ключи принимаются и на верхнем уровне (`wifiAdbEnabled`, `wifiAdbPort`, `wifiPowerSaveOff`) и в `network.*` (`config.cpp:~700`).
- `audio.eqPreset` (не `custom`) без `eqBands` → полосы и `bassBoost` подставляются из пресета.
Ответ: **полный `/api/status`** (тот же JSON).

---

## 3. Звук

| Метод/путь | Тело/параметры | Ответ | Эффект / примечания |
|---|---|---|---|
| POST `/api/audio/volume` `main.cpp:4991` | `{"percent":0..100}` **или** `{"delta":int}` (в %); пустое тело → шаг 0 | `{ok:true, volumePercent, wooferVolume, tweetersVolume, headphoneVolume}` (последние три — регистры усилителей 0..255 после применения кривой) | Основная ручка громкости; показывает OSD на ТВ/LED. Не-JSON → 400. |
| POST `/api/audio/volume_state` `main.cpp:5013` | `{"max":1..200,"percent":0..100,"showOsd":bool}` | `{ok:true}` или `{ok:true,suppressed:true}` | **Внутренняя**: лаунчер сообщает демону громкость Android. Игнорируется 900 мс после команды демона. Мобильному приложению не нужна. |
| POST `/api/audio/eq` `main.cpp:4395` | `{"preset":"balanced\|flat\|bass_boost\|vocal\|night\|rock\|electronic\|custom", "bands"\|"eqBands":[10 чисел −12..+12 dB], "bassBoost":0..100}` | `{ok:true, preset, bassBoost, eqBands[10]}` | Неверный пресет → 400 `{"error":"invalid preset"}`. Если задан только пресет — полосы берутся из пресета; если только `bands`/`bassBoost` без `preset` — пресет становится `custom`. Применяется к движку и синхронизируется в лаунчер (UDP 8086 `eq`, `style_sync`). Частоты полос: 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Гц. |
| POST `/api/audio/route` `main.cpp:4450` | `{"route":"auto\|speakers\|headphones\|both\|hdmi"}` | `{ok:true}` / 400 `invalid route` / 400 `missing route` | Переключает вывод, пересчитывает громкость. |
| POST `/api/audio/reload_eq` `main.cpp:4473` | — | `{ok:true\|false}` | Перезагружает дефолтные регистры усилителей SY6045S и переприменяет свитчи EQ/DRC/Loopback. Сервисная операция. |
| POST `/api/audio/test_tone` `main.cpp:4492` | `{"freq":Hz(440),"duration":ms(700),"sweep":bool}` (любое тело, даже невалидное → дефолты) | `{ok:true}` | Тестовый тон. Диапазоны на HTTP-уровне **не проверяются** [код] (в инструменте ассистента 80..8000 Гц и 100..4000 мс — `assistant_manager.cpp:1359-1361`). |
| POST `/api/audio/capture_toggle` `main.cpp:4504` | `{"enabled":bool}` (по умолчанию true) | `{ok:true}` | Включает/выключает захват микрофона в аудио-движке (отладка). Не равно mute. |
| POST `/api/audio/spectrum` `main.cpp:4513` | `{"bands":[до 24 чисел 0..1]}` | `{ok:true}` | Внешняя подача спектра для визуализации (LED/оркестр). Служебная. |
| GET `/api/audio/wav?sec=N` `main.cpp:4529` | `sec` 1..10 (клампится в `audio_engine.cpp:2058`, дефолт 5) | `audio/wav` PCM16 mono **16 кГц** — последние N секунд **с микрофона** | **Приватность**: без аутентификации отдаёт запись комнаты. |

Mute микрофона: отдельного HTTP-эндпоинта **нет**; только `POST /api/config {"audio":{"micMuted":bool}}`, WS-команда `{"cmd":"mute_toggle"}`, MQTT `…/mute/set`, голосовой инструмент `set_mic_mute`, физическая кнопка.

---

## 4. Ассистент

| Метод/путь | Тело | Ответ | Эффект |
|---|---|---|---|
| POST `/api/assistant/trigger` `main.cpp:4545` | `{"reason":"webui","wake":false,"keyword":"stock"}` (все опциональны) | `{ok:true}` / 400 `{ok:false}` | Запуск диалога вручную (`wake:true` — как будто сработало слово активации, с чаймом). `false` если ассистент выключен/ошибка/нет ключа. |
| POST `/api/assistant/stop` `main.cpp:4565` | — | `{ok:true}` | Завершает сессию. |
| POST `/api/assistant/text` `main.cpp:4569` | `{"text":"..."}` (обязателен, string) | `{ok:true}` / 400 `{ok:false}` / 400 `{"error":"missing text"}` | Отправляет текстовый запрос в Gemini Live (ответ озвучивается, события идут по WS). |
| POST `/api/assistant/test` `main.cpp:4590` | `{"geminiApiKey":"...","geminiProxyHost":"..."}` (опц.; иначе берутся из конфига) | JSON пробы `probe_gemini_live_json` (`system/station_helpers.cpp`) — **форма не изучена [?]**, всегда HTTP 200 | Проверка ключа/доступности Gemini. Модель в пробе жёстко `gemini-3.8-live`. |
| POST `/api/assistant/agent_mode` `main.cpp:4612` | `{"enabled":bool}` (или `agentMode`) | `{ok:true, agentMode}` / 400 | Включает инструменты `shell_exec`/`adb_exec`; индикация на LED-экране. |
| POST `/api/assistant/update_announcement` `main.cpp:4577` | `{"text":"1..1800 символов"}` | `{ok:true}` / 409 `{ok:false}` (нет флага post‑OTA или занят) / 400 | Озвучивает текст «обновление» после OTA (только пока `postOtaWizardPending`). |
| POST `/api/wyoming/trigger` `main.cpp:4536` | `{"duration":ms(6000)}` | `{ok:true}` | Кнопочная сессия Wyoming. |

Состояние ассистента — `status.assistant` (`assistant/assistant_manager.cpp:2497`):
`state` (`idle|connecting|listening|thinking|speaking|error`), `active`, `micMuted`, `quietReplyActive`, `remoteMic:{recording,samples}`, `sessionsCount`, `wakeWord:{ready,paused,vadSpeech,detections,status,engine("stock"|"kws"),availablePhrases[],stockFallback,phrase,phrases[]}` (поля `availablePhrases/stockFallback/phrase(s)` только если имя «Алиса»), `enabled`, `mode`, `quickCommandsReady`, `model`, `voiceName`, `proxyHost`, `proxyActive`, `hasApiKey`, `agentMode`, `lastError`, `lastTrigger`, `liveUserText`, `liveModelText`, `lastUserText`, `lastModelText`, `history[]` (≤30 записей `{role:"user|model|tool", text, ts:"HH:MM:SS"}`).
Точный набор значений `wakeWord.status` — в `assistant/wake_word.cpp` (`status_str_`) [?]: наблюдаются как минимум `stock_listening`, `stock_waiting`.

---

## 5. Музыка

### Яндекс Музыка (нативный плеер в лаунчере)

| Метод/путь | Тело | Ответ | Примечания |
|---|---|---|---|
| POST `/api/music/state` `main.cpp:5072` | JSON состояния плеера | `{ok:true}` | **Внутренняя** (лаунчер → демон). Поля — те же, что в `status.music`. Вызывает баннер названия трека на LED-экране и паузу Spotify. |
| POST `/api/music/command` `main.cpp:5133` | **Любой JSON**, пересылается как есть UDP на `127.0.0.1:8086` в `StationAudioService` | `{ok:true\|false}` (HTTP 200 всегда, `false` — сервис недоступен) | Это универсальная труба в лаунчер (см. §12). Для `{"cmd":"launch_music","openLogin":true}` при недоступном UDP — запасной запуск Activity. |

`status.music` (`system/station_helpers.cpp:92`): `playing, paused, buffering, ducked, sourceType("idle"|…), sourceLabel("Яндекс Музыка"), waveMood("any|energetic|fun|calm|sad"), quality, codecLabel, trackId, title, artist, album, coverUrl, durationMs, positionMs, liked, hasAuth, userLogin, hasPlus, error, seq, updatedMs`. Поле `positionMs` обновляется лаунчером; частота — как шлёт лаунчер [?].

Команды плеера через `/api/music/command` (по коду `launcher/.../StationAudioService.kt:641-672`, `:825-832`): `{"cmd":"play_my_wave","mood":"any|energetic|fun|calm|sad","seed":"","openUi":bool}`, `{"cmd":"play_query","query":"...","openUi":bool}`, `{"cmd":"action","action":"PLAY|PLAY_PAUSE|TOGGLE|RESUME|PLAY_ONLY|PAUSE|STOP|NEXT|MOVE_FORWARD|PREV|PREVIOUS|MOVE_BACKWARD|LIKE|DISLIKE"}`, `{"cmd":"music_action","action":"…","seconds":-600..600}` (`SEEK_BY` — перемотка), `{"cmd":"launch_music","openLogin":bool}`, **`{"cmd":"music_oauth","token":"...","autoPlay":bool}`** — установка OAuth-токена Яндекса (единственный путь авторизации не с ТВ; не документирован в UI), `{"cmd":"music_duck","duck":bool}`.

### Выбор провайдера и Spotify (`net/spotify_music.cpp`)
Все POST требуют `application/json`, тело ≤ 8 КБ, проверка Origin (см. §0).

| Метод/путь | Тело | Ответ |
|---|---|---|
| GET `/api/music/provider` `spotify_music.cpp:217` | — | `{provider:"yandex"\|"spotify"}` |
| POST `/api/music/provider` | `{"provider":"yandex\|spotify"}` | `{ok:true}` / 400 `Неизвестный музыкальный сервис.` |
| GET `/api/music/spotify/status` | — | `{clientConfigured:bool, redirect:"http://127.0.0.1:8080/api/music/spotify/callback", linked:bool, playback:{...}\|null, spotifyStatus?:int}`; `playback` (если играет **на этой станции**): `{id,kind,title,detail,cover,durationMs,link,playable,playing,positionMs,saved?}`. Кэш ответа 8 с (20 с при ошибке). |
| POST `/api/music/spotify/login` | `{"clientId":"32-hex"}` | `{url:"https://accounts.spotify.com/authorize?…PKCE…"}` (действует 10 мин) / 400 |
| GET `/api/music/spotify/callback?state&code` | — | **HTML**-страница (200/400) |
| POST `/api/music/spotify/finish` | `{"state","code"}` | `{ok:true}` / 400 / API-ошибка |
| POST `/api/music/spotify/browse` | `{"section":"search\|playlists\|saved\|album\|playlist","kind":"track\|album\|playlist","query":"…","id":"22-симв","offset":int}` | `{items:[{id,kind,title,detail,cover,durationMs,link,playable}], total, nextOffset:int\|null}`; поиск: 10 элем., остальное 24; поиск `offset ≤ 1000` |
| POST `/api/music/spotify/command` | `{"action":"play\|resume\|pause\|next\|previous\|seek\|queue\|save\|unsave","kind":"track\|episode\|album\|playlist","id":"…","contextKind":"playlist\|album","contextId":"…","positionMs":0..86400000,"nextTracks":[id…≤50]}` | `{ok:true}` / ошибка |
| POST `/api/music/spotify/logout` | — | `{ok:true}` |
Ошибки Spotify (русские тексты, `spotify_music.cpp:49-56`): 401 «Подключите аккаунт Spotify заново.», 403 «Spotify ограничил доступ… Premium…», 404 «Устройство или запись недоступны…», 429 «…временно ограничил запросы…», иное 502. Команды работают только если на станции запущен **Spotify Connect** (receiver) — иначе `409 «Включите Spotify Connect на станции…»`.
Побочный эффект: успешный `play/resume` по Spotify шлёт в лаунчер `music_action PAUSE` (останавливает Яндекс Музыку) (`main.cpp:4000-4007`).
**Проблема для мобильного:** `redirect_uri` жёстко `http://127.0.0.1:8080/…` — на телефоне указывает на сам телефон (см. файл 04).

### Приёмники AirPlay 2 / Spotify Connect (`net/media_receivers.cpp`)
| Метод/путь | Тело | Ответ |
|---|---|---|
| GET `/api/music/receivers` `main.cpp:4010` | — | `{"airplay":{installed,state,message?}, "spotify":{…}}`; `state ∈ missing\|installing\|stopped\|running\|error\|unsupported` |
| POST `/api/music/receivers` | `{"receiver":"airplay\|spotify","action":"install\|start\|stop"}` | `install` → 202 со статусом (скачивание с GitHub в фоне; sha256 проверяется); `start/stop` → `{state,…,ok}`/500; ошибки 400/403/404/409 |
Совместимость: AirPlay 2 доступен только на конкретных билдах Android 9 (`5000000921`, `2875769476`) при SELinux Permissive, иначе `state:"unsupported"` с `message` (`media_receivers.cpp:44-60`).

### Bluetooth (A2DP sink)
| Метод/путь | Тело | Ответ |
|---|---|---|
| POST `/api/bluetooth/toggle` `main.cpp:4051` | — | `{ok,enabled,discoverable}` (переключает вкл+discoverable на 300 с / выкл) |
| POST `/api/bluetooth/discoverable` `:4059` | `{"durationSec":int}` (дефолт 300; **не валидируется**) | `{ok:true,enabled:true,discoverable:true}` |
| POST `/api/bluetooth/disable` `:4072` | — | `{ok,enabled:false,discoverable:false}` |
| GET `/api/bluetooth/status` `:4134` | — | `{ok,enabled,discoverable,discoverableRemainingSec,deviceName}` |
| POST `/api/bluetooth/adapter_state` `:4080` | `{"enabled":bool,"discoverable":bool}` | `{ok:true}` — **внутренняя** (сообщает демону фактическое состояние) |
| POST `/api/bluetooth/device_event` `:4094` | `{"event":"connected\|disconnected"}` | `{ok:true}` — **внутренняя** (звук+LED при подключении устройства) |
Список подключённых BT-устройств/имя устройства-источника демон **не отдаёт**.

---

## 6. Свет

| Метод/путь | Тело | Ответ | Примечания |
|---|---|---|---|
| POST `/api/led/calibrate` `main.cpp:4042` | `{"mode":int}` (дефолт −2) | `{ok:true}` | Включает на 4,5 с калибровочный паттерн кольца (подбор `ledRing.ringOffset`). Значения `mode` — в `framebuffer_hw.cpp` (`trigger_calibration`) [?]. |
| POST `/api/leds/recover` `:4110` | — | `{ok,recoveries}` | Принудительное восстановление LED-матрицы (fb5). |
| POST `/api/leds/task_icon` `:4642` | `{"icon":"youtube\|music\|telegram\|terminal\|browser\|search\|tv\|eq\|timer\|apps\|settings\|heart\|star\|check\|custom"(дефолт star),"color":"#hex","pixels":"25×16 сетка","durationMs":1200..15000(5500)}` | `{ok,icon}` | Иконка на LED-матрице. `pixels` — строки по 25 символов через `|` или `\n`, алфавит `. r g b c y w` (`assistant_manager.cpp:1544`). |
| POST `/api/screen/text` `:5059` | `{"text":"…"(обяз.),"durationMs":int(4000),"r":0..255,"g":…,"b":…}` | `{ok:true}` / 400 | Бегущая строка-баннер на LED-экране; цвет — тремя полями r/g/b (по умолчанию 0/220/255). |
| POST `/api/system/startup_show?force=1&silent=1` `:4117` | `{"force":bool,"silent":bool}` | `{ok,alreadyShown}` | Стартовая презентация (LED+звук). |

Настройки кольца/экрана — через `POST /api/config` (`ledRing.*`, `ledScreen.*`), также MQTT `ring/set`.

---

## 7. ТВ, пульт, приложения

| Метод/путь | Тело | Ответ | Примечания |
|---|---|---|---|
| POST `/api/remote/key` `main.cpp:5153` | `{"action":"up\|down\|left\|right\|center\|ok\|enter\|back\|home\|menu\|vol_up\|vol_down\|mute\|play_pause\|play\|pause\|next\|prev\|power\|wakeup\|wake\|sleep\|search\|stop\|rewind\|fastforward\|ff\|ch_up\|page_up\|ch_down\|page_down\|info\|esc"}` **или** `{"keycode":int}` | `{ok:true\|false}` | Эмуляция клавиши через uinput (`hw/uinput_keys.cpp:100-127`). `keycode` — произвольный Linux keycode (без белого списка!). `home` вызывает `trigger_go_home`. |
| POST `/api/remote/mouse` `:5171` | `{"dx":int,"dy":int,"click":bool,"button":0\|1\|2,"count":1\|2,"scroll":int}` | `{ok}` | Виртуальная мышь. button: 0 левая, 1 правая, 2 средняя. |
| POST `/api/remote/text` `:5220` | `{"text":"…"}` | `{ok:true}` | Ввод текста в активное поле через OpenStationIME (UDP **8085**). Реальный результат демон не знает (всегда `ok`). |
| POST `/api/remote/cec` `:5228` | `{"cmd":"wake\|standby\|vol_up\|vol_down\|mute"}` (алиасы `wakeup`, `volume_up`, `volume_down`) | `{ok:true}` всегда | Любой другой `cmd` молча ничего не делает, но тоже `ok:true`. `wake` дополнительно шлёт KEY_WAKEUP. CEC пишется в `/sys/class/cec/cmd`. |
| POST `/api/remote/find` `:5192` | — | `{ok}` / `{ok:false,error:"launcher service unavailable"}` | Пищалка BLE-пульта + вспышка LED + «ПУЛЬТ!» |
| POST `/api/remote/pair` `:5200` | `{"force":bool(true)}` | то же | Запуск сопряжения BLE-пульта на ТВ-экране |
| POST `/api/remote/forget` `:5212` | — | то же | Сброс BLE-пульта |
| GET `/api/apps` `:5624` | — | `{apps:[{package,label}]}` | Первыми всегда виртуальные `com.openstation.market` («Маркет приложений (OPENSTATION APPS)») и `com.openstation.music` («Яндекс Музыка · Моя волна») (`system/apps_catalog_policy.hpp`). Иконок нет. Список кэшируется лаунчером; запасной вариант — `pm list packages -3` с label=package. |
| POST `/api/apps/cache` `:5616` | массив `[{package,label}]` | `{ok}` | **Внутренняя** (лаунчер → демон). |
| POST `/api/apps/launch` `:5629` | `{"package":"…"}` | `{ok:true}` / 400 | Запуск (UDP `launch` → лаунчер; запасной `monkey`). Виртуальные пакеты открывают Маркет/Музыку. |
| POST `/api/apps/install` `:5263` | **сырой APK в теле** (`Content-Length` ≤160 МБ, magic `PK\3\4`, ≥256 Б) | `{ok,output}`; 400/500 | `pm install -r -g -d`, таймаут 90 с. Обновляет кэш приложений. |
| POST `/api/apps/install_path` `:5300` | `{"path":"…apk","deleteAfter":bool}` | `{ok,output}`; 403 вне белого списка путей (`/data/user/0/com.openstation.launcher/`, `/data/data/com.openstation.launcher/`, `/data/local/openstation/`, `/data/media/0/`, `/sdcard/`, `/storage/`, `/mnt/`) | Установка APK с файловой системы станции. |
| POST `/api/apps/uninstall` `:5365` | `{"package":"…"}` | `{ok,output}`; 403 для защищённых (`com.openstation.launcher`, `com.openstation.ime`, маркет, музыка, `android`, systemui, settings…) | `pm uninstall`. |

---

## 8. Таймеры и будильники

| Метод/путь | Тело | Ответ |
|---|---|---|
| GET `/api/timers` `main.cpp:5380` | — | `{timers:[{id,label,totalSec,remainingSec}]}` |
| POST `/api/timers` | `{"seconds":1..86400,"label":"≤64 байта"}` | `{ok:true,id,timers}`; 400 `seconds must be 1..86400`. Пустая метка → `"Таймер #<id>"` |
| POST `/api/timers/cancel` | `{"id":number\|string}` (id, подстрока метки, `"all"`/`"все"`/`"*"`; пустая строка отменяет **последний**) | `{ok:true,removed:int,timers}` |
| GET `/api/alarms` `:5415` | — | `{alarms:[…],ringingAlarm:obj\|null}` |
| POST `/api/alarms` `:5426` | `{"alarms":[{id?,time:"HH:MM",days:[7 bool Пн..Вс],label,enabled,sound:"chime\|wave\|calm"}]}` — **замена всего списка** | `{ok:true,alarms}`; 400 `invalid alarm (time must be HH:MM)` если хоть один пропал при валидации |
| POST `/api/alarms/stop` `:5455` | — | `{ok:true,id,ringingAlarm:null}` / `{ok:false,error:"not_ringing"}` (HTTP 200) |
| POST `/api/alarms/snooze` | `{"minutes":1..60(5)}` | `{ok,id,snoozeMinutes,fireEpoch?|timerId?}` |
Нюансы: таймеры **не переживают рестарт демона** (хранятся в памяти, `assistant/timer_manager.cpp`, нет файла) [код]; будильники — в `config.json` (макс. 20). Одноразовый будильник (все `days=false`) сам становится `enabled=false` после срабатывания (`main.cpp:1771-1792`). Звонок повторяется (таймер каждые 3 с, `chime`-будильник каждые 4 с) до остановки или 10 минут (`main.cpp:1702-1730`). `snooze` отложенного будильника хранится в памяти и сбрасывается при `POST /api/alarms`.

---

## 9. Погода и местоположение

| Метод/путь | Параметры | Ответ |
|---|---|---|
| GET `/api/weather?city=&days=1..3&silent=1` `main.cpp:4315` | `silent=1` — не запускать визуализацию на LED/ТВ | `{ok,provider("wttr.in"\|"met.no"),city,country?,stationLocation:bool,current:{tempC(str),tempNum,feelsLikeC,feelsLikeNum,humidityPct(str),pressureHpa,windMs,windDir,condition,conditionCode},forecast:[{date,minC,maxC,dayCondition,conditionCode}]}` ; ошибка → 502 `{ok:false,error}` |
| POST `/api/location/detect` `:4363` | — | `{ok,city,country,lat,lon,location:{…}}` (определение по IP; 502 при ошибке) |
`conditionCode` — внутренний классификатор (`clear` и т.д.), полный перечень в `net/web_tools.cpp` (`classify_weather_condition`) [?]. Пустой `city` → город станции (авто/ручной).

---

## 10. Система

| Метод/путь | Тело | Ответ | Примечания |
|---|---|---|---|
| POST `/api/system/restart_daemon` `main.cpp:4855` | — | `{ok}` / 500 | Рестарт `openstationd` через 500 мс. |
| POST `/api/system/reboot` `:4859` | — | `{ok:true}` | **Перезагрузка станции без подтверждения** (через 0,6 с `svc power reboot`). |
| GET `/api/system/dns/latency` `:4712` | — | `{"dns.comss.one":ms,"one.one.one.one":ms,"dns.google":ms,"dns.quad9.net":ms}` (−1 = нет ответа) | Фиксированные 4 цели (ping ×2). Занимает до ~5 с. |
| POST `/api/system/dns` `:4742` | `{"mode":"hostname\|opportunistic\|off","host":"…"}` (для `hostname` host обязателен, валидируется) | `{ok,mode,host,output?}` (HTTP 200 даже если не применилось → `ok:false`) | Private DNS Android (`settings put global`). |
| GET `/api/system/wifi_adb` `:4775` | — | `{ok:true,wifiAdb:{…}}` | |
| POST `/api/system/wifi_adb` `:4787` | `{"action":"repair\|restart\|enable\|disable","enabled":bool,"port":1024..65535,"wifiPowerSaveOff":bool}`; пустое тело = `repair` | **полный `/api/status`** + `ok` (+ рассылка `telemetry` по WS) | `400 invalid port (1024..65535)` |
| POST `/api/setup/complete` `:4663` | — | полный `/api/status` | Ставит `setupCompleted=true`, удаляет флаг post‑OTA мастера |
| POST `/api/setup/dismiss_ota_wizard` `:4682` | — | полный `/api/status` | |
| POST `/api/setup/reset` `:4694` | — | полный `/api/status` | `setupCompleted=false` (повторный запуск мастера) |
| GET `/api/misc/status` `:4145` | — | `miscRepair` (см. ниже) | |
| POST `/api/misc/dismiss` `:4152` | — | `{ok:true}` | Скрыть попап «ремонт misc» |
| POST `/api/misc/flash` `:4159` | `{"confirm":true,"revision":"0008_00052\|00053"}` | `{ok,rebooting,revision,targetDtId,detail}`; 400 без `confirm`; 409 если уже идёт; 500 при ошибке | **Прошивает раздел misc и перезагружает станцию.** Опасная операция. |

`miscRepair` (`hw/hardvol_policy.cpp:153`): `initialized, wifiOk, btOk, dtMatches, needsRepair, showPopup, dismissed, flashing, chip, currentDtId, targetDtId, currentRevision, recommendedRevision, currentMiscRevision, blockDevice, flashStatus (""|flashing|failed|flashed_rebooting|reboot_failed), flashError, detail`.

`wifiAdb` (`net/adb_manager.cpp:893-919`): `enabled, port, listening, listeningV6, listeningV4, adbdRunning, usbGadgetOk, servicePort, persistPort, persistUsbConfig, sysUsbConfig, sysUsbState, bootCompleted, wifiPowerSaveOff, wifiPowerSaveState, adbSetting, wifiSleepPolicy, lastRepairEpoch, lastRepairReason, lastRepairOk, repairCount, busy, mdnsService, connectCommand ("adb connect <ip>:<port>"), mdnsCommand ("adb connect <host>.local:<port>")`.

### OTA и заставка загрузки
| Метод/путь | Тело | Ответ |
|---|---|---|
| GET `/api/ota/status` `main.cpp:4866` | — | `ota`-объект ниже |
| POST `/api/ota/check` `:4869` | опц. `{"repo":"owner/name","branch":"…","autoCheck":bool,"syncBootanimation":bool}` (сохраняется в конфиг) | `{ok,started,ota}` (`ok=false` если проверка уже идёт) |
| POST `/api/ota/install` `:4912` | `{"force":bool}` (`force` = полная переустановка) | `{ok,message,ota}`; `message`: «Запуск OTA-обновления с GitHub…» / «Запуск полной переустановки с GitHub…» или причина отказа |
| GET `/api/bootanim/status` `:4927` | — | `{mode:"missing\|openstation\|stock\|custom",size,sha8,hasStockBackup,syncWithOta,remoteAvailable,remoteSize,remoteSha8}` |
| POST `/api/bootanim/upload` `:4930` | **сырой файл** `bootanimation.zip` (≤24 МБ) | `{ok,message,bootanim}`; при успехе отключает `ota.syncBootanimation` |
| POST `/api/bootanim/restore` `:4948` | — | то же (возврат стока) |
| POST `/api/bootanim/install_ota` `:4966` | — | `{ok,message,bootanim,ota}` (включает sync и ставит фирменную) |
| POST `/api/bootanim/preview` `:4983` | — | `{ok:true,message:"Предпросмотр заставки запущен на экране ТВ (5 сек)"}` |

`ota` (`ota/ota_manager.cpp:1099`): `state ∈ idle|checking|up_to_date|available|downloading|verifying|installing|restarting|error`, `busy, autoCheck, repo, branch, installedVersion, installedBuildTime, latestVersion, latestBuildTime, changelog, manifestUrl, updateAvailable, progressPct (0..100), progressText, error, lastCheckEpoch, localDaemonSha8, changedComponents[], components:{daemon,launcher,ime,bootanimation:{fileName,size,remoteSha8,localSha8,changed[,enabled]}}`. Источник обновлений — GitHub (`ota.repo`/`ota.branch`, по умолчанию `Olegu621/OPENSTATION`/`main`). Прогресс также пушится по WS `ota`.

---

## 11. Умный дом

### Home Assistant (прокси через станцию) `main.cpp:5491`
Требует `homeAssistant.url` + `homeAssistant.token` в конфиге (иначе **HTTP 200** `{ok:false,error:"not_configured"}`; `bad_url` если схема не http/https).
- `GET /api/ha/states` → `{ok:true,entities:[{entity_id,domain,name,state,area,brightness_pct?,unit?,device_class}]}`. Фильтр доменов: `light, switch, fan, cover, climate, vacuum, media_player, scene, script, sensor (только device_class temperature/humidity), binary_sensor (door/window/motion)`. Тайм-аут запроса к HA 5 с, ≤4 МБ.
- `POST /api/ha/service` `{"domain":"<домен из списка или homeassistant>","service":"[a-z_]+","entity_id":"domain.name","data":{…}}` → `{ok:true,status:200}`. Ошибки: 400 `domain not allowed|invalid service|invalid entity_id`, 502 `{ok:false,error:"network|unauthorized|http_<code>|bad_response",detail?}`.

### MQTT (клиент, `net/mqtt_client.cpp`)
Подключение к брокеру `mqtt.host:port` (по умолчанию `192.168.1.10:1883`, выключено). Подписка `<base>/+/set`; `base` = `mqtt.baseTopic` (`openstation/station_max`). `availability` = `online` (retained).
Состояния (публикуются каждые 5 с при подключении, `main.cpp:~5880`): `<base>/ring/state` (JSON `{state:"ON|OFF",brightness,effect,color:{r,g,b}}`, retained), `<base>/mute/state` (`ON|OFF`, retained), `<base>/woofer_vol/state` (0..255, retained), `<base>/route/state` (retained), `<base>/lux/state`, `<base>/temp/state` (°C), `<base>/jack/state` (`ON|OFF`; **для него нет discovery-сущности**).
Команды (`main.cpp:3740-3790`): `ring/set` (HA JSON light: `state`, `brightness 0..255` (отключает автояркость), `effect ∈ rainbow|solid|breathe|spinner|music|voice|off|spectrum`, `color{r,g,b}`), `mute/set` (`ON|true|1`), `woofer_vol/set` (0..255 → пересчитывается в `woofer_trim`, **не** абсолютное значение), `route/set` (маршрут).
HA MQTT Discovery (если `mqtt.discovery`): топики `homeassistant/<comp>/openstation_max/<obj>/config`, device `openstation_max` «OpenStation Max / Yandex Station Max (Open Firmware) / OpenStation»; сущности: `light.ring` («LED Ring», rgb+effect), `switch.mute` («Microphone Mute»), `number.woofer_vol` («Woofer Gain» 0..255), `select.route` («Audio Output Route»), `sensor.lux` («Ambient Light», lx), `sensor.temp` («SoC Temperature», °C) (`mqtt_client.cpp:235-330`).
Ещё: инструмент ассистента `mqtt_publish` и раннер `mqtt` плагинов публикуют в произвольные топики.

### Wyoming (спутник голосового ассистента HA)
TCP `wyoming.port` (10700), протокол Wyoming (JSONL + payload). Принимает события `describe` (отвечает `info.satellite{name=wyoming.deviceName,description,version:"1.0.0",area:"Living Room",has_vad,supports_trigger:true}`), `run-satellite`, `pause-satellite`, `detection`, `transcript`, `audio-start/chunk/stop`, `ping`. Отправляет `run-pipeline`, `audio-start/chunk/stop` (16 кГц, 16 бит, моно). **Один клиент** (HA). Сервер слушает порт при `wyoming.enabled`; аудио с микрофона в Wyoming подаётся только когда `wyoming.enabled` и (`assistant.mode=="wyoming"` либо `assistant.enabled=false`) — `main.cpp:3715-3717`. Физическая кнопка/пульт с действием `wyoming` или `assistant` (при выключенном Gemini) запускают кнопочную сессию на 6 с. mDNS: `_wyoming._tcp` (см. §13).

---

## 12. Плагины (`plugins/plugin_manager.cpp`)
Все POST — только `application/json` + same-origin.
- `GET /api/plugins` `main.cpp:4229` → `{ok:true,schemaVersion:2,installedCount,enabledCount,plugins:[Plugin]}`. `Plugin` (`plugin_manager.cpp:1546`): `{id,name,version,author,category,icon,uiMode,description,builtin,enabled,sourceUrl,installedAt,updatedAt,lastRunAt,lastStatus("ok"|"bypass"|"error"),lastError,settingsSchema:[{key,label,type,default,options?}],settings:{key:value},actions:[{id,label,inputs?}],tools:[имена],runtime?(только нативные)}`. Секретные поля (`type:"secret"`) отдаются как `"••••"`.
- `POST /api/plugins/install` `{"manifest":{…}}` → `{ok,id,plugin}`. Валидация: `id` 2..48 символов `[a-z0-9_-]`, `name`, `version` обязательны; tools: имя 3..48 `[a-z0-9_]`, есть `runner`; `files[].path` относительный. Нельзя перезаписать встроенный.
- `POST /api/plugins/toggle` `{"id","enabled"}` → `{ok,id,enabled,plugin,summary}` (404 если нет).
- `POST /api/plugins/uninstall` `{"id"}` → `{ok,id,summary}` (встроенные защищены).
- `POST /api/plugins/settings` `{"id","settings":{…}}` → `{ok,id,plugin}`.
- `POST /api/plugins/action` (или `/run`) `{"id","actionId","args":{…}}` → результат раннера + `plugin`; 400 если `ok:false`.
Типы раннеров манифеста (`plugin_manager.cpp:1106-1260`): `http` (method, url, headers, body, timeoutMs 1000..15000, insecure; шаблоны `{{args.x}}`, `{{settings.x}}`), `wol` (mac, broadcast, port), `mqtt` (topic, payload, retain), `station` (steps[] из белого списка инструментов: set_led_ring, set_led_screen, show_screen_banner, set_volume, set_eq_preset, set_audio_route, set_mic_mute, play_sound, music_control, manage_apps, manage_timer, tv_hdmi_cec, remote_control, bluetooth_control), `shell` (command|script, timeoutSec) и `native`. Манифест может содержать `schedule{intervalSec≥10,runner}`, `hooks{onEnable,onDisable}`, `voiceCommands[{phrases,actionId,reply}]`, `assistantHint`.
**Безопасность:** `shell`-раннер = выполнение произвольной команды root, доступно любому клиенту сети без аутентификации через `install`.
Встроенный плагин **`dsp`** («DSP Audio Studio» 2.0.0): настройки `preset(studio|bass_punch|club|vocal_clarity|night|stock|custom)`, `preGainDb −6..6`, `subsonicHz 25..90`, `subBassDb −6..8`, `warmthDb −6..6`, `presenceDb −6..6`, `trebleAirDb −6..6`, `loudnessPct 0..100`, `compAmountPct 0..100`, `limiterCeilingDb −6..0`, `notch120/phaseApf/hwDsp/hwEqSwitch/hwLimiter` (bool) (`plugins/dsp/plugin.json`, клампы `plugins/dsp_plugin.cpp:252-269`); действия `set_preset`, `reset_studio`, `verify_hw`; `runtime`: `enabled, preset, androidBackend, hwSupported, hwVerified, hwActive, hwStatus, hwError?, wooferDrc, tweetersDrc, wooferEq, tweetersEq, androidPayload, curve{freqsHz,hwWooferDb,hwTweeterDb,swDb,totalDb}` (`dsp_plugin.cpp:1092-1105`, `:441-445`) — готовые данные для графика АЧХ.

---

## 13. WebSocket `/ws` (`http_ws_server.cpp:518`)
Апгрейд обычным `Upgrade: websocket` на путь `/ws`, `Sec-WebSocket-Key` обязателен; субпротокол эхо-возвращается. Heartbeat: сервер шлёт ping после 45 с тишины клиента, ждёт pong 15 с, иначе закрывает (`http_ws_server.cpp:~545-565`). Авторизации нет.

### Сервер → клиент (текстовые JSON-кадры)
| `type` | Когда | Payload |
|---|---|---|
| `telemetry` | цикл главного потока `main.cpp:5849`: не чаще раза в **200 мс**, отправляется если JSON изменился **или** каждый 5‑й тик (≈ **1 раз/с** как heartbeat). Только если есть WS-клиенты. | `{type:"telemetry",data:<полный /api/status>}` |
| `log` | каждая строка лога демона (`main.cpp:3942`) | `{type:"log",line:"..."}` |
| `ota` | смена состояния OTA (`main.cpp:5709`) | `{type:"ota",data:<ota-объект>}` |
| `assistant_event` | события ассистента (`assistant_manager.cpp:940`) | `{type:"assistant_event",kind:"state\|message\|error\|tool_call\|transcript_delta", state, role?("user"\|"model"\|"tool"), text?, liveUser, liveModel, lastUser, lastModel, lastError}`. `tool_call`: `role:"tool"`, `text`=имя инструмента. `transcript_delta`: `role` user/model, `text`=фрагмент (стриминг распознавания/ответа). `message`: законченная реплика. `error`: `text`=ошибка. |
| `weather_event` | при запросе погоды с визуализацией (`main.cpp:1010`) | `{type:"weather_event",data:{ok,city,tempNum,tempC,conditionCode,condition,humidityPct,windMs,forecast,current,updatedEpoch,…}}` |
| `timer_fired` | сработал таймер (`main.cpp:1635`) | `{type:"timer_fired",id,label,totalSec}` |
| `alarm_fired` | сработал будильник (`main.cpp:1672`) | `{type:"alarm_fired",id,label,time}` |
| (бинарный) | клиент включил `mic_audio` | PCM int16 LE **16 кГц моно**, кадры по 320 сэмплов (640 байт, 20 мс) — обработанный сигнал микрофона после AGC (`hw/audio_engine.cpp:660`, `main.cpp:3730`) |
События остановки ассистента/состояния отдельным сообщением не дублируются: смена `state` — это `assistant_event` с `kind:"state"` (`assistant_manager.cpp:929`).
Не приходит по WS: изменения громкости как отдельное событие (только в `telemetry`), подключение BT-устройств, готовность Spotify.

### Клиент → сервер
Текстовый кадр, JSON:
| Сообщение | Эффект |
|---|---|
| `{"mic_audio":true\|false}` | включает/выключает подписку **этого** клиента на бинарный поток микрофона. Парсинг примитивный: наличие подстроки `"mic_audio"` + подстроки `true` где‑угодно в сообщении → включено (`http_ws_server.cpp:619-622`) |
| `{"cmd":"key","action":"<см. /api/remote/key>"}` | клавиша (`home` → переход на главный экран) |
| `{"cmd":"mouse_move","dx":int,"dy":int}` | |
| `{"cmd":"mouse_click","button":0\|1\|2,"count":1\|2}` | |
| `{"cmd":"mouse_scroll","dy":int}` | |
| `{"cmd":"mute_toggle"}` | переключить mute микрофона |
Ответов на команды нет; неизвестные игнорируются. Бинарные кадры от клиента не обрабатываются [?].

---

## 14. Каналы localhost (не доступны по сети, но определяют поведение)
Все `127.0.0.1`.

| Канал | Направление | Назначение |
|---|---|---|
| UDP **8086** (`StationAudioService` в лаунчере) | демон → лаунчер (`send_udp_json`, `system/station_helpers.cpp:57`) | JSON с полем `cmd`. Встречающиеся: `eq`, `dsp`, `style_sync{clockStyle,visualizerStyle,autoMusicVisualizer,eqPreset,bassBoost,eqBands,locationCity,assistantName,voiceName}`, `weather_event{…,durationMs}`, `launch{package}`, `launch_market`, `launch_music{openLogin?}`, `launch_youtube{query,play}`, `cec{action}`, `volume_step{dir,steps,showUi,showOsd}`, `volume_set{percent,showUi,showOsd}`, `audio_route`, `go_home`, `find_remote`, `pair_remote{force}`, `forget_remote`, `setup_remote`, `refresh_apps`, `startup_show`, `bluetooth{action,duration,name}`, `play_my_wave{mood,openUi}`, `play_query{query}`, `music_action{action,seconds?}`, `music_oauth{token,autoPlay}`, `music_duck{duck}`, `remote_voice_start|stop`, `assistant_event{…}` (дублирует WS-событие), `voice_level{state,ttsRms,micRms}` (каждые ~45 мс пока говорит/слушает). Источник: grep `["cmd"]` в `main.cpp`, обработчик `launcher/app/src/main/java/com/openstation/launcher/StationAudioService.kt:481-690`. |
| UDP **8085** | демон → IME | `{"cmd":"text","seq","text"}` для ввода текста (`station_helpers.cpp:452`) |
| UDP **8087** (bind 127.0.0.1, `main.cpp:5740`) | лаунчер → демон | 96 байт `float[24]` (спектр) **или** JSON `{"bands":[24]}` / `{"cmd":"music_active","playing":bool}` |
| TCP `127.0.0.1:18080` (внутри лаунчера, `YandexMusicServer.kt:22`) | WebView лаунчера | прокси/раздача UI Яндекс Музыки; внешнего интерфейса нет |
| HTTP loopback | лаунчер → демон | `/api/music/state`, `/api/apps/cache`, `/api/audio/volume_state`, `/api/bluetooth/adapter_state|device_event` (те же публичные пути) |
Файлы: конфиг `/data/local/openstation/config.json` (`config.hpp`), Spotify-аккаунт `/data/local/openstation/.spotify-music.json` (root-only), готовность `/data/local/openstation/openstationd.ready`.

---

## 15. mDNS (`net/mdns_responder.cpp`)
Мультикаст `224.0.0.251:5353`, имя хоста `<deviceHostname>.local` (sanitize: `[a-z0-9-]`, пробел/`_`→`-`, по умолчанию `station-max`). TTL записей 120 с, анонс при старте/смене имени/порта и ответ на запросы; goodbye (TTL 0) при остановке. Записи:
| Сервис | Инстанс | Порт | TXT |
|---|---|---|---|
| ~~`_http._tcp.local`~~ | убран в M0 (8080 только loopback) | — | — |
| `_wyoming._tcp.local` (только при `wyoming.enabled`) | `<host>._wyoming._tcp.local` | `wyoming.port` (10700) | `type=satellite` |
| `_adb._tcp.local` (только при `network.wifiAdbEnabled`) | `<host>._adb._tcp.local` | `network.wifiAdbPort` (5555) | `name=OpenStation Max`, `v=1` |
Плюс A-запись `<host>.local` → IPv4 (`:308-330`).
**Отдельного маркера «OpenStation» (типа `_openstation._tcp`) нет, а `_http._tcp` в M0 убран**, поэтому обнаружения станции по mDNS сейчас нет; рекомендуется добавить специфичный сервис (см. файл 04).
Остальные видимые в сети сервисы: Spotify Connect receiver и AirPlay 2 receiver рекламируют себя собственными реализациями (`/data/local/openstation/receivers/spotify`, `/data/local/tmp/ya-airplay`) — [?] детали не в демоне. A2DP sink BT-имя — `OpenStation Max`.

---

## 16. Инструменты ассистента (function declarations Gemini)
См. файл 01, раздел «Ассистент»: список и параметры из `assistant/assistant_manager.cpp:1127-1573`, исполнение `main.cpp:2117-3560`. Результат каждого инструмента — JSON с `ok`; часть добавляет `stopSession:true` (диалог завершается после ответа).
