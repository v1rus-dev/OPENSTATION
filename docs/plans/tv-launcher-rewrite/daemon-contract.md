# Контракт демона для лаунчера (T-2, AC-101)

> Снято с `launcher/` (HEAD, без правок) и `daemon/src` (HEAD ветки `feature/openstation-platform`) 2026-12-01. Источник отправной точки — аудит `docs/research/2026-11-30-launcher-codebase-audit.md` §5; всё перепроверено grep-ом, расхождения с аудитом и с `docs/api/legacy-routes.md` — в последнем разделе. Проверка согласованности: `python3 -m unittest tools.launcher_perf.tests.test_contract_consistency` (пути есть в `legacy-routes.md`, UDP-команды есть в `StationAudioService.kt` и `parity.md`, `file:line` существуют) и `python3 tools/launcher_build/check_parity.py --require-contract`.

Обозначения. `L/` — это `launcher/app/src/main/java/com/openstation/launcher/`. Ссылки вида `файл:строка` — строка в HEAD на момент снятия. Хост HTTP — всегда `http://127.0.0.1:8080` (единой константы в старом лаунчере нет: строка продублирована; ближайшая — `L/market/MarketInstaller.kt:24`). Таймауты — `connect/read` в мс. Колонка «Обработчик демона» — лямбда `h_<route_id>` в `daemon/src/api/legacy/*.cpp` (маршруты монтируются через `bind_route`, таблица путей — `legacy_route_table.inc` из `docs/api/legacy-routes.md`; сам `legacy-routes.md` построен с ревизии a78d326, когда обработчики были в `daemon/src/main.cpp`).

## HTTP-пути, которые вызывает лаунчер

WebSocket в лаунчере не используется (grep по `L/` пуст). Колонка «legacy-routes.md» — `route_id` (kind) и колонка callers оттуда.

