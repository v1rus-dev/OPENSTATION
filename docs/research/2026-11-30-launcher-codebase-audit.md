# Аудит кодовой базы TV-лаунчера (read-only) для переписывания UI

Ветка: feature/openstation-platform. Корень: `/home/yegor/Projects/Personal/OPENSTATION/launcher`.
Пути ниже относительно `launcher/app/src/main/java/com/openstation/launcher/` (далее `L/`), если не указано иное.
Метод: grep + чтение диапазонов. `ast-index outline` на больших файлах шумит (повторяет локальные val), поэтому часть карт собрана grep-ом по сигнатурам. Всё, что не проверялось, помечено "не проверено".

## 0. Ключевые выводы (коротко)

1. Один модуль `:app`, 29 087 строк Kotlin в main (+610 в unit-тестах). Ни одной внешней зависимости кроме `junit` (тест). AndroidX выключен (`android.useAndroidX=false`, `launcher/gradle.properties:2`). Только фреймворк `android.app.Activity` и ручные View.
2. "Музыкальный плеер" сейчас НЕ отдельный сервис: `YandexMusicPlayer` создаётся в `StationAudioService.onCreate` (`L/StationAudioService.kt:215`) в том же процессе, что и UI. `android:process` в манифесте не используется. MediaSession в плеере уже есть (`L/YandexMusicPlayer.kt:208-229`).
3. `StationAudioService` (1231 LOC) - "god service": EQ/DSP, Visualizer, UDP-сервер команд от демона (127.0.0.1:8086), BT-события, громкость, BLE-пульт, голос с пульта, два overlay-окна (визуальные), запуск Activity. Это главный узел для распиливания.
4. Протокол лаунчер<->демон: HTTP 127.0.0.1:8080 (POST/GET) + UDP (8086 вход, 8087 и 8092 выход). WebSocket в лаунчере отсутствует (grep `WebSocket|ws://` пусто).
5. `SpatialGlassBackdropView` в коде лаунчера не существует (grep по `launcher/` пуст; встречается только в `OPENSTATION-review.md`). Стеклянный эффект реализован в `LiquidGlassKit`/`SpatialUiKit`.
6. `YandexMusicServer` (615 LOC, loopback-прокси/статик на 18080) не используется нигде (`ast-index usages YandexMusicServer` = 0). Мёртвый код.
7. Релизная сборка тихо подписывается debug-ключом, если keystore не найден (`app/build.gradle.kts:46-51`); `keystore.properties` в рабочем дереве нет.
8. В `launcher/` нет Gradle wrapper (`gradlew`), хотя `scripts/build_firmware.ps1:88` ссылается на `launcher\gradlew.bat`. В `~/.gradle/wrapper/dists` только 9.5.0 и 9.6.0; AGP 8.2.2 с ними несовместим (не проверено, какой Gradle реально использовался для текущих APK).

## 1. Сборка

Файлы: `launcher/settings.gradle.kts`, `launcher/build.gradle.kts`, `launcher/app/build.gradle.kts`, `launcher/gradle.properties`. Version catalog (`libs.versions.toml`) отсутствует. `gradle-wrapper.properties` отсутствует.

| Параметр | Значение | file:line |
|---|---|---|
| AGP | 8.2.2 | `launcher/build.gradle.kts:2` |
| Kotlin | 1.9.22 | `launcher/build.gradle.kts:3` |
| Gradle | не зафиксирован (нет wrapper); AGP 8.2.2 требует >=8.2 | не проверено, какой использовался |
| namespace/applicationId | com.openstation.launcher | `app/build.gradle.kts:15,19` |
| compileSdk | 34 | `app/build.gradle.kts:16` |
| minSdk | 26 | `app/build.gradle.kts:20` |
| targetSdk | 28 | `app/build.gradle.kts:21` |
| versionCode / versionName | 55 / 1.6.47 | `app/build.gradle.kts:22-23` |
| Java/Kotlin target | 17 / jvmTarget 17 | `app/build.gradle.kts:62-67` |
| jvmargs | -Xmx1536m | `launcher/gradle.properties:1` |

Зависимости (`app/build.gradle.kts:73-75`): только `testImplementation("junit:junit:4.13.2")`. Нет Kotlin stdlib-расширений, корутин, AndroidX, Compose, image-loader'ов (картинки грузит самописный `market/MarketImageLoader.kt`). Репозитории: google, mavenCentral (`settings.gradle.kts:2-14`, `FAIL_ON_PROJECT_REPOS`).

Подпись (`app/build.gradle.kts:8-12,26-41,44-52`): конфиг `releaseOptional`; путь keystore из env `OPENSTATION_KEYSTORE_PATH` или `keystore.properties` (storeFile/storePassword/keyAlias/keyPassword), пароли из env `OPENSTATION_KEYSTORE_PASS`, `OPENSTATION_KEY_ALIAS`, `OPENSTATION_KEY_PASS`. Если файла нет - release подписывается debug-ключом (:47-51). Для требования "подпись остаётся" это значит: сохранить схему и убедиться, что в CI/на машине релиза keystore реально есть; иначе подпись будет debug (и обновление поверх прошивочного APK не пройдёт - не проверено).

Варианты: только стандартные `debug` и `release`; flavors нет. R8/ProGuard: `isMinifyEnabled = false` (:45), `proguard-rules.pro` отсутствует, shrinkResources не задан. Lint: `abortOnError=false`, `ExpiredTargetSdkVersion` отключён (:55-59). `testOptions.unitTests.isReturnDefaultValues = true` (:68-70).

Размер APK: `app/build/outputs/apk/debug/app-debug.apk` = 36.8 MB; `firmware/OpenStationLauncher.apk` (релиз в репозитории) = 28.8 MB. Основной вес - ресурсы, не код: `res/drawable-nodpi` 26 MB (спрайты sprite_station_hero 3.4M, sprite_bork_dial_ring 1.7M, sprite_mood_* ~1.1-1.2M x5, wall_*/saver_*.webp), `res/raw/saver_earth.mp4` 9.3 MB, шрифты `res/font` 740 KB, `assets/market_catalog.json` 37.6 KB. После удаления визуала APK должен сократиться кратно (ожидание, не измерено).

