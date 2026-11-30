# Research: платформа OpenStation — Zigbee-хаб, экосистемы устройств, открытый «мозг», сопряжение без ТВ

Date: 2026-11-30
Experts consulted: Codebase (Explore), Architecture (architecture-expert), Web ×2 (Zigbee + экосистемы; LLM + сопряжение), Docs (library-docs)
Auto-review mode: tech-sanity

> Все выводы получены из кода репозитория (v1.6.47) и внешних источников. На станции ничего не запускалось. Утверждения, которые проверяются только на железе, собраны в разделе «Что проверить на железе».

## Problem / Question Summary

Пользователь хочет превратить Яндекс Станцию Макс (YNDX-00052) в самостоятельный хаб. Нужны четыре вещи:
- управление умным домом с широкой поддержкой устройств (Zigbee, Xiaomi, Aqara, Tuya), без отдельного сервера;
- «мозг» ассистента, к которому можно подключить любого LLM-провайдера;
- мобильное приложение вместо «Умного дома Яндекса»;
- первичная настройка и сопряжение без телевизора.

Исследовалось, что из этого реализуемо на текущей кодовой базе, какими путями и с какими рисками.

---

## 0. Исходное состояние (Codebase + Architecture)

- **Монолит.** `daemon/src/main.cpp` занимает 5958 строк, в нём около 88 веток `if (path == …)`. Нет роутера, middleware и разбиения на модули на уровне CMake.
- **Сервер.** HTTP/WS-сервер `web/http_ws_server.cpp` работает на plain HTTP. В `HttpRequest` нет даже поля `Authorization`, auth hooks отсутствуют.
- **Ассистент жёстко завязан на Gemini Live.** Это `assistant_manager.cpp` (2576 строк), `tls_ws_client.cpp`, а `mode=="gemini"` проверяется в `main.cpp`. Готовая граница уже есть — `AssistantCallbacks` (`assistant_manager.hpp:33-47`).
- **HTTP-клиент** не умеет стриминг и SSE: chunked декодируется только после полного чтения. `TlsWsClient` (WS поверх MbedTLS) можно переиспользовать.
- **Речь.** STT офлайн есть: `offline_asr` на sherpa-onnx. TTS в демоне нет.
- **MQTT-клиент** самописный, 3.1.1, без TLS. Подписаться он может только на свои командные топики, общего subscribe нет.
- **Home Assistant** подключён тонким прокси (`main.cpp:5491+`) с белым списком доменов. Собственной модели устройств нет.
- **Плагины** (`plugin_manager.cpp`, runners `http/wol/mqtt/station/shell`) — естественная точка расширения. Сущностей и состояния устройств в них нет.
- **Таймеры** хранятся только в памяти. Будильники лежат в `config.json`.
- **Прецедент изолированного окружения:** glibc chroot `/data/local/spotter-root`. Его перезапускает shell-цикл (`daemon/spotter/run_spotter.sh`), запуск идёт через `spawn_detached` (`main.cpp:1486`). Нативного супервизора (SIGCHLD, backoff) нет.
- **MbedTLS 3.6.7** собран с полным конфигом: `SSL_SRV_C`, `ECJPAKE_C`, `X509_CRT_WRITE_C`, `PK_WRITE_C`, TLS 1.3. Серверная сторона TLS сейчас не используется. Отдельно `MBEDTLS_KEY_EXCHANGE_ECJPAKE_ENABLED` (TLS-шифронабор EC-JPAKE) выключен, но модуль `mbedtls_ecjpake_*` доступен и сам по себе.
- **Вывод на станции.** Для показа кода уже есть `show_screen_text` и `show_screen_banner` (экран 25 px в ширину, текст бежит строкой). Кнопка `ActionLong` годится для подтверждения нажатием.
- **BLE.** В лаунчере только роль central (BLE-пульт). Advertiser и GATT-сервер не используются. Настройки Wi-Fi в коде нет, у лаунчера нет `CHANGE_WIFI_STATE`.
- **Zigbee, serial и Gowin** в коде не упоминаются вовсе.