| Метод | Путь | Назначение | Места вызова | Таймауты | legacy-routes.md | Обработчик демона |
|---|---|---|---|---|---|---|
| GET | `/api/status` | Поллинг состояния: прошивка, config, audio, assistant, music, ota, timers/alarms, miscRepair; проверка живости | L/MainActivity.kt:3280; L/SetupWizardActivity.kt:1679; L/StationAudioService.kt:921; L/market/MarketInstaller.kt:36 | 800/800; 900/900; 600/600; 900/1200 | `get_status` (exact); callers: launcher, web | daemon/src/api/legacy/status_config_routes.cpp:21 |
| GET | `/api/capabilities` | Списки режимов кольца, EQ-пресетов, голосов, действий кнопок (однократно, `syncFromDaemonOnce`) | L/StationCapabilities.kt:77 | 800/800 | `get_capabilities` (exact); callers: launcher | daemon/src/api/legacy/status_config_routes.cpp:24 |
| GET | `/api/plugins` | Начальная DSP-нагрузка (`plugins[id=dsp].runtime.androidPayload`) при старте службы | L/StationAudioService.kt:942 | 600/600 | `get_plugins` (exact); callers: launcher, web | daemon/src/api/legacy/ota_apps_plugins_routes.cpp:23 |
| GET | `/api/weather` | Погода для заставки, запрос с `?silent=1` | L/SpatialScreensaverOverlay.kt:1008 | 2500/3500 | `get_weather` (exact); callers: launcher, web | daemon/src/api/legacy/status_config_routes.cpp:92 |
| GET | `/api/ota/status` | Прогресс OTA (экран и диалог) | L/OtaProgressActivity.kt:68; L/MainActivity.kt:3788 | 2000/2000; 900/1200 | `get_ota_status` (exact); callers: launcher | daemon/src/api/legacy/ota_apps_plugins_routes.cpp:99 |
| GET | `/api/music/provider` | Выбор провайдера музыки (yandex/spotify) | L/YandexMusicActivity.kt:63; L/YandexMusicActivity.kt:257 | 3000/3000 | `get_music_provider` (exact); callers: launcher, web | daemon/src/api/legacy/music_audio_routes.cpp:347 (bind_route) |
| POST | `/api/music/provider` | Смена провайдера музыки, тело provider | L/YandexMusicActivity.kt:257 | 3000/3000 | `post_music_provider` (exact); callers: launcher, web | daemon/src/api/legacy/music_audio_routes.cpp:348 (bind_route) |
| GET | `/api/misc/status` | Состояние ремонта misc | L/MiscRepairDialogHelper.kt:74 | 1500/2000 | `get_misc_status` (exact); callers: launcher, web | daemon/src/api/legacy/device_misc_routes.cpp:39 |
| POST | `/api/misc/flash` | Запуск прошивки misc (тело revision, confirm) | L/MiscRepairDialogHelper.kt:367 | 2000/8000 | `post_misc_flash` (exact); callers: launcher, web | daemon/src/api/legacy/device_misc_routes.cpp:53 |
| POST | `/api/misc/dismiss` | Отклонить предложение ремонта | L/MiscRepairDialogHelper.kt:409 | 900/900 | `post_misc_dismiss` (exact); callers: launcher, web | daemon/src/api/legacy/device_misc_routes.cpp:46 |
| POST | `/api/music/state` | Снимок состояния плеера (не чаще раза в 3 с, при форсировании сразу) | L/YandexMusicPlayer.kt:1149 | 500/600 | `post_music_state` (exact); callers: launcher | daemon/src/api/legacy/music_audio_routes.cpp:249 |
| POST | `/api/screen/text` | Текст трека на LED-экран | L/YandexMusicPlayer.kt:1163 | 500/600 | `post_screen_text` (exact); callers: launcher, web | daemon/src/api/legacy/device_misc_routes.cpp:208 |
| POST | `/api/audio/volume_state` | Громкость Android (percent, max, showOsd): раз в 15 с, при ошибке раз в 2 с; после UDP volume_* | L/StationAudioService.kt:996 | 500/500 | `post_audio_volume_state` (exact); callers: launcher | daemon/src/api/legacy/music_audio_routes.cpp:203 |
| POST | `/api/audio/eq` | Применить EQ (с главного экрана) | L/MainActivity.kt:1364 | 900/900 | `post_audio_eq` (exact); callers: launcher, web | daemon/src/api/legacy/music_audio_routes.cpp:40 |
| POST | `/api/audio/route` | Выбор выхода звука | L/MainActivity.kt:4024; L/SetupWizardActivity.kt:1042 | 900/900; 2000/4000 | `post_audio_route` (exact); callers: launcher | daemon/src/api/legacy/music_audio_routes.cpp:95 |
| POST | `/api/bluetooth/device_event` | Событие подключения/отключения BT-устройства | L/StationAudioService.kt:184 | 800/800 | `post_bluetooth_device_event` (exact); callers: launcher | daemon/src/api/legacy/input_bt_routes.cpp:59 |
| POST | `/api/bluetooth/adapter_state` | Состояние BT-адаптера (enabled, discoverable) | L/StationAudioService.kt:912 | 800/800 | `post_bluetooth_adapter_state` (exact); callers: launcher | daemon/src/api/legacy/input_bt_routes.cpp:45 |
| POST | `/api/bluetooth/toggle` | Включить BT-колонку станции / режим пары | L/MainActivity.kt:4120 | 900/900 | `post_bluetooth_toggle` (exact); callers: launcher, web | daemon/src/api/legacy/input_bt_routes.cpp:16 |
| POST | `/api/config` | Патч конфигурации (ключи — раздел ниже) | L/MainActivity.kt:4008; L/MainActivity.kt:4015; L/MainActivity.kt:4043; L/MainActivity.kt:4089; L/MainActivity.kt:5244; L/MainActivity.kt:5296; L/MainActivity.kt:5320; L/MainActivity.kt:5344; L/MainActivity.kt:5433; L/MainActivity.kt:5459; L/MainActivity.kt:5484; L/SetupWizardActivity.kt:2166; L/SecurityNoticeController.kt:126 | 900/900; 2000/4000 (мастер); 900/2000 (уведомление) | `post_config` (exact); callers: launcher, web | daemon/src/api/legacy/status_config_routes.cpp:62 |
| POST | `/api/assistant/trigger` | Запуск ассистента (reason launcher / assist_button) | L/MainActivity.kt:3998; L/VoiceAssistActivity.kt:20 | 900/900; 1000/1000 | `post_assistant_trigger` (exact); callers: launcher, web, spotter | daemon/src/api/legacy/assistant_routes.cpp:29 |
| POST | `/api/assistant/stop` | Остановить ассистента | L/MainActivity.kt:3996; L/AliceOverlayManager.kt:169 | 900/900; 600/600 | `post_assistant_stop` (exact); callers: launcher, web | daemon/src/api/legacy/assistant_routes.cpp:49 |
| POST | `/api/assistant/agent_mode` | Режим агента ADB (мастер) | L/SetupWizardActivity.kt:1515 | 2000/4000 | `post_assistant_agent_mode` (exact); callers: launcher, web | daemon/src/api/legacy/assistant_routes.cpp:100 |
| POST | `/api/assistant/test` | Проверка связи ассистента (мастер) | L/SetupWizardActivity.kt:1594 | 2000/13000 | `post_assistant_test` (exact); callers: launcher, web | daemon/src/api/legacy/assistant_routes.cpp:74 |
| POST | `/api/assistant/update_announcement` | Озвучка анонса обновления (убирается) | L/UpdateCompleteActivity.kt:118 | 3000/5000 | `post_assistant_update_announcement` (exact); callers: launcher | daemon/src/api/legacy/assistant_routes.cpp:61 |
| POST | `/api/wyoming/trigger` | Wyoming-триггер (кнопка ассистента при настроенном Wyoming) | L/VoiceAssistActivity.kt:38 | 1000/1000 | `post_wyoming_trigger` (exact); callers: launcher | daemon/src/api/legacy/assistant_routes.cpp:20 |
| POST | `/api/ota/check` | Проверка обновления | L/MainActivity.kt:3966; L/SetupWizardActivity.kt:758 | 900/900; 2000/4000 | `post_ota_check` (exact); callers: launcher, web | daemon/src/api/legacy/ota_apps_plugins_routes.cpp:102 |
| POST | `/api/ota/install` | Установка обновления (тело force) | L/MainActivity.kt:3960; L/SetupWizardActivity.kt:767 | 900/900; 2000/4000 | `post_ota_install` (exact); callers: launcher, web | daemon/src/api/legacy/ota_apps_plugins_routes.cpp:145 |
| POST | `/api/setup/complete` | Завершение мастера | L/SetupWizardActivity.kt:1644 | 2000/4000 | `post_setup_complete` (exact); callers: launcher, web | daemon/src/api/legacy/setup_system_routes.cpp:38 |
| POST | `/api/setup/dismiss_ota_wizard` | Закрыть пост-OTA мастер | L/SetupWizardActivity.kt:280; L/UpdateCompleteActivity.kt:127 | 2000/4000; 3000/5000 | `post_setup_dismiss_ota_wizard` (exact); callers: launcher, web | daemon/src/api/legacy/setup_system_routes.cpp:52 |
| POST | `/api/system/dns` | Private DNS (mode, host) | L/SetupWizardActivity.kt:1632 | 2000/4000 | `post_system_dns` (exact); callers: launcher, web | daemon/src/api/legacy/setup_system_routes.cpp:102 |
| POST | `/api/system/startup_show` | Приветственное шоу (убирается) | L/SetupWizardActivity.kt:1220; L/MainActivity.kt:4216 | 2000/4000; 750/750 | `post_system_startup_show` (exact); callers: launcher, web | daemon/src/api/legacy/setup_system_routes.cpp:21 |
| POST | `/api/system/wifi_adb` | Переключатель ADB по сети (тело action enable/disable) | L/SecurityNoticeController.kt:153 | 900/20000 | `post_system_wifi_adb` (exact); callers: web **launcher не значится (расхождение, см. последний раздел)** | daemon/src/api/legacy/setup_system_routes.cpp:147 |
| POST | `/api/remote/cec` | HDMI-CEC (тело cmd) | L/MainActivity.kt:4048; L/SetupWizardActivity.kt:1213 | 900/900; 2000/4000 | `post_remote_cec` (exact); callers: launcher, web | daemon/src/api/legacy/input_bt_routes.cpp:161 |
| POST | `/api/remote/find` | Поиск пульта (зуммер) | L/MainActivity.kt:1482 | 900/900 | `post_remote_find` (exact); callers: launcher, web | daemon/src/api/legacy/input_bt_routes.cpp:125 |
| POST | `/api/apps/cache` | Список установленных приложений для ассистента (при загрузке списка и при возврате демона онлайн) | L/MainActivity.kt:2925; L/MainActivity.kt:3356 | 900/900 | `post_apps_cache` (exact); callers: launcher | daemon/src/api/legacy/ota_apps_plugins_routes.cpp:296 |
| POST | `/api/apps/install_path` | Установка APK по пути (маркет, отложен) | L/market/MarketInstaller.kt:273 | 2500/95000 | `post_apps_install_path` (exact); callers: launcher | daemon/src/api/legacy/ota_apps_plugins_routes.cpp:216 |
| POST | `/api/apps/uninstall` | Удаление приложения (маркет, отложен) | L/market/MarketInstaller.kt:310 | 2500/50000 | `post_apps_uninstall` (exact); callers: launcher | daemon/src/api/legacy/ota_apps_plugins_routes.cpp:281 |
| POST | `/api/alarms` | Сохранить будильники | L/TimersScreen.kt:465 (через L/MainActivity.kt:5537) | 900/900 | `post_alarms` (exact); callers: launcher, web | daemon/src/api/legacy/assistant_routes.cpp:177 |
| POST | `/api/alarms/stop` | Остановить звонок будильника | L/TimersScreen.kt:336 (через L/MainActivity.kt:5537) | 900/900 | `post_alarms_stop` (exact); callers: launcher, web | daemon/src/api/legacy/assistant_routes.cpp:381 (bind_route) |
| POST | `/api/alarms/snooze` | Отложить будильник (minutes) | L/TimersScreen.kt:339 (через L/MainActivity.kt:5537) | 900/900 | `post_alarms_snooze` (exact); callers: launcher, web | daemon/src/api/legacy/assistant_routes.cpp:382 (bind_route) |
| POST | `/api/timers` | Создать таймер (seconds, label) | L/TimersScreen.kt:555 (через L/MainActivity.kt:5537) | 900/900 | `post_timers` (exact); callers: launcher, web | daemon/src/api/legacy/assistant_routes.cpp:377 (bind_route) |
| POST | `/api/timers/cancel` | Отменить таймер (id) | L/TimersScreen.kt:372 (через L/MainActivity.kt:5537) | 900/900 | `post_timers_cancel` (exact); callers: launcher, web | daemon/src/api/legacy/assistant_routes.cpp:378 (bind_route) |
| GET | `/spotify.html` | WebView-страница Spotify, адрес `?tv=1`; навигация внутри `127.0.0.1:8080` разрешена (убирается спецификацией: «WebView-страница Spotify») | L/YandexMusicActivity.kt:342; L/YandexMusicActivity.kt:332 | не задаются (WebView) | нет: статический файл Web UI, не `/api/`-маршрут (в `legacy-routes.md` не перечисляется) | daemon/src/web/http_ws_server.cpp:675 (статика), файл daemon/web_ui/spotify.html |