Прочее: единственный build-файл рядом - `ime/` (отдельный проект IME, `com.openstation.ime`); сборку лаунчера вызывает `scripts/build_firmware.ps1:137-156` (`assembleRelease --no-daemon`).

## 2. AndroidManifest (`app/src/main/AndroidManifest.xml`)

Атрибуты application (:30-39): `allowBackup=false`, `largeHeap=true`, `usesCleartextTraffic=true`, `networkSecurityConfig` (cleartext разрешён глобально, `res/xml/network_security_config.xml`), banner/icon/theme.
uses-feature: leanback required=false, touchscreen required=false (:4-9).

Permissions (:11-28): INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE, RECORD_AUDIO, MODIFY_AUDIO_SETTINGS, RECEIVE_BOOT_COMPLETED, FOREGROUND_SERVICE, WAKE_LOCK, HDMI_CEC, SYSTEM_ALERT_WINDOW, BLUETOOTH, BLUETOOTH_ADMIN, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION (нужны для BLE-скана), READ/WRITE_EXTERNAL_STORAGE, REQUEST_INSTALL_PACKAGES, REQUEST_DELETE_PACKAGES.

| Компонент | exported | Особенности | line |
|---|---|---|---|
| MainActivity | true | HOME + DEFAULT + LAUNCHER + LEANBACK_LAUNCHER; singleTask; clearTaskOnLaunch; excludeFromRecents; stateNotNeeded; configChanges keyboard/navigation/orientation/screenSize | :41-56 |
| YandexMusicActivity | false | singleTask | :58-62 |
| SetupWizardActivity | false | singleTask | :64-68 |
| OtaProgressActivity | false | singleTask, excludeFromRecents | :70 |
| UpdateCompleteActivity | false | excludeFromRecents | :72-75 |
| RemoteSetupActivity | false | singleTop | :77-78 |
| MarketActivity | true | свой LEANBACK_LAUNCHER (отдельная иконка "Маркет приложений") | :80-94 |
| MarketInstallReceiver | false | результат PackageInstaller | :96-98 |
| VoiceAssistActivity | true | ASSIST + VOICE_COMMAND, Translucent, excludeFromRecents | :100-114 |
| StationAudioService | false | foregroundServiceType=mediaPlayback | :116-119 |
| BootReceiver | true | directBootAware, BOOT_COMPLETED + LOCKED_BOOT_COMPLETED | :121-130 |

Providers: нет. `android:process`: нет. `sharedUserId`: нет. priv-app/system-подпись: в манифесте не заявлено; ограничения/допущения о привилегиях найдены в коде (не в манифесте):
- `audioManager.setParameters("Audio hdmi-out ...")` - HAL-параметры Amlogic (`L/StationAudioService.kt:547-554`).
- Reflection на скрытые API Bluetooth: `removeBond`, `createBond(int)`, `setScanMode`, `setPriority`, `connect/disconnect` HID (`L/BleRemoteManager.kt:696,706,722,922,935`; `L/StationAudioService.kt:708`).
- Установка/удаление APK через демон `/api/apps/install_path` и `/api/apps/uninstall` с откатом на PackageInstaller (`L/market/MarketInstaller.kt:24,273,310,339-384`).
- Громкость/HDMI-CEC/LED - через демон. Permission HDMI_CEC объявлен, но использование в коде лаунчера не найдено (CEC идёт через `/api/remote/cec`).
- `SYSTEM_ALERT_WINDOW` + `TYPE_APPLICATION_OVERLAY` для overlay (`L/AliceOverlayManager.kt:344-366`, `L/VolumeOverlayManager.kt:268-290`); пользователь должен выдать `canDrawOverlays` (при отсутствии - тихий пропуск).
- Лаунчер HOME-приложение; пакет в списках: `StationAppsPolicy.shouldSkipDiscoveredPackage` скрывает `com.openstation.ime`, `com.yandex.*`, `ru.yandex.*` (`L/StationAppsPolicy.kt:26-34`).

Замечание под API 28: `startForegroundService` -> обязателен `startForeground` в течение ~5 с; в `StationAudioService.onCreate` перед `startForegroundNotification()` (:225) выполняются тяжёлые операции (создание плеера :215, `AliceOrbFrames.preloadAsync` :216, overlay-менеджеры :217-221, BLE :222) - риск ANR/краша при медленном запуске (риск, не воспроизведён).

## 3. Переиспользуемая нефизуальная логика

Классификация: A = reuse as-is; B = reuse after decoupling; C = rewrite.

