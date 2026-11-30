# Tasks: ТВ-лаунчер `launcher-next/` — L2…L5 и приёмка на Mi Box

> Plan: ./plan.md · Spec AC — `docs/specs/2026-11-30-tv-launcher-rewrite.md`; «Мозг» — `docs/specs/2026-12-01-brain-provider-layer.md` (AC-2xx) · Матрица: ./screen-state-matrix.md (ID строк — в поле `matrix`)
> Эталон вида — кадр Open Design `openstation-paper-signal` (поле `frame`; «ТВ NN · state» = кнопка состояния кадра). Пометка **[сверх спецификации]** — экран из Open Design без AC в спецификации лаунчера.
>
> Зависимости: T-18 → T-19 → {T-20, T-21} → T-22 → … → T-30 → T-31 → … → T-36 → T-37 → {T-38…T-50} → T-51 → T-52 → T-53 → T-54 → T-55 → T-56 → T-57 → T-58 (OD-9). Запуски LN1…LN26 — `plan.md` §Execution order.
>
> **Общий DoD каждой задачи с кодом** (дополняет DoD `launcher-l0-l1/tasks.md`):
> - `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk ANDROID_HOME=$HOME/Android/Sdk`; из `launcher-next/`: `./gradlew assembleDebug assembleRelease testDebugUnitTest lint` зелёные; `python3 tools/launcher_build/ci_checks.py` = 0 (с T-21 включает `check_matrix.py`);
> - unit-тест держателя состояния на каждое состояние строк матрицы задачи (`U:`); Compose UI-тест (`R:`, Robolectric, после OD-7) на каждую строку с `R:`; без OD-7 — строки помечаются «R: заменён» и закрываются `U:` + скриншотом каталога;
> - каждая строка матрицы задачи имеет запись каталога (`cat:`) или рецепт (`stub:`/`udp:`/`nav:`/`alias:`) и проходит `python3 tools/launcher_nav/matrix_run.py --dry-run --rows <ID…>`;
> - все строки — в `strings.xml` (русский), test tag = id записи каталога/экрана, `contentDescription` у интерактивных иконок, цвета/размеры только из `:design` (`check_ui_rules.py`); начальный фокус, Back, восстановление фокуса — по AC-109;
> - коммиты — только свои файлы (`git add <path>`), хуки не обходятся; Learnings — одной строкой в `docs/plans/launcher-l2-plus/progress.md` (создаётся в T-19);
> - `launcher/` не меняется; `docs/plans/launcher-l0-l1/progress.md` правится только владельцем плана L0–L1.

## Подготовка (после L1)

## T-19 — Compose UI-тесты на JVM и общие фейки (инфраструктура AC-106/AC-109; OD-7)
- after: T-18; OD-7 одобрен (иначе — только фейки и шаблон теста держателя)
- frame: ТВ 01, 05, 07, 08, 09, 10, 11 (ретро-тесты экранов L1)
- files: `launcher-next/gradle/libs.versions.toml` (robolectric 4.18.1, `ui-test-junit4`, `ui-test-manifest` из BOM), `launcher-next/{app,design}/build.gradle.kts` (`testOptions.unitTests.isIncludeAndroidResources = true`), `launcher-next/app/src/test/java/com/openstation/launcher/app/testing/{FakeDaemonClient,FakeClock,FakeStationStateSource,ComposeTvRule,DpadKeys}.kt`, `.../app/{home/HomeScreenUiTest,apps/AppsScreenUiTest,apps/AppMenuUiTest,screensaver/ScreensaverUiTest}.kt`, `.../design/dialog/ConfirmDialogUiTest.kt`, `.../design/StatePatternsUiTest.kt`, `docs/plans/launcher-l2-plus/progress.md` (new)
- acceptance:
  - THE SYSTEM SHALL сначала выполнить спайк: Robolectric 4.18.1 + `compileSdk 37.1` + `targetSdk 28` + AGP 9.5.1 запускает `createComposeRule` с `@Config(sdk = [28])`, `onNodeWithTag`, `performKeyInput { pressKey(Key.DirectionRight) }`, `mainClock.advanceTimeBy`; результат и API (через `ksrc`) — в `progress.md`
  - AND `FakeDaemonClient` реализует интерфейс клиента: сценарий ответа на метод (успех, `DaemonError.*`, задержка), журнал вызовов с телами; `FakeStationStateSource` — ручная подача `StationState`
  - AND `ComposeTvRule`: тема Paper × Signal, кадр 1920×1080, хелперы `pressDpad`, `longPressOk(460 мс)`, `holdOk(1500 мс)`, `assertFocused(tag)`
  - AND UI-тесты L1 покрывают строки матрицы H-01…H-14, A-01…A-11, D-01…D-06, P-01…P-04, S-01…S-10 с пометкой `R:`
- tests: перечисленные `*UiTest`; `FakeDaemonClientTest`
- matrix: H-*, A-*, D-*, P-*, S-* (столбец «Автотест»)
- check: `:app:testDebugUnitTest :design:testDebugUnitTest`; три прогона подряд стабильны

## T-20 — Заглушка демона: пресеты состояний, отказы, синтетические маршруты, UDP-сценарии
- after: T-19 (можно параллельно, только `tools/`)
- files: `tools/launcher_perf/daemon_stub.py`, `tools/launcher_perf/presets/*.json` (new), `tools/launcher_perf/fixtures/synthetic/*.json` (new), `tools/launcher_perf/scenarios/udp/*.json` (new), `tools/launcher_perf/tests/{test_daemon_stub_presets,test_daemon_stub_faults}.py` (new), `tools/launcher_perf/README.md`
- acceptance:
  - THE SYSTEM SHALL принимать `--preset <name>` (несколько — слияние слева направо): пресет задаёт `--set`-патчи ответов, отказы и синтетические маршруты
  - AND отказы по маршруту: `{"route": "post_config", "status": 500}`, `{"delay_ms": 30000}` (держит загрузку), `{"drop": true}` (обрыв), коды платформы 401/403/409 `confirmation_busy`/428 (`confirmId`, `operation`)/429 (`retryAfterSec`) — тела как в `DaemonError` T-7
  - AND синтетические маршруты, отсутствующие в `daemon/tests/contract/baseline/`: `GET/POST misc/backup`, `GET misc/status` с `chip`, `detectedRevision`, `backupExported`, `backupSha256`; `GET /api/v1/audio/voices`, `POST /api/v1/audio/voice[/preview]`; `/api/v1/brain/*` (по §API спецификации «Мозга»: providers, profiles, models, tools, critical, usage, check); `GET clients` + revoke; `GET /api/ota/status` по фазам (check/available/download N %/dlerr/install/done/`INSTALL_FAILED_UPDATE_INCOMPATIBLE`); `/api/status` со звонящим будильником/таймером, `miscRepair.showPopup`, `audio.micMuted`, без погоды, `setupCompleted=false`; провайдеры музыки и приёмники (Spotify/AirPlay/Bluetooth: ждёт/играет)
  - AND `--log-requests <file>` пишет метод, путь и тело каждого запроса (JSON-строки); `POST /__stub/preset {"name": …}` меняет пресет без перезапуска; `GET /__stub/requests` отдаёт журнал
  - AND пресеты — по одному на рецепт матрицы (`stub:<name>` из `screen-state-matrix.md`); `ready` — базовый «станция настроена, всё работает»; `off` — не пресет, а остановленная заглушка
  - AND UDP-сценарии на каждую `udp:<name>` матрицы (ассистент listen/think/speak/error/idle, `weather_event`, текстовый результат, `volume_set`, микрофон, Bluetooth, `pair_remote`, `setup_remote`, `launch`, `launch_music`, `refresh_apps`, `go_home`)
  - AND слушает только `127.0.0.1`; секретов в фикстурах нет
- tests: `test_daemon_stub_presets.py` (каждый пресет грузится, каждый `stub:` матрицы существует), `test_daemon_stub_faults.py` (код, задержка, обрыв, журнал, смена пресета)
- check: `python3 -m unittest discover -s tools/launcher_perf/tests -t .`; `daemon_stub.py --self-test`

