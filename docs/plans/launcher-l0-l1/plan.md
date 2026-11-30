---
type: plan
slug: launcher-l0-l1
date: 2026-11-30
status: approved
spec: docs/specs/2026-11-30-tv-launcher-rewrite.md
related: [docs/specs/2026-11-30-platform-foundation-secure-api.md, docs/design/2026-11-30-tv-paper-signal-extraction.md, docs/research/2026-11-30-launcher-codebase-audit.md, docs/research/2026-11-30-launcher-stack-research.md]
risk_areas: [build-toolchain, signing, process-split, focus-navigation, performance, local-ipc, feature-parity]
complexity: 9
review_verdict: pending   # панель multiexpert-review пропущена по решению владельца; после плана — один сводный ревьюер
review_blockers: []
---

# Plan: новый ТВ-лаунчер — фазы L0 (основание) и L1 (оболочка)

## Context & Decision

Утверждённая спецификация `docs/specs/2026-11-30-tv-launcher-rewrite.md` (ревизия 3 + дополнение про «Голос станции», `status: approved`) задаёт фазы:

- **L0 — основание:** AC-101…AC-106, AC-141…AC-143;
- **L1 — оболочка:** AC-107…AC-113, AC-144, AC-145.

Что строить, решено спецификацией; этот план описывает, как, в каком порядке и чем проверяется. AC здесь не пересказываются, задачи (`tasks.md`) ссылаются на них по номерам. Ветка `feature/openstation-platform`; ничего не пушится и не публикуется до `closed-hw` (спецификация, «Что значит готово»).

Prerequisites спецификации на сегодня:

| # | Состояние | Влияние на план |
|---|---|---|
| P1 (release-keystore форка) | нет | T-6 делает подпись и проверку отпечатка; файл `launcher/signing/release-cert.sha256` создаётся, когда владелец передаст отпечаток. До этого блокируется только AC-140 (L5) и сборка прошивки `next` |
| P2 (Mi Box 4 + adb) | устройство есть, доступ — **только с разрешения владельца** на каждый заход | шаги на устройстве в T-2 и T-19 помечены `[owner-confirm]`; без разрешения — эмулятор, результат помечается «неподтверждён», риск уходит в LH-1 |
| P3 (дизайн экранов фазы) | для L1 нет | задача T-P3 (дизайн L1) + утверждение владельцем; **все UI-задачи L1 (T-12…T-18) стоят после него** |
| P4 (baseline AC-101) | нет | T-1, T-2 — первые; правки `launcher/` до коммита baseline запрещены |
| P5 (M0 T-11, T-12b в `launcher/`) | выполнено: `e094b91`, `c15ea17` | AC-141 можно начинать |
| P6 (системная экранная клавиатура) | в эмуляторе штатная | в L0/L1 ввода текста нет; не блокирует |

## Technical Approach

### 1. Исходная точка (инвентаризация, HEAD ветки)

- Один модуль `:app`, 54 файла Kotlin в `launcher/app/src/main` (аудит §0, §9: 29 087 LOC, 73 % визуал), 15 unit-тестов JUnit 4 в `app/src/test` (аудит §7). AndroidX выключен (`launcher/gradle.properties:2`), внешних зависимостей нет.
- Сборка: AGP 8.2.2, Kotlin 1.9.22 (`launcher/build.gradle.kts:2-3`), wrapper Gradle 8.5 (`launcher/gradle/wrapper/gradle-wrapper.properties`, коммит `9a9b52e`), `compileSdk 34`, `minSdk 26`, `targetSdk 28`, `versionCode 56` (`launcher/app/build.gradle.kts:16-23`). Release без keystore молча подписывается debug-ключом (`app/build.gradle.kts`, блок `buildTypes.release`), R8 выключен.
- CI: job `android-apps` (`.github/workflows/ci.yml:121-142`) — JDK 17, `:app:testDebugUnitTest :app:lintDebug :app:assembleRelease`; та же job собирает `ime/`.
- Демон: маршруты и политика — `docs/api/legacy-routes.md`, `docs/api/legacy-route-policy.json` (M1 T-1). Маршруты с `local_admin=true`: `post_config`, `post_misc_dismiss`, `post_misc_flash`, `post_system_dns`, `post_system_wifi_adb`, `post_ota_check`, `post_ota_install`, `post_apps_install_path`, `post_apps_uninstall` — вход `ConfirmDialogPolicy` (AC-145).
- `tools/api_baseline/replay.py` — **клиент** сравнения ответов, а не сервер. Сервера-эмуляции демона для Mi Box (протокол замеров спецификации) нет — его делает T-1.
- AVD `os28`: `tv_1080p`, 1920×1080, **density 240**, `google_apis/x86_64` API 28. У Mi Box 4 плотность другая (ожидается 320, проверяется в T-2) — отсюда решение D-3 (единица кадра).
- SDK: платформы `android-34…37.0` есть, `android-37.1` нет; `cmdline-tools/latest/bin/apkanalyzer` есть; `pwsh` на хосте нет.

### 2. Сборочный стек (T-4) — эмпирическая проверка требований артефактов

AAR-метаданные одобренных артефактов прочитаны (скачаны и разобраны 2026-11-30):