| Класс | Файл | LOC | Публичная поверхность | Связность с UI/Context | Класс |
|---|---|---|---|---|---|
| AesCtrProxyServer | `L/AesCtrProxyServer.kt` | 335 | `start(): Int`, `stop()`, `registerStream(upstreamUrl, keyHex, codec): String` (loopback `http://127.0.0.1:<port>/stream/<id>.<ext>`, :90) | Нет Context/UI; `ServerSocket(0,16,127.0.0.1)` :47; свои пулы :41-42; есть тест | A |
| YandexMusicModels | `L/YandexMusicModels.kt` | 275 | `YmTrack`, `YmAccount`, `YmStreamInfo`, `YmRotorBatch`, `YmPlayerSnapshot(toJson/fromJson)` | Чистые data-классы + org.json | A |
| MusicAuthFailure / TrackBatchLoader | `L/MusicAuthFailure.kt` (13), `L/TrackBatchLoader.kt` (24) | 37 | `classifyMusicAuthFailure`, батч-загрузчик | Чистые, покрыты тестами | A |
| YandexMusicApi | `L/YandexMusicApi.kt` | 810 | `getToken/saveToken/clearAuth`, `refreshAccount`, `startMyWave`, `nextWaveTracks`, `sendFeedback`, `searchTracks`, `getChartTracks`, `getLikedTracks`, `getTracksMeta`, `setTrackLiked`, `dislikeTrack`, `resolveStream`, `loadCoverBitmap(url,size)`; хост `https://api.music.yandex.net` (:30), OAuth redirect `music-application://desktop/oauth` (:39) | Ctor принимает `Context` (:26) только ради SharedPreferences `ym_mod` (:47,86) и `applicationInfo.dataDir` для миграции токена из WebView leveldb (:106); `Bitmap/BitmapFactory` в `loadCoverBitmap` (:786-800) и в LruCache (:68); блокирующий `Thread.sleep(140)` (:684) | B (вынести Prefs-интерфейс, убрать Bitmap, миграцию leveldb удалить) |
| YandexMusicPlayer | `L/YandexMusicPlayer.kt` | 1181 | `api`, `playMyWave/playQuery/playTrackList/playLikedTracks/playChartTracks`, `setOAuthToken`, `logout`, `play/pause/togglePlayPause/stop/next/prev/seekTo/seekBy`, `toggleLikeCurrent`, `setDuck`, `getSnapshot()`, `emitSnapshot(force)`, `release()`; константы `ACTION_MUSIC_STATE`, `EXTRA_SNAPSHOT_JSON` (:28-29) | Нет View. Связи: (1) `Context` для MediaSession/AudioManager/WakeMode (:24,210,936); (2) `Intent(context, YandexMusicActivity::class.java)` для экрана авторизации (:1103-1107); (3) публикация состояния через `sendBroadcast(ACTION_MUSIC_STATE)` внутри пакета (:1140-1144) - UI слушает ресивером (`L/MainActivity.kt:465`, `L/YandexMusicActivity.kt:174`); (4) жёсткий POST в демон `http://127.0.0.1:8080/api/music/state` и `/api/screen/text` (:1149,1163); (5) `Bitmap` обложки для MediaSession (:231,1114-1122) | B (ядро - state machine, фокус, MediaSession - переносимо в `:player`) |
| StationAudioService | `L/StationAudioService.kt` | 1231 | `ensureStarted`, `instance`, `musicPlayer`, `bleRemoteManager`, `applyEq(...)`, `applyEqPreset`, статические `currentPreset/eqBackend/visualizerActive/isLauncherForeground`, `ACTION_SET_EQ`, `ACTION_MUSIC_CMD` | Смешивает: плеер (:215), overlay-менеджеры (:217-221), BLE, EQ/DSP (:329-445), UDP-сервер (:447-690), Visualizer->UDP 8087 (:1050-1220), громкость->демон (:845,996), BT-события->демон (:161-201,905-919), запуск Activity (:780-810,870-885), прямой вызов `MainActivity.showWeatherOverlay/refreshAppsFromService/triggerStartupShow` (:508,603-611, объявления `L/MainActivity.kt:83-103`) | C как единица (распилить); куски EQ/UDP/BT/громкости - B |
| DspEffectEngine (DspEffectMapper) | `L/DspEffectEngine.kt` | 254 | `parseDspCommand`, `applyToDynamicsProcessing`, `resolvePreEqWithBassBoost`, `DEFAULT_*` | Нет UI; android.media.audiofx; тест есть | A |
| EqBandSelection | `L/EqBandSelection.kt` | 27 | выбор полосы EQ | чистая, тест | A |
| StationCapabilities | `L/StationCapabilities.kt` | 125 | `voices`, `audioRoutes`, `eqPresets`, `ringModes`, `inputActions`, `*Label`, `syncFromDaemonOnce()`, `parseJson` | HTTP GET `/api/capabilities` (:77) внутри; русские подписи зашиты в коде (:43-70) | B (отделить подписи от данных) |
| Демон-клиент (HTTP/UDP) | ОТДЕЛЬНОГО КЛАССА НЕТ. Дублируется: `postAsync/httpPostJson` в `L/MainActivity.kt:6336-6340`, `postAsync/httpPostJson` в `L/SetupWizardActivity.kt:2237`, `postJsonToDaemon` в `L/StationAudioService.kt:889-903` и `L/YandexMusicPlayer.kt:1167-1180`, `post` в `L/UpdateCompleteActivity.kt:104`, ad-hoc `HttpURLConnection` в 12+ местах (см. п.5) | URL `127.0.0.1:8080` захардкожен ~60 раз; нет общего base URL/константы (кроме `DAEMON_BASE` в `L/market/MarketInstaller.kt:24`) | C (написать один `DaemonClient`) |
| BleRemoteManager | `L/BleRemoteManager.kt` | 1189 | `startReconnect/stopReconnect`, `getRemoteStatus(): RemoteStatus`, `findTargetDevice`, `startAutoScanAndPair(durationMs, forceScan){state,detail}`, `forgetBondedRemotes`, `triggerBuzzer`, `stopScan`, `release`, `isYandexRemoteName` | Нет View/Activity. Только `Context` (:37): SharedPreferences (:215), BluetoothManager, InputManager, registerReceiver (:338,775,836), Settings.Secure LOCATION_MODE (:568); `Handler(Looper.getMainLooper())` (:66); reflection на скрытые BT API; callback-и строк на русском возвращаются в UI-слой (toast-pill рисует сервис `L/StationAudioService.kt:578-612`) | B (почти A) |
| RemoteVoiceCapture | `L/RemoteVoiceCapture.kt` | 184 | `start()/stop()/close()`; ADPCM 16 kHz с пульта по GATT -> UDP `127.0.0.1:8092` (:114) | Нет UI; `Context` для connectGatt; свой HandlerThread (:21) | A/B |
| RemoteIdentity | `L/RemoteIdentity.kt` | 63 | идентификация пульта | чистая, тест | A |
| StationAppsPolicy | `L/StationAppsPolicy.kt` | 115 | `isMarketPackage`, `shouldSkipDiscoveredPackage`, `sanitizeHiddenPackages`, `sanitizeSavedOrder`, `buildVisibleEntries(...)` | чистая; тест | A |
| HomePageOrder, AssistantDisplayPolicy, AssistantPersonalities, ScreensaverIdlePolicy, SetupAddress | `L/*.kt` | 13/17/59/14/17 | мелкие политики | чистые, с тестами | A (ScreensaverIdlePolicy/ScreensaverScenes уйдут вместе с заставкой) |
| LocalNetworkAddress | `L/LocalNetworkAddress.kt` | 53 | `find(Context)` | Context | B |
| LiveOrbState | `L/AliceOrbView.kt:34-248` (в одном файле с View!) | ~215 | потокобезопасный hub: состояние ассистента, RMS, спектр, погода, стили; `StateListener`, `update*` | Не-UI по природе, но в файле визуального `AliceOrbView`; `mainHandler` (:40); принимает UDP-события из сервиса (`L/StationAudioService.kt:496-515,687-690`) | B (вынести из файла и сузить: убрать clockStyle/visualizerStyle) |
| Погода | отдельного класса нет. Лаунчер не ходит во внешний API погоды: данные приходят UDP-командой `weather_event` (`L/StationAudioService.kt:503-510`) и GET `/api/weather?silent=1` (`L/SpatialScreensaverOverlay.kt:1008`) в `LiveOrbState.updateWeather` | `WeatherOverlayView` (визуал) | данные - B, View - удалить |
| Хранилище настроек | нет единого слоя. Голые `SharedPreferences` в: `ym_mod` (`L/YandexMusicApi.kt:47`), BLE `PREF_NAME` (`L/BleRemoteManager.kt:215`), `openstation_ui` (скринсейвер: `L/MainActivity.kt:145,4691-4723`), `openstation_apps_prefs` (скрытые/порядок приложений: :2765-2797), `openstation_widgets` (:4129,4851), `SetupWizardActivity.PREFS_NAME` (:284,1640; `L/MainActivity.kt:3449,3467`), `openstation_update_intro` (`L/UpdateCompleteActivity.kt:28`), market prefs (`L/market/MarketModels.kt:98-133`), `PREFS_UI` (`L/LiquidGlassKit.kt:132,151`, `L/SpatialUiKit.kt:53,62`, `L/SpatialScreensaverOverlay.kt:74`). Основная конфигурация станции живёт в демоне (`/api/config`), не в лаунчере | C (общий слой) |
| Market (non-visual) | `L/market/MarketRepository.kt` (373), `MarketInstaller.kt` (500), `MarketInstallReceiver.kt` (75), `MarketModels.kt` (136) | 1084 | каталог из `assets/market_catalog.json` + удалённый, установка через демон/PackageInstaller | `MarketInstaller` - Context + потоки `MarketDlInstall/LocalInstall/Uninstall` (:59,159,201), `Thread.sleep(500)` (:142); `MarketModels` содержит prefs и 2 импорта View | B (если Маркет остаётся) |
| Spotify | Нативной интеграции нет. Режим Spotify = `WebView` на `http://127.0.0.1:8080/spotify.html?tv=1` внутри `YandexMusicActivity` (`L/YandexMusicActivity.kt:335-364`); приёмник - внешний `scripts/spotify_receiver.sh` на стороне демона/прошивки (не проверено) | WebView + JS-мост `window.spotifyTransport` (:1725 диапазон кода) | Activity-часть - C |
| AirPlay | в коде лаунчера не найдено (grep `airplay` пуст); в `scripts/manage_media_receivers.py` упоминается media receiver (не проверено) | - | - |
| BT-аудио (A2DP sink) | только события: ресивер `ACL_CONNECTED/DISCONNECTED`, `a2dp-sink.profile.action.CONNECTION_STATE_CHANGED`, adapter state -> POST `/api/bluetooth/device_event`, `/api/bluetooth/adapter_state` (`L/StationAudioService.kt:161-201,905-919`); `handleBluetoothCommand` (discoverable, имя "OpenStation Max" :694-760) | - | B |
| Plugin hosts | В лаунчере нет plugin-host UI. Читается `/api/plugins`, берётся плагин `dsp` -> `androidPayload` (`L/StationAudioService.kt:942-961`) | - | B |
| WebView-хосты | 2 WebView: Spotify (:335) и OAuth-логин Яндекса (:1492-1561, перехват redirect `music-application://desktop/oauth`) в `L/YandexMusicActivity.kt`; `shouldOverrideUrlLoading` блокирует всё кроме 127.0.0.1:8080 (:344) | - | C (но схема OAuth нужна) |
| IME-связи | Явно только: пакет `com.openstation.ime` скрывается из списка приложений (`L/StationAppsPolicy.kt:29`) и входит в каталог Маркета (`L/market/MarketRepository.kt:27`). Сам IME - отдельный проект `launcher/../ime`. Программного включения/переключения IME из лаунчера не найдено | - | - |