## T-21 — Доступ к состояниям на Mi Box, исполнитель матрицы, проверка матрицы
- after: T-19; параллельно с T-20; Mi Box свободен
- files: `tools/launcher_nav/{matrix_run,check_matrix,device}.py` (new), `tools/launcher_nav/tests/{test_matrix_parse,test_matrix_run_dry}.py` (new), `tools/launcher_nav/routes.json` (дополнение), `launcher-next/app/src/debug/AndroidManifest.xml` (только если выбран запасной путь), `tools/launcher_build/{ci_checks,check_manifest}.py`, `docs/plans/launcher-l2-plus/device-access.md` (new)
- acceptance:
  - THE SYSTEM SHALL эмпирически на Mi Box (`192.168.1.141:5555`, по чек-листу OD-4) проверить и записать в `device-access.md`: (1) открытие записи каталога без root — `adb shell run-as com.openstation.launcher am start -n …/.catalog.CatalogActivity --es entry <id>`; (2) запасной путь — debug-only `CatalogLaunchActivity` `exported=true` с `android:permission` `signature` (вызов из `adb shell` невозможен → тогда третий путь: скрытая комбинация клавиш debug-сборки, открывающая каталог по id из `/sdcard/Download/openstation-acceptance/entry.txt`); (3) явный HOME-intent `am start -a MAIN -c HOME -n …/.MainActivity` доходит до `onNewIntent` без смены HOME; (4) `appops set … SYSTEM_ALERT_WINDOW allow` и откат; (5) скриншот `adb exec-out screencap -p` и `uiautomator dump` (повтор при null root во время анимации); (6) время одной клавиши
  - AND release-манифест не меняется: `check_manifest.py` подтверждает, что любые debug-точки входа отсутствуют в release
  - AND `check_matrix.py` разбирает `screen-state-matrix.md`: ID уникальны; столбцы заполнены; каждый кадр ТВ 01–48 из Open Design (список в скрипте, сверка с `OS.TV.list` при наличии локального проекта) встречается хотя бы в одной строке; каждый `stub:`/`udp:` существует (T-20); каждый `nav:` есть в `routes.json`; режим `--strict` (T-57) — каждый `R:`/`U:` класс существует в `launcher-next/**/src/test`
  - AND `matrix_run.py --serial S --rows ID…|--all [--resume]`: поднимает заглушку с пресетом (смена через `/__stub/preset`), `adb reverse tcp:8080 tcp:<port>`, UDP через `--udp-mode adb`, запускает `MainActivity`/алиас/каталог, жмёт клавиши, ждёт test tag (`uiautomator dump`, таймаут 10 с), снимает `swarm-report/launcher-mibox/<ID>.png`, пишет строку в `swarm-report/launcher-mibox/results.md` (ID, PASS/FAIL, tag, файл, заметка); `--dry-run` только проверяет рецепты
- tests: `test_matrix_parse.py` (таблица на фикстуре), `test_matrix_run_dry.py` (команды adb строятся верно на фейковом `device.py`)
- check: Python-тесты; `check_matrix.py` = 0; заход на Mi Box завершён удалением пакета и сверкой списка пакетов

## L2 — плеер

## T-22 — Спайк плеера и решение по Spotify (до переноса кода; AC-114…AC-118)
- after: T-21
- files: scratch (`$SCRATCH/player-spike/`, не коммитится), `docs/plans/launcher-l2-plus/player-spike.md` (new)
- acceptance:
  - THE SYSTEM SHALL проверить на Mi Box (и записать: работает/нет, ограничения): служба в процессе `:player` с системной `MediaSession`; медиаклавиши (`input keyevent 85/126/127`) доходят до сессии; `MediaBrowser` из процесса UI; `Equalizer(0, 0)` и `Visualizer(0)` из `:player` (без root на Android 9 — разрешения `MODIFY_AUDIO_SETTINGS`/`RECORD_AUDIO`); `setMediaButtonReceiver` перезапускает службу после `kill`
  - AND вход в Яндекс: запрос кода устройства с текущим `client_id` (только запрос кода, без входа — ASSUMPTION в `plan.md`), цепочка редиректов страницы входа в WebView — список доменов для AC-118
  - AND Open Question Spotify: изучить Spotify-API демона (`daemon/src/api/legacy/music*`), рекомендация «карточка статуса» или WebView — в `player-spike.md`; при WebView — стоп, вопрос владельцу (меняет AC-143)
- check: `player-spike.md` с вердиктами; пакет удалён с Mi Box

## T-23 — `PlayerService` в `:player`, старт, граф по процессу, снимок (AC-114, AC-116)
- after: T-22
- files: `launcher-next/player/src/main/java/com/openstation/launcher/player/{PlayerService,PlayerSnapshot,SnapshotStore,PlayerNotification}.kt`, `launcher-next/app/src/main/java/.../app/{LauncherApp,ProcessGraph,BootReceiver}.kt`, манифесты `:player` и `:app`, тесты `{ProcessGraphTest,SnapshotStoreTest,BootReceiverTest}.kt`
- acceptance:
  - THE SYSTEM SHALL объявить `PlayerService` с `android:process=":player"`; `startForeground` — первая операция `onCreate` обеих служб (`PlayerService`, `StationAudioService`), тяжёлая инициализация — после, вне главного потока; метки лога для замера ≤ 1 с
  - AND `LauncherApp.onCreate` по имени процесса выбирает граф: UI — контейнер, Coil, шрифты; `:player` — ничего (`ProcessGraphTest`)
  - AND `BootReceiver` запускает обе службы (тест на `intent.action`)
  - AND снимок (трек, позиция, очередь) сохраняется в prefs `:player`; после `kill` — восстановление в паузе, без автозапуска (`SnapshotStoreTest`)
- matrix: F-01, F-03
- check: DoD; на Mi Box (по желанию) `ps -A | grep :player`

## T-24 — Перенос логики Яндекс Музыки и `ym_mod` (AC-115, AC-105 часть)
- after: T-23
- files: `launcher-next/player/src/main/java/.../player/yandex/{YandexMusicPlayer,YandexMusicApi,YandexMusicModels,TrackBatchLoader,MusicAuthFailure}.kt` (копии из `launcher/` с адаптацией), `.../player/{AudioFocusController,ReleaseOnPauseTimer,DaemonReporter,YmTokenStore,PlayerPrefsMigration}.kt`, перенесённые тесты `{MusicAuthFailureTest,TrackBatchLoaderTest}.kt`, новые `{ReleaseOnPauseTimerTest,AudioFocusControllerTest,YmTokenStoreTest,PlayerPrefsMigrationTest}.kt`
- acceptance:
  - THE SYSTEM SHALL сохранить с комментариями в коде: освобождение `MediaPlayer` через 25 с паузы (Amlogic HAL), аудиофокус (duck ×0,25, ассистент ×0,16), wake mode, `POST /api/music/state` (не чаще раза в 3 с) и `/api/screen/text` — своим `DaemonClient` процесса `:player`
  - AND токен — только в приватных prefs `ym_mod` процесса `:player`; не логируется, не идёт в Intent; перенос `ym_mod` и EQ/DSP из файлов `legacy` (карта T-8, владелец `:player`) — один раз
  - AND потоки сети и изображений — `THREAD_PRIORITY_BACKGROUND`; `AesCtrProxyServer` — `THREAD_PRIORITY_AUDIO`, отказ — в лог (AC-119 часть)
  - AND перенесённые тесты зелёные
- check: DoD; security-expert (Opus) по токену — BLOCK/MAJOR исправлены

