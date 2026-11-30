# 01. Каталог возможностей OpenStation Max (бэкенд-перспектива, v1.6.47)

Назначение: исчерпывающий перечень того, что система умеет и что можно показать/настроить в новом UI (ТВ-лаунчер + мобильное приложение). Описание экранов существующего UI здесь **не** приводится.

Условные обозначения:
- **Тип контрола**: `toggle` — переключатель, `slider` — ползунок, `enum` — выбор из списка, `text` — текст, `color` — цвет, `list` — редактируемый список, `action` — разовая команда.
- **Удалённо (моб.)**: ✅ управляется по сети через HTTP/WS; ⚠ частично/с оговорками; ⛔ только на ТВ/физически.
- Ссылки `файл:строка` — относительно `daemon/src/`, пути вида `[02 §N]` и `[03]` — разделы других файлов этой папки.
- `[?]` — не удалось подтвердить в коде до конца.

Устройство: Yandex Station Max (S905X2, Android 9) + фирменная прошивка; корпус: поворотная ручка громкости, кнопка Mute (микрофон), кнопка Action, разъём 3,5 мм, HDMI-выход на ТВ, 7-микрофонная решётка, динамики (вуфер + твитеры, усилители SY6045S), LED-кольцо (24 LED), LED-матрица 25×16, датчик освещённости, BLE-пульт.

---

## 1. Ассистент (Gemini Live)

### 1.1 Что это
Голосовой ассистент на Gemini Live API (модель по умолчанию `gemini-3.8-live`, Live-аудио, ответ голосом, ответ всегда на русском: `languageCode: ru-RU`, транскрипция входа `ru-RU`+`en-US`, режим VERBATIM — `assistant/assistant_manager.cpp:993-1010, 1610-1620`). Поддерживает вызов инструментов (function calling) для управления станцией, ТВ, умным домом и интернетом. Режимы: `gemini` | `wyoming` (внешний пайплайн Home Assistant) | `off` (`assistant.mode`).

### 1.2 Зависимости и состояния «недоступно»
| Условие | Проявление |
|---|---|
| Нет `assistant.geminiApiKey` | `status.assistant.hasApiKey=false`, сессия не стартует (`/api/assistant/trigger` → 400 `{ok:false}`), `state:"error"`, `lastError` содержит причину |
| Нет интернета / гео-блок (код закрытия 1006/1007) | автоподбор прокси `geminiProxyHost="smart-auto"`; `status.assistant.proxyActive` показывает, что используется обходной маршрут; иначе `state:"error"` + чайм ошибки |
| Mic mute (`audio.micMuted`) | слово активации и быстрые команды отключены, кнопка Action/пульт при `actionShort=assistant` играют звук ошибки и показывают «МИКРОФОН ВЫКЛ» (если mute включил не ассистент); `status.assistant.micMuted` |
| `assistant.enabled=false` или `mode≠gemini` | слово активации и быстрые команды выключены (`to_ww_settings`, `assistant_manager.cpp:264`) |
| Стоковое слово «Алиса/Яндекс» недоступно (нет `/data/local/spotter-root/…`) | автоматический откат на KWS (`wakeWord.stockFallback:true`) |
| Нет моделей локального ASR (`/data/local/openstation/models/ru-vosk-small`) или библиотеки `libsherpa-onnx-c-api.so` | `status.assistant.quickCommandsReady=false` (`offline_asr.cpp:38-64`) |

### 1.3 Состояния (для индикаторов; live через WS `assistant_event` и `telemetry`)
`idle` → `connecting` → `listening` → `thinking` → `speaking` → (`idle` | `error`). Дополнительно: `quietReplyActive` (шёпот), `remoteMic.recording` (говорят в микрофон пульта), `wakeWord.vadSpeech` (детектор речи), `history[]` (последние 30 реплик `user|model|tool` с временем), `liveUserText/liveModelText` (стримящиеся субтитры), `lastError`. LED-кольцо и «орб» на ТВ отображают `voiceVisualState` (`idle|listening|thinking|speaking`); во время диалога музыка приглушается (audio-focus helper, `main.cpp:2060-2070, 390-413`). Уровни `voice_level` (микрофон/ TTS RMS) идут в лаунчер по UDP каждые ~45 мс — **наружу по сети не отдаются** (только `telemetry.data.audio.engine.monoRms/channelRms`).

### 1.4 Способы запуска диалога
1. Слово активации (§1.5). 2. Кнопка Action / кнопка ассистента BLE-пульта (по `input.*`, действие `assistant`). 3. Удалённо: `POST /api/assistant/trigger`. 4. Текстовый запрос без голоса: `POST /api/assistant/text`. 5. Push‑to‑talk с микрофона BLE-пульта (`input.remoteLong="push_to_talk"`; нужен доступ к микрофону пульта, иначе «ПУЛЬТ: НЕТ МИКРОФОНА»). 6. Быстрые команды (§1.6) — без диалога.
Остановка: `POST /api/assistant/stop`; голосом — инструмент `stop_assistant`; автоматически — по `followUpSec`/`maxSessionSec`.