**Вердикт архитектуры — WARN.** Сначала нужен фундамент:
1. Роутер с middleware и разбор `main.cpp` на модули (M).
2. Внутренняя шина событий и хранилище состояния с WS-дельтами по монотонному `seq` (M).
3. Интерфейсы провайдеров и нейтральный `ToolRegistry` (L).
4. Реестр устройств и интерфейс драйвера (L).
5. Супервизор sidecar-процессов.

Без этого каждая новая функция увеличивает монолит, а авторизация расползается по 88+ веткам.

---

## 1. Zigbee-хаб на станции

**Аппаратные факты 00052 (hackalice.me).**
- Чип Silicon Labs EFR32 в роли NCP. Прошивка `gateway.ybl`, протокол EmberZNet/EZSP.
- Порт `/dev/ttyS4` (через `lp_uart` из `gowin_led_device.ko`, то есть через FPGA LED-экрана).
- reset и boot GPIO управляются драйвером `yandex,zigbee-control`.
- Скорость порта неизвестна.
- Публичных свидетельств, что кто-то запускал это радио со сторонним хостом (zigbee2mqtt, ZHA, bellows), нет. Станция Макс сертифицирована как Zigbee 3.0.

**Ключевое ограничение — версия EZSP.**
- Адаптер `ember` в zigbee2mqtt требует EZSP ≥ v13 (EmberZNet 7.4.x). Поддерживаются 7.4.x–9.1.x.
- Адаптер `ezsp` deprecated и рассчитан на прошивки старее 7.4.
- В одном отчёте диапазон хоста указан как [13–16].
- bellows/zigpy в коде доходит до v14+, README у него устарел.

Если прошивка Яндекса старее 7.4, zigbee2mqtt напрямую с ней работать не будет.

**Как узнать версию и скорость без изменения чипа.**
- `universal-silabs-flasher --device /dev/ttyS4 --probe-methods ezsp:115200,ezsp:57600,ezsp:460800`.
- Либо ASH RST (`C0 38 BC 7E` → RSTACK), затем EZSP `version`.
- Скорости-кандидаты: 115200 с RTS/CTS или XON/XOFF, 57600 у старых образов, 460800 с RTS/CTS у новых.
- Это только чтение, флеш не меняется, но нужен root.

### Approach 1.1: zigbee2mqtt + mosquitto в arm64-chroot на станции (рекомендуется после проверки)
- **Description:** Debian/Alpine arm64 rootfs по образцу `spotter-root`. Внутри Node.js ≥ 22 (20 по минимальной формулировке), zigbee2mqtt `adapter: ember`, `port: /dev/ttyS4`, и mosquitto только на loopback. Демон работает как MQTT-клиент.
- **Trade-offs:** даёт максимальный охват устройств (тысячи моделей, включая Aqara E1, Xiaomi/Tuya Zigbee) и OTA прошивок устройств. Минусы: Node в памяти (документированной цифры RAM нет, нужен замер), обслуживание rootfs и обновлений.
- **Evidence:** z2m docs (T2), Web A, Architecture (как прототип фазы 1).
- **Compatibility:** только при EZSP ≥ 13. Иначе либо перепрошивка NCP (1.3), либо хост на bellows/zigpy (см. Approach 1.4).

### Approach 1.2: внешний zigbee2mqtt + USB-адаптер Zigbee (запасной путь и путь разработки)
- **Description:** z2m на ПК или Raspberry Pi с донглом EFR32, например Sonoff ZBDongle-E на EmberZNet 7.4.4+. Демон подключается к его MQTT.
- **Trade-offs:** надёжно и без риска для станции, но нужен второй компьютер. Для разработки это идеально: та же MQTT-интеграция, демон в эмуляторе.
- **Evidence:** z2m docs; Architecture.

### Approach 1.3: перепрошивка EFR32 стандартной NCP-прошивкой
- **Description:** войти в Gecko Bootloader (EZSP `launchStandaloneBootloader` или boot-GPIO через `zigbee_control.ko`), затем XMODEM `.gbl` через `universal-silabs-flasher`.
- **Trade-offs:** высокий риск. Модель чипа неизвестна, а значит неизвестен и подходящий `.gbl`. Резервная копия возможна только через SWD. Есть ли standalone-bootloader на NCP Яндекса, неизвестно. Возврата к прошивке Яндекса нет.
- **Evidence:** Docs (Silabs UG101 / bootloading guide, universal-silabs-flasher), Web A.