## T-25 — Контракт MediaSession и дерево обзора (AC-115)
- after: T-24
- files: `.../player/session/{SessionCallback,UidGuard,BrowseTree,MetadataMapper,PlaybackStateMapper,ArtworkScaler}.kt`, `launcher-next/player-api/.../PlayerContract.kt` (действия, extras входа), тесты `{UidGuardTest,BrowseTreeTest,MetadataMapperTest,PlaybackStateMapperTest,ArtworkScalerTest,CommandMappingTest}.kt`
- acceptance:
  - THE SYSTEM SHALL принимать транспорт (play, pause, next, prev, seek, stop) от любого контроллера
  - AND пользовательские действия («Моя волна», лайк, дизлайк, поиск, список, установка/сброс токена) и `onGetRoot` — только свой uid (`getCurrentControllerInfo().uid`); чужой — отказ (тесты на отказ)
  - AND дерево: «Моя волна», «Коллекция», «Чарт»; поиск — `MediaBrowser.search`
  - AND `PlaybackState` + `MediaMetadata`; обложка — URI и bitmap ≤ 320 px; состояние входа («вошёл»/«не вошёл»/«вход истёк») — extras `PlaybackState`; `ACTION_MUSIC_STATE` не рассылается
- check: DoD; security-expert (Opus) по uid — BLOCK/MAJOR исправлены

## T-26 — EQ, DSP, спектр в `:player`; приоритеты потоков (AC-117, AC-119)
- after: T-25
- files: `.../player/fx/{DspEffectEngine,EqBandSelection,FxStateStore,SpectrumSender}.kt` (копии + адаптация), перенесённые `{DspEffectMapperTest,EqBandSelectionTest}.kt`, `FxStateStoreTest.kt`, `tools/launcher_perf/check_thread_nice.py` + тест (new)
- acceptance:
  - THE SYSTEM SHALL применять EQ/DSP и `Visualizer` (спектр → UDP 8087) в `:player`; команды `eq`/`dsp` — явным Intent службы, который запускает `:player`, если не запущен
  - AND последнее состояние EQ/DSP — prefs `:player`, применяется при каждом старте (`FxStateStoreTest`)
  - AND `check_thread_nice.py` по `ps -T` проверяет nice ≥ 10 для потоков каталога и изображений (запуск — T-56)
- check: DoD

## T-27 — `PlayerConnection` в UI, «Сейчас играет» и «Плеер перезапускается» (AC-114 UI, AC-110 карточка)
- after: T-26
- frame: ТВ 01 · «Готов · играет», «Готов · ничего не играет»; «Плеер перезапускается» — нет макета (баннер по образцу «Нет связи» ТВ 01)
- files: `launcher-next/app/src/main/java/.../app/player/{PlayerConnection,NowPlaying,PlayerCommandsImpl}.kt`, `home/{NowPlayingSource,NowPlayingCard}.kt` (замена заглушки L1), `home/PlayerRestartBanner.kt`, тесты `{PlayerConnectionTest,NowPlayingMapperTest}.kt`, `HomeScreenUiTest` (дополнение), записи каталога `home-playing`, `home-player-restarting`
- acceptance:
  - THE SYSTEM SHALL подключаться к `:player` через `MediaBrowser`, отдавать `StateFlow<NowPlaying>`; переподключение после смерти `:player` без перезапуска лаунчера; на время — «Плеер перезапускается»
  - AND перезапущенный UI за ≤ 2 с показывает текущий трек и позицию (тест на фейковом `MediaController`)
  - AND «Моя волна» на главном → действие сессии; управление на карточке — транспорт
- matrix: H-01, H-02, M-13, F-02, F-03
- check: DoD

## T-28 — Экран музыки (AC-118)
- after: T-27
- frame: ТВ 04 · «Яндекс Музыка», «Spotify», «AirPlay», «Bluetooth»; списки — ТВ 11
- files: `.../app/music/{MusicScreen,MusicState,MusicStateHolder,SourceTabs,YandexSection,SourceStatusCard,MusicSearch}.kt`, `libs.versions.toml`/`app/build.gradle.kts` (Coil 3.6.3 с собственным `Fetcher` на `HttpURLConnection`, если ещё не подключён) + `.../app/image/{SafeHttpsFetcher,DaemonImageFetcher}.kt`, тесты `{MusicStateHolderTest,SafeHttpsFetcherTest}.kt`, `MusicScreenUiTest.kt`, каталог `music-*`
- acceptance:
  - THE SYSTEM SHALL показывать вкладки «Яндекс Музыка», «Spotify», «AirPlay», «Bluetooth»; OK — `POST /api/music/provider`
  - AND Яндекс: «Сейчас играет», «Моя волна», «Поиск» (системная экранная клавиатура), «Коллекция»; «Вход истёк» — карточка «Войти»; не вошёл — карточка входа
  - AND прочие источники — карточка «Ждёт подключения» или «Играет» с данными демона (решение по Spotify — T-22)
  - AND списки: скелетон, пусто, ошибка с «Повторить»
  - AND `SafeHttpsFetcher`: только HTTPS, редиректы только на HTTPS, loopback/частные сети отклоняются, ≤ 5 МБ, таймаут 5 с, размер запроса = размер элемента, кэш в памяти ≤ 32 МБ (тесты)
- matrix: M-01…M-12
- check: DoD; `walk.py` маршрут «музыка»

## T-29 — Вход в Яндекс Музыку (AC-118)
- after: T-28
- frame: ТВ 32 · «Код устройства», «Код истёк», «Страница: загрузка», «Страница: нет сети», «Вход истёк»
- files: `.../app/music/login/{LoginScreen,LoginState,LoginStateHolder,DeviceCodeFlow,LoginWebView,LoginUrlPolicy}.kt`, тесты `{LoginStateHolderTest,LoginUrlPolicyTest,DeviceCodeFlowTest}.kt`, `LoginScreenUiTest.kt`, каталог `login-*`
- acceptance:
  - THE SYSTEM SHALL показывать код устройства и адрес (основной путь, если T-22 подтвердил), истечение кода с новым кодом; запасной — WebView; третий — токен от демона (`music_oauth`)
  - AND WebView: только HTTPS; домены `yandex.ru`, `yandex.com`, `yandex.net` и поддомены (+ список T-22); прочее блокируется; файлы выкл.; JS-интерфейсов нет; адрес с токеном не загружается и не логируется; после входа cookies и история очищаются; Back — назад по истории, на первой странице закрывает
  - AND состояния: загрузка, нет сети с «Повторить»; токен передаётся в `:player` только командой сессии
- matrix: L-01…L-07
- check: DoD; security-expert (Opus) по WebView — BLOCK/MAJOR исправлены

## T-30 — Gate L2 (AC-114…AC-119)
- after: T-29
- files: `docs/plans/launcher-l2-plus/progress.md`, `docs/plans/tv-launcher-rewrite/shots/l2/`
- acceptance:
  - THE SYSTEM SHALL пройти `/finalize` по диффу L2 и acceptance (`test-runner`)
  - AND `shots.py --phase l2` — все записи каталога L2; ux-expert (одно ревью) против ТВ 04 и ТВ 32 — BLOCK/MAJOR исправлены
  - AND `matrix_run.py --dry-run --rows M-* L-* F-01..F-04` = 0
- check: отметки в `progress.md`

## L3 — ассистент и оверлеи

## T-31 — `StationAudioService`: UDP 8086, пульт, громкость, HDMI, CEC (AC-124)
- after: T-30
- files: `.../app/station/{StationAudioService,UdpDispatcher,CommandHandlers,LaunchPolicy,VolumeSync,HdmiAudioParams,CecWake,BluetoothEvents}.kt`, `.../app/station/remote/{BleRemoteManager,RemoteVoiceCapture,RemoteIdentity}.kt` (копии), тесты `{UdpDispatcherTableTest,LaunchPolicyTest,VolumeSyncTest}.kt`, `tools/launcher_nav/check_udp_listener.py` (new)
- acceptance:
  - THE SYSTEM SHALL сопоставить каждую UDP-команду контракта обработчику или статусу «убрана/отложена» в `parity.md` (табличный тест по `daemon-contract.md`)
  - AND слушатель — только `127.0.0.1:8086` (`check_udp_listener.py` по `ss -lun`/`/proc/net/udp`)
  - AND `launch` — только `getLaunchIntentForPackage`; компоненты и extras из команды не используются; `ACTION_MUSIC_CMD`, `ACTION_SET_EQ` пересылаются в `:player`; события — через поток состояния процесса, служба не обращается к Activity
  - AND скрытые API Bluetooth через reflection — с комментариями; `UdpEventReceiver` подключён к `StationStateSource`
  - AND открытый риск MAJOR-2 (T-7: UDP без аутентификации) — записан в `progress.md` как зависимость M2a