### 1.5 Слово активации
- Допустимые фразы: **«Алиса»** и **«Яндекс»** — стоковые аппаратные детекторы (`wakePhrase = alisa | yandex`, **только если `assistant.name == «Алиса»`**, и только если модели найдены); `status.assistant.wakeWord.availablePhrases` — реально доступные (`assistant_manager.cpp:61-92, 2517-2545`).
- **Любое другое имя** (`assistant.name`, ≤48 байт, например «Джарвис», «Пятница», «Макс») — слово активации через KWS (sherpa-onnx), ключевые слова `kwsKeywords`; при смене имени `kwsKeywords` ставится равным имени. Качество определяется `kwsThreshold` (0.01..0.99, деф. 0.20), `kwsScore` (0.1..10, деф. 1.5), `micSensitivity` (10..100 %).
- Поля статуса: `wakeWord.{ready, paused, vadSpeech, detections, status, engine("stock"|"kws"), phrase, phrases}`.
- Включение: `assistant.wakeWordEnabled`. Подавление самосрабатывания: 800 мс после окончания сессии.
- Управляющие контролы: имя (text), фраза (enum alisa/yandex), «слово активации» (toggle), чувствительность микрофона (slider 10..100, дефолт 85).

### 1.6 Быстрые команды (без слова активации, оффлайн)
Включаются `assistant.quickCommands` (toggle, деф. true); работают только когда: ассистент `gemini`+enabled, микрофон не mute, не идёт сессия, не играет TTS, `quickCommandsReady`. Распознаются **точные** фразы (`assistant/quick_commands.hpp:22-52`):
| Фраза | Действие |
|---|---|
| «громче», «сделай громче» | громкость +10 % |
| «тише», «сделай тише» | громкость −10 % |
| «дальше», «следующий трек» | next (плеер или медиаклавиша) |
| «назад», «предыдущий трек» | prev |
| «следующее видео» / «предыдущее видео» / «останови видео» | медиаклавиши ТВ |
| «играй», «продолжай», «продолжи», «возобнови», «сними с паузы» | resume |
| «пауза», «на паузу», «поставь на паузу», «поставь музыку на паузу» | pause |
| «останови музыку», «остановим музыку» | stop; если звонит будильник/таймер — останавливает его |
| «домой», «на главный экран» | на главный экран |
| «открой ютуб», «открой youtube», «открой смарттуб» | запуск YouTube/SmartTube |
| «включи на ютубе <запрос>» / «найди на ютубе <запрос>» (также «youtube», «ютуби») | воспроизвести/найти (запрос ≤240 символов) |
| «перемотай [назад\|вперёд] на N секунд/минут» (и «прокрути …») | перемотка ±1..600 с (числа цифрами или словами до 59) |
Если играет Яндекс Музыка — команды идут в нативный плеер (`music_action`), иначе в виде нажатия медиа-клавиши ТВ (`main.cpp:1976-2030`).

### 1.7 Голоса (`assistant.voiceName`, enum)
| id | Подпись (из `/api/capabilities`) | Пол |
|---|---|---|
| `Aoede` (деф.) | Аойда · мягкий, естественный | жен. |
| `Kore` | Кора · уверенный, тёплый | жен. |
| `Leda` | Леда · звонкий, молодой | жен. |
| `Zephyr` | Зефир · лёгкий, дружелюбный | жен. |
| `Puck` | Пак · живой, энергичный | муж. |
| `Charon` | Харон · глубокий, спокойный | муж. |
| `Fenrir` | Фенрир · выразительный, низкий | муж. |
| `Orus` | Орус · твёрдый, ровный | муж. |
Пол голоса определяет грамматический род в системном промпте («я готова»/«я готов») и вшивается в персонализацию (`assistant_manager.cpp:1013-1032`). Смена голоса пересоздаёт сессию. Через `POST /api/config` можно записать **любую** строку голоса ≤32 символов (сверки со списком нет); через инструмент — нормализация по ключевым словам (`system/station_helpers.cpp:373-398`). Предпрослушивания голосов в API **нет**.

### 1.8 Личность и память
- `assistant.name` — имя (отображается на ТВ, в LED-баннере, в промпте).
- `assistant.systemPrompt` (text, ≤40 КБ): редактируемая «личность»; по умолчанию — русская «девушка‑помощница Алиса» с перечнем инструментов; к нему автоматически добавляются: имя, пол по голосу, текущая дата/время, правила работы с музыкой/Bluetooth/пультом/перезапуском демона, режим агента, **runtime-контекст**, **инструкции плагинов**, **память** (`assistant_manager.cpp:1013-1100`).
- `assistant.memoryNotes` (list, ≤25 × ≤240 байт) — «память о пользователе/доме»; можно править в UI и голосом (`manage_memory`: add/list/delete/clear).
- Поведение диалога: `followUpSec` (slider 0..30 с, деф. 4; 0 — закрывать после ответа), `maxSessionSec` (15..600, деф. 120), `vadSilenceMs` (300..3000, деф. 900), `preRollMs` (0..2000, деф. 450), `chimeEnabled` (звук активации), `echoGuard` (деф. вкл), `freeBargeIn` (перебивание голосом, деф. выкл), `quietWhisperReply` (отвечать тише на шёпот, деф. выкл), `googleSearch` (встроенный Google Search grounding Gemini, деф. выкл), `agentMode` (инструменты shell/adb, деф. **вкл**).
- Ключ Gemini: `geminiApiKey` (text‑секрет), проверка: `POST /api/assistant/test`. Модель `geminiModel` (сервис), прокси `geminiProxyHost` (сервис, `smart-auto`).

### 1.9 Инструменты, доступные модели (function calling)
Объявлены в `assistant/assistant_manager.cpp:1127-1573`, исполняются в `main.cpp:2117-3560`. Каждый возвращает JSON с `ok`; многие добавляют `stopSession:true` → диалог автоматически закрывается после подтверждения. Пока выполняется инструмент, на LED-матрице обычно показывается иконка (`draw_led_icon`).