| Артефакт | `minCompileSdk` | `minAndroidGradlePluginVersion` | minSdk |
|---|---|---|---|
| `androidx.compose.ui:ui-android:1.13.0` (BOM 2026.11.01) | 37, minor 1 | 9.1.0 | 24 |
| `androidx.compose.foundation:foundation-android:1.13.0` | 37, minor 1 | 9.1.0 | 24 |
| `io.coil-kt.coil3:coil-compose-android:3.6.3` | 37 | — | 23 |
| `androidx.activity:activity-compose:1.13.0` | 36 | 8.9.1 | 23 |
| `androidx.tv:tv-material:1.1.0` | 35 | 8.6.0 | 23 |

Следствие: Compose из одобренного BOM **невозможен на AGP 8.x**; нужен AGP ≥ 9.1 и `compileSdk 37.1`. AGP 9.5 требует Gradle ≥ 9.6.0 (таблица `developer.android.com/build/releases/about-agp`). Поэтому обновление стека — отдельная задача T-4 с блоком зависимостей, выполняется **на текущем одномодульном коде до переноса в flavors**, чтобы ошибки инструментов не смешивались с ошибками переноса. AGP 9 включает встроенную поддержку Kotlin (плагин `org.jetbrains.kotlin.android` больше не применяется; блок `kotlinOptions` заменяется `kotlin { compilerOptions }`) — исполнитель проверяет это по release notes AGP 9.x перед правкой, а не по памяти.

`android.useAndroidX=true` включается в T-4: код `legacy` не использует support-библиотеки (аудит §1: зависимостей нет), поэтому флаг на него не влияет; проверка — сборка и прежние тесты.

### 3. Варианты `legacy` / `next` (T-5) и сосуществование

- Измерение flavor `ui`: `legacy`, `next`. Весь `app/src/main` переносится `git mv` в `app/src/legacy` **без изменения содержимого**; тесты — в `app/src/testLegacy`. В `app/src/main` остаётся только общее (на старте — ничего, кроме, при необходимости, `strings` имени приложения). `git diff -M --stat` показывает 100 % переименований.
- `next` в T-5 — минимальная `MainActivity` (HOME/LAUNCHER/LEANBACK_LAUNCHER, как в legacy-манифесте аудит §2) + три `activity-alias` (`.YandexMusicActivity`, `.MarketActivity`, `.RemoteSetupActivity`) + заглушка `.StationAudioService` без логики (только имя компонента; логика — L3). До L3 в `next` нет плеера, UDP-слушателя 8086 и `MediaSession` (AC-141: в одном APK никогда двух).
- **Инвариант каждой задачи (DoD-ветки):** `legacy` собирается (`assembleLegacyDebug`, `assembleLegacyRelease`), `testLegacyDebugUnitTest` зелёный, дымовой прогон `legacy` в AVD `os28` (запуск, главный, музыка, мастер) — после T-5, T-6 и T-7 обязательно, далее — при любой правке `app/build.gradle.kts` или `app/src/main`. Файлы `app/src/legacy/` задачами этого плана не меняются (исключение спецификации — только платформенные задачи M0).
- Сборка по умолчанию до L5 — `legacy`: `scripts/build_firmware.ps1` переводится на `assembleLegacyRelease` (T-5), чтобы прошивка не получила `next`.

### 4. Модули (T-7) и границы (AC-103)

```
:app ──implementation──> :design, :daemon, :player-api
:app ──runtimeOnly─────> :player
:player ─implementation> :daemon, :player-api        (без Compose, без :design)
:design, :daemon, :player-api — без зависимостей на :app/:player
```

`:design`, `:daemon`, `:player-api`, `:player` — Android-библиотеки (namespace `com.openstation.launcher.<module>`). Модули подключаются только к `next` (`nextImplementation`, `nextRuntimeOnly`), так `legacy`-dex не получает их классов. Проверка границ — скрипт `tools/launcher_build/check_modules.py` по выводу `:app:dependencies --configuration nextReleaseCompileClasspath` / `nextReleaseRuntimeClasspath` и `:player:dependencies`, плюс grep литералов `127.0.0.1`/`8080|8086|8087|8092` вне `launcher/daemon/src` (для `next`).

### 5. `DaemonClient` и `StationStateSource` (T-8, AC-104)

- `:daemon`: `DaemonEndpoints` (хост, порты 8080/8086/8087/8092, таймауты — одно место), `DaemonClient` на `HttpURLConnection` (без OkHttp — спецификация), `suspend`-методы на `Dispatchers.IO`, результат `DaemonResult<T>` = `Ok` | `DaemonError.{NoConnection, Timeout, Http(code), Parse, Unauthorized401, ConfirmationRequired428, Forbidden403, ConfirmationBusy409, Cooldown429}`; разбор JSON — `org.json` фреймворка (без сериализации). `AuthHeaderProvider` — пустая реализация до M2a.
- Методы — по `daemon-contract.md` (T-2), по одному типизированному методу на путь; модели — неизменяемые `data class`.
- `StationStateSource`: `StateFlow<StationState>`; источник L0 — опрос `/api/status` с интервалами старого кода (выписываются в `daemon-contract.md`) + UDP-события 8086 от `UdpEventReceiver` (только `127.0.0.1`). Разбор датаграмм — чистая функция `UdpCommandParser.parse(bytes): UdpEvent?` (> 64 КБ, не-JSON, неизвестная команда → `null` + лог).
- **Владелец порта 8086 в `next`** — служба станции (L3, AC-124). До L3 `next` 8086 не слушает (в одном APK не может быть двух слушателей, а `legacy` и `next` — разные APK, но на устройстве установлен только один). В L1 `StationStateSource` в `next` работает на опросе `/api/status`; подписка на UDP подключается в L3. Это укладывается в AC-104 («собирается из опроса и UDP»): код разбора UDP и его тесты — в L0, подключение слушателя — L3. Записано в Assumptions.
- `LiveOrbState` (без стилей), `StationCapabilities`, `LocalNetworkAddress` копируются из `legacy` в `:daemon` (таблица «Перенос логики»).
- Тесты — фейковый HTTP-сервер `com.sun.net.httpserver` (JDK, в unit-тестах доступен) на каждый метод, ошибки и таймауты; таблица разбора на каждую UDP-команду контракта.

