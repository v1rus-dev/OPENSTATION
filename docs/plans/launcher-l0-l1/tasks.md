# Tasks: ТВ-лаунчер — L0 и L1

> Plan: ./plan.md · Spec AC — `docs/specs/2026-11-30-tv-launcher-rewrite.md` (AC-N по номерам)
>
> Порядок: T-1 → T-2 (→ T-3, T-P3 параллельно) → T-4 → T-5 → T-6 → T-7 → T-8 → T-9 → T-10 → T-11 → [P3] → T-12 → T-13 → T-14 → T-15 → T-16 → T-17 → T-18 → T-19. Запуски LR1…LR13 — `plan.md` §Execution order.
>
> **Общий «зелёный» критерий каждой задачи с кодом (DoD-ветки):**
> - окружение: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk ANDROID_HOME=$HOME/Android/Sdk`; всё из `launcher/` через `./gradlew`;
> - до T-5: `./gradlew :app:assembleDebug :app:testDebugUnitTest`; с T-5: `./gradlew assembleLegacyDebug assembleNextDebug testLegacyDebugUnitTest testNextDebugUnitTest`; с T-7 дополнительно `:daemon:testDebugUnitTest :design:testDebugUnitTest :player-api:testDebugUnitTest :player:testDebugUnitTest`; с T-6 — `lint` обоих вариантов без новых ошибок;
> - Python: `python3 -m unittest discover -s tools/launcher_perf/tests -t .` и `-s tools/launcher_build/tests -t .` (когда каталоги есть);
> - `legacy` рабочий: сборка + `testLegacyDebugUnitTest`; дымовой прогон `legacy` в AVD `os28` (запуск, главный, музыка, мастер открываются) — в задачах, меняющих `app/build.gradle.kts`, `gradle/`, `app/src/main`;
> - файлы `app/src/legacy/**` не меняются (`git diff --stat -- launcher/app/src/legacy` пуст, кроме переноса в T-5);
> - сложность 9: в каждой задаче с кодом есть unit-тесты на новую логику; Learnings — одной строкой в `progress.md`.

## T-1 — Инструменты замеров и эмуляция демона
- after: none
- files: `tools/launcher_perf/{__init__,measure,nav_scenario,daemon_stub,compare}.py` (new), `tools/launcher_perf/tests/{test_framestats,test_meminfo,test_procstat,test_underrun,test_compare,test_daemon_stub}.py` + `tests/fixtures/*.txt` (new), `tools/launcher_perf/README.md` (new)
- acceptance:
  - THE SYSTEM SHALL реализовать протокол замеров спецификации: кадры — `gfxinfo <pkg> framestats`, вычитка раз в секунду, удаление повторов по `INTENDED_VSYNC`, медленный кадр — `FRAME_COMPLETED − INTENDED_VSYNC` > периода из `dumpsys display`; холодный старт — `am force-stop`, 5 с, `am start -W`, 10 запусков, первый отброшен, медиана и p90; PSS — `TOTAL PSS` по процессам, 3 замера после 30 с, медиана; простой — Δ(`utime+stime`) за 60 с / (`CLK_TCK`×60); underrun — счётчик дорожки по audio session id, иначе счётчик задержанных записей выходного потока (метод пишется в вывод)
  - THE SYSTEM SHALL в `nav_scenario.py` выполнять фиксированные 60 нажатий с паузой 400 мс (главный → приложения → музыка → настройки → главный) для `legacy` и `next` (маршрут задаётся файлом сценария)
  - THE SYSTEM SHALL в `daemon_stub.py` отвечать на HTTP-пути лаунчера ответами из `daemon/tests/contract/baseline/` (неизвестный путь → 404 как у демона) и по сценарию слать UDP-датаграммы на 8086 хоста; слушать только `127.0.0.1`
  - THE SYSTEM SHALL в `compare.py` считать «не хуже» как ≤ 110 % медианы baseline и проверять пороги AC-144 (медленных ≤ 10 %, p95 ≤ 2 периодов)
  - AND разбор вывода `dumpsys` — чистые функции, покрытые тестами на сохранённых образцах (включая API 28)
- check: Python-тесты зелёные; `python3 tools/launcher_perf/daemon_stub.py --self-test` (поднимает сервер, делает запрос, гасит)

## T-2 — Baseline старого лаунчера и контракт демона (AC-101)
- after: T-1
- files: `docs/plans/tv-launcher-rewrite/baseline.md` (new), `docs/plans/tv-launcher-rewrite/daemon-contract.md` (new), `docs/plans/tv-launcher-rewrite/baseline-raw/` (new, сырые выводы)
- acceptance:
  - GIVEN текущий `launcher/` (HEAD, без правок) собран `./gradlew :app:assembleRelease` и `:app:assembleDebug` на wrapper 8.5 WHEN он установлен в AVD `os28` с живым демоном x86_64 SIM (рецепт — шапка `tools/api_baseline/m0_e2e.sh`) THEN `baseline.md` содержит все метрики протокола (кадры, старт, PSS на главном и при воспроизведении, простой, underrun, размер APK debug/release), частоту дисплея и способ источника API
  - AND спайк счётчика underrun: какой метод работает с `MediaPlayer` на API 28, записан в `baseline.md`
  - AND `[owner-confirm]` с разрешения владельца — те же замеры на Mi Box 4 по чек-листу `plan.md` (модель, версия Android, плотность, частота, `daemon_stub` + `adb reverse`); без разрешения — раздел «Mi Box: не снято (P2)», задача закрывается
  - AND `daemon-contract.md`: все HTTP-пути и UDP-команды лаунчера (аудит §5) сверены с `docs/api/legacy-routes.md` и кодом демона (порты 8086, 8087, 8092 — `file:line` демона); все ключи `POST /api/config`, которые пишет старый лаунчер; имена компонентов `.MainActivity`, `.YandexMusicActivity`, `.MarketActivity`, `.RemoteSetupActivity`, `.StationAudioService` и кто на них ссылается (демон, скрипты — `file:line`); интервалы опроса `/api/status` и таймауты старого кода
  - AND коммит baseline предшествует любому коммиту с правкой `launcher/` (P4)
- check: `git log --format=%H -- docs/plans/tv-launcher-rewrite/baseline.md` раньше первого коммита T-4; ручная сверка: каждый путь `daemon-contract.md` есть в `legacy-routes.md` (скрипт-проверка в `tools/launcher_perf/tests/test_contract_consistency.py`); замеры в `os28` не одновременно с perf/e2e M1

## T-3 — Матрица паритета (AC-142)
- after: T-2
- files: `docs/plans/tv-launcher-rewrite/parity.md` (new), `tools/launcher_build/check_parity.py` + `tools/launcher_build/tests/test_check_parity.py` (new)
- acceptance:
  - THE SYSTEM SHALL перечислить каждую функцию `docs/capabilities/10-ux-inventory-tv.md` и каждый ключ конфигурации `daemon-contract.md` со статусом «сохранена» (где), «перенесена» (куда, фаза) или «убрана» (причина)
  - AND множество «убрана» совпадает со строками раздела «Убранные функции» спецификации (скрипт сравнивает по идентификаторам)
  - AND UDP-команды контракта имеют статус (например, `style_sync` — «убрана»), чтобы AC-124 в L3 опирался на таблицу
- check: `python3 tools/launcher_build/check_parity.py` = 0; готово до T-P3

## T-P3 — Дизайн экранов L1 и утверждение владельцем (P3)
- after: T-3
- files: `docs/design/tv-launcher-screens.md` (new, раздел «L1»); макеты — новые кадры в проекте Open Design **копией** (проект `openstation-paper-signal` read-only; новые кадры — отдельный проект `openstation-launcher-l1` или файлы в `docs/design/mockups/l1/`)
- acceptance:
  - THE SYSTEM SHALL описать для каждого экрана таблицы P3 (`plan.md`) раскладку в `fpx` кадра 1920×1080, состояния (загрузка/пусто/ошибка/содержимое), начальный фокус, поведение Back/Home, тексты (русский), поведение длинных списков, на токенах `extraction` §1
  - AND каждый недостающий в Open Design макет (приложения, меню, диалоги обычный/с удержанием, адаптированный главный, варианты заставки, скелетоны и ошибки) имеет изображение или HTML-кадр
  - AND ux-expert (одно ревью) не оставил BLOCK/MAJOR
  - AND **владелец утвердил** раздел L1 (дата и формулировка в `progress.md`); до этого T-12…T-18 не начинаются
- check: ревью ux-expert в `progress.md`; отметка владельца

## T-4 — Обновление сборочного стека (AC-102, часть)
- after: T-2 (baseline закоммичен)
- files: `launcher/gradle/wrapper/gradle-wrapper.properties`, `launcher/gradlew`, `launcher/gradlew.bat`, `launcher/gradle/wrapper/gradle-wrapper.jar`, `launcher/gradle/libs.versions.toml` (new), `launcher/build.gradle.kts`, `launcher/settings.gradle.kts`, `launcher/gradle.properties`, `launcher/app/build.gradle.kts`
- acceptance:
  - THE SYSTEM SHALL использовать Gradle 9.9.1 (`distributionSha256Sum` задан), AGP 9.5.1, Kotlin 2.4.21, плагин `org.jetbrains.kotlin.plugin.compose` 2.4.21 объявлен в каталоге (применяется с T-11), `compileSdk 37.1`, JVM target 17; все версии — только в `libs.versions.toml`
  - AND `android.useAndroidX=true`; `applicationId`, `minSdk 26`, `targetSdk 28` не меняются; `versionCode` ≥ 56
  - AND код и ресурсы `app/src/main` не меняются (правки только в build-файлах)
  - GIVEN новый стек WHEN `./gradlew :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug` THEN всё зелёное, 41 прежний тест проходит, дымовой прогон в `os28` проходит
  - AND `platforms;android-37.1` установлен `sdkmanager` (без root); перед правкой исполнитель сверил синтаксис minor compileSdk и миграцию AGP 9 (встроенный Kotlin, `kotlin { compilerOptions }`) по официальным release notes — ссылки в `progress.md`
  - AND `./gradlew buildEnvironment` показывает KGP 2.4.21 (не 2.2.10 из POM AGP)
- check: команды выше; `git diff --stat -- launcher/app/src` пуст

## T-5 — Варианты `legacy` и `next` (AC-141)
- after: T-4
- files: `launcher/app/build.gradle.kts`, `launcher/app/src/main/**` → `launcher/app/src/legacy/**` (git mv), `launcher/app/src/test/**` → `launcher/app/src/testLegacy/**`, `launcher/app/src/next/AndroidManifest.xml`, `launcher/app/src/next/java/com/openstation/launcher/{MainActivity,StationAudioService}.kt` (new, минимум), `launcher/app/src/next/res/values/strings.xml`, `tools/launcher_build/check_dex.py` + тест (new), `scripts/build_firmware.ps1` (`assembleLegacyRelease`, путь APK)
- acceptance:
  - THE SYSTEM SHALL иметь flavor dimension `ui` с `legacy` и `next`; `git diff -M -- launcher/app/src` показывает только переименования (100 % similarity) для перенесённых файлов
  - AND `legacy`-манифест объявляет прежние компоненты (аудит §2) без изменений
  - AND `next`-манифест: `MainActivity` (HOME, DEFAULT, LAUNCHER, LEANBACK_LAUNCHER, `singleTask`, как в `legacy`), `activity-alias` `.YandexMusicActivity`, `.MarketActivity`, `.RemoteSetupActivity` → `MainActivity`, служба `.StationAudioService` (без логики, не экспортирована); нет плеера, UDP-слушателя и `MediaSession`
  - AND `app/src/main` содержит только общее для обоих вариантов (допустимо пусто, кроме манифеста-заглушки)
  - GIVEN `assembleNextRelease`/`assembleNextDebug` WHEN `check_dex.py --forbid-from app/src/legacy` THEN в dex `next` нет ни одного класса, определённого в `app/src/legacy` (`apkanalyzer dex packages --defined-only`)
  - AND `testLegacyDebugUnitTest` — 41 тест зелёный; дымовой прогон `legacyDebug` в `os28` проходит; `next` устанавливается и открывает пустой экран-заглушку
  - AND `build_firmware.ps1` собирает `assembleLegacyRelease` (по умолчанию до L5)
- check: команды DoD; `python3 tools/launcher_build/check_dex.py ...`; тест `test_check_dex.py` на фиктивном выводе `apkanalyzer`

## T-6 — Подпись, R8, CI (AC-102)
- after: T-5
- files: `launcher/app/build.gradle.kts`, `launcher/app/proguard-rules.pro` (new), `launcher/app/proguard-legacy.pro` (new, keep-правила reflection), `launcher/signing/README.md` (new), `scripts/build_firmware.ps1`, `tools/launcher_build/verify_apk_signer.py` + тест (new, Python-эквивалент проверки для CI/хоста), `.github/workflows/ci.yml` (job `android-apps`)
- acceptance:
  - THE SYSTEM SHALL в `release` включать R8 и `shrinkResources`; правила удаляют вызовы `Log.v` и `Log.d` (`-assumenosideeffects`); проверка — `apkanalyzer dex code` по классу с `Log.d` не содержит вызова
  - THE SYSTEM SHALL без `OPENSTATION_KEYSTORE_PATH`/`_PASS`/`OPENSTATION_KEY_ALIAS`/`_PASS` падать на `assemble*Release` с сообщением, называющим переменные; подписи debug-ключом в release нет (поиск `signingConfigs.getByName("debug")` в release пуст)
  - AND `build_firmware.ps1` после сборки выполняет `apksigner verify --print-certs` и падает, если подписант `CN=Android Debug`, ключ CI или SHA-256 ≠ `launcher/signing/release-cert.sha256`; пока файла нет (P1) — падает с понятной ошибкой для `next`; та же логика в `verify_apk_signer.py` покрыта тестами (debug, CI-ключ, несовпадение, совпадение)
  - AND CI: JDK 17, `sdkmanager "platforms;android-37.1"`, одноразовый keystore (`keytool -genkeypair` в шаге job), `assembleLegacyDebug assembleNextDebug assembleNextRelease testLegacyDebugUnitTest testNextDebugUnitTest lint`; APK не публикуются (нет `upload-artifact` для release)
  - AND дымовой прогон `legacyRelease` (подписан локальным тестовым ключом) в `os28` проходит; при сбое из-за R8 — keep-правила; неустранимо → OD-5
- check: локально — те же Gradle-задачи с временным ключом в scratch-каталоге; `python3 -m unittest tools/launcher_build/tests/test_verify_apk_signer.py`; правка `ci.yml` не одновременно с M1 T-14

## T-7 — Модули и границы (AC-103)
- after: T-6
- files: `launcher/settings.gradle.kts`, `launcher/{design,daemon,player-api,player}/build.gradle.kts` + `src/main/AndroidManifest.xml` (new), `launcher/app/build.gradle.kts` (`nextImplementation`, `nextRuntimeOnly`), `launcher/player-api/src/main/java/.../PlayerContract.kt` (new: имена команд, действий, ключей — константы из `legacy` `ACTION_MUSIC_CMD`, `ACTION_SET_EQ` и др.), `tools/launcher_build/check_modules.py` + тест (new), `.github/workflows/ci.yml` (шаг проверки)
- acceptance:
  - THE SYSTEM SHALL содержать модули `:app`, `:design`, `:daemon`, `:player-api`, `:player`; `:design`, `:daemon`, `:player-api` не зависят от `:app`/`:player`; `:player` не зависит от Compose и `:design`; `:app` → `:player` только `runtimeOnly`
  - GIVEN `check_modules.py` WHEN разбирает `./gradlew :app:dependencies --configuration nextReleaseCompileClasspath` и `:player:dependencies` THEN `:player` нет в compile classpath `:app`, а Compose нет в `:player`
  - AND grep `127\.0\.0\.1|:8080|8086|8087|8092` по `launcher/app/src/{next,main}`, `launcher/design`, `launcher/player-api`, `launcher/player` пуст (литералы только в `launcher/daemon`)
  - AND модули подключены только к `next`: `check_dex.py` по `legacyRelease` не находит пакетов `:design/:daemon/:player*`
  - AND unit-тест `PlayerContractTest`: константы совпадают со строками `legacy` (список из `daemon-contract.md`)
- check: DoD + `python3 tools/launcher_build/check_modules.py`

## T-8 — `DaemonClient`, `StationStateSource`, разбор UDP (AC-104)
- after: T-7
- files: `launcher/daemon/src/main/java/com/openstation/launcher/daemon/{DaemonEndpoints,DaemonClient,DaemonResult,AuthHeaderProvider,StationStateSource,StationState,UdpCommandParser,UdpEvent,UdpEventReceiver,LiveOrbState,StationCapabilities,LocalNetworkAddress}.kt` (new; три последних — копии из `legacy` без визуальных стилей), `launcher/daemon/src/test/java/.../{DaemonClientTest,UdpCommandParserTest,StationStateSourceTest,LiveOrbStateTest}.kt` (new), `libs.versions.toml` (`kotlinx-coroutines-android`; `kotlinx-coroutines-test` — только при одобрении OD-1)
- acceptance:
  - THE SYSTEM SHALL иметь типизированный метод на каждый путь `daemon-contract.md`; хост, порты, таймауты — только в `DaemonEndpoints`
  - THE SYSTEM SHALL выполнять вызовы на `Dispatchers.IO` (внедряемый диспетчер) и возвращать `Ok` либо `DaemonError` из набора: нет связи, таймаут, HTTP-код, ошибка разбора, 401, 428, 403, 409 `confirmation_busy`, 429
  - AND `AuthHeaderProvider` вызывается перед каждым запросом (до M2a — пустой), тест проверяет передачу заголовка
  - AND `StationStateSource` даёт `StateFlow<StationState>` из опроса `/api/status` (интервалы из контракта) и, когда подключён, из `UdpEvent`; потеря связи → состояние `Disconnected`, повтор каждые 5 с (AC-110)
  - AND `UdpCommandParser`: > 64 КБ, не-JSON, неизвестная команда → `null` + запись в лог; табличный тест на каждую UDP-команду контракта
  - AND `DaemonClientTest` на `com.sun.net.httpserver` (порт 0): каждый метод — успех; на выборке методов — каждый тип ошибки, таймаут (сервер не отвечает), обрыв
  - AND security-expert (одно ревью, Opus): нет логирования тел и токенов, таймауты везде, ответ > лимита отбрасывается; BLOCK/MAJOR исправлены
- check: `:daemon:testDebugUnitTest`; grep литералов (T-7); отчёт ревью в `progress.md`

## T-9 — `SettingsStore` и перенос настроек (AC-105)
- after: T-8
- files: `launcher/app/src/next/java/.../settings/{SettingsStore,SettingsKeys,LegacyPrefsMigration,MigrationMap}.kt` (new), `launcher/app/src/testNext/java/.../settings/{LegacyPrefsMigrationTest,MigrationMapTest,SettingsStoreTest}.kt` (new)
- acceptance:
  - THE SYSTEM SHALL хранить настройки UI в одном `SharedPreferences` процесса UI; общих между процессами prefs нет
  - AND `MigrationMap` перечисляет все девять файлов prefs `legacy` (имена — grep `getSharedPreferences` по `app/src/legacy`, список в KDoc) с владельцем: `ym_mod` и состояние EQ/DSP — `:player` (переносятся в L2 его кодом; в L1 не трогаются), остальное — UI
  - GIVEN первый запуск `next` с файлами `legacy` WHEN `LegacyPrefsMigration.run()` THEN ключи UI перенесены один раз, флаг миграции записан, старые файлы UI удалены только после успешной записи; повторный запуск — no-op; сбой записи — старые файлы не удаляются
  - AND значение таймера заставки переносится (AC-112: перенесённое значение сохраняется), для новой установки — 5 мин
- check: `testNextDebugUnitTest` (тесты на временном каталоге prefs через внедряемую фабрику `SharedPreferences`)

## T-10 — Сетевая политика, экспорт, разбор Intent, прокси (AC-143)
- after: T-9
- files: `launcher/app/src/next/res/xml/network_security_config.xml` (new), `launcher/app/src/next/AndroidManifest.xml`, `launcher/app/src/next/java/.../{IntentRouter,BootReceiver,VoiceAssistActivity}.kt` (new; `VoiceAssistActivity` — минимальная, логика L3), `launcher/player/src/main/java/.../AesCtrProxyServer.kt` (копия из `legacy` + случайный путь 128 бит), `launcher/player/src/test/java/.../AesCtrProxyServerTest.kt` (перенесён + новые случаи), `launcher/app/src/testNext/.../IntentRouterTest.kt`, `tools/launcher_build/check_manifest.py` + тест, `.github/workflows/ci.yml` (шаг)
- acceptance:
  - THE SYSTEM SHALL разрешать cleartext только для `127.0.0.1` и `localhost`
  - AND URL удалённого каталога маркета (из `legacy` `MarketRepository`) проверен: если только HTTP — записан в `progress.md` как блокер AC-129 (L4b)
  - GIVEN объединённый манифест `nextRelease` WHEN `check_manifest.py` THEN экспортированы ровно `MainActivity`, три `activity-alias` и `VoiceAssistActivity`; `BootReceiver` не экспортирован и проверяет `intent.action`
  - AND `IntentRouter` выбирает экран только по имени компонента-алиаса; extras игнорируются (тест: Intent с `go_home`, произвольными extras → тот же экран); возврат домой — категория HOME
  - AND `AesCtrProxyServer`: путь потока — 128 бит из `SecureRandom` (hex); другой путь → 404; адреса потоков не логируются (тест перехватывает лог); перенесённые 3 теста зелёные
  - AND security-expert (одно ревью, Opus) по манифесту, сетевой политике и прокси; BLOCK/MAJOR исправлены
- check: DoD + `python3 tools/launcher_build/check_manifest.py`; `:player:testDebugUnitTest`

## T-11 — Compose, `MainActivity` на Compose, каталог экранов (AC-106)
- after: T-10; **не раньше 2026-12-03** (дата-ворота `compose-bom`, OD-2)
- files: `libs.versions.toml` (compose-bom, activity-compose, compose plugin), `launcher/app/build.gradle.kts`, `launcher/design/build.gradle.kts`, `launcher/app/src/next/java/.../{MainActivity,AppContainer,LauncherApp}.kt`, `launcher/app/src/nextDebug/{AndroidManifest.xml,java/.../catalog/{CatalogActivity,CatalogEntries}.kt}` (new), `tools/launcher_nav/shots.py` + тест разбора списка (new)
- acceptance:
  - THE SYSTEM SHALL подключать Compose только к `:design` и `:app` (`next`); `check_modules.py` — Compose нет в `:player`, `:daemon`, `:player-api`
  - AND `CatalogActivity` есть только в `nextDebug`; каждая запись имеет id = `testTag`; в L0 — заглушки токенов и пустое состояние экрана-заглушки (наполняются в L1)
  - GIVEN `nextDebug` в `os28` WHEN `python3 tools/launcher_nav/shots.py --phase l0` THEN в `docs/plans/tv-launcher-rewrite/shots/l0/` по PNG на каждую запись каталога
  - AND `check_dex.py` по `nextRelease`: пакета `...catalog` нет
  - AND `MainActivity` (`ComponentActivity`, `setContent`) запускается без ANR; `legacy` не затронут (DoD)
- check: DoD + `shots.py` + `check_dex.py`; скриншоты L0 — владельцу (AC-106)

---- Контрольная точка P3: T-12…T-18 стартуют только после утверждения T-P3 ----

## T-12 — Дизайн-система: токены, шрифты, единица кадра, правила (AC-107, AC-108, AC-113 контраст)
- after: T-11, T-P3
- files: `launcher/design/src/main/java/.../design/{Tokens,Colors,Typography,FrameUnit,Shapes,PaperSignalTheme,SignalNumerals}.kt` (new), `launcher/design/src/main/res/font/{manrope_*.ttf,jetbrains_mono_*.ttf,doto_*.ttf}` (new), `launcher/app/src/next/assets/licenses/{Manrope,JetBrainsMono,Doto}-OFL.txt` (new), `launcher/design/src/test/java/.../{ContrastTest,FrameUnitTest,SignalNumeralsTest}.kt` (new), `tools/launcher_build/check_ui_rules.py` + тест (new), `.github/workflows/ci.yml` (шаг), каталог — записи токенов/типографики
- acceptance:
  - THE SYSTEM SHALL задать токены `extraction` §1 и AC-107 (фон, текст, вторичный, карточка, кнопка, трек, акцент, текст на акценте `#161616`, `error #FF8A75`), поля 54/96, радиусы 28/44, шкалу с минимумом 24 fpx
  - AND `FrameUnit`: 1 fpx = ширина окна в dp / 1920; тест: при ширине 1280 dp (density 240) и 960 dp (density 320) 1920 fpx = ширина окна
  - AND шрифты Manrope, JetBrains Mono, Doto в APK, тексты OFL в `assets/licenses/`
  - AND «Signal · точечные цифры»: значение в `SettingsStore`, по умолчанию вкл.; выкл. — стиль «Display numerals» = Manrope 800, `letterSpacing −0.02em`; кольцо/точечные мотивы не меняются (тест стилей)
  - AND `ContrastTest`: каждая пара текст/фон из токенов ≥ 4,5:1 (метка на акцентной карточке — `#161616`)
  - AND `check_ui_rules.py`: в `launcher/app/src/next` нет `Color(0x`, числовых `.sp`, `blur(`, `RenderEffect`, `shadow(`, `elevation`; в `launcher/design` нет `blur(`, `RenderEffect`, `shadow(`, `elevation` (AC-108) — CI-шаг
- check: `:design:testDebugUnitTest`, `check_ui_rules.py`; записи каталога

## T-13 — Фокус, навигация, стек экранов (AC-109, AC-113 анимации)
- after: T-12
- files: `launcher/design/src/main/java/.../design/focus/{TvFocusable,FocusIndicator,LongPressDetector,Motion}.kt` (new), `launcher/app/src/next/java/.../nav/{ScreenStack,Screen,Layer,NavHost}.kt` (new), `MainActivity.kt` (Back/Home), тесты `LongPressDetectorTest`, `ScreenStackTest`, `MotionTest`, `tools/launcher_nav/walk.py` + `routes.json` (new)
- acceptance:
  - THE SYSTEM SHALL рисовать индикатор фокуса: обводка 3 fpx `#F1EEE8` с отступом 5 fpx, масштаб 1,04 через `graphicsLayer` без изменения раскладки, 200 мс `cubic-bezier(.23,1,.32,1)`
  - AND спайк в начале задачи: tv-material `Surface` с `Glow.None` vs собственный модификатор — выбор и причина в `progress.md`; при отказе от tv-material зависимость не добавляется
  - AND длинное OK — 460 мс от нажатия по таймеру, автоповтор игнорируется, элемент масштабируется до 1,08; `LongPressDetectorTest` на фейковых часах (короткое, длинное, автоповтор, отпускание до порога)
  - AND `ScreenStack`: push, pop, home, восстановление ключа фокуса, `openByAlias` для трёх алиасов; Back закрывает верхний слой (диалог → меню → экран), на главном — ничего; Home закрывает все слои
  - AND переходы: кроссфейд 150 мс; диалоги/меню 150 мс (alpha, scale 0,96→1); при `ANIMATOR_DURATION_SCALE = 0` длительности 0 (`MotionTest`)
  - AND `testTagsAsResourceId = true`; `walk.py` проходит маршруты `routes.json` клавишами и проверяет экран по test tag через `uiautomator dump`; верхняя строка статусов и баннеры не фокусируются
- check: unit-тесты; `python3 tools/launcher_nav/walk.py --routes tools/launcher_nav/routes.json` в `os28` (маршруты, доступные на этой задаче)

## T-14 — Диалоги подтверждения и `ConfirmDialogPolicy` (AC-145; платформенный AC-48 — часть лаунчера)
- after: T-13
- files: `launcher/design/src/main/java/.../design/dialog/{ConfirmDialog,HoldToConfirm,HoldProgress}.kt` (new), `launcher/app/src/next/java/.../confirm/{ConfirmDialogPolicy,DialogSpec,ConfirmGate}.kt` (new), тесты `HoldProgressTest`, `ConfirmGateTest`, `ConfirmDialogPolicyTest`, `launcher/app/build.gradle.kts` (системное свойство пути к `docs/api/legacy-route-policy.json` для теста), записи каталога (оба вида, все 9 спецификаций)
- acceptance:
  - THE SYSTEM SHALL иметь один компонент диалога двух видов: обычный (фокус на безопасном действии, Back = отмена) и с удержанием (1,5 с, кольцо прогресса, отпускание сбрасывает, подпись «Удерживайте OK», автоповтор не считается — учитываются только `KeyDown`/`KeyUp`)
  - AND `ConfirmGate.confirm(spec)` возвращает «подтверждено» только по действию пользователя; тайм-аут 30 с, Back и «Отмена» → «отменено», вызов демону не выполняется (тест с фейковым `DaemonClient`, счётчик вызовов = 0)
  - AND `ConfirmDialogPolicyTest`: множество ключей политики = множеству `route_id` с `local_admin=true` в `legacy-route-policy.json`; у каждого — заголовок по-русски, параметры тела, фокус по умолчанию «Отмена»; вид «с удержанием» — для `post_misc_flash`
  - AND локальные действия лаунчера («Забыть пульт», выход из Яндекс Музыки) имеют спецификации обычного вида (используются в L2/L4a)
- check: unit-тесты; скриншоты каталога

## T-15 — Главный экран (AC-110)
- after: T-14
- files: `launcher/app/src/next/java/.../home/{HomeScreen,HomeState,HomeStateHolder,HomeRowModel,ClockState,TopBar,AliceCard,NowPlayingCard,QuickAccessRow,ConnectionBanner,NowPlayingSource,PlayerCommands}.kt` (new), тесты `HomeStateHolderTest`, `HomeRowModelTest`, `ClockStateTest`, `strings.xml`, записи каталога (все состояния)
- acceptance:
  - THE SYSTEM SHALL собирать экран из списка описаний рядов; добавление ряда не меняет раскладку остальных (тест модели); фиксированная колонка, без вложенных ленивых списков
  - AND верхняя строка: часы, дата, погода; статусы Wi-Fi, «Микрофон выключен», громкость — иконка с подписью; не фокусируется
  - AND карточка «Алиса» — начальный фокус; OK → `POST /api/assistant/trigger` через `DaemonClient` (тест на фейке)
  - AND «Сейчас играет»: в L1 данные от `NowPlayingSource` (реализация L1 — пусто → «Ничего не играет» и «Моя волна»); действия через `PlayerCommands` (L1 — no-op с логом); состояние с треком — в каталоге
  - AND ряд «Приложения»: закреплённые, затем последние, всего до 6; нет приложений — одна плитка «Все приложения» (тест)
  - AND быстрый доступ: «Музыка», «Приложения», «Таймеры», «Настройки» (экраны, которых ещё нет, открывают экран-заглушку «Появится позже» с Back)
  - AND нет связи — баннер «Нет связи со станцией», повтор каждые 5 с; нет погоды — блок скрыт; появление/исчезновение ряда не переносит фокус (тест держателя: ключ фокуса сохраняется)
  - AND часы обновляются раз в минуту; время читается в фазе отрисовки — счётчик рекомпозиций экрана не растёт при смене минуты (тест на `ClockState` + проверка в каталоге через `Recomposer`-счётчик в debug)
- check: unit-тесты; `walk.py` (главный); скриншоты состояний

## T-16 — Приложения (AC-111)
- after: T-15
- files: `launcher/app/src/next/java/.../apps/{AppsScreen,AppsState,AppsStateHolder,AppsRepository,IconCache,PackageEventsReceiver,AppMenu,MoveMode,StationAppsPolicy}.kt` (new; `StationAppsPolicy` — копия из `legacy`), тесты `AppsStateHolderTest`, `MoveModeTest`, `StationAppsPolicyTest` (перенесён), `IconCacheTest`, `strings.xml`, записи каталога
- acceptance:
  - THE SYSTEM SHALL показывать сетку 6 колонок (`LazyVerticalGrid`, `key` = пакет, `contentType`); список и иконки грузятся вне главного потока (диспетчер внедряется; тест проверяет, что `PackageManager`-фейк вызывается не на main), иконки кэшируются (LRU, размер = размер плитки)
  - AND порядок и скрытие — `StationAppsPolicy`; обновление по `PACKAGE_ADDED/REMOVED/CHANGED`; `POST /api/apps/cache` после обновления (тест на фейке)
  - AND длинное OK — меню: «Открыть», «Закрепить на главном»/«Открепить», «Переместить», «Скрыть», «Удалить» (диалог T-14, маршрут `post_apps_uninstall`), «О приложении» (`Settings.ACTION_APPLICATION_DETAILS_SETTINGS`)
  - AND режим перемещения: стрелки двигают, OK фиксирует, Back отменяет (возврат порядка); подсказка «Стрелки — переместить · OK — готово · Назад — отмена» (`MoveModeTest`)
  - AND состояния: скелетон, «Приложений нет», ошибка с «Повторить»
  - AND performance-expert (одно ревью) по главному и приложениям: стабильные ключи, отсутствие лишних рекомпозиций, загрузка иконок; BLOCK/MAJOR исправлены
- check: unit-тесты; `walk.py` (главный ↔ приложения, меню, перемещение); скриншоты

## T-17 — Заставка и обои (AC-112)
- after: T-16
- files: `launcher/app/src/next/java/.../screensaver/{ScreensaverHost,ScreensaverState,ScreensaverIdlePolicy,ScreensaverKeyPolicy,WallpaperCatalog,WallpaperValidator,WallpaperDecoder,BurnInShift,NightDim,SaverClock}.kt` (new; `ScreensaverIdlePolicy` — копия с новыми значениями), `launcher/app/src/next/res/drawable-nodpi/wall_builtin_{1..4}.webp` (new, ≤ 400 КБ каждый), тесты `ScreensaverIdlePolicyTest`, `ScreensaverKeyPolicyTest`, `WallpaperValidatorTest`, `WallpaperDecoderTest`, `BurnInShiftTest`, `NightDimTest`, записи каталога (3 стиля × 3 положения, скрим, ночь)
- acceptance:
  - THE SYSTEM SHALL запускать заставку по простою, когда лаунчер на экране: «Выключена», 1, 5, 10, 15, 30, 60 мин; не запускать при открытом диалоге/меню, мастере, установке обновления, вводе текста, активном ассистенте, звонке; музыка не мешает (табличный тест политики)
  - AND клавиши: ←/→ — смена обоев; громкость и медиаклавиши проходят и не закрывают; любая другая закрывает и не передаётся; событие ассистента/звонок закрывают; фокус после выхода — прежний (`ScreensaverKeyPolicyTest`)
  - AND свои файлы из `getExternalFilesDir("wallpapers")`: jpg/png/webp, ≤ 200 шт., ≤ 20 МБ, сторона ≤ 8192 (по `inJustDecodeBounds`, до декодирования), symlink и пути вне каталога отброшены, нечитаемый файл и OOM — пропуск с логом; пустой каталог — встроенные (тесты: большой файл, ссылка, повреждённый файл, выход за каталог)
  - AND декодирование вне главного потока до ≤ 1920×1080, в памяти ≤ 2 bitmap; слайд-шоу 30 с/1 мин/5 мин, кроссфейд ≤ 400 мс; `ContentScale.Crop`
  - AND скрим `#0B0A09` 0→0,55 на нижних 40 %; ночное затемнение 22:00–07:00 слоем 0,35 (отключаемо), не применяется при годе < 2024 (`NightDimTest`)
  - AND часы «Точечные» (Doto 300), «Тонкие», «Моно»; положения слева сверху, слева снизу (по умолчанию), по центру; слои дата/погода/«Сейчас играет» отключаемы; сдвиг блока часов ±24 fpx раз в 60 с (`BurnInShiftTest`)
  - AND встроенные обои: ≥ 4 статичных, каждый ≤ 400 КБ (проверка размера в `check_ui_rules.py`)
  - AND «Показать сейчас» — точка входа в `ScreensaverHost` (кнопка в каталоге; пункт настроек — L4a)
- check: unit-тесты; в `os28` — простой 1 мин (`adb shell settings` не нужен: таймер из `SettingsStore` через каталог) и выход по клавише; скриншоты

## T-18 — Тексты, доступность, приёмка фазы L1 (AC-113, AC-106)
- after: T-17
- files: `strings.xml` (`next`), `tools/launcher_build/check_ui_rules.py` (+ проверки строк и `contentDescription`), тесты, `docs/plans/tv-launcher-rewrite/shots/l1/` (скриншоты)
- acceptance:
  - THE SYSTEM SHALL держать все строки `next` в ресурсах (русский); `check_ui_rules.py` не находит строковых литералов в вызовах `Text(` в `launcher/app/src/next` и `launcher/design`
  - AND у каждой интерактивной иконки есть `contentDescription` из ресурса (проверка скриптом по `IconButton`/`tvFocusable` с иконкой)
  - AND статус не передаётся только цветом (иконка/подпись у статусов, оффлайн-состояний, ошибок — ревью по каталогу)
  - AND при масштабе анимаций 0 анимации отключены (тест T-13 + ручная проверка в `os28`: `settings put global animator_duration_scale 0`)
  - AND каталог содержит каждый компонент и каждый экран L1 во всех состояниях; `shots.py --phase l1` снял все записи; `walk.py` проходит все маршруты L1
  - AND ux-expert (одно ревью) по скриншотам против `tv-launcher-screens.md` L1; BLOCK/MAJOR исправлены; скриншоты переданы владельцу (AC-106)
- check: `check_ui_rules.py`, `walk.py`, `shots.py`; ревью и отметка владельца в `progress.md`

## T-19 — Ранняя проверка Compose на устройстве (AC-144)
- after: T-18
- files: `docs/plans/tv-launcher-rewrite/early-check.md` (new), `tools/launcher_perf/scenarios/next_l1.json` (new: главный ↔ приложения, 60 нажатий)
- acceptance:
  - GIVEN `nextRelease` (R8, подписан тестовым ключом) с главным экраном и приложениями, `cmd package compile -m speed -f` WHEN `[owner-confirm]` на Mi Box 4 по чек-листу `plan.md` с `daemon_stub` + `adb reverse` THEN `early-check.md` содержит медленные кадры, p95, холодный старт, PSS, простой, размер release-APK `next` (ориентир AC-138) и сравнение с baseline (`compare.py`)
  - AND вердикт: проход (медленных ≤ 10 %, p95 ≤ 2 периодов, старт не хуже baseline) → L2 разрешён; непроход → L2 не начинается, владельцу — замеры и варианты (оптимизация, упрощение экранов, View)
  - AND без разрешения владельца — те же замеры в `os28` с пометкой «неподтверждён», риск переносится в LH-1
  - AND performance-expert (одно ревью) по результатам и трассе Perfetto при непроходе
- check: `python3 tools/launcher_perf/compare.py --baseline ... --run ...`; замеры не одновременно с perf M1

## Gates
- `/finalize` по L0 — после T-11; по L1 — после T-18 (review → fix → simplify до PASS).
- Acceptance (`test-runner`): сборка обоих вариантов + все unit- и Python-тесты + `check_*.py` + `walk.py`; AC фаз отмечаются в `progress.md` со ссылкой на проверку.
