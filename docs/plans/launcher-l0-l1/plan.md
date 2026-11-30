---
type: plan
slug: launcher-l0-l1
date: 2026-11-30
status: approved
spec: docs/specs/2026-11-30-tv-launcher-rewrite.md
related: [docs/specs/2026-11-30-platform-foundation-secure-api.md, docs/design/2026-11-30-tv-paper-signal-extraction.md, docs/research/2026-11-30-launcher-codebase-audit.md, docs/research/2026-11-30-launcher-stack-research.md]
risk_areas: [build-toolchain, signing, process-split, focus-navigation, performance, local-ipc, feature-parity]
complexity: 9
review_verdict: PASS   # панель multiexpert-review пропущена по решению владельца; находки сводного ревьюера (2026-11-30) учтены, покрытие AC L0/L1 и связки версий проверены планировщиком, см. § Review
review_blockers: []
---

# Plan: новый ТВ-лаунчер `launcher-next/` — фазы L0 (основание) и L1 (оболочка)

## Context & Decision

Утверждённая спецификация `docs/specs/2026-11-30-tv-launcher-rewrite.md` (ревизия 3, правка после утверждения от 2026-11-30 — отдельный проект) задаёт фазы:

- **L0 — основание:** AC-101…AC-106, AC-141…AC-143;
- **L1 — оболочка:** AC-107…AC-113, AC-144, AC-145.

**Решение владельца 2026-11-30.** Новый лаунчер пишется с нуля как отдельный Gradle-проект `launcher-next/` (Compose for TV, AGP 9) с тем же `applicationId` `com.openstation.launcher`, ролью HOME и `targetSdk 28`. Старый `launcher/` заморожен (AGP 8.2.2, wrapper Gradle 8.5, Kotlin 1.9.22) и меняется только критичными исправлениями; удаляется в L5, когда прошивка переключается на APK из `launcher-next/`. Не-визуальная логика копируется из `launcher/` по мере надобности с адаптацией; зависимостей между проектами нет. Задача прежней редакции «перевод legacy на AGP 9», риски R8 в `legacy` и инвариант «каждая задача держит `legacy` рабочей» сняты.

Что строить, решено спецификацией; план описывает, как, в каком порядке и чем проверяется. AC не пересказываются, задачи (`tasks.md`) ссылаются на них по номерам. Ветка `feature/openstation-platform`; ничего не пушится и не публикуется до `closed-hw`.

Prerequisites спецификации на сегодня:

| # | Состояние | Влияние на план |
|---|---|---|
| P1 (release-keystore форка) | нет | T-5 делает подпись и проверку отпечатка; `launcher-next/signing/release-cert.sha256` создаётся, когда владелец передаст отпечаток. До этого блокируется только AC-140 (L5) и сборка прошивки с `-Launcher next` |
| P2 (Mi Box 4 + adb) | разрешено (OD-4), IP владелец сообщит позже | до получения IP — замеры в эмуляторе с пометкой «неподтверждён»; на приставке — только чек-лист ниже (без перепрошивки и без смены системных настроек) |
| P3 (дизайн экранов фазы) | макеты L1 заказаны в Open Design, утверждения нет | T-P3 собирает `docs/design/tv-launcher-screens.md` (L1); **все UI-задачи L1 (T-11…T-17) стоят после утверждения владельцем** |
| P4 (baseline AC-101) | нет | T-2 — до любой правки `launcher/` и до первого замера `next` (T-18) |
| P5 (M0 T-11, T-12b в `launcher/`) | выполнено: `e094b91`, `c15ea17` | заморозку можно фиксировать (T-4) |
| P6 (системная экранная клавиатура) | в эмуляторе штатная | в L0/L1 ввода текста нет; не блокирует |

## Technical Approach

### 1. Исходная точка (HEAD ветки)

- `launcher/`: один модуль `:app`, 54 файла Kotlin в `app/src/main` (аудит §0, §9: 29 087 LOC, 73 % визуал), 15 классов unit-тестов JUnit 4 (41 тест). AndroidX выключен, внешних зависимостей нет. AGP 8.2.2, Kotlin 1.9.22, wrapper 8.5, `compileSdk 34`, `minSdk 26`, `targetSdk 28`, `versionCode 56`. Release без keystore подписывается debug-ключом, с `OPENSTATION_KEYSTORE_*` — ключом форка (`launcher/app/build.gradle.kts`, `releaseOptional`). **Не меняется** (заморозка).
- Прошивка: `scripts/build_firmware.ps1:161-178` собирает `launcher/` системным Gradle (`assembleRelease`) и кладёт `launcher/app/build/outputs/apk/release/app-release.apk` в `firmware/OpenStationLauncher.apk` (ключ `launcher` в `manifest.json`); `scripts/build_service_images.ps1` и OTA берут APK из `manifest.json`. `scripts/deploy.ps1:532` при сборке из исходников берёт debug-APK `launcher/`.
- CI: job `android-apps` (`.github/workflows/ci.yml`, «Launcher & IME Gradle checks») — `launcher/` и `ime/`, JDK 17. Тот же файл сейчас правит M1 (job `openapi-lint`, TSan, T-14 — правка в рабочем дереве M1).
- Демон: маршруты и политика — `docs/api/legacy-routes.md`, `docs/api/legacy-route-policy.json`; маршруты `local_admin=true` — вход `ConfirmDialogPolicy` (AC-145).
- `tools/api_baseline/replay.py` — клиент сравнения ответов; сервера-эмуляции демона для Mi Box нет — его делает T-1.
- AVD `os28`: `tv_1080p`, 1920×1080, density 240, `google_apis/x86_64` API 28 (`adb root` доступен). SDK: `android-34…37.0`, `android-37.1` нет; `apkanalyzer` есть; `pwsh` на хосте нет.

### 2. Сборочный стек `launcher-next/` — спайк первой задачей (T-0)

Требования одобренных артефактов (AAR-метаданные, подтверждено 2026-11-30 и повторно ревьюером):