### 6. Интерфейс L1: состояние, единица кадра, фокус, диалоги

- **Одна Activity** (`MainActivity`, `ComponentActivity` + `setContent`). Экраны — `@Composable`-функции от неизменяемого состояния; держатели состояния — обычные классы со `StateFlow`, создаются в `AppContainer` (ручное DI, `Application.onCreate` выбирает граф по имени процесса — AC-116 L2, в L1 только UI-граф). `androidx.lifecycle:lifecycle-viewmodel-compose` не добавляется (спецификация: «ViewModel-Compose — нет»).
- **Единица кадра (D-3).** Все размеры прототипа — пиксели кадра 1920×1080 (`extraction` §0). `:design` вводит `FrameUnit`: `1 fpx = (ширина окна в dp) / 1920` и расширения `Int.fpx: Dp`, `Int.fsp: TextUnit` (с учётом `fontScale = 1` для ТВ). Так эмулятор (density 240) и Mi Box (ожидается 320) рисуют одинаковый кадр, а `:app` не содержит числовых `sp` (AC-107 grep).
- **Фокус (AC-109).** Собственный модификатор `Modifier.tvFocusable(...)` в `:design`: обводка 3 fpx `#F1EEE8` с отступом 5 fpx рисуется в `drawWithContent` за пределами элемента, масштаб 1,04 через `graphicsLayer` (без изменения раскладки), 200 мс `CubicBezierEasing(.23f, 1f, .32f, 1f)`, `zIndex` фокусного элемента. Длинное OK — по таймеру 460 мс от `KeyDown` (не по отпусканию), `repeatCount > 0` игнорируется; логика — чистый класс `LongPressDetector(clock)` с unit-тестами. Восстановление фокуса — `FocusRequester` + сохранённый ключ элемента в записи стека.
- **tv-material** используется только если его `Surface` (`ClickableSurfaceDefaults`, `glow = Glow.None`, `tonalElevation = 0`) выдерживает индикатор §AC-109 точно; иначе компоненты строятся на `foundation`, и зависимость не добавляется (решение — спайк в начале T-13, фиксируется в `progress.md`). API проверен по исходникам 1.1.0: `Surface(onClick, modifier, onLongClick, …, scale, border, glow, …)`, `Glow.None`, `SurfaceGlow` рисует тень на API 28 — поэтому `Glow.None` обязателен (AC-108).
- **Стек экранов** — `ScreenStack` (чистый Kotlin): `push`, `pop`, `home`, `openByAlias(componentName)`, верхний слой (`Dialog` → `Menu` → `Screen`), сохранённый ключ фокуса. Back/Home — в `MainActivity` (`BackHandler` из activity-compose 1.13.0 — не deprecated; Home — `onNewIntent` с категорией HOME). Переходы — кроссфейд 150 мс; диалоги/меню — 150 мс (alpha + scale 0,96→1); при `ANIMATOR_DURATION_SCALE == 0` анимации отключаются (AC-113).
- **Диалоги (AC-145)** — один компонент `ConfirmDialog` в `:design`, два вида: обычный и с удержанием (`HoldToConfirm`: прогресс 1,5 с, отпускание сбрасывает, автоповтор не считается). Тайм-аут 30 с = отмена. `ConfirmDialogPolicy` (в `:app` next) — таблица `route_id → DialogSpec(title, bodyParams, kind)` для 9 маршрутов `local_admin`; `ConfirmDialogPolicyTest` сверяет множество ключей с `docs/api/legacy-route-policy.json` (тест читает файл репозитория по относительному пути от `rootDir`, путь передаётся системным свойством из Gradle). Это закрывает и платформенный AC-48 в части лаунчера (спецификация, «Изменения платформенной спецификации»); показ диалога на реальном маршруте в L1 — только `apps/uninstall` (AC-111); остальные — в L4a.
- **Главный экран (AC-110)** — колонка рядов из `HomeRowModel` (фиксированная, без вложенных ленивых списков; ряд «Приложения» — `LazyRow` с `key`/`contentType`). Часы — `ClockState` с тиком раз в минуту, текст читается в фазе отрисовки (`drawWithCache`/`Modifier.layout` + `remember`ed `TextMeasurer`), без перекомпоновки экрана.
- **Источник «Сейчас играет» в L1.** Плеер `next` появится только в L2. В L1 карточка получает данные через порт `NowPlayingSource`; реализация L1 — пустая («Ничего не играет»), действие «Моя волна» и кнопки управления вызывают порт `PlayerCommands`, реализация L1 — no-op с записью в лог. Состояния карточки с треком проверяются в каталоге на фейковых данных; живые данные — L2 (AC-114/115). Записано в Assumptions.
- **Приложения (AC-111)** — `AppsRepository` (`PackageManager` на `Dispatchers.Default`, иконки → `ImageBitmap` нужного размера, LRU-кэш), `StationAppsPolicy` (копия из `legacy`), `BroadcastReceiver` на `PACKAGE_ADDED/REMOVED/CHANGED`, `POST /api/apps/cache` через `DaemonClient`, закреплённые/порядок/скрытые — `SettingsStore`.
- **Заставка (AC-112)** — `ScreensaverIdlePolicy` (копия + новые значения), `WallpaperCatalog` (встроенные + `getExternalFilesDir("wallpapers")`, проверки до декодирования: число ≤ 200, размер ≤ 20 МБ, `inJustDecodeBounds` ≤ 8192, `canonicalPath` внутри каталога, symlink — отказ), `WallpaperDecoder` (вне главного потока, `inSampleSize` до ≤ 1920×1080, не более 2 bitmap в памяти). Обои — `Image` с `ContentScale.Crop`; Coil для локальных файлов заставки не нужен (свой декодер даёт контроль лимитов); Coil подключается там, где он нужен по спецификации (обложки L2, маркет L4b) — в L1 **не добавляется** (D-6).