Нерабочий код: `L/YandexMusicServer.kt` (615 LOC, порт 18080, `YandexMusicServer.PORT` :22) - использований 0. Удалить.

## 4. Визуальные классы (на удаление)

Грубая оценка: 21 184 LOC визуала из 29 087 (73%); нефизуальные ~7 903 (27%), но часть "нефизуального" (StationAudioService, Market*) сама тянет визуал.

Корень `L/`:
- Activity (экраны): `MainActivity.kt` 6354, `MarketActivity.kt` 2048, `SetupWizardActivity.kt` 2267, `YandexMusicActivity.kt` 1884, `RemoteSetupActivity.kt` 309, `UpdateCompleteActivity.kt` 135, `OtaProgressActivity.kt` 105.
- Стекло/пространство/орб/заставка: `LiquidGlassKit.kt` 644, `SpatialUiKit.kt` 178 (включая `MotionPrefs`), `AliceOrbView.kt` 901 (из них `LiveOrbState` ~215 нужно спасти), `AliceOverlayManager.kt` 457, `SpatialScreensaverOverlay.kt` 1526, `VideoBackdropView.kt` 99, `AnimatedSpriteHelper.kt` 142, `SpriteIcons.kt` 101, `WeatherOverlayView.kt` 380, `YandexFonts.kt` 39.
- Виджеты/диалоги: `WizardVisualViews.kt` 886, `TimersScreen.kt` 656, `HomeEqWidgetController.kt` 504, `VolumeOverlayManager.kt` 499, `MiscRepairDialogHelper.kt` 422.
- Утилиты с Bitmap: `QrGenerator.kt` 285 (чистая генерация QR, можно оставить для OAuth/setup).
- `market/MarketUiKit.kt` 202, `market/MarketImageLoader.kt` 161.
- Сомнительные: `ScreensaverScenes.kt` 134 (форматирование текста заставки, 1 view-импорт), `VoiceAssistActivity.kt` 55 (прозрачный триггер, не визуал: POST /api/assistant/trigger и /api/wyoming/trigger :20,38).
- `SpatialGlassBackdropView`: класса нет (см. п.0).