- matrix: F-05…F-10, R-05
- check: DoD; security-expert (Opus) — BLOCK/MAJOR исправлены

## T-32 — `OverlayService` и оверлей ассистента (AC-120)
- after: T-31
- frame: ТВ 02 · «Слушаю», «Думаю», «Говорю», «Ошибка»; ТВ 27 (поверх приложения) — те же; ТВ 01 · «Алиса слушает»
- files: `.../app/overlay/{OverlayService,OverlayWindow,OverlayLifecycleOwner,AssistantPanel,DotRing,AssistantPanelState,AssistantPanelController}.kt`, `.../app/VoiceAssistActivity.kt` (переключение), тесты `{AssistantPanelControllerTest,DotRingGeometryTest}.kt`, `AssistantPanelUiTest.kt`, каталог `overlay-assistant-*`
- acceptance:
  - THE SYSTEM SHALL сначала выполнить спайк: окно `TYPE_APPLICATION_OVERLAY` + `ComposeView` + собственные владельцы жизненного цикла без новых прямых зависимостей (проверка `:app:dependencies`); время до первого кадра — в `progress.md`
  - AND окно не фокусируемое; геометрия §4 (y 726…1026, кольцо 220 fpx из 24 точек одним `Canvas`, анимация читается в фазе отрисовки)
  - AND состояния по `StationStateSource`: скрыт, «Слушаю», «Думаю», «Говорю», «Ошибка»; скрытие через 3 с после покоя, «Ошибка» — 6 с, 30 с без событий — скрыть с логом (тесты на фейковых часах)
  - AND `VoiceAssistActivity`: в активном состоянии — `POST /api/assistant/stop`, в покое — вызов; на экране лаунчера то же делает Back
  - AND появление/скрытие — сдвиг 40 fpx + прозрачность 200 мс; текст — реплика и ответ, три строки, построчная прокрутка; затемнение 0,72 только над лаунчером
- matrix: H-03, O-01…O-12
- check: DoD; performance-expert (одно ревью: кольцо, рекомпозиции)

## T-33 — Карточка результата, OSD и уведомления (AC-121, AC-122)
- after: T-32
- frame: ТВ 28 · «Погода», «Текстовая»; ТВ 29 · «Громкость», «Микрофон выключен», «Очередь уведомлений», «Просит подтверждение»
- files: `.../app/overlay/{ResultCard,ResultCardController,Osd,VolumeIndicator,NotificationQueue,LayerPriority}.kt`, тесты `{ResultCardControllerTest,NotificationQueueTest,LayerPriorityTest}.kt`, `OverlayCardsUiTest.kt`, каталог `overlay-card-*`, `overlay-osd-*`
- acceptance:
  - THE SYSTEM SHALL показывать карточку погоды на событие погоды, иначе текстовую; закрытие через 8 с, при следующем состоянии или кнопкой ассистента
  - AND громкость и «Микрофон выключен» скрываются через 1,5 с; уведомления по одному, очередь ≤ 3, по 3 с; приоритет: звонок > ассистент > подтверждение на станции (платформенный AC-30, состояния ADB AC-128) > уведомления; громкость — всегда справа сверху
- matrix: O-13…O-18
- check: DoD

## T-34 — Звонок будильника и таймера; нет разрешения на оверлей (AC-146, AC-123)
- after: T-33
- frame: ТВ 30 · «Будильник», «Таймер»; ТВ 25 · «Нет разрешения на оверлей»
- files: `.../app/overlay/{AlarmRingPanel,AlarmRingController,OverlayPermission,InAppOverlayHost}.kt`, тесты `{AlarmRingControllerTest,OverlayFallbackTest}.kt`, `AlarmRingUiTest.kt`, каталог `overlay-alarm-*`, `overlay-noperm-*`
- acceptance:
  - THE SYSTEM SHALL показывать фокусируемую панель поверх любого приложения: «Стоп» (фокус) → `POST /api/alarms/stop`, «Отложить» → `POST /api/alarms/snooze`; Back = «Стоп»; закрытие при остановке физической кнопкой (по `StationStateSource`)
  - AND без разрешения оверлея ассистент, OSD и звонок рисуются внутри лаунчера (`InAppOverlayHost`); падений нет; строка-предупреждение в «Система» — данные для T-41
- matrix: O-19…O-24
- check: DoD

## T-35 — Запрос подтверждения на ТВ [сверх спецификации] (brain AC-234; платформенный AC-30)
- after: T-34
- frame: ТВ 48 · «Ожидание», «Очередь», «Время вышло», «Уже подтверждено»
- files: `.../app/overlay/{ConfirmRequestPanel,ConfirmRequestState}.kt`, `ConfirmRequestStateTest.kt`, `ConfirmRequestUiTest.kt`, каталог `confirm-request-*`
- acceptance:
  - THE SYSTEM SHALL показывать `summary` запроса, обратный отсчёт 30 с, очередь (показан один), «Время вышло», «Уже подтверждено» на фейковых событиях; источник событий — интерфейс в `:app` без реализации в `:daemon` до M2a (как AC-131)
  - AND слой — в приоритете OSD «подтверждение на станции» (T-33)
- matrix: O-25…O-28
- check: DoD

## T-36 — Gate L3
- after: T-35
- files: `progress.md`, `docs/plans/tv-launcher-rewrite/shots/l3/`
- acceptance:
  - THE SYSTEM SHALL пройти `/finalize` по L3 и acceptance (`test-runner`); `shots.py --phase l3`; ux-expert против ТВ 02, 27–30, 48 — BLOCK/MAJOR исправлены; `matrix_run.py --dry-run --rows O-* F-*` = 0
- check: отметки в `progress.md`

## L4a — настройки, обновление, таймеры, пульт, ремонт, ассистент

## T-37 — Шаблон настроек; «Интерфейс», «Телевизор» (AC-125 каркас)
- after: T-36
- frame: ТВ 20 · «Signal включён», «Signal выключен»; ТВ 17; шаблон «рейка 360 + содержимое» — все кадры ТВ 12–25
- files: `.../app/settings/{SettingsScreen,SettingsRail,SettingsSection,SettingsRow,ConfigWriter,CapabilitiesSource,SystemScreenLauncher}.kt`, `.../app/settings/sections/{InterfaceSection,TvSection}.kt`, тесты `{ConfigWriterTest,SettingsNavTest,InterfaceSectionTest,TvSectionTest}.kt`, `SettingsShellUiTest.kt`, каталог `settings-*`
- acceptance:
  - THE SYSTEM SHALL показывать разделы в порядке ТВ 12–25: «Ассистент», «Звук», «Подсветка и экран», «Пульт и кнопки», «Телевизор», «Заставка и обои», «Интерфейс», «Сеть», «Интеграции», «Приложения», «Безопасность», «Система» (разделы без реализации — заглушка «Появится позже» до своей задачи)
  - AND значения — из `StationStateSource` и `/api/capabilities`; запись `POST /api/config` — интерфейс сразу, откат с сообщением при ошибке (тест); подтверждение через `ConfirmGate`, если ключ в `ConfirmDialogPolicy`
  - AND возврат из системного экрана Android — в тот же раздел и строку; демон недоступен — паттерн ТВ 11 «Нет связи со станцией» + «Повторить»
  - AND «Интерфейс»: «Signal · точечные цифры»; «Телевизор»: HDMI-CEC (`POST /api/remote/cec`, ключи из `daemon-contract.md`)
  - AND открыт с главного (быстрый доступ «Настройки»)
- matrix: ST-01…ST-07
- check: DoD