### 7. Каталог экранов (T-11, AC-106) и скриншоты

- `CatalogActivity` в source set `nextDebug` (`app/src/nextDebug/`), запускается `adb shell am start -n com.openstation.launcher/.catalog.CatalogActivity --es entry <id>`; каждая запись — компонент или экран в фиксированном состоянии на фейковых данных; `testTag` записи = id; `testTagsAsResourceId = true`.
- `tools/launcher_nav/shots.py`: перечисляет записи (`--list` из `adb shell am start ... --ez list true` пишет список в logcat или файл в `files/`), снимает `adb exec-out screencap -p` каждой записи в `docs/plans/tv-launcher-rewrite/shots/<phase>/<id>.png`. Проверка «каталога нет в release» — `apkanalyzer dex packages` по `nextRelease` (скрипт `tools/launcher_build/check_dex.py`, он же проверяет AC-141 «нет классов `legacy` в `next`»).

### 8. Замеры (T-1, T-2, T-19)

`tools/launcher_perf/` (Python stdlib + `adb`): `measure.py` (кадры по `gfxinfo framestats` с вычиткой каждую секунду и удалением повторов, холодный старт `am start -W`, PSS `dumpsys meminfo`, простой по `/proc/<pid>/stat`, underrun `dumpsys media.audio_flinger`), `nav_scenario.py` (60 нажатий, 400 мс), `daemon_stub.py` (HTTP-сервер на хосте по записанным ответам `daemon/tests/contract/baseline/` + отправка UDP-событий по сценарию), `compare.py` («не хуже» = ≤ 110 % медианы baseline; пороги AC-144). Чистые функции разбора — с unit-тестами на сохранённых образцах вывода `dumpsys`.

## Affected Modules & Files

| Путь | Изменение | Задача |
|---|---|---|
| `tools/launcher_perf/{measure,nav_scenario,daemon_stub,compare}.py`, `tools/launcher_perf/tests/` | New | T-1 |
| `docs/plans/tv-launcher-rewrite/{baseline,daemon-contract,parity}.md` | New | T-2, T-3 |
| `docs/design/tv-launcher-screens.md` (раздел L1) | New | T-P3 |
| `launcher/gradle/wrapper/gradle-wrapper.properties`, `launcher/gradle/libs.versions.toml`, `launcher/build.gradle.kts`, `launcher/settings.gradle.kts`, `launcher/gradle.properties` | Modified / New | T-4, T-7 |
| `launcher/app/build.gradle.kts` | Modified | T-4…T-7, T-11 |
| `launcher/app/src/main/**` → `launcher/app/src/legacy/**`, `app/src/test/**` → `app/src/testLegacy/**` | Moved (без изменений) | T-5 |
| `launcher/app/src/next/**`, `launcher/app/src/testNext/**`, `launcher/app/src/nextDebug/**` | New | T-5, T-9…T-18 |
| `launcher/app/proguard-rules.pro`, `launcher/signing/release-cert.sha256` (после P1), `launcher/signing/README.md` | New | T-6 |
| `scripts/build_firmware.ps1` | Modified | T-5 (вариант), T-6 (проверка подписи) |
| `.github/workflows/ci.yml` (job `android-apps`) | Modified | T-6 (и дополняется в T-7, T-10, T-12) |
| `launcher/{design,daemon,player-api,player}/**` | New | T-7, T-8, T-10, T-12…T-14 |
| `tools/launcher_build/{check_modules,check_dex,check_manifest,check_ui_rules}.py` + тесты | New | T-5…T-7, T-10, T-12 |
| `tools/launcher_nav/{shots,walk}.py` | New | T-11, T-13 |
| `launcher/app/src/next/assets/licenses/`, `launcher/design/src/main/res/font/` | New | T-12 |

## Decisions Made