Не вызывается лаунчером, хотя `legacy-routes.md` называет его вызывающим: `GET /api/timers`, `GET /api/alarms` — лаунчер берёт таймеры, будильники и звонящий будильник из ответа `GET /api/status` (поля timers, alarms, ringingAlarm: L/MainActivity.kt:3343-3345).

Внешние адреса (не демон): Яндекс.Музыка `https://api.music.yandex.net` (L/YandexMusicApi.kt:30), удалённый каталог маркета (L/market/MarketRepository.kt, адрес по умолчанию — L/market/MarketModels.kt:93), потоки через собственный loopback-прокси `AesCtrProxyServer` (L/AesCtrProxyServer.kt:47, случайный порт, не демон) и мёртвый `YandexMusicServer` на 127.0.0.1:18080 (L/YandexMusicServer.kt:22).

## Опрос /api/status и таймауты HTTP

Интервалы опроса и периодических вызовов (по месту):

| Что | Интервал | Где | Условие |
|---|---|---|---|
| GET /api/status, главный экран | 2 с, если ассистент не idle, играет музыка или открыта страница 2; иначе 5 с | L/MainActivity.kt:395-400 (старт L/MainActivity.kt:524, стоп L/MainActivity.kt:536 в onPause) | пока Activity на переднем плане; дополнительный внеочередной опрос после POST таймеров/будильников (L/MainActivity.kt:5538) |
| GET /api/status, мастер настройки | 1 с | L/SetupWizardActivity.kt:179-184 (старт L/SetupWizardActivity.kt:233, стоп L/SetupWizardActivity.kt:243) | пока открыт мастер |
| GET /api/status, служба станции | один раз после первого успешного push громкости (берёт только assistant) | L/StationAudioService.kt:852, L/StationAudioService.kt:919-921 | при старте службы |
| GET /api/status, маркет | по требованию (проверка живости демона) | L/market/MarketInstaller.kt:36 | отложено |
| GET /api/ota/status, диалог OTA | 1 с | L/MainActivity.kt:3783-3800 (первый запуск через 350 мс: L/MainActivity.kt:3963) | пока диалог показан |
| GET /api/ota/status, экран прогресса | 700 мс | L/OtaProgressActivity.kt:64-100 | пока экран открыт |
| GET /api/capabilities | один раз (`syncFromDaemonOnce`) | L/StationCapabilities.kt:73-77, вызов из L/MainActivity.kt:3288 | до первого успеха |
| POST /api/audio/volume_state | 15 с при успехе, 2 с при ошибке; плюс сразу после UDP volume_step/volume_set | L/StationAudioService.kt:844-855 | пока работает служба |
| POST /api/music/state | не чаще 1 раза в 3 с (форсированно — сразу) при снимке плеера, который эмитится каждую секунду | L/YandexMusicPlayer.kt:1125-1127, L/YandexMusicPlayer.kt:1147-1149 | пока играет |
| GET /api/weather?silent=1 | не чаще раза в 120 с | L/SpatialScreensaverOverlay.kt:1004 | только на заставке, пока нет валидной погоды |
| POST /api/bluetooth/adapter_state | вместе с push громкости (15 с) | L/StationAudioService.kt:848, L/StationAudioService.kt:912 | при успешном push |

Таймауты по местам вызова (connect/read, мс):

- Короткие (500-900): в службе и плеере — L/StationAudioService.kt:895 (800/800), L/StationAudioService.kt:922 (600/600), L/StationAudioService.kt:943 (600/600), L/StationAudioService.kt:1000 (500/500), L/YandexMusicPlayer.kt:1172 (500/600); `MainActivity` — L/MainActivity.kt:3281 (800/800), L/MainActivity.kt:3789 (900/1200), L/MainActivity.kt:4219 (750/750), L/MainActivity.kt:6344 (900/900, общий `httpPostJson` для всех POST главного экрана и таймеров); L/StationCapabilities.kt:78 (800/800); L/AliceOverlayManager.kt:447 (600/600); L/VoiceAssistActivity.kt:24 и L/VoiceAssistActivity.kt:42 (1000/1000); L/market/MarketInstaller.kt:37 (900/1200); L/MiscRepairDialogHelper.kt:412 (900/900); L/SetupWizardActivity.kt:1680 (900/900).
- Средние (1500-5000): L/MiscRepairDialogHelper.kt:76 (1500/2000); L/OtaProgressActivity.kt:69 (2000/2000); L/SetupWizardActivity.kt:2182 (2000/4000, общий `httpPostJson` мастера); L/UpdateCompleteActivity.kt:106 (3000/5000); L/YandexMusicActivity.kt:258 (3000/3000); L/SpatialScreensaverOverlay.kt:1009 (2500/3500); L/SecurityNoticeController.kt:196 (900/2000 для подтверждения уведомления, L/SecurityNoticeController.kt:126).
- Длинные: L/SecurityNoticeController.kt:153 (900/20000, `wifi_adb` — демон чинит adbd синхронно); L/SetupWizardActivity.kt:1597 (2000/13000, проверка ассистента); L/MiscRepairDialogHelper.kt:371 (2000/8000, `misc/flash`); L/market/MarketInstaller.kt:276 (2500/95000, `apps/install_path`); L/market/MarketInstaller.kt:313 (2500/50000, `apps/uninstall`); загрузка APK маркета — L/market/MarketInstaller.kt:399 (15000/30000, не демон).