Кто ссылается (по `grep -w`):
- `LiquidGlassKit` <- HomeEqWidgetController, RemoteSetupActivity, TimersScreen, SetupWizardActivity, MarketActivity, SpatialScreensaverOverlay, MainActivity, YandexMusicActivity.
- `SpatialUiKit` <- SpatialScreensaverOverlay, LiquidGlassKit, YandexMusicActivity, MainActivity. `MotionPrefs` <- SpatialUiKit, SpatialScreensaverOverlay.
- `AliceOrbView` <- UpdateCompleteActivity, AliceOverlayManager, SetupWizardActivity, MainActivity.
- `LiveOrbState` <- AliceOverlayManager, SpatialScreensaverOverlay, WizardVisualViews, StationAudioService, VoiceAssistActivity, TimersScreen, SetupWizardActivity, YandexMusicActivity, MainActivity. (Не-визуальные потребители: StationAudioService, VoiceAssistActivity - при удалении нужно заменить.)
- `AliceOrbFrames` <- StationAudioService (:216), AliceOrbView, MainActivity.
- `AliceOverlayManager` и `VolumeOverlayManager` <- только StationAudioService (:217-221).
- `SpatialScreensaverOverlay`, `WeatherOverlayView`, `HomeEqWidgetController`, `TimersScreen` <- только MainActivity.
- `AnimatedSpriteHelper` <- SpatialScreensaverOverlay, MainActivity. `SpriteIcons` <- 10 файлов. `VideoBackdropView`, `YandexFonts` <- SpatialScreensaverOverlay.
- `QrGenerator` <- YandexMusicActivity, SetupWizardActivity, MainActivity. `MiscRepairDialogHelper` <- SetupWizardActivity, MainActivity.
- Ресурсы: `res/raw/saver_earth.mp4`, `res/drawable-nodpi/*` (спрайты/wall/saver), `res/font/ys_*.ttf` - удалять вместе (подтверждение, что ничего другое не использует, не проверено).
- Обратные нити, которые сломаются при удалении UI: сервис вызывает `MainActivity.showWeatherOverlay/refreshAppsFromService/triggerStartupShow` (`L/StationAudioService.kt`, объявления `L/MainActivity.kt:83-103`); плеер открывает `YandexMusicActivity` (`L/YandexMusicPlayer.kt:1103`); сервис открывает `MarketActivity`, `YandexMusicActivity`, `RemoteSetupActivity` (:780-794, :591-598); `StationAudioService.setLauncherForegroundState` вызывается из MainActivity для overlay.

## 5. Эндпоинты демона, которые вызывает лаунчер

База: `http://127.0.0.1:8080` - НЕТ единой константы; строка продублирована (самая близкая к константе: `L/market/MarketInstaller.kt:24 DAEMON_BASE`). Для показа адреса пользователю: `L/SetupAddress.kt:14 webUrl(ip) = "http://$ip:8080"`, `L/MainActivity.kt:3250-3263` (`detectLocalIp`). Таймауты разные: 500-800 мс в сервисе/плеере, 2-3.5 с в других местах.

