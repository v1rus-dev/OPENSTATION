# 03. Схема `config.json` (v1.6.47)

Файл: `/data/local/openstation/config.json` (`config.hpp:185`, дефолт-путь), запись атомарная через `.tmp` + `fsync` + `rename` (`config.cpp:~770`). Чтение/запись по сети — `POST /api/config` (патч) и `/api/status → config` (чтение, секреты замаскированы).
Источники: структуры `daemon/src/config.hpp` (дефолты), парсер `config.cpp:`**`from_json` ~ 500-760**, сериализатор `to_json` ~ 363-500, нормализация `sanitize_and_validate` **`config.cpp:145-361`**.

**Принцип валидации:** клиенту ошибок не возвращается. Значения вне диапазона **молча приводятся** (`clamp`/дефолт). Неизвестные ключи игнорируются. Типы строго проверяются (`bool` должен быть bool, число — числом, иначе ключ пропускается).

Колонка **UI**: 
- `Осн.` — выставлять в основном интерфейсе (мобильное приложение/ТВ);
- `Доп.` — раздел «Продвинутые/Эксперт»;
- `Сервис` — только сервисный/диагностический экран или не показывать;
- `Внутр.` — внутреннее состояние, UI не должен писать.

---
## Корень

| Ключ | Тип | Дефолт | Диапазон/значения | UI | Примечание |
|---|---|---|---|---|---|
| `webPort` | int | 8080 | 1..65535 (иначе 8080) | Сервис | требует рестарта демона; смена ломает обнаружение клиентом |
| `deviceHostname` | string | `station-max` | `[a-z0-9-]`, ≤63, пробел/`_`→`-`, иначе `station-max` (`config.cpp:54`) | Осн. (имя станции) | влияет на mDNS `<host>.local` и ADB-подсказки |
| `setupCompleted` | bool | false | | Внутр. (через `/api/setup/*`) | пока false — показывается мастер настройки |

## `ledRing` — LED-кольцо (24 светодиода) `config.hpp:25`

| Ключ | Тип | Дефолт | Диапазон/значения | UI |
|---|---|---|---|---|
| `mode` | enum | `rainbow` | `off, solid, breathe, spinner, rainbow, music, voice`; устаревшее `spectrum`→`music`; иное →`rainbow` | Осн. |
| `color` | string `#rrggbb` | `#00d4ff` | пустая → дефолт; формат **не проверяется** | Осн. |
| `secondaryColor` | string | `#7c3aed` | то же | Осн. (для режимов с 2 цветами) |
| `brightness` | int | 160 | 0..255 (ручной уровень) | Осн. |
| `autoBrightness` | bool | true | по датчику освещённости ltr308 | Осн. |
| `minAutoBrightness` | int | 18 | 0..255; если > max — меняются местами | Доп. |
| `maxAutoBrightness` | int | 255 | 0..255 | Доп. |
| `speed` | int | 55 | 1..100 | Осн. |
| `ringOffset` | int | 0 | 0..23 — сдвиг индекса «первого» LED | Сервис (калибровка: `POST /api/led/calibrate`) |
| `clockwise` | bool | true | направление анимации | Доп. |
| `bgrOrderOverride` | bool | false | порядок цветовых каналов (авто по `FBIOGET_VSCREENINFO`) | Сервис |
Примечание: инструмент ассистента `set_led_ring` не принимает режим `voice`; MQTT `effect` принимает `voice`.

## `ledScreen` — LED-матрица 25×16 `config.hpp:39`