| Артефакт | `minCompileSdk` | `minAndroidGradlePluginVersion` | minSdk |
|---|---|---|---|
| `androidx.compose.ui:ui-android:1.13.0` (BOM 2026.11.01) | 37, minor 1 | 9.1.0 | 24 |
| `androidx.compose.foundation:foundation-android:1.13.0` | 37, minor 1 | 9.1.0 | 24 |
| `androidx.activity:activity-compose:1.13.0` | 36 | 8.9.1 | 23 |
| `androidx.tv:tv-material:1.1.0` | 35 | 8.6.0 | 23 |
| `io.coil-kt.coil3:coil-compose-android:3.6.3` (не в L0–L1) | 37 | — | 23 |

Ограничения инструментов (проверены по официальным страницам 2026-11-30):

- AGP → Gradle (developer.android.com/build/releases/about-agp): 9.5 → ≥ 9.6.0; 9.3 → ≥ 9.5.0. API 37.0 требует AGP ≥ 9.1.1; API 37.1 в таблице не упомянут, release notes AGP 9.5 заявляют максимум API 37.
- KGP (kotlinlang.org, gradle-configure-project): 2.4.20–2.4.21 официально поддерживает Gradle 7.6.3–9.7.0 и AGP 8.5.2–9.3.1; более новые «можно, но возможны предупреждения». Связка AGP 9.5.1 + Gradle 9.9.1 — вне официального диапазона KGP 2.4.21.
- AGP 9.5.1 по POM тянет KGP 2.2.10 → версия KGP задаётся явно. AGP 9: встроенный Kotlin (плагин `org.jetbrains.kotlin.android` не применяется, `kotlinOptions` → `kotlin { compilerOptions }`), newDsl по умолчанию, R8-умолчания строже. JDK 17.

Поэтому финальная связка не фиксируется планом, а выбирается спайком T-0 в scratch-проекте вне репозитория:

| Связка | AGP | Gradle | KGP / compose-плагин | compileSdk | Статус |
|---|---|---|---|---|---|
| **A (основная)** | 9.5.1 (2026-11-05) | 9.9.1 (2026-11-10) | 2.4.21 явно | 37.1 | вне официального диапазона KGP; **выбрана спайком T-0 (2026-11-30)**, пины — `stack-spike.md` |
| **B (запасная)** | 9.3.1 (2026-07-23) | 9.5.0 (2026-04-28) | 2.4.21 явно | 37.1 | в официальном диапазоне KGP |

Состав спайка: BOM 2026.11.01 (`ui`, `foundation`, `runtime`, `animation`), `activity-compose` 1.13.0, один `@Composable` в `ComponentActivity`, один JVM unit-тест, сборки `debug` и `release` (R8 + `shrinkResources`, `-assumenosideeffects` для `Log.d`), `minSdk 26`, `targetSdk 28`. Спайк не коммитится; в репозиторий попадает только отчёт.

**Критерий выбора.** Связка проходит, если: (1) `assembleDebug assembleRelease testDebugUnitTest lintDebug` без ошибок на JDK хоста (21) с target 17; (2) `buildEnvironment` показывает KGP 2.4.21 (не 2.2.10); (3) release-APK с R8 ставится в AVD `os28`, `@Composable` отрисован (`uiautomator dump` находит test tag), в logcat нет `FATAL`/`VerifyError`; (4) `compileSdk 37.1` принят без флагов подавления (`android.suppressUnsupportedCompileSdk` и т. п.) — иначе флаг и его причина записываются в отчёт как риск; (5) нет предупреждений KGP о несовместимой версии AGP/Gradle. **A** выбирается, если выполнены 1–5. Если у A только (5) или (4) не выполнены — выбирается **B**, если она проходит 1–5. Если не проходят обе — остановка и решение владельца (варианты: BOM 2026.09.00 с повторным спайком; A с принятым риском предупреждений KGP). Результат — `docs/plans/launcher-l0-l1/stack-spike.md` (версии, команды, вывод `buildEnvironment`, размеры APK, вердикт) и строка в `progress.md`; T-4 берёт версии оттуда.

`android.useAndroidX=true` — только в `launcher-next/gradle.properties`. `platforms;android-37.1` ставится `sdkmanager` пользователем (без root) в `~/Android/Sdk`.

### 3. Сосуществование `launcher/` и `launcher-next/` (T-4, T-5)

- `launcher-next/` — самостоятельный проект: свой `settings.gradle.kts`, wrapper, `gradle/libs.versions.toml`; никаких `includeBuild`/`srcDir`/project-ссылок на `launcher/` (проверка `tools/launcher_build/check_isolation.py`).
- **Заморозка `launcher/`.** Коммит заморозки — HEAD на момент T-4 (хеш в `progress.md`, раздел «Журнал заморозки»). Любая позже правка `launcher/` — критичное исправление или задача платформенной вехи; строка в журнале: хеш, причина, нужен ли перенос в `launcher-next/`. `check_isolation.py --freeze <hash>` сверяет коммиты, затронувшие `launcher/`, с журналом.
- **Копирование логики.** Копии — в пакетах модулей (`com.openstation.launcher.daemon`, `.player`, `.app.<feature>`), чтобы dex `next` не содержал классов с FQN из `launcher/app/src/main` (`check_dex.py`, AC-141). В KDoc копии — исходный путь и хеш заморозки.
- **`versionCode`** `next` начинается со 100 (AC-102); `versionName` — `2.0.0-l0` и т. д. Критичные исправления `launcher/` не поднимают `versionCode` выше 99.
- **Выбор APK прошивкой (T-5).** `build_firmware.ps1` и `deploy.ps1` получают `-Launcher legacy|next`, по умолчанию `legacy` до L5. `legacy` — прежний путь без изменений. `next` — `launcher-next\gradlew.bat assembleRelease` (собственный wrapper, а не найденный системный Gradle: системный может быть ниже требуемого AGP 9), APK `launcher-next\app\build\outputs\apk\release\app-release.apk` → тот же `firmware\OpenStationLauncher.apk`. Проверка подписи: для `next` обязательна (AC-102); для `legacy` — печать подписанта и предупреждение о debug-ключе. `build_service_images.ps1` и OTA не меняются. Логика проверки подписи дублируется в `tools/launcher_build/verify_apk_signer.py` с тестами (`pwsh` на хосте нет).
- **CI (T-5).** Новый job `launcher-next`: JDK 17, `sdkmanager "platforms;android-37.1"`, одноразовый keystore (`keytool -genkeypair` в шаге), `./gradlew assembleDebug assembleRelease testDebugUnitTest lint` (все модули) и один шаг `python3 tools/launcher_build/ci_checks.py`. Последующие задачи добавляют проверки в `ci_checks.py`, а **не** в `ci.yml` — так `ci.yml` правится одной задачей. Job `android-apps` (`launcher/`, `ime/`) не меняется.
- **На устройстве** установлен один APK: `next` ставится поверх `legacy` того же ключа; обратно — только `adb uninstall`. В эмуляторе разработка ведётся на чистой установке `next`; `legacy` ставится только для baseline (T-2) и проверки обновления поверх (L5).