| # | Решение | Почему | Отвергнуто |
|---|---|---|---|
| D-1 | Стек: AGP 9.5.1, Gradle 9.9.1, Kotlin 2.4.21, `compileSdk 37.1`, отдельная задача T-4 до flavors | Compose 1.13 требует AGP ≥ 9.1 и compileSdk 37.1 (AAR-метаданные); отдельная задача изолирует ошибки инструментов | AGP 8.13 (несовместим с одобренным BOM); обновление вместе с переносом в flavors |
| D-2 | Пины не моложе ~14 дней; исключение — `compose-bom 2026.11.01` (11 дней) с датой-воротами | правило свежести владельца; BOM одобрен спецификацией, а предыдущий стабильный 2026.09.00 устаревает на минор | AGP 9.5.3 и Gradle 9.9.3 (5 и 3 дня) |
| D-3 | Единица кадра `fpx` = ширина окна / 1920 в `:design` | плотности эмулятора (240) и Mi Box (≈320) разные, а дизайн задан в пикселях кадра | прямые dp (кадр «плыл» бы между устройствами) |
| D-4 | Индикатор фокуса — собственный модификатор; tv-material только при точном совпадении | AC-109 задаёт обводку снаружи, масштаб, кривую; `SurfaceGlow` рисует тень на API 28 (AC-108) | tv-material по умолчанию |
| D-5 | UDP-слушатель 8086 в `next` не запускается до L3; разбор и тесты — в L0 | владелец порта — служба станции (AC-124, L3); экраны L1 обходятся опросом `/api/status` | слушатель в `MainActivity` (пришлось бы переносить) |
| D-6 | Coil в L1 не подключается | в L1 нет сетевых изображений; обои — свой декодер с лимитами AC-112 | Coil для обоев (лимиты до декодирования всё равно свои) |
| D-7 | Инструментальные UI-тесты не пишутся (спецификация, Testing); UI проверяется unit-тестами держателей состояния, каталогом, `walk.py` и скриншотами | прямое требование спецификации; Robolectric — новая неодобренная зависимость | Compose UI-тесты (`ui-test-junit4`) |
| D-8 | `ConfirmDialogPolicyTest` сверяет ключи с `legacy-route-policy.json` | один источник списка `local_admin` с платформой; расхождение ловится тестом | ручной список |
| D-9 | Замеры на Mi Box — только по явному разрешению владельца на каждый заход | условие владельца; иначе эмулятор + пометка «неподтверждён» | автоматическое подключение |

## Dependencies

Все проверки выполнены 2026-11-30: версии — `maven-mcp` `check_multiple_dependencies`/`expand_bom`; даты публикации — заголовок `Last-Modified` POM на `dl.google.com` / `repo1.maven.org`, `services.gradle.org/versions/all`; уязвимости — `maven-mcp` `get_dependency_vulnerabilities` (OSV); API — AAR-метаданные и исходники `-sources.jar` (`ksrc` в окружении без Gradle-проекта не запустился: «gradle not found» — исходники скачаны напрямую и разобраны). `android docs` CLI недоступен. Транзитивные зависимости OSV проверены выборочно (`lifecycle-runtime-compose-android 2.10.0`, `core 1.16.0`, `kotlin-stdlib 2.4.21`).

```
Dependency: com.android.tools.build:gradle (AGP) — role: сборка Android; bump 8.2.2 → 9.5.1 (обязателен для Compose 1.13)
- latest stable: 9.5.3 (2026-11-25, 5 дней — моложе порога); выбрано 9.5.1 (2026-11-05); 9.5.2 — 2026-11-20
- vulnerabilities: OSV — нет advisories для 9.5.1
- API: AGP 9 — встроенный Kotlin (плагин kotlin-android не применяется), kotlinOptions → kotlin.compilerOptions; минимальный Gradle для 9.5 — 9.6.0 (about-agp). Major bump 8→9: исполнитель T-4 читает release notes AGP 9.0…9.5 (миграция DSL) до правки
Dependency: Gradle wrapper — role: сборка; bump 8.5 → 9.9.1
- latest stable: 9.9.3 (2026-11-27); выбрано 9.9.1 (2026-11-10, ≥ 9.6.0 для AGP 9.5); запасной — 9.8.2 (2026-10-19)
- vulnerabilities: n/a (дистрибутив; sha256 дистрибутива фиксируется в gradle-wrapper.properties: distributionSha256Sum)
Dependency: org.jetbrains.kotlin (KGP через AGP built-in) + org.jetbrains.kotlin.plugin.compose — role: компилятор Kotlin и Compose; bump 1.9.22 → 2.4.21
- latest stable: 2.4.21 (2026-10-08); OSV — нет
- API: плагин компилятора Compose = версия Kotlin; AGP 9.5.1 по умолчанию тянет KGP 2.2.10 (POM) — версия поднимается явным classpath/каталогом, проверяется `./gradlew buildEnvironment`
Dependency: androidx.compose:compose-bom — role: ui, foundation, runtime, animation (1.13.0; material3 не подключается)
- latest stable: 2026.11.01 (2026-11-19) = версия спецификации; предыдущий стабильный — 2026.09.00 (2026-09-09)
- freshness gate: задача, впервые подключающая Compose (T-11), не стартует раньше 2026-12-03 (14 дней); иначе пин 2026.09.00 с пометкой в progress.md
- vulnerabilities: OSV — нет (bom, ui, foundation, runtime, animation 1.13.0)
- API: minCompileSdk 37.1, minAGP 9.1.0, minSdk 24 (< 26 проекта — ок)
Dependency: androidx.tv:tv-material:1.1.0 — role: ТВ-компоненты (условно, D-4)
- latest stable: 1.1.0 (2026-05-06) = спецификация; OSV — нет
- API (sources 1.1.0): Surface(onClick, onLongClick, scale, border, glow: ClickableSurfaceGlow, tonalElevation), Glow.None; SurfaceGlow рисует shadow → только Glow.None
Dependency: androidx.activity:activity-compose:1.13.0 — role: setContent, BackHandler
- latest stable: 1.13.0 (2026-03-11) = спецификация; OSV — нет; BackHandler(enabled, onBack) не deprecated
Dependency: org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0 — role: прямое объявление (StateFlow, Dispatchers.IO) в :daemon/:app
- latest stable: 1.11.0 (2026-05-07); OSV — нет; спецификация: «версия из графа Compose» — исполнитель сверяет с `:app:dependencies`, при более новой версии в графе пинит её
Dependency: io.coil-kt.coil3:coil-compose:3.6.3 — role: изображения; в L0–L1 НЕ подключается (D-6)
- latest stable: 3.6.3 (2026-09-18) = спецификация; OSV — нет; API: fun interface Fetcher { suspend fun fetch(): FetchResult? }, Fetcher.Factory, ImageLoader.Builder.components/memoryCache — свой Fetcher на HttpURLConnection возможен (для L2)
Dependency: org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0 (testImplementation) — role: виртуальное время в тестах держателей состояния
- НЕ в списке одобренных спецификацией → решение владельца OD-1; OSV — нет; без одобрения: runBlocking + внедряемые Clock/CoroutineDispatcher
Dependency: junit:junit:4.13.2 — без изменений (latest stable, OSV — нет)
```

