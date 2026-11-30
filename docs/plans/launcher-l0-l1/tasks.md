# Tasks: ТВ-лаунчер `launcher-next/` — L0 и L1

> Plan: ./plan.md · Spec AC — `docs/specs/2026-11-30-tv-launcher-rewrite.md` (AC-N по номерам)
>
> Зависимости: T-0 → T-4 → T-5 → T-6 → T-7 → T-8 → T-9 → T-10 → [P3] → T-11 → T-12 → T-13 → T-14 → T-15 → T-16 → T-17 → T-18; параллельно T-1 → T-2 → T-3 → T-P3; T-7 и T-18 ждут T-2. Запуски LR0…LR13 — `plan.md` §Execution order.
>
> **Общий «зелёный» критерий каждой задачи с кодом (DoD):**
> - окружение: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk ANDROID_HOME=$HOME/Android/Sdk`; всё из `launcher-next/` через `./gradlew`;
> - `./gradlew assembleDebug assembleRelease testDebugUnitTest lint` (все модули) зелёные; с T-5 release собирается с временным ключом из scratch-каталога;
> - `python3 tools/launcher_build/ci_checks.py` = 0 (с T-4); Python-тесты: `python3 -m unittest discover -s tools/launcher_perf/tests -t .` и `-s tools/launcher_build/tests -t .`;
> - `launcher/` не меняется: `git diff --stat <freeze>.. -- launcher/` пуст или каждая правка есть в журнале заморозки (`progress.md`);
> - сложность 9: unit-тесты на новую логику; Learnings — одной строкой в `progress.md`;
> - коммиты — только свои файлы через явный `git add <path>`; хуки не обходятся.

## T-0 — Спайк сборочного стека (AC-102, выбор связки)
- after: none
- files: scratch-проект вне репозитория (`$SCRATCH/launcher-stack-spike/`, не коммитится); `docs/plans/launcher-l0-l1/stack-spike.md` (new)
- acceptance:
  - THE SYSTEM SHALL собрать две связки из `plan.md` §2 — A: AGP 9.5.1, Gradle 9.9.1, KGP/compose-плагин 2.4.21; B: AGP 9.3.1, Gradle 9.5.0, KGP 2.4.21 — с `compileSdk 37.1`, `minSdk 26`, `targetSdk 28`, `compose-bom 2026.11.01` (`ui`, `foundation`, `runtime`, `animation`), `activity-compose 1.13.0`, одним `@Composable` с test tag и одним JVM-тестом
  - AND для каждой связки записаны: результат `assembleDebug assembleRelease testDebugUnitTest lintDebug`, вывод `buildEnvironment` (KGP 2.4.21, не 2.2.10), предупреждения KGP/AGP, нужен ли флаг подавления для `compileSdk 37.1`, размер debug/release APK, запуск release (R8, `shrinkResources`, `-assumenosideeffects` для `Log.d`) в `os28` — `uiautomator dump` находит test tag, нет `FATAL`/`VerifyError`
  - AND перед правкой прочитаны официальные release notes AGP 9.x (встроенный Kotlin, `kotlin { compilerOptions }`, newDsl, R8-умолчания) и синтаксис minor `compileSdk` — ссылки в отчёте
  - AND вердикт по критерию `plan.md` §2 (A при 1–5; иначе B при 1–5; иначе OD-6) и итоговые пины для T-4 в `stack-spike.md`; строка в `progress.md`
- check: `stack-spike.md` содержит обе связки и вердикт; запуск в `os28` не одновременно с perf/e2e M1

## T-1 — Инструменты замеров и эмуляция демона
- after: none
- files: `tools/launcher_perf/{__init__,measure,nav_scenario,daemon_stub,compare}.py`, `tools/launcher_perf/tests/{test_framestats,test_meminfo,test_procstat,test_underrun,test_compare,test_daemon_stub}.py` + `tests/fixtures/*.txt`, `tools/launcher_perf/README.md` (new)
- acceptance:
  - THE SYSTEM SHALL реализовать протокол замеров спецификации: кадры (`gfxinfo framestats`, вычитка раз в секунду, удаление повторов по `INTENDED_VSYNC`, медленный кадр > периода из `dumpsys display`), холодный старт (`am force-stop`, 5 с, `am start -W`, 10 запусков, первый отброшен, медиана и p90), PSS (`TOTAL PSS` по процессам, 3 замера после 30 с, медиана), простой (Δ`utime+stime` за 60 с / `CLK_TCK`×60), underrun (счётчик дорожки по audio session id, иначе задержанные записи выходного потока; метод в выводе)
  - THE SYSTEM SHALL в `nav_scenario.py` выполнять 60 нажатий с паузой 400 мс по файлу сценария, без `KEYCODE_HOME`
  - THE SYSTEM SHALL в `daemon_stub.py` отвечать на HTTP-пути лаунчера ответами из `daemon/tests/contract/baseline/` (неизвестный путь → 404), по сценарию слать UDP на 8086; слушать только `127.0.0.1`
  - THE SYSTEM SHALL в `compare.py` считать «не хуже» как ≤ 110 % медианы baseline и проверять пороги AC-144
  - AND разбор `dumpsys` — чистые функции с тестами на образцах API 28
- check: Python-тесты; `python3 tools/launcher_perf/daemon_stub.py --self-test`

## T-2 — Baseline старого лаунчера и контракт демона (AC-101)
- after: T-1
- files: `docs/plans/tv-launcher-rewrite/{baseline,daemon-contract}.md`, `docs/plans/tv-launcher-rewrite/baseline-raw/` (new), `tools/launcher_perf/tests/test_contract_consistency.py` (new)
- acceptance:
  - GIVEN `launcher/` (HEAD, без правок) собран своим wrapper 8.5 (`:app:assembleRelease`, `:app:assembleDebug`) WHEN установлен в AVD `os28` с живым демоном x86_64 SIM THEN `baseline.md` содержит все метрики протокола (кадры, старт, PSS на главном и при воспроизведении, простой, underrun, размер APK), частоту дисплея и способ источника API
  - AND спайк счётчика underrun для `MediaPlayer` на API 28 — метод записан
  - AND Mi Box 4 по чек-листу `plan.md` (OD-4), если IP получен; иначе раздел «Mi Box: не снято, ждём IP (OD-4)», задача закрывается, раздел дополняется позже
  - AND `daemon-contract.md`: HTTP-пути и UDP-команды лаунчера (аудит §5) сверены с `docs/api/legacy-routes.md` и кодом демона (порты 8086, 8087, 8092 — `file:line`); ключи `POST /api/config` старого лаунчера; имена компонентов `.MainActivity`, `.YandexMusicActivity`, `.MarketActivity`, `.RemoteSetupActivity`, `.StationAudioService` и ссылки на них (`file:line`); интервалы опроса `/api/status` и таймауты; список девяти файлов `SharedPreferences` и их ключей (вход T-8)
  - AND коммит baseline предшествует любой правке `launcher/` и первому замеру `next` (P4)
- check: `test_contract_consistency.py` (каждый путь контракта есть в `legacy-routes.md`); замеры в `os28` не одновременно с perf/e2e M1

## T-3 — Матрица паритета (AC-142) [частично: ждёт daemon-contract.md из T-2]
- after: T-2
- files: `docs/plans/tv-launcher-rewrite/parity.md`, `tools/launcher_build/check_parity.py` + `tools/launcher_build/tests/test_check_parity.py` (new)
- acceptance:
  - THE SYSTEM SHALL перечислить каждую функцию `docs/capabilities/10-ux-inventory-tv.md` и каждый ключ конфигурации `daemon-contract.md` со статусом «сохранена» (где), «перенесена» (куда, фаза) или «убрана» (причина)
  - AND множество «убрана» совпадает со строками «Убранные функции» спецификации (скрипт по идентификаторам)
  - AND UDP-команды контракта имеют статус (например, `style_sync` — «убрана»)
- check: `python3 tools/launcher_build/check_parity.py` = 0; готово до T-P3

## T-P3 — Дизайн экранов L1 и утверждение владельцем (P3, OD-3) [подготовка сделана, утверждения нет]
- after: T-3
- files: `docs/design/tv-launcher-screens.md` (new, раздел «L1»); макеты — в Open Design (проект `openstation-paper-signal`, заказаны владельцем), экспорт кадров — `docs/design/mockups/l1/` (new)
- acceptance:
  - THE SYSTEM SHALL для каждого экрана таблицы P3 (`plan.md`) описать раскладку в `fpx` кадра 1920×1080, состояния (загрузка/пусто/ошибка/содержимое), начальный фокус, Back/Home, тексты (русский), длинные списки, на токенах `extraction` §1
  - AND каждому пункту заказа (главный с «Приложения»/«Таймеры»/«Нет связи»/«Ничего не играет»; «Приложения»; меню по длинному OK; два диалога; загрузка/пусто/ошибка; доработка заставки) соответствует кадр; недостающее — в списке «нет макета» с решением
  - AND ux-expert (одно ревью) не оставил BLOCK/MAJOR
  - AND **владелец утвердил** раздел L1 (дата и формулировка в `progress.md`); до этого T-11…T-17 не начинаются
- check: ревью ux-expert и отметка владельца в `progress.md`

## T-4 — Каркас `launcher-next/` и заморозка `launcher/` (AC-102 часть, AC-141) [done]
- after: T-0
- files: `launcher-next/{settings.gradle.kts,build.gradle.kts,gradle.properties,gradlew,gradlew.bat}`, `launcher-next/gradle/{libs.versions.toml,wrapper/*}`, `launcher-next/app/build.gradle.kts`, `launcher-next/app/src/main/{AndroidManifest.xml,java/com/openstation/launcher/{MainActivity,StationAudioService}.kt,res/values/strings.xml}`, `launcher-next/.gitignore`, `tools/launcher_build/{ci_checks,check_isolation}.py` + тесты (new), `progress.md` (журнал заморозки)
- acceptance:
  - THE SYSTEM SHALL использовать пины из `stack-spike.md` (wrapper с `distributionSha256Sum`, AGP, KGP и compose-плагин явно, `compileSdk 37.1`, target 17); все версии — только в `launcher-next/gradle/libs.versions.toml`; `android.useAndroidX=true`; Compose ещё не подключается (T-10)
  - AND `applicationId com.openstation.launcher`, `minSdk 26`, `targetSdk 28`, `versionCode 100`
  - AND манифест: `MainActivity` (минимальная `ComponentActivity` без Compose; HOME, DEFAULT, LAUNCHER, LEANBACK_LAUNCHER, `singleTask`, как в `launcher/`), `activity-alias` `.YandexMusicActivity`, `.MarketActivity`, `.RemoteSetupActivity` → `MainActivity`, `.StationAudioService` (без логики, не экспортирована); нет плеера, UDP-слушателя, `MediaSession`
  - AND `check_isolation.py`: в `launcher-next/**/*.gradle.kts` нет `includeBuild`, `srcDir`/`project(` со ссылкой на `../launcher`; режим `--freeze <hash>` сверяет коммиты, затронувшие `launcher/` после заморозки, с журналом; тесты на фиктивном `git log`
  - AND хеш заморозки (HEAD до коммита T-4) записан в `progress.md`, раздел «Журнал заморозки»
  - AND `./gradlew buildEnvironment` показывает KGP из пинов; `next` ставится в `os28` (чистая установка) и открывает пустой экран-заглушку
- check: DoD; `git diff --stat -- launcher/` пуст

## T-5 — Подпись, R8, выбор APK прошивкой, CI (AC-102, AC-141) [done; `release-cert.sha256` — P1]
- after: T-4; **`ci.yml` — после коммита M1 T-14** (или строго до старта M1 R8)
- files: `launcher-next/app/build.gradle.kts`, `launcher-next/app/proguard-rules.pro`, `launcher-next/signing/README.md`, `scripts/build_firmware.ps1`, `scripts/deploy.ps1`, `tools/launcher_build/verify_apk_signer.py` + `tests/test_verify_apk_signer.py`, `tools/launcher_build/check_dex.py` + тест (new), `.github/workflows/ci.yml` (новый job `launcher-next`, отдельный коммит)
- acceptance:
  - THE SYSTEM SHALL в `release` включать R8 и `shrinkResources`; правила удаляют `Log.v` и `Log.d` (`-assumenosideeffects`); проверка — `apkanalyzer dex code` по классу с `Log.d` не содержит вызова
  - THE SYSTEM SHALL без `OPENSTATION_KEYSTORE_PATH`/`_PASS`/`OPENSTATION_KEY_ALIAS`/`_PASS` падать на `assembleRelease` с сообщением, называющим переменные; подписи debug-ключом в release нет
  - AND `build_firmware.ps1` и `deploy.ps1`: параметр `-Launcher legacy|next`, по умолчанию `legacy`; `legacy` — прежний путь без изменений; `next` — `launcher-next\gradlew.bat assembleRelease` (`deploy.ps1` — `assembleDebug`), APK → `firmware\OpenStationLauncher.apk` (ключ `launcher` в `manifest.json`); `build_service_images.ps1` не меняется
  - AND проверка подписи после сборки: для `next` — `apksigner verify --print-certs`, отказ при `CN=Android Debug`, ключе CI или SHA-256 ≠ `launcher-next/signing/release-cert.sha256`; файла нет (P1) — понятная ошибка; для `legacy` — печать подписанта и предупреждение о debug-ключе без отказа; та же логика в `verify_apk_signer.py` с тестами (debug, CI-ключ, несовпадение, совпадение, нет файла, режим `legacy`)
  - AND `check_dex.py` по release `next`: нет классов с FQN из `launcher/app/src/main` (`apkanalyzer dex packages --defined-only` против списка классов `launcher/`); тест на фиктивном выводе
  - AND CI: новый job `launcher-next` — JDK 17, `sdkmanager "platforms;android-37.1"`, одноразовый keystore, `./gradlew assembleDebug assembleRelease testDebugUnitTest lint`, `python3 tools/launcher_build/ci_checks.py`; APK не публикуются; job `android-apps` и шаги M1 (openapi-lint, TSan) не изменены (`git diff` по `ci.yml` — только добавленный job)
  - AND `ci.yml` — отдельный коммит только с этим файлом, на свежем HEAD ветки
- check: DoD с временным ключом; `python3 -m unittest tools/launcher_build/tests/test_verify_apk_signer.py`; ручная проверка `.ps1` чтением (нет `pwsh`)

## T-6 — Модули и границы (AC-103)
- after: T-5
- files: `launcher-next/settings.gradle.kts`, `launcher-next/{design,daemon,player-api,player}/build.gradle.kts` + `src/main/AndroidManifest.xml`, `launcher-next/app/build.gradle.kts`, `launcher-next/player-api/src/main/java/com/openstation/launcher/playerapi/PlayerContract.kt` (new: команды, действия, ключи — значения из `launcher/` `ACTION_MUSIC_CMD`, `ACTION_SET_EQ` и др.), `tools/launcher_build/check_modules.py` + тест, `ci_checks.py`
- acceptance:
  - THE SYSTEM SHALL содержать `:app`, `:design`, `:daemon`, `:player-api`, `:player`; `:design`, `:daemon`, `:player-api` не зависят от `:app`/`:player`; `:player` не зависит от Compose и `:design`; `:app` → `:player` только `runtimeOnly`
  - GIVEN `check_modules.py` WHEN разбирает `:app:dependencies --configuration releaseCompileClasspath` и `:player:dependencies` THEN `:player` нет в compile classpath `:app`, Compose нет в `:player`
  - AND grep `127\.0\.0\.1|:8080|8086|8087|8092` по `launcher-next/` вне `launcher-next/daemon/src/main` пуст (в `ci_checks.py`)
  - AND `PlayerContractTest`: значения констант совпадают со строками `launcher/` (список из `daemon-contract.md`)
- check: DoD + `check_modules.py`

## T-7 — `DaemonClient`, `StationStateSource`, разбор UDP (AC-104)
- after: T-6, T-2; OD-5 закрыт (одобрено 2026-11-30)
- files: `launcher-next/daemon/src/main/java/com/openstation/launcher/daemon/{DaemonEndpoints,DaemonClient,DaemonResult,AuthHeaderProvider,StationStateSource,StationState,UdpCommandParser,UdpEvent,UdpEventReceiver,LiveOrbState,StationCapabilities,LocalNetworkAddress}.kt` (три последних — копии из `launcher/` без визуальных стилей, в пакете `daemon`), тесты `{DaemonClientTest,UdpCommandParserTest,StationStateSourceTest,LiveOrbStateTest}.kt`, `libs.versions.toml` (`kotlinx-coroutines-android`, `kotlinx-coroutines-test` — OD-1, `org.json:json` — только при одобрении OD-5)
- acceptance:
  - THE SYSTEM SHALL иметь типизированный метод на каждый путь `daemon-contract.md`; хост, порты, таймауты, лимит ответа — только в `DaemonEndpoints`
  - THE SYSTEM SHALL обращаться только к литералу `127.0.0.1` (без `localhost` и DNS); `instanceFollowRedirects = false`, 3xx → `DaemonError.Http`; ответ сверх лимита (по умолчанию 1 МБ) обрывается → `DaemonError.TooLarge`; таймауты на каждом запросе
  - THE SYSTEM SHALL не писать в лог тела запросов/ответов и значения заголовка авторизации (в лог — метод, путь, код, длительность); тест перехватывает лог
  - AND вызовы на внедряемом `Dispatchers.IO`; результат `Ok` либо `DaemonError`: нет связи, таймаут, HTTP-код, разбор, 401, 428, 403, 409 `confirmation_busy`, 429, слишком большой ответ
  - AND `AuthHeaderProvider` вызывается перед каждым запросом (до M2a пустой); тест передачи заголовка
  - AND `StationStateSource`: `StateFlow<StationState>` из опроса `/api/status` (интервалы из контракта); потеря связи → `Disconnected`, повтор каждые 5 с
  - AND `UdpCommandParser`: > 64 КБ, не-JSON, неизвестная команда → `null` + лог; табличный тест на каждую UDP-команду контракта
  - AND `DaemonClientTest` на `com.sun.net.httpserver` (порт 0): каждый метод — успех; на выборке — каждый тип ошибки, таймаут, обрыв, редирект (не следует), ответ сверх лимита
  - AND security-expert (одно ревью, Opus); BLOCK/MAJOR исправлены
- check: `:daemon:testDebugUnitTest`; отчёт ревью в `progress.md`
- статус (2026-11-30): частично — типизированные методы по путям контракта, сверка UDP/интервалов, `--require-contract` ждут `daemon-contract.md` (T-2); остальное сделано, см. `progress.md`

## T-8 — `SettingsStore` и перенос настроек (AC-105)
- after: T-7
- files: `launcher-next/app/src/main/java/com/openstation/launcher/app/settings/{SettingsStore,SettingsKeys,LegacyPrefsMigration,MigrationMap}.kt`, тесты `{LegacyPrefsMigrationTest,MigrationMapTest,SettingsStoreTest}.kt` (new)
- acceptance:
  - THE SYSTEM SHALL хранить настройки UI в одном `SharedPreferences` процесса UI; общих между процессами prefs нет
  - AND `MigrationMap` перечисляет девять файлов prefs `launcher/` (список из `daemon-contract.md`/grep `getSharedPreferences` по `launcher/app/src/main`, в KDoc) с владельцем: `ym_mod` и EQ/DSP — `:player` (L2, в L1 не трогаются), остальное — UI
  - GIVEN первый запуск `next` поверх `legacy` с его файлами prefs WHEN `LegacyPrefsMigration.run()` THEN ключи UI перенесены один раз, флаг записан, старые файлы UI удалены только после успешной записи; повтор — no-op; сбой записи — файлы не удаляются
  - AND таймер заставки переносится; новая установка — 5 мин
- check: `testDebugUnitTest` (временный каталог prefs через внедряемую фабрику)

## T-9 — Сетевая политика, экспорт, разбор Intent, прокси (AC-143)
- after: T-8
- files: `launcher-next/app/src/main/res/xml/network_security_config.xml`, `launcher-next/app/src/main/AndroidManifest.xml`, `launcher-next/app/src/main/java/.../app/{IntentRouter,BootReceiver,VoiceAssistActivity}.kt` (`VoiceAssistActivity` — минимальная), `launcher-next/player/src/main/java/com/openstation/launcher/player/AesCtrProxyServer.kt` (копия + случайный путь 128 бит), `launcher-next/player/src/test/.../AesCtrProxyServerTest.kt` (перенесён + новые случаи), `IntentRouterTest.kt`, `tools/launcher_build/check_manifest.py` + тест, `ci_checks.py`
- acceptance:
  - THE SYSTEM SHALL разрешать cleartext только для `127.0.0.1` и `localhost`
  - AND URL каталога маркета из `launcher/` `MarketRepository` проверен: только HTTP → в `progress.md` блокер AC-129 (L4b)
  - GIVEN объединённый манифест release WHEN `check_manifest.py` THEN экспортированы ровно `MainActivity`, три `activity-alias`, `VoiceAssistActivity`; `BootReceiver` не экспортирован и проверяет `intent.action`; debug-манифест: `CatalogActivity` (с T-10) — `exported=false`
  - AND `IntentRouter` выбирает экран только по имени компонента-алиаса; extras игнорируются (тест: `go_home`, произвольные extras → тот же экран); возврат домой — категория HOME
  - AND `AesCtrProxyServer`: путь — 128 бит `SecureRandom` (hex); другой путь → 404; адреса не логируются; перенесённые тесты зелёные
  - AND security-expert (одно ревью, Opus); BLOCK/MAJOR исправлены
- check: DoD + `check_manifest.py`; `:player:testDebugUnitTest`

## T-10 — Compose, `MainActivity` на Compose, каталог экранов (AC-106)
- after: T-9; **не раньше 2026-12-03** (OD-2)
- files: `libs.versions.toml` (compose-bom, activity-compose), `launcher-next/{app,design}/build.gradle.kts`, `launcher-next/app/src/main/java/.../app/{MainActivity,AppContainer,LauncherApp}.kt`, `launcher-next/app/src/debug/{AndroidManifest.xml,java/.../catalog/{CatalogActivity,CatalogEntries,RecompositionProbe}.kt}`, `launcher-next/app/src/release/java/.../catalog/RecompositionProbe.kt` (no-op), `tools/launcher_nav/shots.py` + тест (new)
- acceptance:
  - THE SYSTEM SHALL подключать Compose только к `:design` и `:app`; `check_modules.py` — Compose нет в `:player`, `:daemon`, `:player-api`
  - AND `CatalogActivity` только в debug, `android:exported="false"`; первый шаг — проверка запуска `adb root` + `am start -n ... --es entry <id>` в `os28` (запасной — `run-as`), результат в `progress.md`
  - AND каждая запись каталога имеет id = `testTag`; список записей для `shots.py` — debug-ресурс без экспортируемых точек входа; в L0 — заглушки токенов и пустой экран
  - GIVEN debug в `os28` WHEN `python3 tools/launcher_nav/shots.py --phase l0` THEN по PNG на каждую запись в `docs/plans/tv-launcher-rewrite/shots/l0/`
  - AND `check_dex.py` по release: пакета `...catalog` нет, `RecompositionProbe` — no-op
  - AND `MainActivity` (`ComponentActivity`, `setContent`) запускается без ANR
- check: DoD + `shots.py` + `check_dex.py`; скриншоты L0 — владельцу (AC-106)

---- Gate L0: `/finalize` по L0. Контрольная точка P3: T-11…T-17 стартуют только после утверждения T-P3 ----

## T-11 — Дизайн-система: токены, шрифты, единица кадра, правила (AC-107, AC-108, AC-113 контраст)
- after: T-10, T-P3
- files: `launcher-next/design/src/main/java/com/openstation/launcher/design/{Tokens,Colors,Typography,FrameUnit,Shapes,PaperSignalTheme,SignalNumerals}.kt`, `launcher-next/design/src/main/res/font/*`, `launcher-next/app/src/main/assets/licenses/{Manrope,JetBrainsMono,Doto}-OFL.txt`, тесты `{ContrastTest,FrameUnitTest,SignalNumeralsTest}.kt`, `tools/launcher_build/check_ui_rules.py` + тест, `ci_checks.py`, записи каталога
- acceptance:
  - THE SYSTEM SHALL задать токены `extraction` §1 и AC-107 (включая текст на акценте `#161616`, `error #FF8A75`), поля 54/96, радиусы 28/44, шкалу с минимумом 24 fpx
  - AND `FrameUnit`: тест — при ширине 1280 dp и 960 dp 1920 fpx = ширина окна
  - AND шрифты Manrope, JetBrains Mono, Doto в APK, OFL в `assets/licenses/`
  - AND «Signal · точечные цифры» — в `SettingsStore`, по умолчанию вкл.; выкл. — Manrope 800, `letterSpacing −0.02em` (тест стилей)
  - AND `ContrastTest`: каждая пара текст/фон ≥ 4,5:1
  - AND `check_ui_rules.py`: в `launcher-next/app/src` нет `Color(0x`, числовых `.sp`; в `app` и `design` нет `blur(`, `RenderEffect`, `shadow(`, `elevation`
- check: `:design:testDebugUnitTest`, `check_ui_rules.py`; записи каталога

## T-12 — Фокус, навигация, стек экранов (AC-109, AC-113 анимации)
- after: T-11
- files: `launcher-next/design/src/main/java/.../design/focus/{TvFocusable,FocusIndicator,LongPressDetector,Motion}.kt`, `launcher-next/app/src/main/java/.../app/nav/{ScreenStack,Screen,Layer,NavHost}.kt`, `MainActivity.kt`, тесты `{LongPressDetectorTest,ScreenStackTest,MotionTest}.kt`, `tools/launcher_nav/walk.py` + `routes.json`
- acceptance:
  - THE SYSTEM SHALL рисовать индикатор фокуса: обводка 3 fpx `#F1EEE8` с отступом 5 fpx, масштаб 1,04 через `graphicsLayer`, 200 мс `cubic-bezier(.23,1,.32,1)`
  - AND спайк в начале: tv-material `Surface` с `Glow.None` против своего модификатора — выбор в `progress.md`; при отказе зависимость не добавляется
  - AND длинное OK — 460 мс по таймеру, автоповтор игнорируется, масштаб 1,08; `LongPressDetectorTest` на фейковых часах
  - AND `ScreenStack`: push, pop, home, восстановление фокуса, `openByAlias` для трёх алиасов; Back: диалог → меню → экран, на главном — ничего; Home закрывает все слои
  - AND переходы 150 мс; при `ANIMATOR_DURATION_SCALE = 0` длительности 0 (`MotionTest`)
  - AND `walk.py` проходит маршруты `routes.json` клавишами, проверяет экран по test tag (`uiautomator dump`); статусная строка и баннеры не фокусируются
- check: unit-тесты; `walk.py` в `os28`

## T-13 — Диалоги подтверждения и `ConfirmDialogPolicy` (AC-145; платформенный AC-48 — часть лаунчера)
- after: T-12
- files: `launcher-next/design/src/main/java/.../design/dialog/{ConfirmDialog,HoldToConfirm,HoldProgress}.kt`, `launcher-next/app/src/main/java/.../app/confirm/{ConfirmDialogPolicy,DialogSpec,ConfirmGate}.kt`, тесты `{HoldProgressTest,ConfirmGateTest,ConfirmDialogPolicyTest}.kt`, `launcher-next/app/build.gradle.kts` (системное свойство пути к `docs/api/legacy-route-policy.json`), записи каталога
- acceptance:
  - THE SYSTEM SHALL иметь один компонент двух видов: обычный (фокус на безопасном, Back = отмена) и с удержанием (1,5 с, кольцо, отпускание сбрасывает, «Удерживайте OK», автоповтор не считается)
  - AND `ConfirmGate.confirm(spec)` — «подтверждено» только по действию пользователя; тайм-аут 30 с, Back, «Отмена» → «отменено», вызов демону не выполняется (фейковый `DaemonClient`, счётчик = 0)
  - AND `ConfirmDialogPolicyTest`: ключи политики = `route_id` с `local_admin=true` в `legacy-route-policy.json`; у каждого — заголовок, параметры тела, фокус «Отмена»; удержание — `post_misc_flash`
  - AND спецификации обычного вида для «Забыть пульт» и выхода из Яндекс Музыки
- check: unit-тесты; скриншоты каталога

## T-14 — Главный экран (AC-110)
- after: T-13
- files: `launcher-next/app/src/main/java/.../app/home/{HomeScreen,HomeState,HomeStateHolder,HomeRowModel,ClockState,TopBar,AliceCard,NowPlayingCard,QuickAccessRow,ConnectionBanner,NowPlayingSource,PlayerCommands}.kt`, тесты `{HomeStateHolderTest,HomeRowModelTest,ClockStateTest}.kt`, `strings.xml`, записи каталога (включая `home-clock-fast`), `tools/launcher_nav/recomp_check.py` + тест разбора лога (new)
- acceptance:
  - THE SYSTEM SHALL собирать экран из списка описаний рядов; добавление ряда не меняет раскладку остальных; фиксированная колонка без вложенных ленивых списков
  - AND верхняя строка: часы, дата, погода; Wi-Fi, «Микрофон выключен», громкость — иконка с подписью; не фокусируется
  - AND «Алиса» — начальный фокус; OK → `POST /api/assistant/trigger` (тест на фейке)
  - AND «Сейчас играет» — `NowPlayingSource` (L1 пусто → «Ничего не играет» и «Моя волна»), действия — `PlayerCommands` (no-op с логом); состояние с треком — в каталоге
  - AND «Приложения»: закреплённые, затем последние, до 6; нет — «Все приложения»
  - AND быстрый доступ: «Музыка», «Приложения», «Таймеры», «Настройки» (несуществующие экраны — заглушка «Появится позже» с Back)
  - AND нет связи — баннер «Нет связи со станцией», повтор каждые 5 с; нет погоды — блок скрыт; появление/исчезновение ряда не переносит фокус (тест держателя)
  - AND **метрика рекомпозиций** (`plan.md` §6): `recomp_check.py` по записи `home-clock-fast` за 10 тиков — прирост рекомпозиций корня `HomeScreen` и всех рядов = 0, текста часов = 0, отрисовок часов 10 ± 1; при 5 нажатиях → по ряду «Приложения» — прирост ≤ 2 плиток на нажатие, корень и прочие ряды — 0
- check: unit-тесты; `walk.py` (главный); `recomp_check.py`; скриншоты состояний

## T-15 — Приложения (AC-111)
- after: T-14
- files: `launcher-next/app/src/main/java/.../app/apps/{AppsScreen,AppsState,AppsStateHolder,AppsRepository,IconCache,PackageEventsReceiver,AppMenu,MoveMode,StationAppsPolicy}.kt` (`StationAppsPolicy` — копия), тесты `{AppsStateHolderTest,MoveModeTest,StationAppsPolicyTest,IconCacheTest}.kt`, `strings.xml`, записи каталога
- acceptance:
  - THE SYSTEM SHALL показывать сетку 6 колонок (`LazyVerticalGrid`, `key` = пакет, `contentType`); список и иконки вне главного потока (тест диспетчера), иконки — LRU размера плитки
  - AND порядок и скрытие — `StationAppsPolicy`; `PACKAGE_ADDED/REMOVED/CHANGED`; `POST /api/apps/cache` после обновления (тест на фейке)
  - AND длинное OK — меню: «Открыть», «Закрепить на главном»/«Открепить», «Переместить», «Скрыть», «Удалить» (диалог T-13, `post_apps_uninstall`), «О приложении»
  - AND режим перемещения: стрелки, OK фиксирует, Back отменяет; подсказка «Стрелки — переместить · OK — готово · Назад — отмена»
  - AND состояния: скелетон, «Приложений нет», ошибка с «Повторить»
  - AND performance-expert (одно ревью) по главному и приложениям; BLOCK/MAJOR исправлены
- check: unit-тесты; `walk.py`; скриншоты

## T-16 — Заставка и обои (AC-112)
- after: T-15
- files: `launcher-next/app/src/main/java/.../app/screensaver/{ScreensaverHost,ScreensaverState,ScreensaverIdlePolicy,ScreensaverKeyPolicy,WallpaperCatalog,WallpaperValidator,WallpaperDecoder,BurnInShift,NightDim,SaverClock}.kt`, `launcher-next/app/src/main/res/drawable-nodpi/wall_builtin_{1..4}.webp`, тесты политик, валидатора, декодера, сдвига, затемнения, записи каталога
- acceptance:
  - THE SYSTEM SHALL запускать заставку по простою («Выключена», 1, 5, 10, 15, 30, 60 мин) и не запускать при диалоге/меню, мастере, обновлении, вводе текста, ассистенте, звонке; музыка не мешает (табличный тест)
  - AND клавиши: ←/→ — обои; громкость и медиаклавиши проходят; прочие закрывают и не передаются; ассистент/звонок закрывают; фокус после выхода прежний
  - AND свои файлы: jpg/png/webp, ≤ 200 шт., ≤ 20 МБ, сторона ≤ 8192 (до декодирования), symlink и выход за каталог отброшены, нечитаемый файл и OOM — пропуск с логом; пустой каталог — встроенные
  - AND декодирование вне главного потока до ≤ 1920×1080, ≤ 2 bitmap; слайд-шоу 30 с/1 мин/5 мин, кроссфейд ≤ 400 мс; `ContentScale.Crop`
  - AND скрим 0→0,55 на нижних 40 %; ночное затемнение 22:00–07:00 слоем 0,35, не при годе < 2024
  - AND часы «Точечные»/«Тонкие»/«Моно», три положения, отключаемые слои, сдвиг ±24 fpx раз в 60 с
  - AND встроенные обои ≥ 4, каждый ≤ 400 КБ (`check_ui_rules.py`); «Показать сейчас» — кнопка в каталоге (пункт настроек — L4a)
- check: unit-тесты; в `os28` — запуск по простою и выход по клавише; скриншоты

## T-17 — Тексты, доступность, приёмка фазы L1 (AC-113, AC-106)
- after: T-16
- files: `strings.xml`, `tools/launcher_build/check_ui_rules.py` (строки, `contentDescription`), тесты, `docs/plans/tv-launcher-rewrite/shots/l1/`
- acceptance:
  - THE SYSTEM SHALL держать все строки в ресурсах (русский); `check_ui_rules.py` не находит строковых литералов в `Text(` в `launcher-next/app` и `launcher-next/design`
  - AND у каждой интерактивной иконки `contentDescription` из ресурса
  - AND статус не передаётся только цветом (ревью по каталогу)
  - AND при масштабе анимаций 0 анимации отключены (тест T-12 + проверка в `os28`, только эмулятор)
  - AND каталог содержит каждый компонент и экран L1 во всех состояниях; `shots.py --phase l1`; `walk.py` по всем маршрутам L1
  - AND ux-expert (одно ревью) по скриншотам против `tv-launcher-screens.md` L1; BLOCK/MAJOR исправлены; скриншоты владельцу (AC-106)
- check: `check_ui_rules.py`, `walk.py`, `shots.py`; отметки в `progress.md`

## T-18 — Ранняя проверка Compose на устройстве (AC-144)
- after: T-17, T-2
- files: `docs/plans/tv-launcher-rewrite/early-check.md` (new), `tools/launcher_perf/scenarios/next_l1.json` (new)
- acceptance:
  - GIVEN release `next` (R8, тестовый ключ) с главным и приложениями, `cmd package compile -m speed -f` WHEN на Mi Box 4 по чек-листу `plan.md` (OD-4) с `daemon_stub` + `adb reverse` THEN `early-check.md` содержит медленные кадры, p95, холодный старт, PSS, простой, размер release-APK и сравнение с baseline (`compare.py`)
  - AND вердикт: проход (≤ 10 %, p95 ≤ 2 периодов, старт не хуже baseline) → L2 разрешён; непроход → L2 не начинается, владельцу — замеры и варианты
  - AND без IP Mi Box — те же замеры в `os28` с пометкой «неподтверждён», риск в LH-1
  - AND performance-expert (одно ревью); Perfetto — только если уже включён на приставке
- check: `compare.py`; замеры не одновременно с perf M1

## Gates
- `/finalize` по L0 — после T-10; по L1 — после T-17 (review → fix → simplify до PASS).
- Acceptance (`test-runner`): сборка `launcher-next/` debug/release + все unit- и Python-тесты + `ci_checks.py` + `walk.py` + `recomp_check.py`; AC фаз отмечаются в `progress.md` со ссылкой на проверку.