### 4. Модули (T-6) и границы (AC-103)

```
:app ──implementation──> :design, :daemon, :player-api
:app ──runtimeOnly─────> :player
:player ─implementation> :daemon, :player-api        (без Compose, без :design)
:design, :daemon, :player-api — без зависимостей на :app/:player
```

Android-библиотеки, namespace `com.openstation.launcher.<module>`. Проверка — `check_modules.py` по `:app:dependencies --configuration releaseCompileClasspath` / `releaseRuntimeClasspath` и `:player:dependencies`; grep литералов `127.0.0.1|:8080|8086|8087|8092` по `launcher-next/` вне `launcher-next/daemon/src/main` пуст.

### 5. `DaemonClient` и `StationStateSource` (T-7, AC-104)

- `:daemon`: `DaemonEndpoints` (хост, порты 8080/8086/8087/8092, таймауты, лимит ответа — одно место), `DaemonClient` на `HttpURLConnection` (без OkHttp), `suspend`-методы на внедряемом `Dispatchers.IO`, результат `DaemonResult<T>` = `Ok` | `DaemonError.{NoConnection, Timeout, Http(code), Parse, Unauthorized401, ConfirmationRequired428, Forbidden403, ConfirmationBusy409, Cooldown429, TooLarge}`; разбор — `org.json` фреймворка.
- **Жёсткие требования безопасности (находки ревью):** хост — только литерал `127.0.0.1` (не `localhost`, без DNS); `instanceFollowRedirects = false`, 3xx → `DaemonError.Http`; лимит размера ответа (по умолчанию 1 МБ, задаётся per-method для больших ответов) — чтение потока обрывается при превышении → `TooLarge`; `connectTimeout`/`readTimeout` на каждом запросе; тела запросов/ответов и значения заголовка авторизации не пишутся в лог (в лог — путь, код, длительность). `AuthHeaderProvider` — пустой до M2a.
- `StationStateSource`: `StateFlow<StationState>`; источник L0–L1 — опрос `/api/status` с интервалами `legacy` (из `daemon-contract.md`), потеря связи → `Disconnected`, повтор каждые 5 с (AC-110). `UdpCommandParser.parse(bytes): UdpEvent?` (> 64 КБ, не-JSON, неизвестная команда → `null` + лог) — в L0 с табличными тестами; слушатель 8086 подключается в L3 (владелец порта — служба станции, AC-124).
- Тесты — `com.sun.net.httpserver` (порт 0) на каждый метод, ошибки, таймауты, редирект, превышение лимита. **`org.json` в JVM-тестах — заглушка `android.jar`** (методы бросают `RuntimeException("Stub!")`, а `isReturnDefaultValues` делает их пустыми), поэтому тестам разбора нужна реальная реализация: `org.json:json:20260814` как `testImplementation` — новая зависимость, решение владельца **OD-5** (рекомендация — одобрить). Без одобрения — запасной вариант OD-5.

### 6. Интерфейс L1: состояние, единица кадра, фокус, диалоги