Не добавляются (спецификация): Media3, библиотеки навигации, DI, ViewModel-Compose, OkHttp, сериализация, шифрованные prefs, Leanback, Firebase, Robolectric, `ui-test-junit4`, `ui-tooling` (превью не нужны: визуальная сверка — каталог).

SDK: `platforms;android-37.1` ставится `sdkmanager` в `~/Android/Sdk` пользователем (без root) в T-4; CI — `android-actions/setup-android` или `sdkmanager` в job (решает T-6).

## Risks & Mitigations

| Риск | Вероятность / влияние | Митигация |
|---|---|---|
| AGP 9 + Kotlin 2.4 ломают сборку `legacy` (DSL, предупреждения как ошибки, lint) | средняя / высокое | T-4 отдельно, на неизменённом коде; `legacy` собирается и тесты зелёные до T-5; build-engineer |
| R8 в `legacy` release ломает reflection (скрытые API Bluetooth, `org.json`) | средняя / высокое | keep-правила для классов `legacy` с reflection; дымовой прогон `legacyRelease` в эмуляторе в T-6; при неустранимом — R8 только для `next` с записью в Change log спецификации (решение владельца) |
| `targetSdk 28` и AGP 9 (lint `ExpiredTargetSdkVersion`, проверки AGP) | низкая / среднее | `lint.disable` уже есть; проверяется сборкой T-4 |
| Compose на A53/2 ГБ медленный | средняя / высокое | бюджеты AC-144 до L2; плоская иерархия; `fpx` без перекомпоновок; R8 + AOT `speed`; performance-expert после T-16 |
| Нет разрешения на Mi Box | средняя / среднее | эмулятор, пометка «неподтверждён», риск в LH-1 (спецификация) |
| Конфликт с M1 в общих файлах | средняя / среднее | общие точки только `.github/workflows/ci.yml` (M1 T-14) и AVD `os28`/CPU хоста при замерах — см. Execution order |
| Нет дизайна L1 (P3) | высокая / блокирует L1 | T-P3 стартует параллельно L0; L0 от P3 не зависит |
| `compileSdk 37.1` DSL в AGP 9.5 (минорный API) | средняя / низкое | исполнитель проверяет синтаксис `compileSdk { version = release(37) { minorApiLevel = 1 } }` по документации AGP 9.5 до правки; неверное — ошибка сборки, не тихий дефект |
| Встроенные обои: источник и лицензия | средняя / низкое | рендер векторных `wall()` прототипа владельца в WebP (T-17); владелец утверждает в P3 |
| Демон-эмуляция для Mi Box расходится с живым демоном | средняя / среднее | ответы — из записанного baseline M0; UDP-сценарий проверяется в эмуляторе против живого демона x86_64 |

## Verification & Sources

- **Источник истины:** AC спецификации (L0: AC-101…106, 141…143; L1: AC-107…113, 144, 145) + `docs/design/tv-launcher-screens.md` (раздел L1, утверждённый в P3) + `extraction` §1, §3, §5, §9 для токенов и геометрии. Достаточность: каждый AC проверяется командой/скриптом/тестом из `tasks.md`; визуальная часть — скриншоты каталога против утверждённого P3 (приёмка владельцем, AC-106). Baseline (AC-101) снимается **до** любой правки `launcher/` (T-2 предшествует T-4).
- **Сложность: 9 (critical).** Тесты пишутся в каждой задаче с кодом; полное unit-покрытие логики и держателей состояния; экспертные ревью: security-expert (T-8, T-10), performance-expert (после T-16 и на T-19), ux-expert (P3 и после T-18), build-engineer (T-4…T-7).
- **Пирамида:**
  - L0 build: `cd launcher && JAVA_HOME=/usr/lib/jvm/java-21-openjdk ANDROID_HOME=~/Android/Sdk ./gradlew assembleLegacyDebug assembleNextDebug` (после T-5; до T-5 — `assembleDebug`);
  - L1 static: `lint`, `tools/launcher_build/check_*.py`, grep-проверки AC-103/107/108;
  - L2 unit: `testLegacyDebugUnitTest testNextDebugUnitTest` + `:daemon:testDebugUnitTest :design:testDebugUnitTest :player-api:testDebugUnitTest :player:testDebugUnitTest`; Python — `python3 -m unittest discover -s tools/launcher_perf/tests -t .` и `-s tools/launcher_build/tests -t .`.
  - Сверх пирамиды по спецификации: `walk.py`, `shots.py`, замеры `tools/launcher_perf` в AVD `os28` и на Mi Box `[owner-confirm]`.