### Approach 1.4: проброс порта по TCP (ser2net) / нативный C++ хост
- **ser2net:** z2m прямо не рекомендует serial-proxy для координатора. Допустимо только для разработки и только на loopback.
- **Нативный EZSP/ZCL-хост в демоне:** объём XL. Ошибки парсера ронял бы root-демон, а поддержку quirks отдельных устройств пришлось бы вести самостоятельно. Отклонено.

| Dimension | 1.1 z2m на станции | 1.2 внешний z2m | 1.3 перепрошивка NCP |
|---|---|---|---|
| Effort | M | S | M (плюс проверка железа) |
| Охват устройств | максимальный | максимальный | открывает путь к 1.1 |
| Без второго компьютера | да | нет | да |
| Risk | med (RAM, EZSP-версия) | low | high (brick радио) |

---

## 2. Слой интеграций и широкая поддержка устройств

**Модель (Architecture).** Устройство описывается так:
- `Device { id, source(driver), native_id, name, room, capabilities[], availability }`;
- `Capability { type, state schema, commands, read/write }`.

Типы capability: `on_off`, `brightness`, `color`, `color_temp`, `position`, `thermostat`, `sensor.*`, `event`, `battery`, `lqi`. Модель Yandex user API тоже построена на capabilities/properties, поэтому маппинг в обе стороны дешёвый. Идентичность задаётся парой `(driver, native_id)`, без дублей между мостами. HA MQTT Discovery подключается адаптером, а не служит внутренней моделью.

**Драйверы** реализуют общий интерфейс `start/stop/discover/command/events → bus`. Предлагается единый транспорт: **каждый внешний драйвер — sidecar, говорящий с демоном по MQTT на loopback**. В ядро демона их не встраиваем: падение облачного моста не должно ронять root-демон.

| Источник | Как работает локально | Облако нужно | Реализация |
|---|---|---|---|
| Zigbee (включая Aqara/Xiaomi/Tuya Zigbee) | z2m, MQTT | нет | раздел 1 |
| Xiaomi Wi-Fi (miIO/MIoT) | локально по токену | один раз, чтобы извлечь токены (cloud-tokens-extractor); часть устройств cloud-only | sidecar на python-miio; BLE и Zigbee-подустройства идут только через хаб или облако |
| Tuya / Smart Life Wi-Fi | протоколы 3.1–3.5 (3.4+ с сессионным ключом, 3.5 AES-GCM), TCP 6668, UDP 6666/6667/7000 | один раз, чтобы получить local_key (мастер tinytuya через Tuya IoT Platform); ключ меняется при каждом повторном сопряжении | sidecar на tinytuya |
| Устройства Яндекса | нет, только облако | `api.iot.yandex.net`: `GET v1.0/user/info`, `POST v1.0/devices/actions`, сценарии; OAuth `iot:view` и `iot:control` | лёгкий драйвер в демоне (REST); лимиты запросов не опубликованы |
| Home Assistant | REST/WS | нет | уже есть, становится необязательным драйвером |
| Matter | matter.js server (Node, тяжёлый); Thread на EZSP-NCP невозможен | — | **отложить** |

**Сценарии и автоматизации** исполняются в демоне. Это подписчик шины с декларативными правилами «триггер → условия → действия», которые работают офлайн. Начинаем с узкого набора и не копируем язык Home Assistant. Действия станции (сказать фразу, музыка, кольцо, экран) — те же инструменты из `ToolRegistry`.

---

## 3. Открытый слой провайдеров «мозга»

**Структура (Architecture, Web B).** Аналог стадий Assist pipeline в Home Assistant:
- `RealtimeProvider` — голос-в-голос: Gemini Live (перенос существующего кода), OpenAI Realtime.
- Каскад `SttProvider → LlmProvider.stream(messages, tools) → TtsProvider`. Провайдер выбирается для каждой стадии отдельно.
- Оркестратор `Brain`: профиль, цепочка резервных провайдеров, политика разрешений, события для клиентов (`stt-vad-end`, `intent-progress`, `tool_call`, `tts-start`, `error`).
- `ToolRegistry`: нейтральный JSON Schema и аннотации в стиле HA LLM API (`read_only`, `destructive`, `idempotent`, `open_world`; по умолчанию «худший случай»). Адаптеры переводят его в форматы Gemini, OpenAI и Anthropic.