- **Одна Activity** (`MainActivity`, `ComponentActivity` + `setContent`). Экраны — `@Composable` от неизменяемого состояния; держатели — обычные классы со `StateFlow` в `AppContainer` (ручное DI). ViewModel-Compose не добавляется.
- **Единица кадра (D-3).** `FrameUnit` в `:design`: `1 fpx = ширина окна в dp / 1920`; `Int.fpx: Dp`, `Int.fsp: TextUnit`. Эмулятор (density 240) и Mi Box (ожидается 320) рисуют один кадр; в `:app` нет числовых `sp`.
- **Фокус (AC-109).** `Modifier.tvFocusable(...)` в `:design`: обводка 3 fpx `#F1EEE8` с отступом 5 fpx (`drawWithContent`), масштаб 1,04 через `graphicsLayer`, 200 мс `CubicBezierEasing(.23f, 1f, .32f, 1f)`, `zIndex`. Длинное OK — `LongPressDetector(clock)` (460 мс от `KeyDown`, `repeatCount > 0` игнорируется). Восстановление фокуса — `FocusRequester` + ключ элемента в записи стека.
- **tv-material** — только если `Surface` с `Glow.None`, `tonalElevation = 0` точно даёт индикатор AC-109 (спайк в начале T-12); иначе компоненты на `foundation`, зависимость не добавляется.
- **Стек экранов** — `ScreenStack` (чистый Kotlin): `push`, `pop`, `home`, `openByAlias`, слои `Dialog → Menu → Screen`, ключ фокуса. Back — `BackHandler` (activity-compose 1.13.0); Home — `onNewIntent` с категорией HOME. Переходы 150 мс; при `ANIMATOR_DURATION_SCALE == 0` анимации выключены (AC-113).
- **Диалоги (AC-145)** — `ConfirmDialog` в `:design` (обычный и `HoldToConfirm` 1,5 с); тайм-аут 30 с = отмена. `ConfirmDialogPolicy` (`:app`) — `route_id → DialogSpec` для маршрутов `local_admin`; `ConfirmDialogPolicyTest` сверяет множество ключей с `docs/api/legacy-route-policy.json` (путь передаётся системным свойством из Gradle: `rootDir/../docs/api/...` — чтение файла репозитория, не зависимость между проектами).
- **Главный экран (AC-110)** — колонка рядов из `HomeRowModel`; ряд «Приложения» — `LazyRow` с `key`/`contentType`. Часы — `ClockState` (тик раз в минуту), текст читается в фазе отрисовки. **Метрика рекомпозиций** (заменяет прежнюю формулировку «счётчик не растёт»): в debug-сборке `RecompositionProbe(tag)` (debug-only, `SideEffect` + счётчик) на корне `HomeScreen`, каждом ряду, каждой плитке ряда «Приложения» и тексте часов; запись каталога `home-clock-fast` с фейковыми часами (тик 2 с) пишет счётчики в logcat (тег `RecompProbe`) после каждого тика; `tools/launcher_nav/recomp_check.py` за 10 тиков требует: прирост рекомпозиций корня и всех рядов = 0, текста часов — 0 (смена — в отрисовке), число отрисовок часов 10 ± 1; при переходе фокуса по 6 плиткам (5 нажатий →) — прирост ≤ 2 плиток на нажатие (уходящая и получающая фокус), корень и прочие ряды — 0. В release `RecompositionProbe` — no-op (`src/release/`).
- **Источник «Сейчас играет» в L1** — порт `NowPlayingSource` (реализация L1 пустая → «Ничего не играет»), действия — `PlayerCommands` (no-op с логом). Живые данные — L2.
- **Приложения (AC-111)** — `AppsRepository` (`PackageManager` на `Dispatchers.Default`, иконки → `ImageBitmap` размера плитки, LRU), `StationAppsPolicy` (копия), `PACKAGE_ADDED/REMOVED/CHANGED`, `POST /api/apps/cache` через `DaemonClient`, закреплённые/порядок/скрытые — `SettingsStore`.
- **Заставка (AC-112)** — `ScreensaverIdlePolicy` (копия + новые значения), `WallpaperCatalog`/`WallpaperValidator`/`WallpaperDecoder` (лимиты до декодирования, ≤ 2 bitmap); Coil в L1 не подключается (D-6).

### 7. Каталог экранов (T-10, AC-106) и скриншоты

- `CatalogActivity` в `launcher-next/app/src/debug/` с **`android:exported="false"`** (находка ревью). `shots.py` запускает её через `adb root` + `am start -n com.openstation.launcher/.catalog.CatalogActivity --es entry <id>` (uid 0 проходит проверку экспорта; `adb root` доступен в образе `google_apis` AVD `os28`). Первый шаг T-10 — проверка этого способа; если не работает — `adb shell run-as com.openstation.launcher am start ...` (от uid приложения), результат в `progress.md`. На Mi Box каталог не запускается (там нет root и это не нужно: AC-106 — эмулятор).
- Каждая запись — компонент или экран в фиксированном состоянии на фейковых данных; `testTag` = id; `testTagsAsResourceId = true`. Список записей `shots.py` получает из `CatalogEntries` (debug-ресурс `catalog_entries.txt`, генерируется задачей Gradle, читается `aapt2 dump`/`unzip -p`) — без экспортируемых точек входа.
- Скриншоты — `docs/plans/tv-launcher-rewrite/shots/<phase>/<id>.png`. «Каталога нет в release» и «нет FQN из `launcher/`» — `check_dex.py` по release-APK.

### 8. Замеры (T-1, T-2, T-18)

`tools/launcher_perf/` (Python stdlib + `adb`): `measure.py` (кадры по `gfxinfo framestats`, холодный старт, PSS, простой, underrun), `nav_scenario.py` (60 нажатий, 400 мс, без `KEYCODE_HOME` — на Mi Box не вызывает выбор HOME), `daemon_stub.py` (HTTP на `127.0.0.1` хоста по записанным ответам `daemon/tests/contract/baseline/` + UDP-события), `compare.py` (≤ 110 % медианы; пороги AC-144). Разбор `dumpsys` — чистые функции с тестами на образцах.

## Affected Modules & Files

| Путь | Изменение | Задача |
|---|---|---|
| `docs/plans/launcher-l0-l1/stack-spike.md` | New | T-0 |
| `tools/launcher_perf/**` | New | T-1 |
| `docs/plans/tv-launcher-rewrite/{baseline,daemon-contract,parity}.md`, `baseline-raw/` | New | T-2, T-3 |
| `docs/design/tv-launcher-screens.md` (раздел L1) | New | T-P3 |
| `launcher-next/{settings.gradle.kts,build.gradle.kts,gradle.properties,gradlew,gradlew.bat,gradle/**}` | New | T-4 |
| `launcher-next/app/**` (`src/main`, `src/test`, `src/debug`, `src/release`) | New | T-4…T-17 |
| `launcher-next/{design,daemon,player-api,player}/**` | New | T-6, T-7, T-9, T-11…T-13 |
| `launcher-next/app/proguard-rules.pro`, `launcher-next/signing/{README.md,release-cert.sha256}` (отпечаток — после P1) | New | T-5 |
| `scripts/build_firmware.ps1`, `scripts/deploy.ps1` | Modified (`-Launcher`, подпись) | T-5 |
| `.github/workflows/ci.yml` | Modified (новый job `launcher-next`, один раз) | T-5 |
| `tools/launcher_build/{ci_checks,check_isolation,check_dex,check_modules,check_manifest,check_ui_rules,check_parity,verify_apk_signer}.py` + `tests/` | New | T-3…T-11, T-17 |
| `tools/launcher_nav/{shots,walk,recomp_check}.py`, `routes.json` | New | T-10, T-12, T-14 |
| `launcher/` | **не меняется** (заморожен; исключения — журнал заморозки) | — |

## Decisions Made