- **Окружение:** `JAVA_HOME=/usr/lib/jvm/java-21-openjdk`, `ANDROID_HOME=~/Android/Sdk`, AVD `os28` (1920×1080, API 28), демон x86_64 SIM как в M0 (`tools/api_baseline/m0_e2e.sh`, шапка — рецепт сборки).

## Out of Scope

- L2…L5 (плеер, оверлеи, служба станции, настройки, мастер, маркет, удаление `legacy`).
- Экраны настроек, включая «Заставка и обои → Показать сейчас», «Интерфейс → Signal», пользовательские пресеты EQ и «Голос станции» — L4a (AC-125). В L1 значения хранятся и применяются, переключаются из каталога.
- UDP-слушатель 8086, `StationAudioService` с логикой, `OverlayService` — L3.
- Функциональный токен лаунчера, 401/428 на экранах — M2a/M2b.

## Execution order

T-1 → T-2 (→ T-3 и T-P3 параллельно) → T-4 → T-5 → T-6 → T-7 → T-8 → T-9 → T-10 → T-11 → **[P3 утверждён]** → T-12 → T-13 → T-14 → T-15 → T-16 → T-17 → T-18 → T-19 → gates.

Каждая задача оставляет ветку зелёной: сборка обоих вариантов (после T-5), все unit-тесты, Python-тесты; `legacy` — дымовой прогон в эмуляторе в задачах, меняющих сборку.

**Запуски агента (один агент за запуск, связанные задачи вместе):**

| Запуск | Задачи | Почему вместе | Параллельно с M1 | Модель |
|---|---|---|---|---|
| LR1 | T-1, T-2 | инструменты замеров и baseline/контракт; код лаунчера не меняется | да (Python, `tools/launcher_perf`); **замеры в `os28` не одновременно с perf/e2e M1** (общий AVD и CPU) | Sonnet |
| LR2 | T-3, T-P3 | паритет и дизайн L1 — документы; паритет — вход дизайна | да | Sonnet (T-3), designer (T-P3); ux-expert-ревью дизайна |
| LR3 | T-4, T-5 | стек и flavors — одна сборка, одна точка отказа `legacy` | да (только `launcher/`, `scripts/build_firmware.ps1`) | build-engineer, Sonnet |
| LR4 | T-6 | подпись, R8, CI | **нет**: правит `.github/workflows/ci.yml`, как M1 T-14 — после R8 M1 или строго не одновременно | build-engineer, Sonnet |
| LR5 | T-7, T-8 | модули и клиент демона | да | Sonnet; security-expert (Opus) по T-8 |
| LR6 | T-9, T-10 | настройки, сетевая политика, экспорт, прокси | да | Sonnet; security-expert (Opus) по T-10 |
| LR7 | T-11 | Compose и каталог (дата-ворота BOM) | да | Sonnet |
| LR8 | T-12, T-13 | дизайн-система и фокус — основа всех экранов | да | Sonnet |
| LR9 | T-14, T-15 | диалоги и главный экран | да | Sonnet |
| LR10 | T-16 | приложения | да | Sonnet; performance-expert после |
| LR11 | T-17 | заставка и обои | да | Sonnet |
| LR12 | T-18 | тексты, доступность, скриншоты фазы | да | Sonnet; ux-expert |
| LR13 | T-19 | ранняя проверка на устройстве `[owner-confirm]` | **замеры не одновременно с M1 perf** | Sonnet; performance-expert |
| gates | `/finalize` по L0 (после LR7) и по L1 (после LR12); acceptance (`test-runner`) | — | — | по правилам |

Контрольные точки владельца: **P3** (дизайн L1) — до LR8; **AC-106** (скриншоты каталога L0 — после LR7, L1 — после LR12); **[owner-confirm]** — каждый заход на Mi Box (T-2, T-19); **AC-144** — решение «идти в L2» по результату T-19.

## Контрольная точка P3 — экраны L1

Утверждается `docs/design/tv-launcher-screens.md`, раздел L1 (для каждого: раскладка в `fpx`, состояния, начальный фокус, Back, тексты ошибок, длинные списки):