**Протоколы (Docs, T2):**
- **OpenAI-совместимый Chat Completions:**
  - стрим `chat.completion.chunk`;
  - `delta.tool_calls[]`: `index` обязателен, `id` и `name` есть только в первом фрагменте, `arguments` приходят кусками JSON-строки и бывают невалидными;
  - `finish_reason: tool_calls`.
- **Расхождения между «совместимыми» провайдерами:**
  - Ollama не поддерживает `tool_choice` и `n`, картинки принимает только в base64;
  - llama.cpp требует `--jinja`, `parallel_tool_calls` у него по умолчанию выключен, а в одной сборке `arguments` приходили объектом;
  - у vLLM ошибки в разборе дельт.

  Поэтому клиент накапливает дельты по `index` и валидирует JSON после `finish`.
- **`/v1/models` не сообщает возможностей модели.** Решение — опрос плюс ручная правка:
  - OpenRouter: `supported_parameters` и `architecture.input/output_modalities`;
  - Ollama: `/api/show` → `capabilities[]`;
  - иначе пробный вызов с инструментом и флаги, которые задаёт пользователь (как статическая карта у LiteLLM).
- **OpenAI Realtime:**
  - `wss://api.openai.com/v1/realtime?model=…`, Bearer;
  - инструменты в `session.update`;
  - `response.function_call_arguments.delta/done` → `conversation.item.create{function_call_output}` + `response.create`;
  - PCM 24 кГц mono, semantic/server VAD, сессия до 60 мин.
  - Есть отдельный протокол «GPT-Live» с другими событиями, его не смешивать.
- **Anthropic:** SSE `message_start → content_block_* (input_json_delta) → message_delta(stop_reason: tool_use) → message_stop`; `usage` кумулятивный.
- **Gemini Live:** вход 16 кГц PCM, выход 24 кГц; аудиосессия до 15 мин; `toolCall` → `toolResponse`; у части моделей асинхронные функции.
- **STT/TTS** OpenAI-совместимые, но форматы различаются:
  - OpenAI: `/v1/audio/transcriptions` (wav, mp3 и др.), `/v1/audio/speech` (mp3 по умолчанию, есть wav и pcm). Модели `tts-1*` и `gpt-4o-mini-tts*` помечены deprecated до 2027-01-06.
  - Ollama: speech — только wav и pcm 24 кГц, transcriptions — только WAV.
  - Groq: `/openai/v1/audio/transcriptions`.
  - Локально: Speaches (faster-whisper + Piper/Kokoro), Kokoro-FastAPI.

  **Правило:** в STT отправляем WAV 16 кГц, в TTS запрашиваем `wav` или `pcm`.
- **Задержки (вендорские оценки, T4):**
  - realtime: около 230–250 мс P50 (единичный бенчмарк);
  - каскад: примерно 0.7–1.2 с (STT ~350 + LLM TTFT ~375 + TTS TTFB ~100 мс);
  - ускорение: начинать TTS по первым фразам ответа и сокращать паузу на определение конца реплики.

**Безопасность инструментов (OWASP, Trail of Bits).** Авторизация проверяется в слое исполнения, а не через промпт. Подтверждения одноразовые, с истечением срока и привязкой к параметрам. Неизвестный инструмент отклоняется. Через allowlist для shell проходят инъекции в аргументы. Поэтому **`shell_exec` и `adb_exec` убрать из набора по умолчанию**: сейчас `agent_mode=true` и root-shell включён по умолчанию (`config.hpp:127`, `main.cpp:2297`).

**Нужно в коде:** потоковый HTTP-клиент с SSE; ресемплинг 16↔24 кГц; TTS на станции. Офлайн-TTS через sherpa-onnx (библиотека уже подгружается через dlopen) — гипотеза, что в той же либе есть синтез. Нужна проверка.