| # | Решение | Почему | Отвергнуто |
|---|---|---|---|
| D-1 | Связка инструментов выбирается спайком T-0: A (AGP 9.5.1/Gradle 9.9.1/KGP 2.4.21) или B (AGP 9.3.1/Gradle 9.5.0/KGP 2.4.21), `compileSdk 37.1`, JDK 17 | Compose 1.13 требует AGP ≥ 9.1 и compileSdk 37.1; A вне официального диапазона KGP, B внутри; решает эмпирический прогон | фиксация A без проверки; AGP 8.x (несовместим с BOM) |
| D-2 | Пины не моложе 14 дней; `compose-bom 2026.11.01` подключается в репозиторий не раньше 2026-12-03 (OD-2) | правило свежести владельца | AGP 9.5.3, Gradle 9.9.3 (моложе порога) |
| D-3 | Единица кадра `fpx` = ширина окна / 1920 | плотности эмулятора и Mi Box разные, дизайн — в пикселях кадра | прямые dp |
| D-4 | Индикатор фокуса — свой модификатор; tv-material только при точном совпадении | AC-109; `SurfaceGlow` рисует тень на API 28 (AC-108) | tv-material по умолчанию |
| D-5 | UDP 8086 в `next` не слушается до L3; разбор и тесты — в L0 | владелец порта — служба станции (AC-124) | слушатель в `MainActivity` |
| D-6 | Coil в L0–L1 не подключается | нет сетевых изображений; обои — свой декодер с лимитами | Coil для обоев |
| D-7 | Инструментальные UI-тесты не пишутся; UI — unit-тесты держателей, каталог, `walk.py`, `recomp_check.py`, скриншоты | спецификация, Testing; Robolectric — неодобренная зависимость | `ui-test-junit4` |
| D-8 | `ConfirmDialogPolicyTest` сверяет ключи с `legacy-route-policy.json` | один источник `local_admin` с платформой | ручной список |
| D-9 | Mi Box — только чтение и установка/удаление тестового APK по adb; без смены HOME, системных настроек и свойств, без перепрошивки | условие владельца (OD-4) | замеры с назначением HOME |
| D-10 | `ci.yml` правит только T-5; дальнейшие проверки — через `tools/launcher_build/ci_checks.py` | `ci.yml` параллельно правит M1; меньше конфликтов | шаг в `ci.yml` на каждую задачу |
| D-11 | Копии логики — в пакетах модулей `launcher-next/`, не в исходных пакетах | проверяемость AC-141 по FQN, различимость в логах | сохранение исходных пакетов |
| D-12 | `CatalogActivity` — debug, `exported=false`, запуск через `adb root` | не расширять экспортируемую поверхность даже в debug | экспортированная debug-Activity |

## Dependencies

Проверено 2026-11-30: версии — `maven-mcp check_multiple_dependencies`; OSV — `maven-mcp get_dependency_vulnerabilities`; даты — `Last-Modified` POM (`dl.google.com`, `repo1.maven.org`) и `services.gradle.org/versions/all`; совместимость — about-agp и kotlinlang (gradle-configure-project); AAR-метаданные — прошлый проход плана и ревьюер. Ни одна версия по сравнению с прежней редакцией не повышена; добавлены запасная связка B и `org.json` (OD-5).

```
Dependency: com.android.tools.build:gradle (AGP) — role: сборка launcher-next/ (launcher/ остаётся на 8.2.2)
- latest stable: 9.5.3 (2026-11-25, моложе порога); кандидаты: 9.5.1 (2026-11-05, связка A) и 9.3.1 (2026-07-23, связка B); выбор — спайк T-0
- vulnerabilities: OSV — нет (9.5.1, 9.3.1)
- API: AGP 9 — встроенный Kotlin, kotlin { compilerOptions }, newDsl по умолчанию, строже R8; min Gradle 9.5 → 9.6.0, 9.3 → 9.5.0; API 37.0 → AGP ≥ 9.1.1, 37.1 не задокументирован (проверка спайком)
Dependency: Gradle wrapper — role: сборка launcher-next/
- latest stable: 9.9.3 (2026-11-27); кандидаты 9.9.1 (2026-11-10, A) и 9.5.0 (2026-04-28, B); distributionSha256Sum обязателен
Dependency: org.jetbrains.kotlin:kotlin-gradle-plugin + org.jetbrains.kotlin.plugin.compose — role: Kotlin и Compose-компилятор
- latest stable: 2.4.21 (2026-10-08); OSV — нет; официально AGP 8.5.2–9.3.1, Gradle ≤ 9.7.0; задаётся явно (AGP 9.5.1 по POM тянет 2.2.10), проверка `buildEnvironment`
Dependency: androidx.compose:compose-bom:2026.11.01 — role: ui, foundation, runtime, animation 1.13.0 (material3 не подключается)
- latest stable: 2026.11.01 (2026-11-19); OD-2 закрыт: в репозиторий не раньше 2026-12-03 (в scratch-спайке T-0 — допустимо); OSV — нет
- API: minCompileSdk 37.1, minAGP 9.1.0, minSdk 24
Dependency: androidx.tv:tv-material:1.1.0 — role: ТВ-компоненты (условно, D-4)
- latest stable: 1.1.0; OSV — нет; Surface(onClick, onLongClick, scale, border, glow, tonalElevation), Glow.None
Dependency: androidx.activity:activity-compose:1.13.0 — role: setContent, BackHandler
- latest stable: 1.13.0; OSV — нет; BackHandler не deprecated
Dependency: org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0 — role: прямое объявление (StateFlow, Dispatchers)
- latest stable: 1.11.0; OSV — нет; сверка с графом Compose (`:app:dependencies`), при более новой в графе — пин её
Dependency: org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0 (testImplementation) — role: виртуальное время в тестах
- latest stable: 1.11.0; OSV — нет; OD-1 закрыт: одобрено
Dependency: org.json:json:20260814 (testImplementation) — role: реальная реализация org.json в JVM-тестах разбора (android.jar — заглушка)
- latest stable: 20260814 (2026-08-14, ≥ 14 дней); OSV — нет; в APK не попадает; НОВАЯ зависимость, OD-5 закрыт: одобрено владельцем 2026-11-30, только `testImplementation`
- API: тот же пакет org.json (JSONObject/JSONArray), что во фреймворке Android; расхождения поведения с версией API 28 (например, `opt*`/`NaN`) покрываются тестами только на используемых методах
Dependency: io.coil-kt.coil3:coil-compose:3.6.3 — role: изображения; в L0–L1 НЕ подключается (D-6); latest stable 3.6.3, OSV — нет
Dependency: junit:junit:4.13.2 — без изменений
```