Единого клиента нет: у каждого места собственные `HttpURLConnection`, ответ читается целиком без лимита размера, редиректы не отключены, при ошибке чаще всего молча игнорируется (`catch (_: Throwable) {}`), в частности ответ POST читается только как код (`conn.responseCode`).

## UDP: вход на 127.0.0.1:8086 (лаунчер слушает)

Сокет: L/StationAudioService.kt:447-474 (`DatagramSocket`, `reuseAddress`, bind 127.0.0.1:8086, буфер 4096 байт, при ошибке перезапуск через 1 с; поток `LauncherUdpCmd`). Диспетчер: `handleUdpJson`, L/StationAudioService.kt:477-692, ветвление по полю cmd (JSON UTF-8); неизвестная cmd молча игнорируется (L/StationAudioService.kt:688). Демон шлёт `send_udp_json(8086, …)`: daemon/src/system/station_helpers.cpp:57-73 (loopback, один сокет); перед отправкой демон проверяет `is_udp_port_bound(8086)` и при необходимости поднимает службу командой `am start-foreground-service -n com.openstation.launcher/.StationAudioService` (daemon/src/system/station_helpers.cpp:75-90). Ветви в `handleUdpJson` — 29; ниже по каждой: поля JSON (имя: тип по тому, как читает лаунчер), отправитель в демоне, статус по спецификации.

Пометка «убирается» — команда есть в таблице «Убранные функции» спецификации или удалена решением владельца; пометка «отложено» — по AC-129. В списке остаются все 29.

| Команда | Поля JSON (чтение в лаунчере) | Обработка в лаунчере | Отправитель в демоне | Статус |
|---|---|---|---|---|
| `remote_voice_start` | нет | L/StationAudioService.kt:481 | daemon/src/main.cpp:1549 | сохраняется (AC-124) |
| `remote_voice_stop` | нет | L/StationAudioService.kt:482 | daemon/src/main.cpp:1594; daemon/src/main.cpp:2168 | сохраняется (AC-124) |
| `eq` | preset: string (по умолчанию balanced), bassBoost: int (20), bands: float[10] | L/StationAudioService.kt:483 | daemon/src/main.cpp:1076 | сохраняется (AC-117) |
| `dsp` | enabled: bool, preset: string, preGainDb: double, postEqBands: [{cutoffHz, gainDb}], mbcEnabled: bool, mbcBands: [{enabled, cutoffHz, attackMs, releaseMs, ratio, thresholdDb, kneeWidthDb, preGainDb, postGainDb}], limiter: {enabled, attackMs, releaseMs, ratio, thresholdDb}; тот же объект лаунчер берёт и из GET /api/plugins (plugins[id=dsp].runtime.androidPayload) | L/StationAudioService.kt:494; разбор L/DspEffectEngine.kt:148-193 | daemon/src/plugins/dsp_plugin.cpp:707 (отправка daemon/src/main.cpp:3741-3743; вызовы daemon/src/plugins/dsp_plugin.cpp:829, daemon/src/plugins/dsp_plugin.cpp:928) | сохраняется (AC-117) |
| `style_sync` | clockStyle: string, visualizerStyle: string, autoMusicVisualizer: bool, assistantName: string, voiceName: string | L/StationAudioService.kt:497 | daemon/src/main.cpp:1090 (отправка daemon/src/main.cpp:1105) | убирается (спецификация, «Убранные функции»: синхронизация стиля сферы) |
| `weather_event` | valid: bool, temp: int, condition: string (sunny), conditionText: string, city: string | L/StationAudioService.kt:507 | daemon/src/main.cpp:1152 | остаётся как карточка результата (AC-121), полноэкранной погоды нет |
| `launch` | package: string | L/StationAudioService.kt:518 | daemon/src/api/legacy/ota_apps_plugins_routes.cpp:327; daemon/src/main.cpp:3572; daemon/src/main.cpp:3655 | сохраняется (AC-111) |
| `launch_market` | нет | L/StationAudioService.kt:522 | daemon/src/main.cpp:1963 | отложено (AC-129): в next не поддерживается |
| `cec` | action: string (wake, wakeup — будит экран; прочее только лог) | L/StationAudioService.kt:525 | daemon/src/api/legacy/input_bt_routes.cpp:172; daemon/src/main.cpp:3206 | сохраняется (AC-124) |
| `volume_step` | dir: int (1), steps: int (1, ограничение 1..5), showUi: bool, showOsd: bool (true) | L/StationAudioService.kt:532 | daemon/src/main.cpp:1503 | сохраняется (AC-122, AC-124) |
| `audio_route` | route: string (auto; hdmi, headphones, иное = speaker): AudioManager.setParameters "Audio hdmi-out …" | L/StationAudioService.kt:546 | daemon/src/main.cpp:766 | сохраняется (AC-125, LH-2) |
| `volume_set` | percent: int (50, 0..100), showUi: bool, showOsd: bool (true) | L/StationAudioService.kt:560 | daemon/src/main.cpp:773; daemon/src/main.cpp:1219; daemon/src/main.cpp:1260; daemon/src/main.cpp:4350 | сохраняется (AC-122, AC-124) |
| `go_home` | нет | L/StationAudioService.kt:575 | daemon/src/main.cpp:698 (параллельно `am start … .MainActivity`, daemon/src/main.cpp:706) | перенесено: возврат домой категорией HOME (AC-143) |
| `find_remote` | нет | L/StationAudioService.kt:578 | daemon/src/api/legacy/input_bt_routes.cpp:127; daemon/src/main.cpp:3261 | сохраняется (AC-125, AC-130) |
| `pair_remote` | force: bool (true) | L/StationAudioService.kt:589 | daemon/src/api/legacy/input_bt_routes.cpp:138 | сохраняется (AC-130) |
| `forget_remote` | нет | L/StationAudioService.kt:600 | daemon/src/api/legacy/input_bt_routes.cpp:147 | сохраняется (AC-125, AC-130) |
| `setup_remote` | нет (открывает RemoteSetupActivity) | L/StationAudioService.kt:613 | daemon/src/main.cpp:3241 (запуск Activity также прямым `am start`, daemon/src/main.cpp:3246) | сохраняется (AC-130) |
| `refresh_apps` | нет | L/StationAudioService.kt:622 | daemon/src/api/legacy/ota_apps_plugins_routes.cpp:168 | сохраняется (AC-111) |
| `startup_show` | нет | L/StationAudioService.kt:625 | daemon/src/main.cpp:2067 | убирается (спецификация, «Убранные функции»: приветственное шоу) |
| `bluetooth` | action: string (discoverable; enable, discoverable, on, disable, off), duration: int (300 с) | L/StationAudioService.kt:628 | daemon/src/main.cpp:662; daemon/src/main.cpp:679 | сохраняется (AC-122, AC-124) |
| `launch_youtube` | query: string (до 240 символов), play: bool | L/StationAudioService.kt:633 | daemon/src/main.cpp:2119 | сохраняется (AC-111) |
| `launch_music` | tab: string, openLogin: bool | L/StationAudioService.kt:638 | daemon/src/main.cpp:1973; daemon/src/main.cpp:3305; passthrough через POST /api/music/command (daemon/src/api/legacy/music_audio_routes.cpp:317) | сохраняется (AC-118) |
| `play_my_wave` | mood: string (any), seed: string, openUi: bool | L/StationAudioService.kt:641 | daemon/src/main.cpp:1792; daemon/src/main.cpp:3337 | сохраняется (AC-115, AC-118) |
| `play_query` | query: string, openUi: bool | L/StationAudioService.kt:648 | daemon/src/main.cpp:3341 | сохраняется (AC-115, AC-118) |
| `music_oauth` | token: string, autoPlay: bool | L/StationAudioService.kt:654 | в daemon/src не найден; достижим только через passthrough POST /api/music/command (daemon/src/api/legacy/music_audio_routes.cpp:317) | сохраняется (AC-118) |
| `music_duck` | duck: bool | L/StationAudioService.kt:661 | daemon/src/main.cpp:567 | сохраняется (AC-115) |
| `music_action` | action: string (PLAY, PLAY_PAUSE, TOGGLE, RESUME, PLAY_ONLY, PAUSE, STOP, NEXT, MOVE_FORWARD, PREV, PREVIOUS, MOVE_BACKWARD, LIKE, DISLIKE, PLAY_LIKED, LIKED, PLAY_CHART, CHART, MY_WAVE, PLAY_MY_WAVE, WAVE; SEEK_BY с seconds: int в пределах -600..600 кроме 0), L/StationAudioService.kt:821-835 | L/StationAudioService.kt:665 | daemon/src/main.cpp:1378; daemon/src/main.cpp:1826; daemon/src/main.cpp:2159; daemon/src/main.cpp:3345; daemon/src/main.cpp:3450; daemon/src/main.cpp:3593 | сохраняется (AC-115, AC-118) |
| `assistant_event` | state: string (idle), liveUser: string, liveModel: string, lastModel: string, lastError: string | L/StationAudioService.kt:674 | daemon/src/main.cpp:2199 | сохраняется (AC-120) |
| `voice_level` | state: string, ttsRms: double, micRms: double | L/StationAudioService.kt:682 | daemon/src/main.cpp:4426 | сохраняется (AC-120, AC-124) |