| Инструмент | Параметры (тип; допустимые значения) | Что делает / нюансы |
|---|---|---|
| `web_search` | `query` (string, обяз.), `count` (int 1..10, деф. 5) | поиск Bing/DuckDuckGo/Wikipedia |
| `get_weather` | `city` (string, пусто = город станции), `days` (int 1..3) | погода + анимация на ТВ/LED, событие WS `weather_event` |
| `fetch_url` | `url` (обяз.), `raw` (bool), `max_chars` (500..12000, деф. 6000) | чтение страницы/RSS/JSON, в т.ч. LAN |
| `http_request` | `url` (обяз.), `method` (GET/POST/PUT/PATCH/DELETE/HEAD), `body`, `headers_json` (string), `insecure` (bool) | произвольный HTTP-запрос/вебхук, в т.ч. устройства умного дома в LAN |
| `get_device_status` | — | громкость, EQ, маршрут, mute, LED, lux, температура SoC, IP, таймеры, трек |
| `system_info` | — | версия ОС, аптайм, CPU, RAM, диск, Wi‑Fi RSSI/DNS, Bluetooth, приложение на переднем плане, таймеры |
| `device_power` | `action`: `screen_wake`, `screen_sleep`, `restart_daemon` (обяз.) | сон/пробуждение ТВ (KEY_WAKEUP/KEY_SLEEP + CEC); перезапуск демона через 4,8 с. **`reboot` запрещён для ассистента** (`main.cpp:2455`) |
| `bluetooth_control` | `action`: `discoverable`, `enable`, `disable`, `toggle`, `status`; `duration_sec` (деф. 300) | A2DP‑sink «OpenStation Max» |
| `set_volume` | `percent` (0..100), `direction` (`up`/`down`/`mute`), `steps` (1..10, деф. 4), `target` (`all`/`woofer`/`tweeters`/`headphones`) | `target≠all` меняет баланс (trim): 50 % = 0 дБ, 0 % = −20 дБ, 100 % = +20 дБ; `mute` — клавиша KEY_MUTE ТВ |
| `set_eq_preset` | `preset` (balanced, flat, bass_boost, vocal, night, rock, electronic, custom), `bass_boost` (0..100), `band_hz` (31…16000) + `gain_db` (−12..12), `bands_csv` (10 значений), `woofer_eq`, `woofer_drc`, `tweeters_eq`, `tweeters_drc`, `loopback` (bool) | 10‑полосный эквалайзер + свитчи усилителя |
| `set_assistant_voice` | `voice` (8 значений) | мгновенная смена голоса и перезапуск сессии |
| `set_assistant_name` | `name` (≤48), `update_wake_word` (bool, деф. true) | смена имени и слова активации |
| `set_styles` | `clock_style` (11 значений), `visualizer_style` (11 значений), `auto_music_visualizer` (bool), `screen_color` (hex) | также принимает необъявленный `screen_mode` |
| `set_location` | `city` (string; пусто = очистить), `auto_detect` (bool) | город для погоды/контекста |
| `manage_memory` | `action`: `add`/`list`/`delete`/`clear`; `note` (string), `index` (1-based) | список `memoryNotes` |
| `set_audio_route` | `route`: auto/speakers/headphones/both/hdmi | |
| `play_sound` | `kind`: wake/alarm/error/tone, `freq_hz` (80..8000), `duration_ms` (100..4000), `sweep` (bool) | |
| `set_mic_mute` | `muted` (bool, обяз.) | только по прямой просьбе «выключи микрофон» |
| `set_mic_sensitivity` | `sensitivity` (10..100) | |
| `set_led_ring` | `mode` (off, solid, breathe, spinner, rainbow, music), `color`, `secondary_color`, `brightness` (0..255; отключает авто), `auto_brightness`, `speed` (1..100) | |
| `set_led_screen` | `mode` (off, clock, text, spectrum, snake), `text`, `color`, `brightness` (0..100), `auto_brightness`, `scroll_speed` (1..100) | |
| `show_screen_banner` | `text` (обяз.), `color` (hex), `duration_ms` (500..20000, деф. 4500) | временная бегущая строка |
| `draw_led_icon` | `icon` (youtube, music, telegram, browser, search, tv, eq, timer, apps, settings, terminal, heart, star, check, custom), `color`, `duration_ms` (1200..15000, деф. 5500), `pixels` (25×16, символы `. r g b c y w`) | `music` не вызывается для музыки (название трека едет само) |
| `manage_timer` | `action`: set/list/cancel; `seconds` (1..86400), `label`, `target` (id/метка/`all`) | таймеры |
| `tv_hdmi_cec` | `action`: wake, standby, vol_up, vol_down, mute | питание/громкость ТВ по CEC |
| `remote_control` | `action`: up, down, left, right, ok, back, home, menu, search, play_pause, next, prev, stop, rewind, fastforward, ch_up, ch_down, vol_up, vol_down, mute, power, wakeup, sleep; `repeat` (1..10) | виртуальный пульт (алиас обработчика `media_control`) |
| `find_remote` | — | пищалка BLE-пульта |
| `setup_remote` | — | открывает мастер сопряжения пульта на ТВ |
| `type_text` | `text` (обяз.), `press_enter` (bool) | ввод в активное поле ТВ (IME) |
| `music_control` | `action`: play_my_wave, play_query, play_pause, play, pause, stop, next, prev, like, dislike, play_liked, open; `query`; `mood` (any, energetic, fun, calm, sad); `open_ui` (bool) | нативный плеер Яндекс Музыки; при `authRequired=true` нужно войти в аккаунт |
| `manage_apps` | `action`: list/launch/close/open_url; `app` (имя или пакет), `url` (http/https) | запуск/закрытие приложений ТВ, открытие ссылки; виртуальные «Маркет» и «Музыка» |
| `mqtt_publish` | `topic`, `payload` (обяз.), `retain` (bool) | публикация в любой топик, если брокер подключён |
| `shell_exec` (**только agent mode**) | `command` (обяз.), `timeout_sec` (в схеме 1..30, **в коде клампится 1..60**, деф. 12) | root-shell; результат `exitCode/timedOut/output` (≤16 КБ) |
| `adb_exec` (**только agent mode**) | `command`, `timeout_sec` | ADB-/Android-команды |
| `stop_assistant` | — | закрыть диалог («хватит», «пока») |
| инструменты плагинов (напр. `plugin_dsp`) | задаются манифестом | добавляются динамически для **включённых** плагинов (`get_plugin_tools`) |
Внутренне существуют необъявленные обработчики-алиасы `list_apps`, `launch_app`, `media_control` (`main.cpp:3080, 3491, 3497`).