Правило ≥ 14 дней соблюдено для всех пинов, кроме BOM (дата-ворота). Не добавляются: Media3, библиотеки навигации, DI, ViewModel-Compose, OkHttp, сериализация, шифрованные prefs, Leanback, Firebase, Robolectric, `ui-test-junit4`, `ui-tooling`.

## Risks & Mitigations

| Риск | Вероятность / влияние | Митигация |
|---|---|---|
| Связка A собирается, но KGP вне официального диапазона даёт тихие дефекты | средняя / среднее | критерий (5) спайка; при предупреждениях — B; повтор `buildEnvironment` в T-4 |
| `compileSdk 37.1` не принимается AGP 9.3.1/9.5.1 без флагов | средняя / среднее | критерий (4); флаг допускается только с записью риска; иначе OD владельцу |
| Конфликт в `.github/workflows/ci.yml` с M1 (openapi-lint, TSan, T-14 — сейчас в рабочем дереве M1) | высокая / среднее | правка только в T-5; отдельный коммит только с `ci.yml`; начинать после коммита M1 T-14 или до его старта, на свежем HEAD; шаги M1 не трогать; при конфликте — rebase/ручное слияние с сохранением шагов M1 |
| AVD `os28` и CPU хоста делятся с perf/e2e M1 | высокая / среднее | замеры (T-2, T-18) и `walk.py`/`shots.py` — не одновременно с `perf.py`/`m0_e2e.sh`/`m1_e2e.sh`; проверить `adb devices`/процессы эмулятора перед стартом |
| Расхождение копии логики с критичным исправлением `launcher/` | низкая / среднее | журнал заморозки, `check_isolation.py --freeze` |
| `org.json` не одобрен (риск снят: OD-5 одобрен 2026-11-30) | средняя / низкое | запасной вариант OD-5 (собственный минимальный разборщик) |
| Compose на A53/2 ГБ медленный | средняя / высокое | AC-144 до L2; `recomp_check.py`; R8 + AOT `speed`; performance-expert |
| IP Mi Box не получен | средняя / среднее | эмулятор, «неподтверждён», риск в LH-1 |
| Нет утверждения дизайна L1 (P3) | высокая / блокирует L1 | T-P3 параллельно L0; L0 от P3 не зависит |
| Запуск `CatalogActivity` (`exported=false`) из `shots.py` | низкая / низкое | `adb root`; запасной `run-as`; проверка первым шагом T-10 |
| Демон-эмуляция расходится с живым демоном | средняя / среднее | ответы из baseline M0; UDP-сценарий сверяется в эмуляторе с живым демоном x86_64 |

## Verification & Sources

- **Источник истины:** AC L0 (101…106, 141…143) и L1 (107…113, 144, 145) + `docs/design/tv-launcher-screens.md` (L1, утверждённый в P3) + `extraction` §1, §3, §5, §9.
- **Покрытие AC → задачи:**

| AC | Задачи | Проверка |
|---|---|---|
| AC-101 | T-1, T-2 | `baseline.md`, `daemon-contract.md`, тест согласованности контракта |
| AC-102 | T-0 (связка), T-4, T-5 | сборки, `verify_apk_signer.py` + тесты, job `launcher-next` |
| AC-103 | T-6 | `check_modules.py`, grep литералов |
| AC-104 | T-7 | `:daemon` unit-тесты, security-expert |
| AC-105 | T-8 | `SettingsStore`/миграция — unit-тесты |
| AC-106 | T-10 (L0), T-17 (L1) | `shots.py`, `check_dex.py`, отметка владельца |
| AC-141 | T-4, T-5 | `check_isolation.py`, `check_dex.py`, журнал заморозки, манифест `next` |
| AC-142 | T-3 | `check_parity.py` |
| AC-143 | T-9 | `check_manifest.py`, `IntentRouterTest`, `AesCtrProxyServerTest`, security-expert |
| AC-107 | T-11 | `ContrastTest`, `FrameUnitTest`, `check_ui_rules.py` |
| AC-108 | T-11 | `check_ui_rules.py` |
| AC-109 | T-12 | `LongPressDetectorTest`, `ScreenStackTest`, `walk.py` |
| AC-110 | T-14 | `HomeStateHolderTest`, `recomp_check.py`, `walk.py`, скриншоты |
| AC-111 | T-15 | `AppsStateHolderTest`, `MoveModeTest`, `walk.py` |
| AC-112 | T-16 | тесты политик и валидатора обоев, скриншоты |
| AC-113 | T-11 (контраст), T-12 (анимации), T-17 (строки, `contentDescription`) | `check_ui_rules.py`, `MotionTest` |
| AC-144 | T-18 | `early-check.md`, `compare.py` |
| AC-145 | T-13 | `HoldProgressTest`, `ConfirmGateTest`, `ConfirmDialogPolicyTest` |

- **Сложность: 9 (critical).** Тесты в каждой задаче с кодом; экспертные ревью: security-expert (T-7, T-9), performance-expert (после T-15 и на T-18), ux-expert (T-P3, T-17), build-engineer (T-0, T-4, T-5).
- **Пирамида:** L0 build — `cd launcher-next && ./gradlew assembleDebug assembleRelease`; L1 static — `lint`, `python3 tools/launcher_build/ci_checks.py`; L2 unit — `./gradlew testDebugUnitTest` (все модули), Python — `python3 -m unittest discover -s tools/launcher_perf/tests -t .` и `-s tools/launcher_build/tests -t .`. Сверх пирамиды по спецификации: `walk.py`, `shots.py`, `recomp_check.py`, замеры.
- **Окружение:** на хосте только `/usr/lib/jvm/java-21-openjdk`; AGP 9 требует JDK ≥ 17, поэтому Gradle запускается на JDK 21, байткод — target 17 (`compilerOptions.jvmTarget`, `compileOptions`); CI — JDK 17. Совместимость JDK 21 со связкой проверяет T-0, `ANDROID_HOME=~/Android/Sdk`, AVD `os28`, демон x86_64 SIM (`tools/api_baseline/m0_e2e.sh`, шапка).