## T-38 — «Звук», «Голос станции», свой пресет эквалайзера (AC-125 «Звук»)
- after: T-37
- frame: ТВ 13 · «Голос станции: есть пакеты», «Один голос: пункт скрыт»; ТВ 14
- files: `.../settings/sections/{SoundSection,VoicePicker,EqPresetList,EqPresetEditor,EqPresetStore}.kt`, тесты `{SoundSectionTest,VoicePickerTest,EqPresetStoreTest}.kt`, `SoundSectionUiTest.kt`, `EqPresetEditorUiTest.kt`
- acceptance:
  - THE SYSTEM SHALL показывать выход звука (`POST /api/audio/route`), пресеты EQ (встроенные и свои), громкость, «Микрофон: включён/выключен» (`audio.micMuted`)
  - AND «Голос станции»: `GET /api/v1/audio/voices`; пункт только при > 1 `complete:true`; выбор — `POST /api/v1/audio/voice`; «Прослушать» — `preview` без смены; `422 voice_unavailable` — откат с сообщением (тесты из AC-125 дословно)
  - AND свой пресет: ползунки полос, имя (экранная клавиатура), сохранить, выбрать наравне со встроенными, удалить (встроенные не удаляются); значения — через `audio/eq` демона; переживает перезапуск (тест)
- matrix: ST-08…ST-13
- check: DoD

## T-39 — «Подсветка и экран», «Пульт и кнопки», время двойного нажатия (AC-125, AC-131)
- after: T-37
- frame: ТВ 15 · «Кольцо и цвет», «LED-экран и таймер»; ТВ 16 · «Раздел», «Диалог «Забыть пульт»»; ТВ 37 · «Настройка», «Проверка» [сверх спецификации: каталог AC-131]
- files: `.../settings/sections/{LightSection,RemoteSection,DoubleTapScreen}.kt`, тесты `{LightSectionTest,RemoteSectionTest,DoubleTapStateTest}.kt`, `{LightSectionUiTest,RemoteSectionUiTest,DoubleTapUiTest}.kt`
- acceptance:
  - THE SYSTEM SHALL «Подсветка и экран»: режим кольца и цвет, LED-матрица и таймер (ключи из `daemon-contract.md`/`capabilities`)
  - AND «Пульт и кнопки»: сопряжение (→ T-44), «Найти пульт» (`POST /api/remote/find`), «Забыть пульт» (обычный диалог AC-145), жесты кнопок, управление вслепую, время двойного нажатия
  - AND ТВ 37 — экран на фейковых данных (функционал M2b); вход из «Пульт и кнопки»
- matrix: ST-14…ST-19
- check: DoD

## T-40 — «Заставка и обои», «Сеть», «Интеграции», «Приложения» (AC-125, AC-112 настройки)
- after: T-37
- frame: ТВ 18; ТВ 19; ТВ 21 · «Раздел», «Идёт поиск пары»; ТВ 22 · «Wyoming выключен», «Wyoming включён»; ТВ 23 · «Есть скрытые», «Скрытых нет», «Загрузка», «Ошибка»
- files: `.../settings/sections/{SaverSection,WallpapersSection,StorageImport,NetworkSection,IntegrationsSection,HiddenAppsSection}.kt`, тесты `{SaverSectionTest,StorageImportTest,NetworkSectionTest,IntegrationsSectionTest,HiddenAppsSectionTest}.kt`, `*UiTest` на каждый раздел
- acceptance:
  - THE SYSTEM SHALL «Заставка и обои»: таймер, «Показать сейчас», стиль и положение часов, слои, ночное затемнение, слайд-шоу; «Импорт с накопителя» — копирование изображений со съёмного накопителя в каталог обоев с ограничениями AC-112 (тест на временном каталоге); накопителя нет — «Накопитель не подключён» (нет макета)
  - AND «Сеть»: системные Wi-Fi и Bluetooth, DNS (`POST /api/system/dns`, `local_admin` — диалог T-13), Bluetooth-колонка: вкл. и поиск пары (`POST /api/bluetooth/toggle`) с обратным отсчётом
  - AND «Интеграции»: MQTT, Home Assistant, Wyoming (`mqtt.*`, `homeAssistant.*`, `wyoming.enabled`), ввод экранной клавиатурой
  - AND «Приложения»: скрытые приложения с возвратом; загрузка/пусто/ошибка
- matrix: ST-20…ST-32
- check: DoD

## T-41 — «Безопасность», «Подключённые устройства», «Система» с ADB step-up (AC-125, AC-128 ADB, AC-123 строка, AC-131)
- after: T-37, T-34
- frame: ТВ 24; ТВ 36 · «Список», «Загрузка», «Пусто», «Ошибка», «Отзыв: диалог», «Отзыв: удержание» [каталог AC-131]; ТВ 25 · «Обзор», «ADB: подтвердите», «ADB: отказ», «ADB: тайм-аут», «ADB: уже выполняется», «ADB: слишком часто», «Нет разрешения на оверлей»
- files: `.../settings/sections/{SecuritySection,ConnectedDevicesScreen,SystemSection,WifiAdbController}.kt`, тесты `{WifiAdbControllerTest,ConnectedDevicesStateTest,SystemSectionTest}.kt`, `*UiTest`
- acceptance:
  - THE SYSTEM SHALL «Отладка по сети (ADB)»: локальный диалог AC-145 → `POST system/wifi_adb`; 428 «Подтвердите на станции» («Подтвердите двойным нажатием кнопки»), ожидание, отказ, тайм-аут, 409 «Уже ждём подтверждения другой операции», 429 «Повторите позже»; переключатель меняется только после подтверждения (тест на каждый ответ заглушки)
  - AND «Система»: версия, обновление (→ T-42), мастер (→ T-51), ремонт misc (→ T-46), системные настройки Android; строка «Нет разрешения на оверлей» при отсутствии разрешения
  - AND «Безопасность»: уведомление о безопасности (→ T-42), «Подключённые устройства» — экран на фейке (функционал M2a), отзыв — диалог с удержанием
- matrix: ST-33…ST-45, O-24
- check: DoD; security-expert (Opus) по ADB — BLOCK/MAJOR исправлены

## T-42 — Обновление станции, «Обновлено», уведомление о безопасности (AC-128)
- after: T-41
- frame: ТВ 34 · «Проверка», «Доступно», «Нет сети», «Загрузка», «Ошибка загрузки», «Установка», «Установлено», «Ошибка подписи»; ТВ 35 · «Экран «Обновлено»», «Уведомление о безопасности»
- files: `.../app/update/{UpdateScreen,UpdateState,UpdateStateHolder,InstallErrorMapper,UpdatedScreen,SecurityNotice,SecurityNoticePolicy}.kt`, тесты `{UpdateStateHolderTest,InstallErrorMapperTest,SecurityNoticePolicyTest}.kt`, `{UpdateScreenUiTest,UpdatedScreenUiTest}.kt`
- acceptance:
  - THE SYSTEM SHALL проверять (`POST /api/ota/check`) и устанавливать (`POST /api/ota/install`, диалог AC-145) с опросом `/api/ota/status`; состояния: нет сети, ошибка загрузки с «Повторить», установка («Не выключайте станцию», Back не действует), «Обновление установлено»
  - AND `INSTALL_FAILED_UPDATE_INCOMPATIBLE` → отдельный экран с текстом AC-128 дословно (unit-тест текста и отображения кода)
  - AND «Обновлено»: версия, «Что нового»; закрытие — `setup/dismiss_ota_wizard`; без озвучки
  - AND уведомление о безопасности по `ui.lastRunVersion` (тест как платформенный AC-8); нет QR и ссылок на веб-пульт (AC-41a)
- matrix: U-01…U-10
- check: DoD