HTTP:
| Метод/путь | file:line |
|---|---|
| GET `/api/status` (поллинг состояния: прошивка, config, audio, assistant, OTA-мастер, таймеры/будильники) | `L/MainActivity.kt:3282`; `L/SetupWizardActivity.kt:1674`; `L/StationAudioService.kt:921`; `L/market/MarketInstaller.kt:36` (проверка живости демона) |
| GET `/api/capabilities` | `L/StationCapabilities.kt:77` |
| GET `/api/plugins` | `L/StationAudioService.kt:942` |
| GET `/api/weather?silent=1` | `L/SpatialScreensaverOverlay.kt:1008` |
| GET `/api/ota/status` | `L/OtaProgressActivity.kt:68`; `L/MainActivity.kt:3789` |
| GET/POST `/api/music/provider` | `L/YandexMusicActivity.kt:63,267-285` |
| GET `/spotify.html?tv=1` (WebView) | `L/YandexMusicActivity.kt:364` |
| GET `/api/misc/status` | `L/MiscRepairDialogHelper.kt:74` |
| POST `/api/music/state` (снимок плеера) | `L/YandexMusicPlayer.kt:1149` |
| POST `/api/screen/text` | `L/YandexMusicPlayer.kt:1163` |
| POST `/api/audio/volume_state` | `L/StationAudioService.kt:996` |
| POST `/api/audio/eq` | `L/MainActivity.kt:1364` |
| POST `/api/audio/route` | `L/MainActivity.kt:4025`; `L/SetupWizardActivity.kt:1044` |
| POST `/api/bluetooth/device_event`, `/api/bluetooth/adapter_state` | `L/StationAudioService.kt:184,912` |
| POST `/api/bluetooth/toggle` | `L/MainActivity.kt:4121` |
| POST `/api/config` (патчи: ассистент, LED, звук, пульт, виджеты и т.д.) | `L/MainActivity.kt:4009,4016,4044,4090,5245,5297,5321,5345,5434,5460,5485`; `L/SetupWizardActivity.kt:2229` |
| POST `/api/assistant/trigger` | `L/MainActivity.kt:3999`; `L/VoiceAssistActivity.kt:20` |
| POST `/api/assistant/stop` | `L/MainActivity.kt:3997`; `L/AliceOverlayManager.kt:169` |
| POST `/api/assistant/agent_mode`, `/api/assistant/test` | `L/SetupWizardActivity.kt:1509,1588` |
| POST `/api/assistant/update_announcement` | `L/UpdateCompleteActivity.kt:118` |
| POST `/api/wyoming/trigger` | `L/VoiceAssistActivity.kt:38` |
| POST `/api/ota/check`, `/api/ota/install` | `L/MainActivity.kt:3961,3967`; `L/SetupWizardActivity.kt:772,781` |
| POST `/api/setup/complete`, `/api/setup/dismiss_ota_wizard` | `L/SetupWizardActivity.kt:1638,288`; `L/UpdateCompleteActivity.kt:127` |
| POST `/api/system/dns`, `/api/system/startup_show` | `L/SetupWizardActivity.kt:1626,1222`; `L/MainActivity.kt:4217` |
| POST `/api/remote/cec` | `L/MainActivity.kt:4049`; `L/SetupWizardActivity.kt:1215` |
| POST `/api/remote/find` | `L/MainActivity.kt:1482` |
| POST `/api/apps/cache` (список приложений для ассистента) | `L/MainActivity.kt:2921,3358` |
| POST `/api/apps/install_path`, `/api/apps/uninstall` | `L/market/MarketInstaller.kt:273,310` |
| POST `/api/misc/flash`, `/api/misc/dismiss` | `L/MiscRepairDialogHelper.kt:367,409` |
| POST `/api/alarms`, `/api/alarms/stop`, `/api/alarms/snooze`, `/api/timers`, `/api/timers/cancel` | `L/TimersScreen.kt:465,336,339,555,372` (через колбэк `post` из `L/MainActivity.kt:5537-5541`, после чего `pollDaemonStatus`) |

WebSocket: в лаунчере сообщений WS нет (grep пуст). Push-канал демон->лаунчер - UDP.
UDP:
- Вход: лаунчер слушает `127.0.0.1:8086` (`L/StationAudioService.kt:447-474`), JSON с полем `cmd`. Обрабатываемые `cmd` (`handleUdpJson`, :476-690): `remote_voice_start/stop`, `eq`, `dsp`, `style_sync`, `weather_event`, `launch`, `launch_market`, `cec`, `volume_step`, `audio_route`, `volume_set`, `go_home`, `find_remote`, `pair_remote`, `forget_remote`, `setup_remote`, `refresh_apps`, `startup_show`, `bluetooth`, `launch_youtube`, `launch_music`, `play_my_wave`, `play_query`, `music_oauth`, `music_duck`, `music_action` (в т.ч. `SEEK_BY`), `assistant_event`, `voice_level`.
- Выход: спектр Visualizer -> `127.0.0.1:8087` (`L/StationAudioService.kt:1059-1081`); аудио пульта (ADPCM, маркеры `STS:start|stop|failure`, `END`, `ERR`) -> `127.0.0.1:8092` (`L/RemoteVoiceCapture.kt:43,63,100,114`).
- Порты 8086/8087/8092 тоже захардкожены (не найден общий источник; определение в демоне - не проверено, `daemon/` не читался).

Внешние: Яндекс.Музыка `https://api.music.yandex.net` (пути: `/account/about`, `/rotor/session/new`, `/rotor/session/{id}/tracks`, `/rotor/session/{id}/feedback/`, `/landing3/chart`, `/users/{uid}/likes/tracks`, `/users/{uid}/playlists/3`, `/tracks`, `/users/{uid}/dislikes/tracks/add`, `/tracks/{id}/download-info`; `L/YandexMusicApi.kt:261-718`). Маркет: удалённый каталог (`L/market/MarketRepository.kt:~319`, URL не проверен).

## 6. Потоки и жизненный цикл

Модель: никаких корутин (`kotlinx` отсутствует, grep `CoroutineScope|GlobalScope` пуст). Используются: `kotlin.concurrent.thread`, `Executors.*`, `HandlerThread`, `Handler(Looper.getMainLooper())`, `Choreographer` (визуал).

Потоки/пулы:
- `YandexMusicPlayer`: `worker = newSingleThreadExecutor` (:36), `netPool = newCachedThreadPool` (:37, неограниченный), `mainHandler` для тикера 1 с (:84,1125-1128) и отложенного освобождения MediaPlayer через 25 с паузы (:89-125). Общий `lock` + флаги; `playTokenGen: AtomicLong` для отмены устаревших загрузок (:70).
- `StationAudioService`: `thread LauncherUdpCmd` (:448, перезапуск при ошибке), `VisualizerSpectrum` (:1051, опрос каждые 45 мс), `VolumeStateSync` (:845, 15 с/2 с), `HandlerThread StationVolPush` (:227), ad-hoc `thread{}` для BT (:150,183,201), `handler` на main.
- `AesCtrProxyServer`: acceptExec + cached clientExec (:41-42).
- `BleRemoteManager`: main Handler (:66), `BleRemoteBuzzer` thread (:1001). `RemoteVoiceCapture`: HandlerThread + single executor (:21,33).
- UI: десятки `thread(isDaemon=true){...}` в MainActivity (:1847,3279,3787,4214,5537,5554,6337), SetupWizardActivity (:1584-2237 и др.), Market (`MarketBootstrap`, `MarketInstalledScan`, `inspectExecutor` x2), `MarketImageLoader` (fixedThreadPool 4), YandexMusicActivity (`providerWorker` + threads :1118,1149,1283), ExecutorService `homeCoverExecutor` (`L/MainActivity.kt:319-321`).