| Ключ | Тип | Дефолт | Диапазон/значения | UI |
|---|---|---|---|---|
| `mode` | enum | `clock` | `off, clock, text, spectrum, snake` | Осн. |
| `clockStyle` | enum | `classic` | `classic, minimal, bold, seconds, binary, neon, retro, matrix, yandex1, yandex2, yandex3` (`config.cpp:169`; в комментарии `config.hpp` перечислены не все) | Осн. |
| `visualizerStyle` | enum | `pulse_bars` | `pulse_bars, beat_wave, bass_nova, mirror_meter, spark_burst, vu_plasma, track_title, stock_wave, stock_pads, stock_bricks, stock_fluid` | Осн. |
| `autoMusicVisualizer` | bool | true | при музыке экран и «орб» ТВ автоматически переключаются в визуализатор | Осн. |
| `text` | string | `OPEN STATION MAX` | ≤256 байт (обрезается) | Осн. (для `mode=text`) |
| `color` | string | `#ffffff` | пустая → дефолт | Осн. |
| `brightness` | int | 100 | 0..100 | Осн. |
| `autoBrightness` | bool | true | | Осн. |
| `scrollSpeed` | int | 45 | 1..100 | Осн. |

## `audio` `config.hpp:51`

| Ключ | Тип | Дефолт | Диапазон/значения | UI | Примечание |
|---|---|---|---|---|---|
| `outputRoute` | enum | `auto` | `auto, speakers, headphones, both, hdmi` | Осн. | |
| `wooferVolume` | int | 169 | 0..255 | Внутр. | «живое зеркало» регистра SY6045S, перезаписывается демоном по громкости |
| `tweetersVolume` | int | 169 | 0..255 | Внутр. | |
| `headphoneVolume` | int | 180 | 0..255 | Внутр. | регистр ES8156 |
| `wooferTrim` | int | 0 | −40..+40 (шаг 0,5 дБ → −20..+20 дБ) | Осн. (баланс «Низкие») | в инструменте ассистента 0..100 %, 50 % = 0 дБ |
| `tweetersTrim` | int | 0 | −40..+40 | Осн. («Высокие») | |
| `headphoneTrim` | int | 0 | −40..+40 | Доп. | |
| `wooferEq` / `wooferDrc` | bool | true / true | аппаратные EQ/DRC усилителя | Доп. | |
| `tweetersEq` / `tweetersDrc` | bool | true / true | | Доп. | |
| `eqPreset` | enum | `balanced` | `flat, balanced, bass_boost, vocal, night, rock, electronic, custom` | Осн. | |
| `eqBands` | float[10] | `[2,1.5,0.5,0,0,0.5,1,1.5,1.5,1]` | каждая −12..+12 дБ; частоты 31,62,125,250,500,1k,2k,4k,8k,16k | Осн. | пресет без `eqBands` подставляет значения (`config.cpp:17-43`) |
| `bassBoost` | int | 30 | 0..100 % | Осн. | пресеты: flat 0, balanced 30, bass_boost 80, vocal 10, night 5, rock 55, electronic 70 |
| `pdmGain` | int | 2 | 0..8 (≈6 дБ/ед.) | Сервис | усиление PDM-микрофонов |
| `pdmFilter` | int | 1 | 0..4 | Сервис | |
| `loopbackEnable` | bool | true | аппаратный loopback для AEC | Сервис | |
| `aecEnable` | bool | true | эхоподавление | Доп. | |
| `nsEnable` | bool | true | шумоподавление | Доп. | |
| `micSensitivity` | int | 85 | 10..100 % — чувствительность дальнего микрофона и слова активации | Осн. | |
| `startupVolume` | int | 2 | 0..100 % — громкость при старте демона; на первом звуке плавно поднимается до последней пользовательской | Осн. | |
| `micMuted` | bool | false | | Осн. (переключатель) | |
| `captureMode` | enum | `aaudio` | `aaudio` (стоковый 1-канальный 16 кГц с аппаратным DSP libyandexvqe) / `alsa_16ch` | Сервис | |
| `primaryMicChannel` | int | −1 | −1..15; −1 = усреднение 7-микрофонной решётки | Сервис | |
| `loopbackChannel` | int | 8 | 0..15 | Сервис | |
Громкость (0..100 %) в конфиге **не хранится как поле** — это состояние Android `STREAM_MUSIC`, доступное в `status.audio.volumePercent`; управление — `POST /api/audio/volume`.