### UDP: выход лаунчера 8087 (спектр и признак воспроизведения)

Лаунчер отправляет на 127.0.0.1:8087 (отправка L/StationAudioService.kt:1050-1085): 96 байт — 24 float little-endian (полосы спектра Visualizer, опрос каждые 45 мс; L/StationAudioService.kt:1057-1060, L/StationAudioService.kt:1078-1085), и JSON с признаком воспроизведения — команда `music_active` с полем playing: bool, отправляется только при смене значения (L/StationAudioService.kt:1067-1075). Демон слушает неблокирующий сокет 127.0.0.1:8087: daemon/src/main.cpp:4305-4320, разбор 96-байтных пакетов и JSON (`music_active`, поле bands) — daemon/src/main.cpp:4369-4395; упоминание в daemon/src/hw/audio_engine.cpp:669 (комментарий). Порт 8087 захардкожен с обеих сторон.

### UDP: выход лаунчера 8092 (аудио пульта)

Лаунчер отправляет на 127.0.0.1:8092 (L/RemoteVoiceCapture.kt:34, отправка L/RemoteVoiceCapture.kt:109-114): маркеры STS:start, STS:stop, STS:failure, STS:connected, STS:subscribed, STS:mic_started, STS:voice_service, STS:no_voice_service (статус, только для лога демона; L/RemoteVoiceCapture.kt:43, L/RemoteVoiceCapture.kt:63, L/RemoteVoiceCapture.kt:100, L/RemoteVoiceCapture.kt:132-155), END и ERR (конец/ошибка реплики; L/RemoteVoiceCapture.kt:72, L/RemoteVoiceCapture.kt:77, L/RemoteVoiceCapture.kt:101) и кадры PCM: — 4 байта префикса PCM: и 16-битные little-endian отсчёты, получаемые из ADPCM пульта (L/RemoteVoiceCapture.kt:163-180). Демон слушает 127.0.0.1:8092 в потоке remote_voice_thread: bind daemon/src/main.cpp:1334, разбор маркеров и PCM — daemon/src/main.cpp:1350-1362. Порт захардкожен с обеих сторон.

## Ключи POST /api/config (запись лаунчера)

Лаунчер пишет конфигурацию демона только патчами вида {секция: {ключ: значение}} через POST /api/config. Ниже все такие вызовы (13 мест) и все ключи; значения читает демон в daemon/src/config.cpp (строки разбора указаны). Тип — тип значения в JSON. Прочие настройки демона лаунчер только читает из GET /api/status (config.*), не пишет.