Блокирующее на главном потоке (найдено чтением кода):
- `MainActivity.loadAndRenderApps()` (:2803-2925): `queryIntentActivities`, `loadLabel`, `loadIcon` для всех приложений, вызывается из `onCreate` (:450), ресивера пакетов (:369), `onKeyDown`/реордера, сервиса через `runOnUiThread` (:93) - полностью на main. Плюс `extractAppAccentColor` (:2924-2955) рендерит каждый значок в 16x16 Bitmap на main.
- `YandexMusicActivity.kt:789-790` `BitmapFactory.decodeResource` на main (с inSampleSize=8). `SetupWizardActivity.kt:2101` аналогично (с inSampleSize). `L/LiquidGlassKit.kt:189-195` декод ресурса (поток вызова не проверен). `L/WizardVisualViews.kt:722-724` декод (поток не проверен).
- Hero-спрайт грузится в фоне (`L/MainActivity.kt:1847-1860`) - корректно.
- Сеть на main: не найдено (все HTTP в thread/executor), однако у `StationAudioService.onCreate` на main выполняются создание плеера/overlay/BLE/EQ (:215-251) до `startForeground`.
- `SharedPreferences.getInt` из `dispatchKeyEvent` path/`scheduleScreensaver` (`L/MainActivity.kt:145`) - чтение на main при каждом нажатии (мелко).

Wake locks / foreground:
- `MediaPlayer.setWakeMode(PARTIAL_WAKE_LOCK)` (`L/YandexMusicPlayer.kt:936`) - единственный долгий. Поле `StationAudioService.wakeLock` (:110) объявлено, не используется (grep: только объявление). `wakeScreen()` берёт `SCREEN_BRIGHT_WAKE_LOCK|ACQUIRE_CAUSES_WAKEUP` на 2.5 с (`:1017-1027`) для CEC wake.
- Foreground: `StationAudioService` со `START_STICKY` (:288), канал `openstation_hw_channel` IMPORTANCE_LOW, уведомление "ongoing" (:312-326), старт из `BootReceiver` (`L/BootReceiver.kt:13`) и из каждой Activity (`ensureStarted`: MarketActivity:97,106; YandexMusicActivity:168,191; SetupWizardActivity:199,231; RemoteSetupActivity:40). `foregroundServiceType=mediaPlayback` в манифесте (:118) на API 28 игнорируется (атрибут с API 29).
- WifiLock нет.

Аудиофокус: только в плеере (`L/YandexMusicPlayer.kt:278-335`): `AudioFocusRequest GAIN`, USAGE_MEDIA/CONTENT_TYPE_MUSIC, `setAcceptsDelayedFocusGain(true)`; LOSS -> pause; LOSS_TRANSIENT -> pause + авто-resume при GAIN; CAN_DUCK -> громкость x0.25. Дополнительно ассистент-дакинг `setDuck` через UDP `music_duck` -> x0.16 (:337-350). Нюанс: `requestFocusLocked()` не проверяет и игнорирует отказ - при исключении возвращает true (:326-328).

Медиаклавиши: 
- Системный путь: `MediaSession "OpenStationMusic"` с `FLAG_HANDLES_MEDIA_BUTTONS|TRANSPORT_CONTROLS`, callback на main handler (:208-229); активна пока не STOPPED (:261). MediaButtonReceiver/PendingIntent не задан (на API 21+ не обязателен, но для "перезапуска" после смерти процесса отсутствует).
- Внутри UI: только `YandexMusicActivity.dispatchKeyEvent` (:1707-1743) - PLAY_PAUSE/PLAY/PAUSE/NEXT/FF/PREV/REWIND/STOP; для режима Spotify - JS `window.spotifyTransport`. `MainActivity` медиаклавиши не обрабатывает (в списке KEYCODE_* для MainActivity нет MEDIA_*), они уходят в систему -> MediaSession. Громкость пультом приходит от демона по UDP `volume_step/volume_set` (:529-566), а не от KeyEvent. Overlay громкости рисует `VolumeOverlayManager` через `VOLUME_CHANGED_ACTION` (:232-234).
- Прогресс: плеер шлёт broadcast `ACTION_MUSIC_STATE` каждую секунду (:1134-1144), внутри пакета (`setPackage`); подписчики - MainActivity и YandexMusicActivity. При переносе в `:player`-процесс этот broadcast останется рабочим для кросс-процессного канала, но весь JSON снимка идёт через Intent extra (риск размера, не проверено).

Освобождение: MediaPlayer освобождается через 25 с паузы "чтобы остудить аудио HAL" (:89-125) - важная аппаратная особенность Amlogic, сохранить.

## 7. Тесты

`app/src/test/java/com/openstation/launcher/` - 15 файлов, 610 LOC, JUnit 4 только (`app/build.gradle.kts:74`), ~41 `@Test`. Instrumented-тестов (`androidTest`) нет (каталога нет). Моков нет, `isReturnDefaultValues=true`.
Покрытие: `AesCtrProxyServerTest` (3), `AssistantDisplayPolicyTest` (2), `AssistantPersonalitiesTest` (2), `DspEffectMapperTest` (3), `EqBandSelectionTest` (4), `HomePageOrderTest` (1), `LiquidGlassKitTest` (2; уйдёт), `MusicAuthFailureTest` (3), `RemoteIdentityTest` (5), `ScreensaverIdlePolicyTest` (2; уйдёт), `ScreensaverScenesTest` (3; уйдёт), `SetupAddressTest` (2), `StationAppsPolicyTest` (3), `TrackBatchLoaderTest` (3), `YandexMusicAudioQualityTest` (3).
Не покрыто: плеер/state machine, YandexMusicApi (парсинг), BleRemoteManager, UDP-протокол, HTTP-клиент демона, MarketInstaller, вся UI-логика. Результат прогона тестов - не проверено (Gradle не запускался).