## `location` `config.hpp:79`

| Ключ | Тип | Дефолт | Диапазон | UI |
|---|---|---|---|---|
| `autoDetect` | bool | true | определение по IP | Осн. |
| `city` | string | `""` | ≤128; непустая = ручной город | Осн. |
| `lat`, `lon` | number | 0.0 | −90..90 / −180..180 | Внутр. |
| `resolvedCity`, `resolvedCountry` | string | `""` | ≤128 | Внутр. (показывать) |
| `resolvedEpoch` | int64 | 0 | время последнего определения | Внутр. |

## `input` — кнопки корпуса и пульт `config.hpp:89`
Допустимые действия (`config.cpp:215-224`): `assistant, play_pause, next, prev, mic_mute, led_cycle, bt_toggle, launcher, stop_alarm, vol_up, vol_down, none`; дополнительно `wyoming` (только для полей, где указано «W»), `push_to_talk` (только `remoteLong`). Недопустимое значение → дефолт поля.

| Ключ | Тип | Дефолт | Допустимо | Жест |
|---|---|---|---|---|
| `rotaryInvert` | bool | false | | инверсия вращения ручки громкости |
| `rotaryStep` | int | 1 | 1..5 | шагов громкости на щелчок |
| `actionShort` | enum | `assistant` | + `wyoming` | короткое нажатие кнопки Action (код 582) |
| `actionLong` | enum | `led_cycle` | + `wyoming` | удержание Action ≥ 800 мс |
| `remoteShort` | enum | `assistant` | + `wyoming` | BLE-пульт: кнопка ассистента, короткое |
| `remoteLong` | enum | `next` | + `wyoming`, `push_to_talk` | BLE-пульт: удержание кнопки ассистента ≥ 800 мс; `push_to_talk` = говорить с микрофона пульта, пока кнопка зажата (и отключает `remoteShort`/`remoteDouble`) |
| `remoteDouble` | enum | `play_pause` | + `wyoming` | двойное нажатие кнопки ассистента (≤340 мс между) |
| `remoteLeftLong` | enum | `prev` | + `wyoming` | удержание «←» ≥ 650 мс |
| `remoteRightLong` | enum | `next` | + `wyoming` | удержание «→» ≥ 650 мс |
| `remoteBackLong` | enum | `stop_alarm` | + `wyoming` | удержание «Назад» ≥ 650 мс |
| `remotePlayDouble` | enum | `next` | + `wyoming` | двойное «Play/Pause» (≤360 мс) |
UI: все — **Осн.** (раздел «Кнопки и пульт»). Жёсткие (не настраиваются): кнопка Mute — 1–4 нажатия = переключение микрофона, **5 быстрых нажатий (окно 480 мс) = переключение Bluetooth** (`hw/remote_keys.hpp:~120`); «Home» пульта (коды 172/102/174/171/377) = на главный экран; разъём 3,5 мм (определяется автоматически).

## `assistant` `config.hpp:103`