---

## 2. Музыка

### 2.1 Яндекс Музыка (нативный плеер в лаунчере)
- Возможности: «Моя волна» (по настроению: `any`, `energetic`, `fun`, `calm`, `sad`), поиск и воспроизведение треков/исполнителей, «мои лайки» (`play_liked`), лайк/дизлайк, пауза/продолжить/стоп/следующий/предыдущий, перемотка ±600 с, открытие полноэкранного UI на ТВ.
- Управление извне: `POST /api/music/command` с командами лаунчера [02 §5] (`play_my_wave`, `play_query`, `action`/`music_action`, `launch_music`, `music_oauth`); голосом — `music_control`.
- Данные (`status.music`, `telemetry` ≈ раз в секунду): `playing, paused, buffering, ducked, sourceType, sourceLabel, waveMood, quality, codecLabel, trackId, title, artist, album, coverUrl, durationMs, positionMs, liked, hasAuth, userLogin, hasPlus, error, seq, updatedMs`. Состояние обновляет лаунчер (`/api/music/state`), демон хранит его в памяти; `positionMs` — метка на момент `updatedMs` (интерполировать на клиенте) [?].
- Зависимости/ошибки: нужен вход в аккаунт Яндекса на ТВ (`hasAuth=false` → инструмент вернёт `authRequired`); тариф Плюс (`hasPlus`) влияет на качество/доступность [?]; `error` — текст последней ошибки плеера. **Авторизация с телефона штатно не предусмотрена**; технически возможна передача OAuth-токена командой `music_oauth` (см. файл 04).
- Название трека автоматически выводится бегущей строкой на LED‑матрице (баннер при смене трека; в стиле `track_title` — постоянно) и в визуализаторе.
- Радио как отдельной функции **нет** (внутри Яндекс Музыки «Моя волна»).

### 2.2 Spotify
Два независимых куска: (а) **Spotify Connect receiver** на станции (установка/запуск через `/api/music/receivers`, `receiver=spotify`) — станция видна в Spotify как «OpenStation Max»; (б) **управление и просмотр через Web API** (`/api/music/spotify/*`): вход по OAuth PKCE с `clientId` (32 hex) приложения Spotify for Developers, поиск (треки/альбомы/плейлисты), «Мои плейлисты», «Сохранённые», состав альбома/плейлиста, play/resume/pause/next/previous/seek/queue/save/unsave.
Зависимости: **Spotify Premium** (403 → «Проверьте Premium…»), работающий receiver (иначе 409), интернет на станции, зарегистрированный `redirect_uri` `http://127.0.0.1:8080/api/music/spotify/callback` (жёстко!). Статус `/api/music/spotify/status`: `clientConfigured, linked, playback{…}, spotifyStatus`. Выбор провайдера в UI: `GET/POST /api/music/provider` (`yandex|spotify`). Взаимоисключение: старт Яндекс-плеера ставит Spotify на паузу и наоборот.

### 2.3 AirPlay 2
Receiver устанавливается из GitHub (sha256‑проверка), состояния `missing|installing|stopped|running|error|unsupported`; поддерживаются только билды Android `5000000921`/`2875769476` при SELinux Permissive (`net/media_receivers.cpp:44-60`). Управление: `POST /api/music/receivers {receiver:"airplay",action:install|start|stop}`. Метаданных трека AirPlay в API нет.

### 2.4 Bluetooth A2DP (приём музыки с телефона)
Включение: `POST /api/bluetooth/toggle|discoverable|disable`, 5 быстрых нажатий кнопки Mute, голос (`bluetooth_control`), MQTT нет. Станция видна как **«OpenStation Max»**; режим «видимости» по умолчанию 300 с (`discoverableRemainingSec`). Звук подключения/отключения + LED‑анимация (синий/красный). Состояние: `status.bluetooth{enabled,discoverable,discoverableRemainingSec,deviceName}` — отражает команды демона/сообщения лаунчера, **имени подключённого телефона и метаданных трека нет**.

### 2.5 Общие замечания по воспроизведению
Одновременно играет один источник; громкость общая (§3.1). Во время диалога любые плееры приглушаются (duck). Визуализатор на LED/ТВ работает от аудио-движка (24 полосы спектра).