## 8. D-pad / пульт

Диспетчеризация: ручная, монолитная, `MainActivity.dispatchKeyEvent` (`L/MainActivity.kt:578-878`, ~300 строк) + `onKeyDown` (:881). Порядок: сброс таймера заставки (:579) -> перехват заставкой (:580) -> HOME (:581-596) -> OK long-press 460 мс через `okLongPressRunnable` (:598-633) -> стек модалок по флагам `appInfoOpen/appContextOpen/homeCustomOpen/reorderingPkg/appsDrawerOpen` (:636-683) -> навигация по 3 страницам: BACK, CHANNEL_UP/DOWN, PAGE_UP/DOWN через `HomePageOrder` (:686-700) -> остальное в `super.dispatchKeyEvent` (стандартный поиск фокуса Android). Используются коды: BACK, DPAD_*, CENTER/ENTER, PAGE_UP/DOWN, CHANNEL_UP/DOWN, MENU, INFO, HOME.
Фокус: штатный Android focus search + принудительное управление: `requestFocus()` на конкретных View (`L/MainActivity.kt:2392-2411,5796-5812,6133,6297`), `syncLayerFocusability` (:6165) - динамическое включение/выключение focusable слоёв (костыль вместо focus-tree), `restoreFocusAfterInfo`, `findLastFocusableIn`. Состояния слоёв - десятки boolean-флагов в Activity (не state machine).
Другие экраны: `YandexMusicActivity.dispatchKeyEvent` (:1707) + `OnKeyListener` диалога (:1654-1694, MENU и др.); `MarketActivity.onKeyDown` (:118); `SetupWizardActivity.onKeyDown` (:265); `RemoteSetupActivity.onKeyDown` (:294); `WeatherOverlayView.dispatchKeyEvent` (:126); `TimersScreen` `OnKeyListener` (:592); заставка `SpatialScreensaverOverlay.handleKeyEvent` (:~960-975, пропускает громкость/медиа-клавиши).
Особенность: "BLE-пульт Yandex" - HID-пульт, события приходят как обычные KeyEvent; доп. жесты (single/double/long для кнопок Алисы/Play/Back) конфигурируются демоном (`remoteShort/remoteDouble/remoteLong...`, `L/MainActivity.kt:5492-5508`) - логика обработки на стороне демона, лаунчер только пишет конфиг. Что демон перехватывает на уровне evdev до лаунчера - не проверено.

## 9. Объём кода

Kotlin main: 29 087 LOC (50 файлов; `find ... -name '*.kt'` = 68 файлов вместе с 15 тестами и 3 прочими). Тесты: 610. Итого 29 697.
Визуал (подлежит удалению): ~21 184 LOC (73%). Невизуал: ~7 903 LOC (27%), в том числе:
- Реально переносимо почти как есть: AesCtrProxyServer 335, YandexMusicModels 275, YandexMusicApi 810 (B), BleRemoteManager 1189 (B), RemoteVoiceCapture 184, DspEffectEngine 254, политики ~400, StationCapabilities 125, YandexMusicPlayer 1181 (B).
- Требует переписывания: StationAudioService 1231 (распилить), демон-клиент (отсутствует), слой настроек.
- Удалить как мёртвое: YandexMusicServer 615.
Крупнейшие файлы: MainActivity 6354, SetupWizardActivity 2267, MarketActivity 2048, YandexMusicActivity 1884, SpatialScreensaverOverlay 1526.

## 10. Рекомендации для переписывания (следствия аудита)

1. Сначала выделить `DaemonClient` (HTTP + UDP-константы 8080/8086/8087/8092) и общий слой Prefs - иначе `:player` повторит 60 хардкодов.
2. `:player` процесс: забрать `YandexMusicPlayer` + `YandexMusicApi` + `AesCtrProxyServer` + `YandexMusicModels`. Развязать: Intent на `YandexMusicActivity` (:1103), Bitmap для MediaSession (оставить, это нужно MediaSession), жёсткий POST в демон (заменить на DaemonClient). Прогресс-broadcast заменить на MediaSession + bound/Messenger или оставить broadcast. Команды `ACTION_MUSIC_CMD` и UDP `play_*`/`music_*` из демона придётся маршрутизировать в новый процесс (сейчас UDP-сервер в StationAudioService) - решить, кто владеет портом 8086.
3. Распилить `StationAudioService`: (а) UDP-диспетчер, (б) EQ/DSP+Visualizer, (в) BT-события, (г) громкость, (д) BLE/голос. Убрать вызовы `MainActivity.*` и overlay-менеджеры.
4. `startForeground` вызывать первой строкой `onCreate` (API 28, 5 с).
5. `loadAndRenderApps` и `loadIcon` вынести с main-потока в новом UI.
6. Подписать release реальным keystore; починить/добавить `gradlew` и зафиксировать версию Gradle (совместимую с AGP 8.2.2 или обновить связку).
7. Убрать `requestFocusLocked` "true при исключении" (:326-328) или документировать намеренность.

## Не проверено
- Какой Gradle реально собирал APK; успешность `./gradlew test`.
- Содержимое демона (`daemon/`): соответствие портов 8086/8087/8092, формат WS (если есть у демона), то, что перехватывается до лаунчера.
- Использование HDMI_CEC permission, READ/WRITE_EXTERNAL_STORAGE, RECORD_AUDIO в коде.
- Потоки вызова `LiquidGlassKit.kt:189` и `WizardVisualViews.kt:722`.
- URL удалённого каталога Маркета.
- Размер release APK после R8/удаления ресурсов (оценка).
- Побочный эффект аудита: при неудачной первой команде grep мог остаться пустой файл `/tmp/x` (запись в /tmp вне рабочей директории по ошибке; содержимого нет). Файлов проекта не менялось.