### Approach 3.1: каскад OpenAI-compatible первым, затем Realtime-адаптеры (рекомендуется)
OpenAI-compatible закрывает сразу десятки провайдеров. Gemini Live переносится в `RealtimeProvider` без изменения поведения. Объём L.

### Approach 3.2: только realtime-провайдеры
Быстрее по задержке, но доступно всего у 2–3 вендоров и противоречит требованию «подключить что угодно». Отклонено как основной путь.

---

## 4. Сопряжение и первичная настройка без ТВ

**Обнаружение.** Отдельный mDNS-сервис `_openstation._tcp`:
- имя экземпляра `OpenStation Max <id4>`;
- TXT: `id`, `fw`, `api`, `pair=0/1`, `fp` (префикс отпечатка сертификата);
- уникальный hostname, иначе одинаковые станции схлопываются в одну.

На Android NSD сам переименовывает при конфликте, для старых версий нужен `MulticastLock`.

**Wi-Fi без экрана.**
- **Improv Wi-Fi BLE** — открытая спецификация. Сервис `00467768-6228-2272-4663-277478268000`, RPC «отправить Wi-Fi», сканирование, identify. Подтверждение физическим действием с таймаутом 1 мин естественно ложится на кнопку Action.
  - Своего шифрования в Improv нет: SSID и пароль идут по BLE открытым текстом. Это смягчается окном после нажатия кнопки. Для надёжности можно добавить слой EC-JPAKE.
- **BLE-периферию держит лаунчер** (API 28: `BluetoothLeAdvertiser`, `BluetoothGattServer`, права `BLUETOOTH`/`BLUETOOTH_ADMIN`) и работает только транспортом к демону.
- **Работает ли режим периферии на Intel 7265 под Android 9, неизвестно.** В AOSP прямо сказано, что старые чипсеты могут его не поддерживать.
- **Запасные пути:** SoftAP через root (требует проверки на железе) или Wi-Fi, уже сохранённый со стоковой настройки (переживает установку без очистки `/data`).

**Сопряжение приложения и станции.**
- **Вариант A — «нажмите кнопку» по модели Hue.** Приложение запрашивает сопряжение. Станция открывает окно на 30–60 с и ждёт `ActionLong`. После нажатия выдаёт токен, приложение запоминает отпечаток сертификата при первом подключении (TOFU). Объём S–M. Риск — MITM в локальной сети внутри окна.
- **Вариант B — код + PAKE.** 6-значный код бежит по LED-матрице, произносится голосом или показывается на ТВ. EC-JPAKE на secp256r1/SHA-256 (`mbedtls_ecjpake_*` уже в сборке; принцип тот же, что в Matter, где PASE строится на SPAKE2+) даёт общий ключ. Этим ключом подтверждаются отпечаток сертификата и токен. Защищает от MITM. Объём M. На стороне Kotlin нужна библиотека EC-JPAKE или SPAKE2 — это проходит через dependency gate (Known Unknown).
- **Токены:** у каждого клиента свой, на станции хранится хэш, есть области доступа и список с отзывом. Секреты хранятся отдельно от `config.json`.
- **TLS:** самоподписанный сертификат выпускается при первом запуске (`x509write_crt`) и обслуживается сервером MbedTLS (`SSL_SRV_C`). Ротация закладывается в протокол сразу.
- **Android:** статический network-security-config здесь не подходит. Нужен свой `TrustManager` или pinning в OkHttp по отпечатку, полученному при сопряжении.

**Рекомендация:** на MVP — вариант A вместе с кодом на LED-экране как подтверждением. Затем вариант B как основной. Решение по политике проходит через `security-expert`.

---

## Library / Dependency Recommendations

Только кандидаты. Каждое добавление проходит plan-stage dependency gate.