| Ключ | Тип | Где пишется | Демон читает |
|---|---|---|---|
| `ledRing.mode` | string (из capabilities.ringModes) | L/MainActivity.kt:4007 (цикл режима кольца); L/SetupWizardActivity.kt:1176 | daemon/src/config.cpp:573 |
| `ledRing.color` | string (hex) | L/SetupWizardActivity.kt:1152 | daemon/src/config.cpp:574 |
| `ledRing.autoBrightness` | bool | L/SetupWizardActivity.kt:1206 | daemon/src/config.cpp:577 |
| `ledScreen.visualizerStyle` | string | L/MainActivity.kt:4086-4089 | daemon/src/config.cpp:589 |
| `audio.micMuted` | bool | L/MainActivity.kt:4014 | daemon/src/config.cpp:645 |
| `audio.eqPreset` | string | L/MainActivity.kt:4042; L/SetupWizardActivity.kt:1069 | daemon/src/config.cpp:612 |
| `assistant.name` | string | L/MainActivity.kt:5233 (патч уходит L/MainActivity.kt:5244); L/SetupWizardActivity.kt:1534 | daemon/src/config.cpp:685 |
| `assistant.voiceName` | string | L/MainActivity.kt:5238; L/MainActivity.kt:5321; L/SetupWizardActivity.kt:874; L/SetupWizardActivity.kt:1531 (вместе с name при смене пола имени) | daemon/src/config.cpp:696 |
| `assistant.wakePhrase` | string (alisa, yandex) | L/MainActivity.kt:5297; L/SetupWizardActivity.kt:855 | daemon/src/config.cpp:686 |
| `assistant.systemPrompt` | string | L/MainActivity.kt:5345; L/SetupWizardActivity.kt:894 | daemon/src/config.cpp:697 |
| `assistant.wakeWordEnabled` | bool | L/SetupWizardActivity.kt:926 | daemon/src/config.cpp:698 |
| `assistant.echoGuard` | bool | L/MainActivity.kt:5460 | daemon/src/config.cpp:706 |
| `assistant.freeBargeIn` | bool | L/MainActivity.kt:5485 | daemon/src/config.cpp:707 |
| `assistant.enabled` | bool | L/SetupWizardActivity.kt:1576 (одним патчем с mode и geminiApiKey) | daemon/src/config.cpp:682 |
| `assistant.mode` | string (значение gemini) | L/SetupWizardActivity.kt:1576 | daemon/src/config.cpp:683 |
| `assistant.geminiApiKey` | string (секрет) | L/SetupWizardActivity.kt:1576 | daemon/src/config.cpp:691; по платформенному предикату config_keys — admin со step-up: daemon/src/api/scope_predicates.cpp:19 |
| `input.actionShort` | string (assistant, wyoming, play_pause, led_cycle) | L/SetupWizardActivity.kt:1189 | daemon/src/config.cpp:670 |
| `input.remoteShort` | string (действие) | L/MainActivity.kt:5434 с полем из L/MainActivity.kt:5491 | daemon/src/config.cpp:672 |
| `input.remoteDouble` | string | L/MainActivity.kt:5434 с полем из L/MainActivity.kt:5492 | daemon/src/config.cpp:674 |
| `input.remoteLong` | string (допускается push_to_talk) | L/MainActivity.kt:5434 с полем из L/MainActivity.kt:5493 | daemon/src/config.cpp:673 |
| `input.remotePlayDouble` | string | L/MainActivity.kt:5434 с полем из L/MainActivity.kt:5494 | daemon/src/config.cpp:678 |
| `input.remoteLeftLong` | string | L/MainActivity.kt:5434 с полем из L/MainActivity.kt:5499 | daemon/src/config.cpp:675 |
| `input.remoteRightLong` | string | L/MainActivity.kt:5434 с полем из L/MainActivity.kt:5505 | daemon/src/config.cpp:676 |
| `input.remoteBackLong` | string | L/MainActivity.kt:5434 с полем из L/MainActivity.kt:5507 | daemon/src/config.cpp:677 |
| `ui.securityNoticeShown` | bool (всегда true: подтверждение уведомления о безопасности) | L/SecurityNoticePolicy.kt:48 (тело), отправка L/SecurityNoticeController.kt:126 | daemon/src/config.cpp:802 |

Все вызовы POST /api/config: L/MainActivity.kt:4008, L/MainActivity.kt:4015, L/MainActivity.kt:4043, L/MainActivity.kt:4089, L/MainActivity.kt:5244, L/MainActivity.kt:5296, L/MainActivity.kt:5320, L/MainActivity.kt:5344, L/MainActivity.kt:5433, L/MainActivity.kt:5459, L/MainActivity.kt:5484, L/SetupWizardActivity.kt:2166 (общий `pushConfigPatch`, вызовы L/SetupWizardActivity.kt:855, L/SetupWizardActivity.kt:874, L/SetupWizardActivity.kt:894, L/SetupWizardActivity.kt:925, L/SetupWizardActivity.kt:1069, L/SetupWizardActivity.kt:1152, L/SetupWizardActivity.kt:1176, L/SetupWizardActivity.kt:1189, L/SetupWizardActivity.kt:1206, L/SetupWizardActivity.kt:1534, L/SetupWizardActivity.kt:1575), L/SecurityNoticeController.kt:126.

Ключи, которые спецификация называет, но старый лаунчер не пишет (в parity.md они сохранены из спецификации): mqtt.*, homeAssistant.*, wyoming.enabled, ui.lastRunVersion, miscRepair.showPopup (последний лаунчер только читает из GET /api/status, L/MainActivity.kt:3360, L/MainActivity.kt:3439), и демонский clockStyle.

## Компоненты `com.openstation.launcher` и ссылки на них

Манифест: launcher/app/src/main/AndroidManifest.xml. Имя пакета — com.openstation.launcher; компоненты вызываются вне лаунчера по строке «com.openstation.launcher/.Имя». Поиск: grep по daemon/src, scripts/, firmware/, rom/, installer/, plugins/, ime/ (firmware/, rom/, installer/, plugins/, ime/ ссылок не содержат).

| Компонент | Манифест | Кто ссылается вне лаунчера | Внутренние ссылки лаунчера |
|---|---|---|---|
| .MainActivity | launcher/app/src/main/AndroidManifest.xml:42 (HOME, DEFAULT, LAUNCHER, LEANBACK_LAUNCHER, строки 49-55) | daemon/src/main.cpp:706 (`am start -n …/.MainActivity`, команда go_home); daemon/src/ota/ota_manager.cpp:647; daemon/src/ota/ota_manager.cpp:649; daemon/src/ota/ota_manager.cpp:1918; daemon/src/ota/ota_manager.cpp:1930 (set-home-activity и старт HOME после OTA); scripts/deploy.ps1:1811; scripts/deploy.ps1:1812; scripts/templates/rc_local_block.sh:405; scripts/templates/rc_local_block.sh:406 | L/StationAudioService.kt:873 (bringLauncherHome, extra go_home — убирается AC-143) |
| .YandexMusicActivity | launcher/app/src/main/AndroidManifest.xml:59 | daemon/src/main.cpp:1976; daemon/src/main.cpp:3309; daemon/src/api/legacy/music_audio_routes.cpp:322 (с extras tab=auth, open_login); daemon/src/api/legacy/music_audio_routes.cpp:324; фильтр каталога приложений daemon/src/system/apps_catalog_policy.hpp:64; daemon/src/system/apps_catalog_policy.hpp:65 | L/MainActivity.kt:2860; L/MainActivity.kt:3758; L/StationAudioService.kt:787; L/SetupWizardActivity.kt:1004; L/YandexMusicPlayer.kt:1103 |
| .MarketActivity | launcher/app/src/main/AndroidManifest.xml:81 | daemon/src/main.cpp:1966 (на команду launch_market); daemon/src/ota/ota_manager.cpp:615 (проверка декларации компонента `.MarketActivity` через dumpsys — признак версии лаунчера); daemon/src/system/apps_catalog_policy.hpp:57; daemon/src/system/apps_catalog_policy.hpp:58 | L/MainActivity.kt:2851; L/MainActivity.kt:3772; L/StationAudioService.kt:775 |
| .RemoteSetupActivity | launcher/app/src/main/AndroidManifest.xml:77 | daemon/src/main.cpp:3246 | L/StationAudioService.kt:616; L/MainActivity.kt:2127 |
| .StationAudioService | launcher/app/src/main/AndroidManifest.xml:117 | daemon/src/system/station_helpers.cpp:79 (`am start-foreground-service -n …/.StationAudioService`, ожидание порта 8086: daemon/src/system/station_helpers.cpp:75-90); сообщение об ошибке daemon/src/main.cpp:3321 | L/MainActivity.kt:3731; L/MainActivity.kt:4037; L/SetupWizardActivity.kt:1064; L/YandexMusicActivity.kt:243; L/BootReceiver.kt:13 (старт после загрузки) |
| .SetupWizardActivity | launcher/app/src/main/AndroidManifest.xml:65 | нет | L/MainActivity.kt:3979 |
| .OtaProgressActivity | launcher/app/src/main/AndroidManifest.xml:70 | нет | L/MainActivity.kt:3813 |
| .UpdateCompleteActivity | launcher/app/src/main/AndroidManifest.xml:72 | нет | L/MainActivity.kt:3458 |
| .VoiceAssistActivity | launcher/app/src/main/AndroidManifest.xml:101 (intent-filter ASSIST и VOICE_COMMAND, строки 106-113) | нет (вызывается системой по кнопке ассистента) | нет |
| .BootReceiver | launcher/app/src/main/AndroidManifest.xml:122 | нет (BOOT_COMPLETED, LOCKED_BOOT_COMPLETED) | нет |