---

## 3. Звук

### 3.1 Громкость
- Общая громкость: **slider 0..100 %** (`status.audio.volumePercent`; запись `POST /api/audio/volume {percent|delta}`). Рассчитывается кривой в регистры усилителей: `wooferVolume`, `tweetersVolume` (0..255), `headphoneVolume` (0..255) (`hw/hardvol_policy.cpp: compute_amp_curve`).
- Физическая ручка: `input.rotaryStep` (1..5 шагов на щелчок), `input.rotaryInvert`. Шаг в процентах = `round(100·steps / volumeMaxSteps)`; `volumeMaxSteps` — число ступеней Android.
- `audio.startupVolume` (slider 0..100, деф. 2 %): громкость после старта демона до первого звука, затем плавный подъём до последней пользовательской.
- Баланс: `wooferTrim`, `tweetersTrim`, `headphoneTrim` (slider −40..+40, шаг 0,5 дБ → ±20 дБ) — относительный сдвиг ступеней усилителя.
- Mute громкости ТВ (клавиша) — `/api/remote/key {action:"mute"}`.
- Обратная связь: OSD громкости на ТВ и LED‑матрице при изменении.
- Состояния/ошибки: `status.audio.hdmiRouteState` (`ready|pending|error`) — результат переключения HDMI‑маршрута.

### 3.2 Эквалайзер (10 полос) и усилитель
- Пресеты (enum): `balanced` (деф.), `flat`, `bass_boost`, `vocal`, `night`, `rock`, `electronic`, `custom`. Полосы (slider −12..+12 дБ, 10 шт.): 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Гц. `bassBoost` (slider 0..100 %). Значения пресетов — `config.cpp:17-43` (для UI-«превью» пресетов). Изменение полос без пресета переводит пресет в `custom`.
- Аппаратные переключатели усилителей SY6045S (toggle): `wooferEq`, `wooferDrc`, `tweetersEq`, `tweetersDrc` (деф. все вкл). `POST /api/audio/reload_eq` — сброс регистров усилителей к дефолтам.
- Плагин **DSP Audio Studio** (расширенная обработка, §7): профили `studio, bass_punch, club, vocal_clarity, night, stock, custom` и 15 параметров; в `runtime.curve` — **готовая АЧХ** `{freqsHz, hwWooferDb, hwTweeterDb, swDb, totalDb}` для графика.

### 3.3 Маршрут вывода (`audio.outputRoute`, enum)
`auto` (деф.), `speakers`, `headphones` (jack 3,5 мм), `both`, `hdmi`. `auto` реагирует на вставку/извлечение разъёма (событие переприменяет громкость). Определение вставки: `status.audio.mixer.headphonesJack`. Переключение: `POST /api/audio/route`, MQTT `route/set`, голос `set_audio_route`.

### 3.4 Микрофоны
- Mute (toggle): `audio.micMuted` (быстро: WS `{cmd:"mute_toggle"}`, MQTT, кнопка Mute, голос). Индикация: LED‑кольцо/экран, `status.assistant.micMuted`, `config.audio.micMuted`.
- Чувствительность дальнего поля и слова активации: `micSensitivity` (10..100 %, деф. 85).
- Обработка: `aecEnable` (эхоподавление), `nsEnable` (шумоподавление), `loopbackEnable` (аппаратный референс для AEC).
- Сервис: `pdmGain` (0..8), `pdmFilter` (0..4), `captureMode` (`aaudio`/`alsa_16ch`), `primaryMicChannel` (−1..15), `loopbackChannel` (0..15).
- Диагностика (live в `telemetry`): `engine.captureEnabled, backend, sampleRate, channels, agcGain, noiseFloor, monoRms, channelRms[16?], captureError, halRecoveries`.
- Потоковая отладка: WS-поток PCM 16 кГц (`{"mic_audio":true}`), `GET /api/audio/wav?sec=1..10`.

### 3.5 Тестовые и системные звуки
Чаймы: активация, ошибка, старт системы, Bluetooth (connected/disconnected/discoverable/off), таймер/будильник. `POST /api/audio/test_tone {freq,duration,sweep}`; ассистентный `play_sound`. Сигналы включаются/выключаются: активации — `assistant.chimeEnabled`; остальные не настраиваются.

---

## 4. Свет

### 4.1 LED‑кольцо (24 светодиода, верх корпуса)
Режимы (`ledRing.mode`, enum): `off`, `solid` (сплошной), `breathe` (дыхание), `spinner` (вращение), `rainbow` (радуга, деф.), `music` (реакция на спектр), `voice` (индикация ассистента). Параметры: `color`, `secondaryColor` (color), `brightness` (0..255), `autoBrightness` (toggle; по датчику освещённости, пределы `minAutoBrightness` 18 / `maxAutoBrightness` 255), `speed` (1..100), `clockwise` (toggle), калибровка `ringOffset` 0..23 + `POST /api/led/calibrate`. Кроме того кольцо автоматически показывает: диалог ассистента (listening/thinking/speaking), mute, Bluetooth, вспышки событий, OTA‑прогресс, громкость (OSD), погоду.
Данные live: `status.hardware.ringPixels` — 24 элемента `[r,g,b]` (можно рисовать точную копию кольца в приложении), `effectiveBrightness`, `lux`.
Быстрый перебор режимов — действие кнопки `led_cycle` (порядок rainbow → solid → breathe → spinner → music → off).