| Компонент | Версия / минимум | Где | Notes |
|---|---|---|---|
| zigbee2mqtt | текущая, adapter `ember` | chroot на станции / ПК | NCP с EmberZNet ≥ 7.4 (EZSP v13); Node ≥ 22; GPL-3.0, отдельный процесс |
| mosquitto | 2.x | chroot, loopback | `listener 1883 127.0.0.1` |
| universal-silabs-flasher | текущая | ПК или chroot | probe версии EZSP; при перепрошивке — XMODEM `.gbl` |
| python-miio / tinytuya | текущие | sidecar | локальные протоколы Xiaomi и Tuya; README python-miio не проверен |
| MbedTLS | 3.6.7 (уже есть) | демон | `SSL_SRV_C`, `ECJPAKE_C`, `X509_CRT_WRITE_C` в vendored-конфиге (T1) |
| EC-JPAKE/SPAKE2 для Kotlin | не определено | мобильное приложение | Known Unknown |

---

## Risks and Concerns

- **Версия EZSP в прошивке Яндекса ниже 13** — major. Тогда z2m на встроенном радио работает только после рискованной перепрошивки NCP; без неё — хост на bellows или внешний донгл.
- **RAM 2 ГБ** — major. Одновременно работают ассистент, KWS, AEC, лаунчер, Node (z2m) и Python-sidecars. Документированных цифр нет, нужен замер RSS на устройстве.
- **Порт через FPGA Gowin** — major. Неизвестны скорость, поддержка RTS/CTS и стабильность при нагрузке на LED-экран.
- **Root-демон с сетевым API** — critical. Ошибка в роутере или сопряжении даёт полный контроль над устройством. Нужен `security-expert` до релиза API v1.
- **Root-shell для LLM** (`agent_mode=true` по умолчанию) — critical. Уже существует сейчас и должен быть выключен или удалён.
- **Режим BLE-периферии на Intel 7265 / Android 9** — major. Возможно, не работает, тогда нужен SoftAP.
- **Improv передаёт пароль Wi-Fi открытым текстом** — minor/major в зависимости от модели угроз. Смягчается окном после нажатия кнопки или слоем PAKE.
- **Рефакторинг `main.cpp` без тестов на маршруты** — major. Может сломать веб-UI и лаунчер, поэтому сначала снимаем baseline маршрутов и форматов.
- **Облачные зависимости** — minor. Tuya и Xiaomi нужны облако один раз для ключей, API Яндекса работает только через облако и без опубликованных лимитов.
- **Перепрошивка NCP** — high, необратимо. Модель чипа и бэкап через SWD неизвестны.
- **Разрастание объёма** — major. Matter и облачные мосты добавлять только по запросу.

## Recommendation

**Порядок работ:**
1. **Фундамент (M–L):** baseline маршрутов, роутер с middleware, разбор `main.cpp`, шина событий, каркас `/api/v1` и OpenAPI-схема. Сразу выключить root-shell у LLM по умолчанию.
2. **Безопасность и сопряжение (M):** TLS (самоподписанный сертификат), токены по клиентам, `_openstation._tcp`, сопряжение по варианту A с кодом на LED-экране; затем вариант B. Ревью `security-expert`.
3. **Реестр устройств и MQTT-драйверы (L):** модель capability, супервизор sidecar, драйвер z2m по MQTT. Разработка ведётся с USB-донглом и z2m на ПК + демон в эмуляторе (Approach 1.2), станция не нужна.
4. **«Мозг» (L):** `ToolRegistry`, перенос Gemini Live в `RealtimeProvider`, затем OpenAI-compatible (стриминг, опрос возможностей), OpenAI-compatible STT/TTS, Anthropic, OpenAI Realtime, профили и резервная цепочка.
5. **Автоматизации (M)** в демоне.
6. **Экосистемы (по M каждая):** Tuya, Xiaomi sidecars; облако Яндекса (S–M).
7. **На железе, после решения пользователя о прошивке:** проверка `/dev/ttyS4` (EZSP, скорость, flow control), замер RAM, проверка BLE-периферии и SoftAP. По результатам — z2m в chroot на встроенном радио (Approach 1.1) или внешний донгл.

**Обоснование:**
- Охват устройств для Zigbee даёт только z2m: Web A и Docs совпадают.
- Архитектура требует фундамента раньше функций.
- OpenAI-compatible закрывает «подключить что угодно» одним адаптером (Web B, Docs).
- Встроенное радио — единственная неподтверждённая аппаратная зависимость. Она проверяется в самом конце и не блокирует разработку.