Ссылки на пакет целиком (не на компонент), которые затронет любая замена лаунчера: daemon/src/main.cpp:405-410 (pm grant RECORD_AUDIO, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION и appops); daemon/src/main.cpp:3608 (запуск пакета лаунчера заменяется действием home); daemon/src/ota/ota_manager.cpp:638-649 (послеустановочные grant, SYSTEM_ALERT_WINDOW, домашняя Activity); daemon/src/ota/ota_manager.cpp:1392; daemon/src/ota/ota_manager.cpp:1447; daemon/src/ota/ota_manager.cpp:1456; daemon/src/ota/ota_manager.cpp:1481; daemon/src/ota/ota_manager.cpp:1779; daemon/src/ota/ota_manager.cpp:1905-1918 (пути установки и ремонт лаунчера); daemon/src/api/legacy/ota_apps_plugins_routes.cpp:243; daemon/src/api/legacy/ota_apps_plugins_routes.cpp:244 (разрешённые префиксы путей для apps/install_path); daemon/src/system/apps_catalog_policy.hpp:88 (защищённые пакеты); scripts/deploy.ps1:1800-1812; scripts/rollback.ps1:429; scripts/templates/rc_local_block.sh:381-406; scripts/build_service_images.ps1:338 (default-permissions: RECORD_AUDIO); scripts/build_service_images.ps1:472; scripts/build_service_images.ps1:476; scripts/build_service_images.ps1:492; scripts/build_service_images.ps1:493; scripts/build_service_images.ps1:828; scripts/build_service_images.ps1:832; scripts/build_service_images.ps1:849; scripts/build_service_images.ps1:850 (свойства yndx.intercept.tv.key и yndx.intercept.input.key = пакет лаунчера).

## Файлы SharedPreferences лаунчера

Фактически файлов восемь, а не девять: grep `getSharedPreferences|PreferenceManager|DataStore` по `L/` даёт `openstation_ui`, `openstation_launcher_prefs`, `openstation_apps_prefs`, `openstation_widgets`, `openstation_remote_prefs`, `openstation_update_intro`, `openstation_market_prefs`, `ym_mod`. Девятого файла нет: у EQ/DSP собственного файла нет (состояние приходит от демона через UDP eq/dsp и GET /api/plugins). Вне SharedPreferences лаунчер хранит только кэш каталога маркета в filesDir (L/market/MarketRepository.kt:352, L/market/MarketRepository.kt:360), загруженные APK (L/market/MarketInstaller.kt:67) и кэш значков маркета (L/market/MarketImageLoader.kt:108) — всё отложено вместе с маркетом. Режим везде MODE_PRIVATE.

### openstation_ui (общий для четырёх классов; имя константы в каждом классе своё)

| Ключ | Тип | Запись | Чтение |
|---|---|---|---|
| screensaver_idle_minutes | int (по умолчанию 10; ScreensaverIdlePolicy) | L/MainActivity.kt:4698 | L/MainActivity.kt:146; L/MainActivity.kt:4690; L/MainActivity.kt:4696 |
| screensaver_scene | string (id мира заставки или авто; ключ L/ScreensaverScenes.kt:7) | L/MainActivity.kt:4725; L/SpatialScreensaverOverlay.kt:814 | L/MainActivity.kt:4717; L/MainActivity.kt:4723; L/SpatialScreensaverOverlay.kt:177 |
| screensaver_last_auto_id | string | L/SpatialScreensaverOverlay.kt:724; L/SpatialScreensaverOverlay.kt:816 | L/SpatialScreensaverOverlay.kt:722 |
| wallpaper_theme_id | string (по умолчанию obsidian_gold; константа L/LiquidGlassKit.kt:107) | L/LiquidGlassKit.kt:151-154 | L/LiquidGlassKit.kt:132-133 |
| anim_speed_mode | string (по умолчанию значение Speed.SMOOTH; константа L/SpatialUiKit.kt:25) | L/SpatialUiKit.kt:62-65 | L/SpatialUiKit.kt:53-54 |

### openstation_launcher_prefs (имя — L/SetupWizardActivity.kt:43)

| Ключ | Тип | Запись | Чтение |
|---|---|---|---|
| wizard_dismissed_ver | int (CURRENT_WIZARD_VER = 2; L/SetupWizardActivity.kt:44-45); удаляется, когда демон сообщил, что настройка сброшена | L/SetupWizardActivity.kt:276-279; L/SetupWizardActivity.kt:1646-1649; удаление L/MainActivity.kt:3448-3451 | L/MainActivity.kt:3467 |

### openstation_apps_prefs

| Ключ | Тип | Запись | Чтение |
|---|---|---|---|
| hidden_apps | StringSet (пакеты, через StationAppsPolicy.sanitizeHiddenPackages) | L/MainActivity.kt:2776-2779 | L/MainActivity.kt:2769-2770 |
| app_order | string (JSON-массив пакетов, через sanitizeSavedOrder) | L/MainActivity.kt:2801-2804 | L/MainActivity.kt:2783-2784 |

### openstation_widgets

| Ключ | Тип | Запись | Чтение |
|---|---|---|---|
| widgets_v2_initialized | bool | L/MainActivity.kt:4131; L/MainActivity.kt:4933 | L/MainActivity.kt:4129 |
| widget_eq, widget_bt, widget_weather, widget_remote | bool (по умолчанию false) | L/MainActivity.kt:4132-4135 (инициализация); L/MainActivity.kt:4934 (переключатель в меню) | L/MainActivity.kt:4138-4141; L/MainActivity.kt:4870 |