## T-43 — Таймеры и будильники (AC-127)
- after: T-37
- frame: ТВ 31 · «Список», «Загрузка», «Пусто», «Ошибка», «Новый таймер», «Новый будильник», «Отмена таймера»
- files: `.../app/timers/{TimersScreen,TimersState,TimersStateHolder,NewTimerDialog,NewAlarmDialog}.kt`, тесты `TimersStateHolderTest.kt`, `TimersScreenUiTest.kt`
- acceptance:
  - THE SYSTEM SHALL показывать таймеры и будильники из `/api/status`; создание (`POST /api/timers`, `POST /api/alarms`), отмена (`POST /api/timers/cancel`, диалог), остановка, «Отложить»; пусто, ошибка с «Повторить»
  - AND открытие с главного (быстрый доступ «Таймеры» — заглушка L1 заменена)
- matrix: TM-01…TM-08
- check: DoD

## T-44 — Сопряжение пульта; баннер ремонта на главном (AC-130)
- after: T-39, T-31
- frame: ТВ 33 · «Поиск», «Не найден», «Успех», «Ошибка»; ТВ 01 · «Баннер ремонта misc»
- files: `.../app/remote/{RemotePairingScreen,RemotePairingState,RemotePairingStateHolder}.kt`, `home/MiscRepairBanner.kt`, тесты `{RemotePairingStateHolderTest,MiscBannerPolicyTest}.kt`, `{RemotePairingUiTest}.kt`, `HomeScreenUiTest` (баннер)
- acceptance:
  - THE SYSTEM SHALL показывать поиск (фокус на «Отмена»/«Пропустить»), «Пульт не найден» с «Повторить», успех, ошибку; открытие по алиасу `.RemoteSetupActivity` и UDP `setup_remote`/`pair_remote` — без работающего пульта
  - AND баннер по `miscRepair.showPopup`: один раз за сессию, «Позже» закрывает (`POST /api/misc/dismiss`), переход — в ремонт (T-46); появление не переносит фокус
- matrix: R-01…R-06, H-05
- check: DoD

## T-45 — Ремонт misc: логика, подписи, копия, несовпадение, неизвестный чип (AC-147…AC-150)
- after: T-41
- frame: нет макета — строится по ТВ 10 (удержание) и ТВ 11 (состояния)
- files: `.../app/misc/{MiscRepairViewModel,MiscRepairState,MiscRevisions,MiscRepairClient}.kt` (запросы — по `MiscRepairDialogHelper` из `launcher/`, без диалога), `res/values/strings_misc.xml`, тесты `{MiscRepairViewModelTest,MiscRepairLabelsTest}.kt`, `tools/launcher_build/ci_checks.py` (grep `rev053` по `launcher-next/` пуст)
- acceptance:
  - THE SYSTEM SHALL подписывать ревизии `0008 / 00052 (Intel)` — `rev35f`, `00053 (Realtek / Unisoc)` — `rev375f` (`MiscRepairLabelsTest`: 00053 содержит `rev375f`, не содержит `rev053`)
  - AND копия (AC-148): `POST misc/backup` → создание (прогресс), `misc_backup_failed` с «Повторить», ожидание выгрузки (опрос `misc/status`), «Копия сохранена» при `backupExported=true`; «Далее» активна только тогда; «Записать без сохранения копии» → предупреждение + удержание → `overrideNoBackupExport:true`; `409 misc_backup_not_exported` → шаг копии
  - AND несовпадение (AC-147): выбранная ≠ `detectedRevision` → предупреждение с текстом AC-147 + второе удержание → `overrideMismatch:true`; совпадение — флага нет; `409 misc_revision_mismatch` → предупреждение с актуальными значениями
  - AND неизвестный чип (AC-149): нет записи и выбора ревизии; статус и инструкция; «Дополнительно» → предупреждение → путь AC-148 + AC-147 (всегда, `overrideMismatch:true`); без «Дополнительно» `misc/flash` отправить нельзя
  - AND результат записи (успех/ошибка демона) — состояние (нет макета; ASSUMPTION — текст из `launcher/`)
- tests: все проверки AC-147…AC-150 в `MiscRepairViewModelTest` (перечни из спецификации дословно)
- matrix: X-01…X-13 (столбец `U:`)
- check: DoD

## T-46 — Ремонт misc: экраны и UI-тесты (AC-130, AC-145, AC-147…AC-149)
- after: T-45
- frame: нет макета (ТВ 10, ТВ 11, токены `extraction` §3); вход — ТВ 25 «Ремонт раздела misc», баннер ТВ 01
- files: `.../app/misc/{MiscRepairScreen,MiscStepRevision,MiscStepBackup,MiscStepWarning,MiscStepUnknownChip,MiscStepResult}.kt`, `MiscRepairUiTest.kt`, каталог `misc-*`
- acceptance:
  - THE SYSTEM SHALL реализовать UI-проверки AC-147 (одно/два удержания, отпускание на втором — без запроса, Back — без запроса, 409 — возврат), AC-148 («Далее» неактивна/активна, override-путь), AC-149 (нет кнопки записи и выбора ревизии, «Дополнительно» только при `Unknown`)
  - AND Back доступен на каждом шаге; фокус по умолчанию — «Отмена» на предупреждениях; инструкции без QR и ссылок на веб-пульт
- matrix: X-01…X-13 (столбец `R:`)
- check: DoD; security-expert (Opus) по ремонту — BLOCK/MAJOR исправлены

## T-47 — Экраны платформы и умного дома в каталоге [сверх спецификации по составу Open Design] (AC-131)
- after: T-37
- frame: ТВ 06; ТВ 03; «ТВ 01 · с умным домом (будущее)»
- files: `.../app/platform/PairingCodeScreen.kt`, `.../app/smarthome/{SmartHomeScreen,FavoritesRow,ScenesRow}.kt`, `home/HomeRowModel` (описания рядов), тесты `{PairingCodeFormatTest,HomeRowModelSmartTest}.kt`, `{PairingCodeUiTest,SmartHomeUiTest}.kt`, каталог `pcode`, `smart-home`, `home-smart-rows`
- acceptance:
  - THE SYSTEM SHALL экран кода сопряжения: Doto 240, код группами «123 456», без QR; умный дом и ряды «Избранное»/«Сценарии» — на фейковых данных, без интерфейсов в `:daemon`; ряды добавляются в модель рядов главного без переделки раскладки (тест)
  - AND в release экраны недостижимы из навигации (только каталог debug)
- matrix: C-01…C-03, H-12
- check: DoD

## T-48 — `BrainClient`, «Ассистент · обзор», «Ассистент · проверка», ключ (AC-125 «Ассистент»; brain AC-222, AC-225) [ТВ 12/46 сверх минимума AC-125]
- after: T-37
- frame: ТВ 12 · «Работает», «Лимит включён», «Отвечает запасной», «Недоступен», «Проверка», «Нет сети», «Не настроен», «Загрузка»; ТВ 46 · «Ввод», «Идёт запрос», «Ответ», «Ответил запасной», «Ошибка»
- files: `launcher-next/daemon/src/main/java/.../daemon/brain/{BrainClient,BrainModels,BrainEndpoints}.kt` (пути — только в `DaemonEndpoints`), `.../app/settings/assistant/{AssistantOverview,AssistantOverviewState,AssistantCheckScreen,ApiKeyField}.kt`, тесты `{BrainClientTest,AssistantOverviewStateTest,AssistantCheckStateTest,ApiKeyFieldTest}.kt`, `{AssistantOverviewUiTest,AssistantCheckUiTest}.kt`
- acceptance:
  - THE SYSTEM SHALL типизированные методы `/api/v1/brain/*` по §API «Мозга» (тест на `com.sun.net.httpserver` для каждого метода, включая 403 и `step_up_required`)
  - AND обзор: имя и слово активации, голос, характер, режим агента, активный профиль; состояния ТВ 12; «Повторить» на ошибках
  - AND ключ (Gemini/провайдера) — ввод экранной клавиатурой, после сохранения не показывается (`apiKeySet`), диалог `local_admin` AC-48 перед вводом; ключ не логируется
  - AND проверка ассистента: ввод, запрос, ответ, «Ответил запасной», ошибка по `error.code` (закрытый список AC-223) → тексты из ресурсов
- matrix: AS-01…AS-08, AS-53…AS-57
- check: DoD; security-expert (Opus) по ключу — BLOCK/MAJOR исправлены