## Что проверить на железе (только с root на станции)

1. Отвечает ли `/dev/ttyS4` как EZSP NCP: версия EZSP и EmberZNet, скорость, flow control. Probe только читает.
2. Остаются ли после установки OpenStation загруженными `gowin_led_device.ko` и `zigbee_control.ko`, и отключён ли `iotd` от Яндекса.
3. Свободная RAM и RSS z2m и mosquitto в chroot при работающем ассистенте.
4. `isMultipleAdvertisementSupported()` и рабочий GATT-сервер на Intel 7265.
5. Возможен ли SoftAP через root (hostapd или `cmd wifi`).
6. Есть ли в подгружаемой sherpa-onnx офлайн-TTS.

## Known Unknowns

- **Модель EFR32 и версия EZSP в `gateway.ybl`.** Публичных данных нет. Выясняется только проверкой на устройстве (пункт 1 выше).
- **Документированный расход RAM zigbee2mqtt.** Не опубликован. Выясняется замером.
- **Лимиты запросов Yandex user API.** Не опубликованы. Выясняется по факту использования или у Яндекса.
- **Kotlin/JVM-библиотека EC-JPAKE или SPAKE2 для мобильного приложения.** Не исследовано. Выяснится на этапе спецификации при прохождении dependency gate.
- **Список cloud-only устройств Xiaomi на 2026 год.** Не опубликован в одном месте.

## Sources

- **Код:** `daemon/src/main.cpp` (1486, 2297, 4233, 5491), `daemon/src/assistant/assistant_manager.{hpp,cpp}`, `daemon/src/net/{http_client,mqtt_client,mdns_responder}.cpp`, `daemon/src/web/http_ws_server.{hpp,cpp}`, `daemon/src/hw/{framebuffer_hw,input_monitor}.hpp`, `daemon/src/config.hpp:127`, `daemon/spotter/*`, `daemon/third_party/mbedtls/include/mbedtls/mbedtls_config.h`, `launcher/.../BleRemoteManager.kt`.
- **Железо:** hackalice.me/devices/station-max-zigbee (00052), /devices/station-max, /internals/zigbee.
- **Zigbee:** zigbee2mqtt.io/guide/adapters/emberznet.html, /guide/configuration/adapter-settings.html, /guide/installation/01_linux.html, /advanced/remote-adapter/connect_to_a_remote_adapter.html; github.com/zigpy/bellows (README, issue #703); github.com/NabuCasa/universal-silabs-flasher; docs.silabs.com/zigbee/9.0.0 (UG101, bootloading); mosquitto.org/man/mosquitto-conf-5.html; csa-iot.org (Station Max).
- **Экосистемы:** yandex.ru/dev/dialogs/smart-home/doc (platform-protocol, zigbee-devices); github.com/jasonacox/tinytuya; github.com/make-all/tuya-local; privatehomelab.com (Tuya 3.3–3.5); github.com/al-one/hass-xiaomi-miot; home-assistant.io/blog/2026/06/23 (Matter); project-chip chip-tool guide.
- **LLM:** developers.openai.com (chat streaming events, realtime-websocket, realtime-conversations, realtime-function-calling, audio speech/transcriptions); platform.claude.com/docs/en/build-with-claude/streaming; aistudio.google.com/docs/live-api; docs.ollama.com/api/openai-compatibility; openrouter.ai/docs/guides/overview/models; docs.litellm.ai; github.com/vllm-project/vllm/issues/42696; github.com/ggml-org/llama.cpp/issues/20198; contributors.home-assistant.io (assist-pipelines, llm-api); console.groq.com/docs/speech-to-text; latency: Twilio, ElevenLabs, HF blogs (T4).
- **Безопасность агентов:** blog.trailofbits.com/2025/10/22; cheatsheetseries.owasp.org (AI Agent Security).
- **Сопряжение:** improv-wifi.com/ble; developer.android.com (BluetoothLeAdvertiser, network security config, NSD); source.android.com (BLE); Matter commissioning (Nordic/Silabs docs); github.com/Mbed-TLS/mbedtls (ecjpake.h, 3.6).