Виджеты главного убираются спецификацией, ключи не переносятся.

### openstation_remote_prefs (имя — L/BleRemoteManager.kt:41)

| Ключ | Тип | Запись | Чтение |
|---|---|---|---|
| yndx_remote_mac | string | L/BleRemoteManager.kt:231; удаление L/BleRemoteManager.kt:485 | L/BleRemoteManager.kt:112; L/BleRemoteManager.kt:261; L/BleRemoteManager.kt:404; L/BleRemoteManager.kt:435; L/BleRemoteManager.kt:599 |
| yndx_remote_name | string (по умолчанию «Yandex Remote») | L/BleRemoteManager.kt:231; удаление L/BleRemoteManager.kt:485 | L/BleRemoteManager.kt:386 |

### openstation_update_intro

| Ключ | Тип | Запись | Чтение |
|---|---|---|---|
| announced_version | string | L/UpdateCompleteActivity.kt:98 | L/UpdateCompleteActivity.kt:97 |

Ключ относится к озвучке анонса обновления, которая убирается спецификацией; файл не переносится.

### openstation_market_prefs (имя — L/market/MarketModels.kt:95)

| Ключ | Тип | Запись | Чтение |
|---|---|---|---|
| catalog_url | string | L/market/MarketModels.kt:109-113 | L/market/MarketModels.kt:101-104 |
| auto_check_updates | bool (true) | L/market/MarketModels.kt:120-124 | L/market/MarketModels.kt:116-118 |
| prefer_daemon_root | bool (true) | L/market/MarketModels.kt:131-135 | L/market/MarketModels.kt:127-129 |

Маркет отложен (AC-129), файл не переносится.

### ym_mod (имя — L/YandexMusicApi.kt:47; владелец в `next` — процесс плеера, L2)

| Ключ | Тип | Запись | Чтение |
|---|---|---|---|
| oauth_token | string (секрет) | L/YandexMusicApi.kt:99; L/YandexMusicApi.kt:140; удаление L/YandexMusicApi.kt:146 | L/YandexMusicApi.kt:133 |
| pending_oauth_token | string (секрет) | нигде в лаунчере и демоне не пишется; чтение и удаление в миграции | L/YandexMusicApi.kt:97; удаление L/YandexMusicApi.kt:99; L/YandexMusicApi.kt:147 |
| account_uid, account_login, account_name | string | L/YandexMusicApi.kt:181-183; удаление L/YandexMusicApi.kt:148-150 | L/YandexMusicApi.kt:166-168 |
| account_plus | bool | L/YandexMusicApi.kt:184; удаление L/YandexMusicApi.kt:151 | L/YandexMusicApi.kt:169 |
| ym_quality | string (нормализуется normalizeAudioQuality, миграция migrateQualityPreference) | L/YandexMusicApi.kt:157; L/YandexMusicApi.kt:161 | L/YandexMusicApi.kt:156 |

## Расхождения аудита, legacy-routes.md и кода

1. `POST /api/system/wifi_adb` вызывает лаунчер (L/SecurityNoticeController.kt:153, переключатель ADB), а в `legacy-routes.md` у `post_system_wifi_adb` callers = только web; аудит §5 путь не перечислил. Спецификация (AC-128) считает вызов лаунчерным. Это же место вызывает `POST /api/config` с ui.securityNoticeShown (L/SecurityNoticeController.kt:126) — аудит этот ключ не назвал.
2. `GET /api/timers` и `GET /api/alarms` числятся у `legacy-routes.md` за launcher, но лаунчер их не вызывает: данные идут в `GET /api/status`.
3. Перечень HTTP здесь полон по grep `127.0.0.1:8080`, `DAEMON_BASE` и относительным путям (`post(path…)`, `postJsonToDaemon(path…)`): 42 пары метод+путь `/api/…` плюс `GET /spotify.html`. Аудит §5 пропустил `POST /api/system/wifi_adb` (см. п. 1).
4. Номера строк аудита сдвинуты на 1-63: `POST /api/config` в MainActivity — 4008, 4015, 4043, 4089, 5244, 5296, 5320, 5344, 5433, 5459, 5484 (аудит: 4009, 4016, 4044, 4090, 5245, …), в `SetupWizardActivity` — 2166 (аудит: 2229), `/api/ota/check` и `/api/ota/install` — 758 и 767 (аудит: 772, 781), `/api/audio/route` — 1042 (аудит: 1044). Использовать номера из этого файла.
5. Аудит: «`POST /api/music/state` каждую секунду». Фактически снимок эмитится раз в секунду локальным broadcast, а в демон уходит не чаще раза в 3 с (L/YandexMusicPlayer.kt:1147), форсированно — сразу.
6. Аудит описывает порт 8092 как «маркеры STS/END/ERR»; фактически в нём ещё идут PCM-кадры с префиксом PCM: (L/RemoteVoiceCapture.kt:163-180, приём daemon/src/main.cpp:1356).
7. Демон отправляет UDP-команды, которых лаунчер не обрабатывает: `{"cmd":"action","action":"PAUSE"}` на 8086 при play/resume Spotify (daemon/src/api/legacy/music_audio_routes.cpp:29) — в `handleUdpJson` ветви с cmd = action нет (молча игнорируется); и cmd = text на порт 8085 (daemon/src/system/station_helpers.cpp:459) — лаунчер порт 8085 не слушает. В `parity.md` они не заносятся: это не команды лаунчера.
8. `music_oauth` лаунчер обрабатывает, но демон её сам не посылает (отправителя в daemon/src нет), она достижима только через passthrough `POST /api/music/command` (daemon/src/api/legacy/music_audio_routes.cpp:317).
9. План и спецификация (AC-105) говорят о «девяти файлах» SharedPreferences; фактически восемь (раздел выше).
10. Порты 8086, 8087, 8092 в аудите «не проверены в демоне»: подтверждены — 8086 шлёт демон (daemon/src/system/station_helpers.cpp:57-73), 8087 слушает демон (daemon/src/main.cpp:4314), 8092 слушает демон (daemon/src/main.cpp:1334).

## Требования к `next`, найденные ревью T-7 (2026-11-30, security-expert)

Не меняют снятый контракт `launcher/`; фиксируют, что нужно до подключения соответствующих частей в `launcher-next/`:

1. UDP 8086 принимает команды (`launch`, `music_oauth`, `bluetooth`, `pair_remote` и др.) от любого локального приложения. До подключения `UdpEventReceiver` в L3 пакет должен аутентифицироваться (HMAC общим секретом M2a + nonce); без этого приёмник в APK не включается.
2. Токен M2a не отправляется на порт 8080 без проверки владельца порта (захват порта при остановленном демоне).
3. `HttpURLConnection.readTimeout` не покрывает фазу заголовков целиком; при подключении токена M2a добавить watchdog с `disconnect()`.