## Out of Scope

- L2…L5; экраны настроек (AC-125) — L4a; UDP-слушатель 8086, `StationAudioService` с логикой, `OverlayService` — L3; токен лаунчера — M2a/M2b.
- Любые правки `launcher/`, кроме журнала заморозки; перевод `launcher/` на AGP 9/R8.

## Execution order

Зависимости: T-0 → T-4 → T-5 → T-6 → T-7 → T-8 → T-9 → T-10 → **[P3 утверждён]** → T-11 → T-12 → T-13 → T-14 → T-15 → T-16 → T-17 → T-18. Ветка T-1 → T-2 → T-3 → T-P3 идёт параллельно; T-7 ждёт T-2 (`daemon-contract.md`), T-18 ждёт T-2 (baseline).

Каждая задача с кодом оставляет `launcher-next/` зелёным (сборка debug/release, все unit-тесты, `ci_checks.py`); `launcher/` не меняется (`git diff --stat <freeze>.. -- launcher/` пуст или покрыт журналом).

**Запуски агента (в `launcher-next/` — один агент за раз; документы и инструменты — параллельно):**

| Запуск | Задачи | Почему вместе | Параллельно с M1 (R8: T-14, T-15, gates) | Модель |
|---|---|---|---|---|
| LR0 | T-0 | спайк в scratch, только отчёт | да; не одновременно с `perf.py` M1 (CPU, AVD) | build-engineer (Sonnet) |
| LR1 | T-1, T-2 | инструменты замеров, baseline, контракт | да (Python); замеры в `os28` — не одновременно с perf/e2e M1 | Sonnet |
| LR2 | T-3, T-P3 | паритет — вход дизайна; сборка макетов Open Design | да | Sonnet; designer; ux-expert |
| LR3 | T-4 | каркас проекта, заморозка | да (только `launcher-next/`, `tools/launcher_build/`) | build-engineer (Sonnet) |
| LR4 | T-5 | подпись, R8, `-Launcher`, CI | **нет**: `ci.yml` — после коммита M1 T-14 (или до старта R8); отдельный коммит | build-engineer (Sonnet) |
| LR5 | T-6, T-7 | модули и клиент демона (после T-2) | да | Sonnet; security-expert (Opus) по T-7 |
| LR6 | T-8, T-9 | настройки, сетевая политика, экспорт, прокси | да | Sonnet; security-expert (Opus) по T-9 |
| LR7 | T-10 | Compose и каталог, не раньше 2026-12-03 | да; `shots.py` — не одновременно с e2e M1 | Sonnet |
| gate L0 | `/finalize` по L0; скриншоты L0 владельцу | — | — | по правилам |
| LR8 | T-11, T-12 | дизайн-система и фокус | да | Sonnet |
| LR9 | T-13, T-14 | диалоги и главный экран | да | Sonnet |
| LR10 | T-15 | приложения | да | Sonnet; performance-expert |
| LR11 | T-16 | заставка и обои | да | Sonnet |
| LR12 | T-17 | тексты, доступность, скриншоты L1 | да | Sonnet; ux-expert |
| LR13 | T-18 | ранняя проверка (Mi Box по adb, иначе эмулятор) | замеры — не одновременно с perf M1 | Sonnet; performance-expert |
| gates L1 | `/finalize` по L1; acceptance (`test-runner`) | — | — | по правилам |

Пока M1 закрывается (R8), безопасно параллельно идут LR0, LR1 (без замеров во время perf M1), LR2, LR3. LR4 — строго после коммита M1 T-14.

Контрольные точки владельца: **P3** (дизайн L1) — до LR8; **AC-106** (скриншоты L0 после LR7, L1 после LR12); **AC-144** — решение «идти в L2» по T-18; IP Mi Box — к T-2/T-18.

## Контрольная точка P3 — экраны L1

Макеты заказаны владельцем в Open Design (проект `openstation-paper-signal`): главный экран с рядом «Приложения», быстрым доступом «Таймеры», баннером «Нет связи», «Ничего не играет»; экран «Приложения»; меню по длинному OK; два диалога подтверждения (обычный и с удержанием); состояния загрузки/пусто/ошибка; доработка заставки. T-P3 собирает их в `docs/design/tv-launcher-screens.md` (L1): для каждого экрана — раскладка в `fpx`, состояния, начальный фокус, Back/Home, тексты, длинные списки; сверяет с таблицей ниже; ux-expert; **утверждение владельцем**.

| Экран / компонент L1 | Ожидаемый макет | Что сверить |
|---|---|---|
| Главный (AC-110) | доработанный ТВ 01 | ряд «Приложения» (до 6 + «Все приложения»), быстрый доступ «Музыка/Приложения/Таймеры/Настройки», статусы «Микрофон выключен» и громкость с подписью, баннер «Нет связи со станцией», «Ничего не играет» + «Моя волна», скрытый блок погоды |
| Приложения (AC-111) | новый | сетка 6 колонок, меню (6 пунктов), режим перемещения с подсказкой, скелетон, «Приложений нет», ошибка с «Повторить» |
| Меню по длинному OK | новый | фокус, Back |
| Диалоги (AC-145) | новые, два | фокус на безопасном, кольцо удержания, «Удерживайте OK», тело с параметрами |
| Заставка (AC-112) | доработанный ТВ 05 | стили «Точечные/Тонкие/Моно», три положения, скрим, ночное затемнение, отключаемые слои, сдвиг |
| Загрузка/пусто/ошибка | новые | скелетон (ритм `pulse` 1,4 с), тексты |
| Индикатор фокуса, кнопки, карточки | `extraction` §3 | состояние «недоступно» |

Не входят в L1 (P3 фазы L4a): пресеты эквалайзера, «Голос станции», экран кода сопряжения (AC-131).