## T-49 — «Ассистент»: сервисы, добавление сервиса, выбор модели (brain AC-221, AC-222, AC-225) [сверх AC-125]
- after: T-48
- frame: ТВ 38 · «Список», «Загрузка», «Ошибка», «Пусто», «Удаление»; ТВ 39 · «1 · Шаблон», «2 · Адрес https», «2 · Адрес http (LAN)», «2 · insecure_url», «3 · Протоколы», «4 · Ключ», «5 · Подтверждение», «6 · Проверка», «6 · Итог», «6 · Нет инструментов», «6 · Ошибка ключа»; ТВ 40 · «Список», «Загрузка», «Ошибка», «Пусто», «Ввод id»
- files: `.../settings/assistant/{ServicesScreen,AddServiceWizard,AddServiceState,ModelPicker}.kt`, тесты `{ServicesStateTest,AddServiceStateTest,ModelPickerStateTest}.kt`, `*UiTest`
- acceptance:
  - THE SYSTEM SHALL список сервисов и удаление (диалог); мастер добавления: шаблон → адрес (https; http только LAN с предупреждением «Соединение без шифрования…»; `422 insecure_url`/`invalid_url` → сообщение) → протоколы → ключ → подтверждение (`local_admin` + step-up 428 с `host:port` дословно) → проверка (итог, нет инструментов, ошибка ключа)
  - AND выбор модели: список, загрузка, ошибка, пусто, ручной ввод id
- matrix: AS-09…AS-29
- check: DoD

## T-50 — «Ассистент»: профили, инструменты, пометки, расход, быстрые команды и комната (brain AC-220, AC-232, AC-235, AC-225) [сверх AC-125]
- after: T-49
- frame: ТВ 41 · «Список», «Загрузка», «Ошибка», «Пусто»; ТВ 42 · «Раздельная схема», «Голос облачный», «Голос в голос», «Предупреждения»; ТВ 43 · «Команды», «Снять пометку», «Выключить инструмент», «Загрузка», «Ошибка»; ТВ 44 · «Устройства», «Снять с замка», «Журнал изменений», «Хаба нет»; ТВ 45 · «Лимит выключен», «Лимит 80 %», «Аномальный расход», «Загрузка», «Ошибка», «Нет данных»; ТВ 47 · «Раздел», «Выбор комнаты», «Хаба нет»
- files: `.../settings/assistant/{ProfilesScreen,ProfileEditor,ToolsScreen,CriticalMarksScreen,UsageScreen,FastCommandsScreen,RoomPicker}.kt`, тесты состояний на каждый, `*UiTest`
- acceptance:
  - THE SYSTEM SHALL реализовать состояния кадров на ответах `/api/v1/brain/*`; изменения пометок и включение `admin`-инструментов — диалог `local_admin` + подтверждение AC-234 (428-путь как в T-41); откат при ошибке
  - AND комната станции `station.room` (выбор из реестра, пусто — «Хаба нет»), тот же компонент используется мастером (T-51)
- matrix: AS-30…AS-52, AS-58…AS-60
- check: DoD

## L4b — мастер

## T-51 — Мастер настройки (AC-126)
- after: T-40, T-42, T-44, T-29, T-48, T-50
- frame: ТВ 26 · «1 · Пульт: поиск», «1 · Пульт: сопряжён», «2 · Сеть», «2 · Сеть: ошибка», «3 · Обновление: проверка», «3 · Обновление», «4 · Яндекс Музыка», «4 · Вход выполнен», «5 · Ассистент», «6 · Комната», «7 · Веб-пульт», «8 · Готово»
- files: `.../app/wizard/{WizardScreen,WizardState,WizardStateHolder,WizardProgressStore,steps/*}.kt`, тесты `{WizardStateHolderTest,WizardProgressStoreTest}.kt`, `WizardUiTest.kt`
- acceptance:
  - THE SYSTEM SHALL восемь шагов: пульт, сеть, обновление, Яндекс Музыка, ассистент, комната (`station.room`), «Веб-пульт в сети отключён» («Настроить позже»), готово; без QR и ссылок на веб-пульт; строка `remote_moved_to_app`; на шагах «с телефона» — «Настроить позже: Настройки → Ассистент» и «Без ключа ассистент не будет отвечать»
  - AND шаг пульта: во время поиска фокус на «Пропустить», «Далее» — после успешного сопряжения
  - AND на каждом шаге: начальный фокус, Back — предыдущий шаг, «Пропустить» где можно, ошибка с «Повторить»; прерванный мастер продолжается с того же шага; завершение — `POST /api/setup/complete`
  - AND запуск при `setupCompleted=false` и из «Система»
- matrix: W-01…W-14
- check: DoD; ux-expert (одно ревью)

## T-52 — Gate L4
- after: T-38…T-51
- files: `progress.md`, `docs/plans/tv-launcher-rewrite/shots/l4/`
- acceptance:
  - THE SYSTEM SHALL пройти `/finalize` по L4 и acceptance (`test-runner`); `shots.py --phase l4`; ux-expert против ТВ 03, 06, 12–26, 31–47 — BLOCK/MAJOR исправлены
  - AND каждый ключ конфигурации `daemon-contract.md` имеет элемент управления или статус «убрана» в `parity.md` (`check_parity.py --require-contract`); заглушек «Появится позже» в release нет (`check_ui_rules.py`)
  - AND `check_matrix.py` = 0; `matrix_run.py --dry-run --all` = 0
- check: отметки в `progress.md`

## L5 — оптимизация, проверки, приёмка, удаление

## T-53 — AOT после установки и миграция с апстрима (AC-139, AC-140)
- after: T-52
- files: `daemon/src/ota/ota_manager.cpp` (+ тест демона, если есть рамка), `scripts/deploy.ps1`, `docs/migration-from-upstream.md` (new), `README.md` (ссылка)
- acceptance:
  - THE SYSTEM SHALL после успешной установки APK лаунчера (OTA и деплой) выполнять `cmd package compile -m speed -f com.openstation.launcher` — константа рядом с выдачей `appops`, имя пакета не из внешних данных, в фоне с `nice`, ошибка — в лог (режим пересматривается по OD-10)
  - AND `docs/migration-from-upstream.md` — содержание AC-140 дословно по пунктам (uninstall, что теряется, нативный токен)
  - AND установка `next` поверх `legacy` тем же ключом сохраняет настройки и HOME — проверка только при P1 (ключ владельца); без P1 — пометка «ждёт P1» в `progress.md`
- check: сборка демона и его тесты (`ctest` по проекту демона); чтение `.ps1`

## T-54 — Паритет подтверждён (AC-133)
- after: T-53
- files: `docs/plans/tv-launcher-rewrite/parity.md` (столбец «проверено»), `tools/launcher_build/check_parity.py` (`--require-verified`)
- acceptance:
  - THE SYSTEM SHALL отметить каждую строку «сохранена»/«перенесена» ссылкой на строку матрицы или тест; непроверенных нет (`check_parity.py --require-verified` = 0)
- check: `check_parity.py`