| Экран / компонент L1 | Есть в Open Design (`openstation-paper-signal`) | Чего не хватает |
|---|---|---|
| Главный (AC-110) | ТВ 01 (`tv.js:9-24`) | адаптация: ряд «Приложения» (до 6 + «Все приложения») вместо «Избранное · умный дом» и «Сценарии»; быстрый доступ «Музыка/Приложения/Таймеры/Настройки» (в макете «Дом» вместо «Таймеры»); статусы «Микрофон выключен» и громкость с подписью; баннер «Нет связи со станцией»; «Ничего не играет» + «Моя волна»; скрытый блок погоды |
| Приложения (AC-111) | **нет** (extraction §11 п.1) | сетка 6 колонок, плитка приложения, меню по длинному OK (6 пунктов), режим перемещения с подсказкой, скелетон, «Приложений нет», ошибка с «Повторить» |
| Диалоги подтверждения (AC-145) | **нет** (§11 п.6) | обычный (фокус на безопасном), с удержанием (кольцо прогресса, «Удерживайте OK»), тело с параметрами операции |
| Заставка (AC-112) | ТВ 05, только `dots`/слева снизу | стили «Тонкие», «Моно»; положения слева сверху и по центру; нижний скрим; ночное затемнение; слои дата/погода/«Сейчас играет» выкл.; сдвиг против выгорания |
| Меню (длинное OK) | **нет** | общий компонент меню, фокус, Back |
| Индикатор фокуса, кнопки, карточки, плитки | есть (`extraction` §3) | состояние «выключено»/недоступно (в прототипе нет disabled) |
| Состояния загрузки/пусто/ошибка | **нет** (§2: нет ни одного) | скелетон (ритм `pulse` 1,4 с), пустые и ошибочные состояния для главного и приложений |

Не входят в L1 и не утверждаются сейчас (P3 фазы L4a): пользовательские пресеты эквалайзера (ползунки полос, имя, удаление) и пункт «Голос станции» с «Прослушать» — макетов нет в Open Design; экран кода сопряжения есть (ТВ 06), но относится к AC-131 (L4a).

## Чек-лист проверки на устройстве (Mi Box 4) — каждый пункт `[owner-confirm]`

1. Разрешение владельца на заход получено (дата/время в `progress.md`); `adb connect <ip>` (адрес даёт владелец).
2. Зафиксированы: модель, `ro.build.version.release`, плотность (`wm density`), частота (`dumpsys display` → refresh), свободная память.
3. На хосте запущен `tools/launcher_perf/daemon_stub.py`; `adb reverse tcp:8080 tcp:8080`, `adb reverse tcp:8086 tcp:8086`; проверка: `adb shell curl -s 127.0.0.1:8080/api/status` (или `toybox nc`) отвечает ответом baseline.
4. Установка APK **поверх** не делается, если на приставке иной подписант: только на чистую установку тестового пакета; HOME-роль переключается и после замеров возвращается владельцу в исходное состояние (записать исходный HOME до начала).
5. `cmd package compile -m speed -f com.openstation.launcher`.
6. Прогоны протокола: 1 прогревочный + 5; холодный старт 10 запусков; PSS; простой 60 с; кадры — сценарий 60 нажатий.
7. Снять: размер APK; результат в `baseline.md` (T-2) или `progress.md` + `docs/plans/tv-launcher-rewrite/early-check.md` (T-19).
8. После: `adb reverse --remove-all`, удалить тестовый APK, восстановить исходный HOME, `adb disconnect`.

## Assumptions

- ASSUMPTION: `StationStateSource` в `next` в L1 работает только на опросе `/api/status`; UDP-разбор с тестами есть, слушатель 8086 подключается в L3 — чтобы не было второго владельца порта; откат — подключить `UdpEventReceiver` в `AppContainer`.
- ASSUMPTION: «Сейчас играет» в L1 — порт с пустой реализацией, действия — no-op с логом; живые данные — L2; откат — временная реализация через `/api/music/state` демона.
- ASSUMPTION: Compose UI-тесты не пишутся (спецификация, Testing: «инструментальные UI-тесты не пишутся»); «скриншот-тесты» = `shots.py` + визуальная приёмка владельцем.
- ASSUMPTION: встроенные обои (≥ 4, ≤ 400 КБ) — растеризация векторных сцен прототипа в WebP 1920×1080; владелец подтверждает в P3; откат — заменить файлы.
- ASSUMPTION: `release-cert.sha256` создаётся после P1; до этого `build_firmware.ps1` для `next` падает с понятной ошибкой «нет сохранённого отпечатка», `legacy`-прошивка собирается прежним путём.
- ASSUMPTION: проверка `build_firmware.ps1` выполняется чтением и сухим прогоном логики проверки в Python-эквиваленте (`pwsh` на хосте нет); полная — на машине сборки прошивки.
- ASSUMPTION: тайм-аут опроса `/api/status` и интервалы — как в `legacy` (выписываются в `daemon-contract.md`).

## Open Questions

- [non-blocking] **OD-1** — одобрить `kotlinx-coroutines-test:1.11.0` (testImplementation) для виртуального времени в тестах держателей состояния? Рекомендация: да. Без одобрения: внедряемые `Clock`/диспетчер и `runBlocking`.
- [non-blocking] **OD-2** — `compose-bom 2026.11.01` моложе 14 дней (опубликован 2026-11-19): принять с датой-воротами 2026-12-03 (рекомендация) или перейти на 2026.09.00?
- [blocking для L1] **OD-3** — утверждение дизайна экранов L1 (P3, таблица выше).
- [non-blocking] **OD-4** — разрешение на заходы на Mi Box 4 (T-2 baseline, T-19 ранняя проверка) и IP-адрес приставки.
- [non-blocking] **OD-5** — если R8 ломает `legacy` release неустранимо: включить R8 только для `next` (отклонение от AC-102, запись в Change log спецификации)?