## Чек-лист работы с Mi Box 4 (OD-4)

Разрешено: подключение по adb, установка и удаление тестового APK, запуск по `am start -n`, чтение `dumpsys`/`/proc`, `adb reverse`, `cmd package compile` для тестового пакета. Запрещено: перепрошивка, изменение системных настроек и свойств (`settings put`, `setprop`, `wm density`), назначение HOME, `adb root`.

1. Адрес — от владельца; `adb connect <ip>:5555`; дата и время захода — в `progress.md`.
2. Зафиксировать: модель, `ro.build.version.release`, `wm density` (только чтение), частота (`dumpsys display`), свободная память; список установленных пакетов `pm list packages com.openstation` — до начала.
3. На хосте `daemon_stub.py`; `adb reverse tcp:8080 tcp:8080`, `adb reverse tcp:8086 tcp:8086`; ответ `/api/status` проверяется из приложения (лог старта) или `toybox nc`.
4. Установка тестового APK только на чистое место (`com.openstation.launcher` отсутствует); `cmd package compile -m speed -f com.openstation.launcher`.
5. Прогоны: 1 прогревочный + 5; холодный старт 10 (`am start -W -n .../.MainActivity`); PSS; простой 60 с; кадры — сценарий без `KEYCODE_HOME`. Perfetto — только если трассировка уже включена (`getprop persist.traced.enable`); включать нельзя.
6. Результат — `baseline.md` (T-2) или `early-check.md` (T-18).
7. После: `adb reverse --remove-all`, `adb uninstall com.openstation.launcher`, сверка списка пакетов с п. 2, `adb disconnect`.

## Assumptions

- ASSUMPTION: `StationStateSource` в L1 — только опрос `/api/status`; UDP-разбор с тестами есть, слушатель 8086 — в L3; откат — подключить `UdpEventReceiver` в `AppContainer`.
- ASSUMPTION: «Сейчас играет» в L1 — пустой порт, действия — no-op с логом; откат — временная реализация через `/api/music/state`.
- ASSUMPTION: `versionCode` `next` = 100+, `legacy` ≤ 99 — обновление поверх в L5 без переустановки; откат — другое число до первого релиза `next`.
- ASSUMPTION: коммит заморозки `launcher/` = HEAD на момент T-4; откат — перенести отметку на другой коммит в `progress.md`.
- ASSUMPTION: `-Launcher next` собирается собственным wrapper `launcher-next/`, а не системным Gradle, который `build_firmware.ps1` ищет для `launcher/`; откат — общий поиск с проверкой минимальной версии.
- ASSUMPTION: проверка `build_firmware.ps1`/`deploy.ps1` — чтением и Python-эквивалентом (`verify_apk_signer.py`), `pwsh` на хосте нет; полная — на машине сборки прошивки.
- ASSUMPTION: встроенные обои (≥ 4, ≤ 400 КБ) — растеризация сцен прототипа в WebP 1920×1080, подтверждается в P3.
- ASSUMPTION: до получения IP Mi Box замеры T-2/T-18 — в эмуляторе с пометкой «неподтверждён»; Mi Box-раздел добавляется позже тем же чек-листом.

## Owner decisions

Закрытые (2026-11-30):
- **OD-1** — `kotlinx-coroutines-test:1.11.0` (testImplementation): одобрено.
- **OD-2** — `compose-bom 2026.11.01`, подключение Compose в репозиторий не раньше 2026-12-03: одобрено.
- **OD-4** — подключение к Mi Box 4 по adb для замеров: разрешено; IP владелец сообщит; до этого — эмулятор с пометкой «неподтверждён»; приставку не перепрошивать, системные настройки не менять.

Открытые:
- [закрыто 2026-12-01] **OD-3** — утверждение дизайна L1 (P3): утверждён владельцем (кадры ТВ 01–48). Макеты заказаны в Open Design (`openstation-paper-signal`); утверждение — контрольная точка перед T-11.
- [x] **OD-5** (закрыт, одобрено владельцем 2026-11-30, только `testImplementation`; запасной вариант не нужен) — — `org.json:json:20260814` как `testImplementation` (реальная реализация `org.json` для JVM-тестов разбора; OSV чисто; в APK не попадает). Рекомендация: одобрить. Запасной вариант: собственный минимальный JSON-разборщик в `:daemon` (чистый Kotlin, используется и в продукте, и в тестах; ≈ 300 строк + свои тесты) — больше кода и риск расхождения с форматом демона.
- [только при провале спайка] **OD-6** — если обе связки T-0 не проходят: BOM 2026.09.00 с повторным спайком или связка A с принятыми предупреждениями KGP.

## Review

Сводный ревьюер (2026-11-30, не закоммичен) — учтено:
- Связки версий: Compose 1.13 → AGP ≥ 9.1 и compileSdk 37.1; AGP 9.5 → Gradle ≥ 9.6, JDK 17; KGP 2.4.21 вне диапазона для AGP 9.5.1/Gradle 9.9.1 → спайк T-0 с критерием и запасной связкой B (§2, D-1).
- AGP 9.5.1 тянет KGP 2.2.10; встроенный Kotlin; newDsl; строже R8 → §2, T-0, T-4.
- `org.json` в JVM-тестах — заглушка → OD-5.
- Конфликты `ci.yml` и AVD с M1 → D-10, Risks, Execution order.
- `DaemonClient`: `127.0.0.1`, без редиректов, лимит ответа, без логирования тел/токенов → §5, T-7.
- `CatalogActivity` — `exported=false` → §7, D-12; метрика рекомпозиций → §6, T-14.
- Проверенные блоки зависимостей сохранены и перепроверены (maven-mcp, OSV) — версии не повышались.

Проверено планировщиком: каждый AC L0/L1 имеет задачу и исполнимую проверку (таблица покрытия); связки A/B проверены по about-agp и kotlinlang, существование и даты версий — по репозиториям. Остаточная неопределённость (`compileSdk 37.1` на AGP 9.3/9.5) закрывается спайком, а не планом.