## T-55 — Baseline Profile и Startup Profile (решение владельца 2026-12-01; OD-8, OD-11)
- after: T-54; OD-8 одобрен
- files: `launcher-next/settings.gradle.kts`, `launcher-next/baselineprofile/{build.gradle.kts,src/main/java/.../baselineprofile/{BaselineProfileGenerator,StartupJourney,NavigationJourneys}.kt}` (new, `com.android.test`), `launcher-next/app/build.gradle.kts` (плагин `androidx.baselineprofile`, `profileinstaller`), `launcher-next/app/src/main/{baseline-prof.txt,startup-prof.txt}` (сгенерированные), `libs.versions.toml`, `tools/launcher_build/check_modules.py` (модуль `:baselineprofile` не в APK), `docs/plans/launcher-l2-plus/profiles.md` (new)
- acceptance:
  - THE SYSTEM SHALL сначала выполнить спайк совместимости: плагин `androidx.baselineprofile` 1.5.0 с AGP 9.5.1/Gradle 9.9.1 (через `ksrc` и пробную сборку); при несовместимости — `BaselineProfileRule` в `com.android.test` без плагина, профиль копируется в `app/src/main/baseline-prof.txt` скриптом (`plan.md` Risks)
  - AND журналы: холодный старт до главного (test tag главного виден), главный → приложения → главный, главный → настройки (обход всех разделов рейки) → главный, главный → музыка → главный; Startup Profile — только журнал старта (`includeInStartupProfile = true`)
  - AND генерация — на временном эмуляторе API 34 x86_64 (OD-11; AVD в scratch-каталоге, удаляется после; не `os28` M1); заглушка демона с пресетом `ready` через `adb reverse`
  - AND `profileinstaller` в release; на Mi Box после установки release: `adb shell dumpsys package dexopt` для пакета показывает профиль и после `cmd package compile -m speed-profile -f com.openstation.launcher` — фильтр `speed-profile`; при отсутствии профиля — `adb shell am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE -n com.openstation.launcher/androidx.profileinstaller.ProfileInstallReceiver` и повтор
  - AND release-APK ≤ 12 МБ (AC-138) с профилем; `check_dex.py` не нашёл классов `:baselineprofile` в APK
- check: DoD; `profiles.md` (размеры профилей, вывод `dumpsys`); Mi Box — пакет удалён после

## T-56 — Замеры нового лаунчера на Mi Box: baseline для оптимизаций (AC-134…AC-138; решение владельца 2026-12-01)
- after: T-55
- files: `launcher-next/baselineprofile/src/main/java/.../baselineprofile/{StartupBenchmark,NavigationJankBenchmark}.kt`, `tools/launcher_perf/scenarios/next_full.txt` (new: главный → приложения → музыка → настройки → главный, без OK/HOME), `docs/plans/launcher-l2-plus/perf-baseline.md` (new), `tools/launcher_perf/compare.py` (режим `--self-baseline`)
- acceptance:
  - THE SYSTEM SHALL на Mi Box (release, R8, временный ключ) снять по протоколу замеров: холодный старт (`StartupTimingMetric` Macrobenchmark и `measure.py start`: медиана, p90, 10 запусков), jank навигации (`FrameTimingMetric` + `measure.py frames`: доля медленных кадров, p95, кадры > 150 мс), PSS UI и `:player` (`measure.py pss`), простой 60 с (UI ≤ 1 % ядра, ≤ 5 кадров; заставка ≤ 2 %), размер APK, `StrictMode` debug без нарушений за сценарий, ANR нет, nice потоков (`check_thread_nice.py`)
  - AND три режима компиляции: без профиля (`verify`), `speed-profile` с профилем T-55, `speed` (AC-139) — по 1 прогреву + 5 прогонов на режим; сравнение `compare.py` — в `perf-baseline.md`
  - AND проверка порогов AC-144 (медленных ≤ 10 %, p95 ≤ 2 периодов) — абсолютных; сравнение с `legacy` не делается (решение владельца), отклонение от AC-134…AC-137 — в OD-10
  - AND 30 минут слайд-шоу заставки: наклон PSS ≤ 5 МБ/30 мин (AC-135), кэш изображений ≤ 32 МБ
  - AND цифры — baseline нового лаунчера (версия, коммит, режим, дата прогона без привязки плана к датам); рекомендация по OD-10
- check: `perf-baseline.md` с таблицами; performance-expert (одно ревью); пакеты (APK и тестовый APK Macrobenchmark) удалены с Mi Box

## T-57 — Финальная приёмка на Mi Box по матрице экранов × состояний
- after: T-56; `/finalize` по L5-диффу пройден; Mi Box `192.168.1.141:5555` свободен
- files: `swarm-report/launcher-mibox/{device-before.txt,device-after.txt,results.md,<ID>.png…}` (не коммитятся, `swarm-report/` — рабочий каталог), `docs/plans/launcher-l2-plus/acceptance.md` (new: сводка, ссылки, решения), `docs/plans/launcher-l2-plus/progress.md`
- acceptance:
  - GIVEN Mi Box без `com.openstation.launcher` WHEN `adb connect 192.168.1.141:5555` THEN в `device-before.txt` записаны модель, Android, `pm list packages`, лаунчер HOME по умолчанию (`cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME`), `appops get com.openstation.launcher` (пусто); если пакет уже установлен — стоп и запись в `acceptance.md`
  - AND установка debug-APK `adb install -g` **без смены HOME** (нет `cmd package set-home-activity`, нет диалога выбора лаунчера); запуск только `am start -n com.openstation.launcher/.MainActivity`, алиасами и способом каталога из `device-access.md`; «Home» — явный HOME-intent на `MainActivity`, `KEYCODE_HOME` не нажимается
  - AND заглушка `daemon_stub.py --port 18081 --log-requests swarm-report/launcher-mibox/stub-requests.jsonl`, `adb reverse tcp:8080 tcp:18081`; UDP — `--udp-mode adb`
  - AND `check_matrix.py --strict` = 0, затем `matrix_run.py --serial 192.168.1.141:5555 --all --resume`: каждая строка со столбцом «Mi Box» = `скрин` даёт `swarm-report/launcher-mibox/<ID>.png` и PASS (test tag найден, проверки рецепта — тело запроса в журнале заглушки, фокус по `uiautomator dump`); строки `—` в «Mi Box» — перечислены в `results.md` с причиной и ссылкой на зелёный автотест
  - AND порядок: сначала строки AC-123 (без разрешения оверлея), затем `appops set com.openstation.launcher SYSTEM_ALERT_WINDOW allow` и строки оверлеев поверх приложений (ТВ 27), затем остальное
  - AND FAIL строки — исправление (отдельной задачей-фиксом, повторный прогон этих строк); приёмка закрыта при 0 FAIL
  - AND ux-expert сверяет скриншоты с кадрами Open Design (по столбцу «Кадр»), BLOCK/MAJOR → исправление и повтор строк
  - AND уборка: `adb uninstall com.openstation.launcher`, удаление `/sdcard/Download/openstation-acceptance/`, `adb reverse --remove-all`, остановка заглушки; `device-after.txt` — `pm list packages` и HOME совпадают с `device-before.txt` (diff пуст); `adb disconnect`
  - AND `acceptance.md`: число строк, PASS/FAIL/«—», ссылки на `results.md`, открытые станционные проверки LH-1…LH-4
- check: `results.md` 0 FAIL; diff `device-before.txt`/`device-after.txt` пуст

## T-58 — Удаление `launcher/` (AC-132) — только после OD-9
- after: T-57; владелец принял `acceptance.md` и дал OD-9
- files: `launcher/` (удаление), `scripts/{build_firmware,deploy}.ps1` (параметр `-Launcher` убран), `.github/workflows/ci.yml` (шаги `launcher/` убраны или переведены; отдельный коммит), `tools/launcher_build/*` (ссылки на `launcher/` — режимы заморозки и `PlayerContractTest` пропускаются), `parity.md`
- acceptance:
  - THE SYSTEM SHALL удалить `launcher/` целиком; прошивка и деплой собирают только `launcher-next/`; grep `LiquidGlassKit|AliceOrbView|SpatialScreensaverOverlay|WizardVisualViews|VideoBackdropView|AnimatedSpriteHelper|SpriteIcons|HomeEqWidgetController` вне `docs/` пуст; в `launcher-next/app` нет наследников `android.view.View` (кроме `ComposeView`-хостов оверлея — записать исключение в спецификацию, если ревью сочтёт нарушением)
  - AND каталог `launcher-next/` не переименовывается
- check: DoD + сборка прошивки чтением `.ps1`; `ci_checks.py`

## Gates
- `/finalize` — T-30, T-36, T-52 и перед T-57 (L5); review → fix → simplify до PASS.
- Acceptance (`test-runner`) — после каждого gate: сборка debug/release, все unit- и Robolectric-тесты, Python-тесты, `ci_checks.py`, `check_matrix.py`; финальная — T-57 на Mi Box.