### 4.2 LED‑матрица 25×16 (передняя панель)
Режимы (`ledScreen.mode`): `off`, `clock` (часы), `text` (постоянный текст `ledScreen.text` ≤256 байт, бегущая строка со скоростью `scrollSpeed` 1..100), `spectrum` (спектр), `snake`. Параметры: `color`, `brightness` (0..100), `autoBrightness`.
- Стили часов (`clockStyle`, enum 11): `classic`, `minimal`, `bold`, `seconds`, `binary`, `neon`, `retro`, `matrix`, `yandex1`, `yandex2`, `yandex3`.
- Стили визуализатора (`visualizerStyle`, enum 11): `pulse_bars`, `beat_wave`, `bass_nova`, `mirror_meter`, `spark_burst`, `vu_plasma`, `track_title`, `stock_wave`, `stock_pads`, `stock_bricks`, `stock_fluid`; `autoMusicVisualizer` (toggle) — при музыке экран и орб ТВ автоматически становятся визуализатором.
- Разовые действия: баннер `POST /api/screen/text {text,durationMs,r,g,b}`; иконка задачи `POST /api/leds/task_icon` (15 иконок + custom 25×16 пиксели); стартовое шоу `POST /api/system/startup_show`; восстановление при сбое `POST /api/leds/recover` (`hardware.fb5Recoveries`, `fb5Present` — наличие матрицы).
- Автопоказ: погода (анимация), таймер/будильник («ТАЙМЕР: …», «БУДИЛЬНИК …»), громкость, BT, название трека, статус микрофона, OTA.
- Предпросмотр кадра матрицы по сети **не отдаётся** (только кольцо).

---

## 5. ТВ и пульт

### 5.1 HDMI‑CEC (питание и громкость телевизора)
Команды: `wake` (включить ТВ + KEY_WAKEUP), `standby`, `vol_up`, `vol_down`, `mute` (`POST /api/remote/cec`, голос `tv_hdmi_cec`). Реализация: запись кадров в `/sys/class/cec/cmd`; обратной связи о состоянии ТВ нет, ответ всегда `ok:true` — UI должен показывать «команда отправлена».

### 5.2 Виртуальный пульт (D‑pad и медиаклавиши)
`POST /api/remote/key` / WS `{cmd:"key"}`: up, down, left, right, center|ok|enter, back, home, menu, vol_up, vol_down, mute, play_pause, play, pause, next, prev, power, wakeup, sleep, search, stop, rewind, fastforward, ch_up, ch_down, info, esc (+ произвольный `keycode`). Мышь/тачпад: `dx,dy`, клик (лев/прав/ср., двойной), скролл (HTTP `/api/remote/mouse` и WS `mouse_move/click/scroll` — низкая задержка, подходит для тачпада в приложении).

### 5.3 Ввод текста
`POST /api/remote/text {text}` → текст в активное поле через OpenStationIME (UDP 8085); результата/фокуса не видно, ответ всегда `ok`. Голос: `type_text` (+ `press_enter`).

### 5.4 BLE‑пульт Яндекса
- Сопряжение/сброс/поиск: `POST /api/remote/pair {force}`, `/forget`, `/find` (пищалка пульта); на ТВ открывается мастер (`RemoteSetupActivity`). Результат сопряжения (connected/error/not_found) показывает лаунчер на ТВ — **в демон/API статус пульта не передаётся** (нет поля «пульт подключён/заряд батареи»).
- Жесты пульта настраиваются `input.*` (см. [03]): кнопка ассистента — короткое/двойное/длинное (800 мс), «←/→/Назад» — удержание 650 мс, «Play/Pause» — двойное; `push_to_talk` (говорить в микрофон пульта).
- Кнопка Home пульта всегда возвращает на главный экран.

### 5.5 Приложения Android TV
Каталог `GET /api/apps` (пакет + название; без иконок), запуск `POST /api/apps/launch`, установка APK (загрузка файла до 160 МБ `POST /api/apps/install` или путь на станции `install_path`), удаление (защищённые пакеты нельзя), закрытие (голос `manage_apps close` → `am force-stop`), открыть URL на ТВ (только голос/инструмент). Встроенные виртуальные приложения: **Маркет приложений** (`com.openstation.market`, каталог OPENSTATION APPS, UI целиком на ТВ) и **Яндекс Музыка · Моя волна** (`com.openstation.music`). Ошибки установки: `output` содержит вывод `pm` (`Failure [...]`), `ok:false`.

### 5.6 Навигация
`go_home` (`/api/remote/key home`), запуск YouTube/SmartTube голосом (быстрая команда).

---

## 6. Таймеры и будильники

### 6.1 Таймеры
Создать: 1..86400 с + метка (≤64 байт); отменить по id/метке/`all`; список с `remainingSec` (опрос или `telemetry.timers` ≈ 1 Гц). При срабатывании: вспышка LED, баннер «ТАЙМЕР: …», звук, **повторяющийся сигнал каждые 3 с до остановки (макс. 10 мин)**, WS `timer_fired`. Остановка: кнопки (`stop_alarm` на «Назад»-long по умолчанию), `POST /api/alarms/stop`, быстрая команда «останови музыку», голос `manage_timer cancel`. Отложить (`snooze` 1..60 мин) создаёт новый таймер. **Таймеры теряются при рестарте/перезагрузке** [02 §8].