| Ключ | Тип | Дефолт | Диапазон/значения | UI | Примечание |
|---|---|---|---|---|---|
| `enabled` | bool | true | | Осн. | |
| `mode` | enum | `gemini` | `gemini, wyoming, off` | Осн. | |
| `name` | string | `Алиса` | trim, ≤48 байт UTF-8, пустое → `Алиса` | Осн. | имя и слово активации; при смене `kwsKeywords` перезаписывается именем, если не менялось отдельно (`main.cpp:4026`) |
| `wakePhrase` | enum | `alisa` | `alisa, yandex` | Осн. | только стоковый спотер и только при имени «Алиса»; доступность — `status.assistant.wakeWord.availablePhrases` |
| `geminiApiKey` | string (секрет) | `""` | ≤256, обрезаются пробелы/CRLF в конце | Осн. | в `/api/status` приходит `""` + `geminiApiKeySet`; пустое значение при записи = «не менять» |
| `geminiModel` | string | `gemini-3.8-live` | ≤96; пустое = дефолт (**запись пустого не принимается** `config.cpp:~650`) | Сервис | `POST /api/assistant/test` всегда использует `gemini-3.8-live` |
| `quickCommands` | bool | true | быстрые команды без слова активации (локальный офлайн-ASR) | Осн. | |
| `geminiProxyHost` | string | `smart-auto` | ASCII без пробелов, ≤128 | Сервис | `smart-auto` = автоподбор SNI-маршрута (обход гео-блокировки 1007) |
| `voiceName` | string | `Aoede` | ≤32 (пусто/длиннее → `Aoede`); **не сверяется со списком** из 8 голосов | Осн. | список: `Aoede, Kore, Leda, Zephyr` (жен.), `Puck, Charon, Fenrir, Orus` (муж.) |
| `systemPrompt` | string | длинный русский промпт (`config.hpp:109-115`) | ≤40960 байт; пустой → дефолт | Осн. («Личность») | к нему добавляются имя, пол по голосу, дата/время, контекст, память, инструкции плагинов |
| `wakeWordEnabled` | bool | true | | Осн. | |
| `kwsKeywords` | string | `▁а ли са @алиса` | непусто, ≤2048 (иначе дефолт) | Сервис (формат sherpa-onnx KWS; UI показывает только `name`) | |
| `kwsThreshold` | float | 0.20 | 0.01..0.99 | Доп. | |
| `kwsScore` | float | 1.5 | 0.1..10 | Доп. | |
| `kwsThreads` | int | 1 | 1..4 | Сервис | |
| `chimeEnabled` | bool | true | звук активации/ошибки | Осн. | |
| `googleSearch` | bool | false | добавляет встроенный Gemini grounding `googleSearch` | Доп. | есть внутренний флаг `search_quota_unsupported_` (`assistant_manager.hpp`), логика его применения не изучена [?] |
| `agentMode` | bool | true | инструменты `shell_exec`/`adb_exec` (root) | Осн. с предупреждением | быстрый переключатель `POST /api/assistant/agent_mode` |
| `echoGuard` | bool | true | защита от самоперебивания | Доп. | |
| `freeBargeIn` | bool | false | свободное перебивание ответа голосом | Доп. | |
| `quietWhisperReply` | bool | false | отвечать тише, если пользователь шепчет | Доп. | |
| `preRollMs` | int | 450 | 0..2000 | Сервис | буфер до слова активации |
| `followUpSec` | int | 4 | 0..30 (0 = сразу закрывать диалог после ответа) | Осн. («Ожидание продолжения») | |
| `maxSessionSec` | int | 120 | 15..600 | Доп. | жёсткий лимит одной сессии |
| `vadSilenceMs` | int | 900 | 300..3000 | Доп. | пауза = конец реплики |
| `memoryNotes` | string[] | `[]` | ≤25 записей, каждая ≤240 байт, дубли убираются | Осн. (список «Память») | редактируется и голосом (`manage_memory`) |

## `wyoming` `config.hpp:138`

| Ключ | Тип | Дефолт | Диапазон | UI |
|---|---|---|---|---|
| `enabled` | bool | true | | Доп. |
| `port` | int | 10700 | 1..65535 | Сервис |
| `deviceName` | string | `Station Max` | без валидации длины [?] | Доп. |
| `alwaysStream` | bool | false | true — непрерывный поток для openWakeWord HA; false — по VAD/кнопке | Доп. |
| `vadThreshold` | int | 450 | 0..32767 (RMS) | Сервис |
| `micSampleRate` | int | 16000 | 8000..48000 | Сервис |

## `mqtt` `config.hpp:147`