### 6.2 Будильники
До 20; поля: время `HH:MM`, дни (Пн..Вс; пусто = одноразовый), метка (≤64), включён, звук: `chime` (повторяющийся сигнал каждые 4 с), `wave` («Моя волна», любое настроение), `calm` («Моя волна» — спокойная). Для `wave`/`calm` нужна авторизованная Яндекс Музыка, иначе будет только системный звук [?]. Срабатывание: LED, баннер «БУДИЛЬНИК HH:MM label», WS `alarm_fired`; `status.ringingAlarm{id,label,time,sound,isTimer,ringingSec}` пока звонит (автоотбой 10 мин). Отложить `POST /api/alarms/snooze {minutes}` (в памяти). Одноразовый будильник после срабатывания выключается. Часовой пояс — системный (определяется по IP/городу, `net/timezone_db.hpp`) [?].

---

## 7. Плагины
- Каталог `GET /api/plugins`; для каждого: название, версия, автор, категория, иконка, описание, `enabled`, `builtin`, `lastStatus`, схема настроек (`settingsSchema[{key,label,type(select|number|bool|text|secret…),default,options}]` — **форма генерируется по схеме**), `actions[{id,label,inputs}]`, список инструментов ассистента, `runtime` (для нативных).
- Контролы: включить/выключить (toggle), настройки (по схеме), запуск действий (action), установка локального JSON‑манифеста (`+ Локальный JSON`), удаление (кроме `builtin`).
- Встроенный: **DSP Audio Studio** (`dsp`): профили, предусиление (−6..6 дБ), сабсоник ФВЧ (25..90 Гц), глубина баса (−6..8 дБ), теплота (±6), разборчивость (±6), «воздух» ВЧ (±6), тонкомпенсация (0..100 %), компрессор (0..100 %), порог лимитера (−6..0 дБ), режекция 120 Гц, фазовая коррекция 260 Гц, аппаратный Biquad DSP, аппаратный EQ, защитный DRC; действия «Применить профиль», «Сбросить в Studio Hi‑Fi», «Проверить регистры SY6045S»; живой статус `runtime.{hwSupported,hwVerified,hwActive,hwStatus,hwError}`.
- Пользовательские плагины: раннеры `http`, `wol`, `mqtt`, `station`, `shell`; расписание `schedule.intervalSec≥10`; голосовые фразы `voiceCommands`; хуки `onEnable/onDisable`. Схема: `plugins/SCHEMA.md`, `plugins/index.json`.
- Ошибки: `lastError`, HTTP 400 с `{ok:false,error}`; «Откройте веб-пульт станции напрямую» (403) при неверном Content-Type/Origin.

---

## 8. Умный дом

### 8.1 Home Assistant (через станцию)
Настройка: `homeAssistant.url` (text) + `homeAssistant.token` (секрет). Функции: список сущностей `GET /api/ha/states` (light, switch, fan, cover, climate, vacuum, media_player, scene, script, sensor [температура/влажность], binary_sensor [дверь/окно/движение]) с полями `entity_id, domain, name, state, area, brightness_pct, unit, device_class`; вызов сервиса `POST /api/ha/service` (любой сервис в разрешённых доменах). Ошибки: `not_configured`, `bad_url`, `unauthorized`, `network`, `http_<code>`. Нет подписки на изменения (только опрос), нет иконок.

### 8.2 MQTT / HA Discovery
`mqtt.enabled` (деф. **выкл**), `host`, `port`, `username`, `password`, `baseTopic`, `discovery`. Статус: `status.mqtt{enabled,connected,host,port}`. В HA появляются сущности: «LED Ring» (свет RGB + эффекты), «Microphone Mute», «Woofer Gain» (число 0..255), «Audio Output Route» (select), «Ambient Light» (lx), «SoC Temperature» (°C) [02 §11]. Ассистент и плагины могут публиковать в произвольные топики.

### 8.3 Wyoming (голосовой спутник HA)
`wyoming.enabled` (деф. вкл), порт 10700, `deviceName` («Station Max»), `alwaysStream` (поток для openWakeWord), `vadThreshold`, `micSampleRate`. Статус `status.wyoming{enabled,port,clientConnected,streaming,peerIp,lastTranscript}`. Режим ассистента `wyoming` отдаёт голос в HA‑пайплайн вместо Gemini. Обнаружение HA — по mDNS `_wyoming._tcp`.

---

## 9. Система

### 9.1 Сеть и имя
Имя хоста (`deviceHostname`, text), IP и аптайм в статусе; mDNS `<host>.local`. **Wi‑Fi (SSID/пароль, сканирование) через API не настраивается** — нет эндпоинтов; настройка Wi‑Fi выполняется Android/мастером на ТВ [?]. `network.wifiPowerSaveOff` (деф. вкл).

### 9.2 DNS (Private DNS Android)
Режимы: `hostname` (DoT, указать хост), `opportunistic`, `off` (`POST /api/system/dns`); текущее значение `status.privateDnsMode/privateDnsHost`; замер задержки `GET /api/system/dns/latency` (4 провайдера, до ~5 с). Предложения: `dns.comss.one`, `one.one.one.one`, `dns.google`, `dns.quad9.net`.

### 9.3 ADB по Wi‑Fi
Тоггл `network.wifiAdbEnabled`, порт (1024..65535, деф. 5555), действия `repair|restart|enable|disable`, готовые команды `connectCommand`/`mdnsCommand`, диагностика (`listening`, `adbdRunning`, `usbGadgetOk`, `repairCount`, `lastRepairReason/Ok`). mDNS `_adb._tcp`.