| Ключ | Тип | Дефолт | Диапазон | UI |
|---|---|---|---|---|
| `enabled` | bool | **false** | | Доп. |
| `host` | string | `192.168.1.10` | без валидации [?] | Доп. |
| `port` | int | 1883 | 1..65535 | Доп. |
| `username` | string | `""` | | Доп. |
| `password` | string (секрет) | `""` | пустое при записи = не менять; в статусе `""`+`passwordSet` | Доп. |
| `baseTopic` | string | `openstation/station_max` | ASCII без `#`,`+`,пробелов, ≤128, без ведущих/замыкающих `/` | Доп. |
| `discovery` | bool | true | публикация HA MQTT Discovery | Доп. |

## `ota` `config.hpp:157`

| Ключ | Тип | Дефолт | Диапазон | UI |
|---|---|---|---|---|
| `autoCheck` | bool | true | периодическая проверка обновлений | Осн. |
| `syncBootanimation` | bool | true | обновлять заставку вместе с OTA (отключается при ручной загрузке/сбросе заставки) | Доп. |
| `repo` | string | `Olegu621/OPENSTATION` | `owner/name`, допускается полный URL github.com (нормализуется), иначе дефолт (`config.cpp:86`) | Сервис |
| `branch` | string | `main` | `[A-Za-z0-9._/-]`, ≤96, без `..`/`//` | Сервис |
Замечание безопасности: смена `repo/branch` позволяет направить станцию на чужой репозиторий (источник кода прошивки) — не выносить в обычный UI.

## `network` `config.hpp:164` (принимаются и ключи верхнего уровня `wifiAdbEnabled`, `wifiAdbPort`, `wifiPowerSaveOff`)

| Ключ | Тип | Дефолт | Диапазон | UI |
|---|---|---|---|---|
| `wifiAdbEnabled` | bool | true | | Доп. |
| `wifiAdbPort` | int | 5555 | 1024..65535 (иначе 5555) | Доп. |
| `wifiPowerSaveOff` | bool | true | отключать энергосбережение Wi‑Fi | Доп. |

## `alarms[]` `config.hpp:170` (≤20 элементов)

| Ключ | Тип | Дефолт | Диапазон |
|---|---|---|---|
| `id` | int | авто | ≤0 или дубликат → назначается новый |
| `time` | string | — | `H:MM`/`HH:MM`, 0..23 : 0..59 → нормализуется `HH:MM`; иначе **элемент выбрасывается** (`config.cpp:323-343`) |
| `days` | bool[7] | все false | Пн..Вс; **все false = одноразовый** (после срабатывания `enabled=false`) |
| `label` | string | `""` | ≤64 байт |
| `enabled` | bool | true | |
| `sound` | enum | `chime` | `chime, wave, calm` (`wave`/`calm` запускают «Мою волну» — нужна авторизованная Яндекс Музыка) |
UI: **Осн.** (список будильников; запись — `POST /api/alarms` целым списком).

## `homeAssistant` `config.hpp:179`

| Ключ | Тип | Дефолт | Диапазон | UI |
|---|---|---|---|---|
| `url` | string | `""` | ASCII без пробелов, ≤256, без `/` в конце; должен начинаться с `http://`/`https://` | Осн. (интеграция HA) |
| `token` | string (секрет) | `""` | ≤2048; пустое при записи = не менять; очистка — `homeAssistant.clearToken:true`; в статусе только `tokenSet` | Осн. |

---
## Не в `config.json`, но влияет на UI
- Громкость, состояние Bluetooth, таймеры, плагины (`plugins state` — отдельный файл менеджера плагинов), Spotify-аккаунт (`.spotify-music.json`), провайдер музыки (`yandex|spotify`) — отдельные хранилища.
- Токен Яндекс Музыки в демоне не хранится (передаётся в лаунчер командой `music_oauth`, где хранится — [?] не проверялось).