### 9.4 OTA‑обновления
Состояния: `idle, checking, up_to_date, available, downloading, verifying, installing, restarting, error`; прогресс `progressPct` + `progressText` (live по WS `ota`), `installedVersion/latestVersion`, `changelog`, `updateAvailable`, компоненты `daemon/launcher/ime/bootanimation` с признаком `changed`. Действия: проверить, установить, **полная переустановка** (`force`), автопроверка (`ota.autoCheck`), репозиторий/ветка (сервис). Во время установки станция перезапускает компоненты (UI теряет связь). После обновления — мастер «Что нового» (`postOtaWizardPending`, `postOtaChangelog`, голосовое объявление `update_announcement`).

### 9.5 Заставка загрузки (bootanimation)
`mode ∈ missing|openstation|stock|custom`; загрузка своего `bootanimation.zip` (≤24 МБ), вернуть стоковую (`hasStockBackup`), поставить фирменную (OTA), предпросмотр 5 с на ТВ.

### 9.6 Перезагрузка и перезапуск
`restart_daemon` (500 мс) и `reboot` (всей станции, 0,6 с, **без подтверждения на стороне API** — подтверждение должен реализовать UI). Голосом доступен только перезапуск демона.

### 9.7 Логи и диагностика
`GET /api/logs` (150 строк), WS `log` (стрим строк), `status.audio.{diag,mixer,engine}`, `status.hardware` (fb4/fb5, температура SoC `socTempC`, освещённость `lux`), `status.miscRepair` (диагностика Wi‑Fi/BT‑чипа и раздела misc: `wifiOk, btOk, dtMatches, chip, currentDtId/targetDtId, needsRepair, showPopup`; действия «Скрыть» и **«Прошить misc»** с обязательным `confirm:true` и перезагрузкой).

### 9.8 Мастер первичной настройки
`config.setupCompleted` (false → мастер на ТВ; `POST /api/setup/complete|reset|dismiss_ota_wizard`). Стартовое шоу (`startupShownThisBoot`): LED+звук при первой загрузке. Содержимое шагов мастера реализует лаунчер (`SetupWizardActivity`) — шаги как отдельные API **не выражены**; через бэкенд доступны: ключ Gemini + проба, имя/голос, город, маршрут/громкость, пульт.

### 9.9 Местоположение и погода
`location.autoDetect` (toggle; по IP), `city` (text, ручной), результат `resolvedCity/Country`, `POST /api/location/detect`. Погода `GET /api/weather` (текущая + прогноз 1..3 дня, провайдеры wttr.in → резерв met.no; ответ `provider`), визуализация на ТВ/LED; последняя погода всегда в `status.lastWeather`.

### 9.10 Безопасность и режим агента
`assistant.agentMode` даёт ассистенту root-shell/ADB; при выключенном — инструменты отвечают «Режим Агента выключен». Аутентификации API нет (см. [04]).

---

## 10. Кнопки корпуса и жесты

| Элемент | Жест | Действие по умолчанию | Настраивается |
|---|---|---|---|
| Ручка громкости (вращение) | поворот | громкость ± `rotaryStep` | `input.rotaryStep`, `input.rotaryInvert` |
| Кнопка Mute (код 248) | 1–4 нажатия | переключить микрофон | нет |
| Кнопка Mute | **5 быстрых нажатий** (окно 480 мс) | переключить Bluetooth (вкл+discoverable 300 с / выкл) | нет |
| Кнопка Action (582) | короткое | `assistant` (старт/стоп диалога) | `input.actionShort` |
| Кнопка Action | удержание ≥ 800 мс | `led_cycle` | `input.actionLong` |
| Разъём 3,5 мм | вставка/извлечение | переприменить громкость; в `auto` — смена маршрута | авто |
| Пульт: кнопка ассистента | короткое/двойное/удержание 800 мс | `assistant` / `play_pause` / `next` | `remoteShort`, `remoteDouble`, `remoteLong` |
| Пульт: «←» / «→» удержание 650 мс | | `prev` / `next` | `remoteLeftLong`, `remoteRightLong` |
| Пульт: «Назад» удержание 650 мс | | `stop_alarm` | `remoteBackLong` |
| Пульт: Play/Pause двойное (360 мс) | | `next` | `remotePlayDouble` |
| Пульт: Home | нажатие | на главный экран | нет |
Действия (enum): `assistant`, `play_pause`, `next`, `prev`, `mic_mute`, `led_cycle`, `bt_toggle`, `launcher`, `stop_alarm`, `vol_up` (+6 %), `vol_down` (−6 %), `none`; `wyoming` (запуск/остановка Wyoming‑сессии), `push_to_talk` (только `remoteLong`). Действие `assistant` при mute и если mute включён вручную даёт звук ошибки и «МИКРОФОН ВЫКЛ» (`main.cpp:1256-1272`). `stop_alarm` останавливает звонящий таймер/будильник и показывает «СТОП».
Источники: `hw/input_monitor.cpp:17-23, 205-290`, `hw/remote_keys.hpp`, `main.cpp:1244-1330, 1340-1470`.

---

## 11. Что вообще **не** реализовано в бэкенде (для дизайнера: «пустые места»)
Настройка Wi‑Fi, управление аккаунтами/пользователями/профилями голоса, звонки/интерком, мультирум/группы станций, список подключённых BT‑устройств, статус и заряд BLE‑пульта, предпрослушивание голосов, редактор сцен/автоматизаций, история таймеров, push‑уведомления, удалённый доступ вне LAN, аутентификация/сопряжение приложения, шаблоны быстрых ответов. См. [04].
