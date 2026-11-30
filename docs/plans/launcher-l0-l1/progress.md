# Progress: ТВ-лаунчер `launcher-next/` — L0 и L1

> Plan: ./plan.md · Tasks: ./tasks.md

## Status

Зависимости: T-0 → T-4 → T-5 → T-6 → T-7 → T-8 → T-9 → T-10 → [P3] → T-11 → … → T-18; параллельно T-1 → T-2 → T-3 → T-P3. Запуски: LR0 (T-0) · LR1 (T-1, T-2) · LR2 (T-3, T-P3) · LR3 (T-4) · LR4 (T-5, после коммита M1 T-14) · LR5 (T-6, T-7) · LR6 (T-8, T-9) · LR7 (T-10) · LR8 (T-11, T-12) · LR9 (T-13, T-14) · LR10 (T-15) · LR11 (T-16) · LR12 (T-17) · LR13 (T-18).

### L0 — основание
- [x] T-0 — Спайк сборочного стека (связка A/B), `stack-spike.md` — выбрана A (2026-11-30)
- [ ] T-1 — Инструменты замеров и эмуляция демона
- [ ] T-2 — Baseline старого лаунчера и контракт демона (AC-101) — Mi Box после IP (OD-4)
- [ ] T-3 — Матрица паритета (AC-142) — частично (2026-11-30): функции UX и UDP-команды готовы, `check_parity.py` зелёный; ключи конфигурации и сверка команд — после `daemon-contract.md` (T-2)
- [x] T-4 — Каркас `launcher-next/`, заморозка `launcher/` (AC-102 часть, AC-141) (2026-11-30)
- [x] T-5 — Подпись, R8, `-Launcher legacy|next`, CI (AC-102, AC-141) (2026-11-30); отпечаток форка и реальный ключ — P1 (владелец)
- [x] T-6 — Модули и границы (AC-103) (2026-11-30)
- [ ] T-7 — `DaemonClient`, `StationStateSource`, разбор UDP (AC-104)
- [ ] T-8 — `SettingsStore` и перенос настроек (AC-105)
- [ ] T-9 — Сетевая политика, экспорт, разбор Intent, прокси (AC-143)
- [ ] T-10 — Compose, `MainActivity`, каталог экранов (AC-106) — не раньше 2026-12-03
- [ ] Скриншоты каталога L0 переданы владельцу (AC-106)
- [ ] Quality gate L0 (`/finalize`)

### P3 — дизайн L1
- [x] Макеты L1 заказаны владельцем в Open Design (`openstation-paper-signal`), 2026-11-30
- [ ] T-P3 — `docs/design/tv-launcher-screens.md` (L1) + ux-expert — подготовка сделана (перечень экранов и кадры ТВ 01/05/07–11 Open Design); раскладка, ux-expert, экспорт кадров, утверждение — нет
- [ ] Утверждение владельцем (дата, формулировка)

### L1 — оболочка
- [ ] T-11 — Дизайн-система (AC-107, AC-108, AC-113 контраст)
- [ ] T-12 — Фокус, навигация, стек экранов (AC-109)
- [ ] T-13 — Диалоги подтверждения, `ConfirmDialogPolicy` (AC-145)
- [ ] T-14 — Главный экран, метрика рекомпозиций (AC-110)
- [ ] T-15 — Приложения (AC-111)
- [ ] T-16 — Заставка и обои (AC-112)
- [ ] T-17 — Тексты, доступность, скриншоты фазы (AC-113, AC-106)
- [ ] T-18 — Ранняя проверка на устройстве (AC-144)
- [ ] Quality gate L1 (`/finalize`)
- [ ] Acceptance gate (`test-runner`)

## Owner decisions

- [x] OD-1 — `kotlinx-coroutines-test:1.11.0` (testImplementation) — одобрено 2026-11-30
- [x] OD-2 — `compose-bom 2026.11.01`, Compose в репозитории не раньше 2026-12-03 — одобрено 2026-11-30
- [ ] OD-3 — утверждение дизайна L1 (P3); макеты заказаны в Open Design
- [x] OD-4 — Mi Box 4 по adb для замеров — разрешено 2026-11-30; IP — ждём; без перепрошивки и смены системных настроек
- [x] OD-5 — `org.json:json:20260814` только как testImplementation — одобрено 2026-11-30
- [x] OD-6 — не понадобился: спайк T-0 выбрал связку A

## Журнал заморозки `launcher/`

Коммит заморозки: `d82751706b` (HEAD до коммита T-4, 2026-11-30); проверка — `python3 tools/launcher_build/check_isolation.py --freeze d82751706b`. Каждая последующая правка `launcher/`: хеш · причина (критичное исправление / задача платформенной вехи) · нужен ли перенос в `launcher-next/`.

## Learnings

- T-0 (2026-11-30): выбрана связка A — AGP 9.5.1, Gradle 9.9.1, KGP/compose-плагин 2.4.21 (явно; `buildEnvironment`: `2.2.10 -> 2.4.21`), `compileSdk { version = release(37) { minorApiLevel = 1 } }`. Все 5 критериев выполнены: сборка + unit + lintDebug зелёные на JDK 21/target 17, предупреждений Gradle/KGP/AGP нет (`--warning-mode all`), флаг подавления compileSdk 37.1 не нужен, чистая сборка 18 с (B — 24 с), release APK 713 268 Б (debug 10,3 МБ), release с R8 в временном AVD API 28 (порт 5584; `os28` не трогали): test tag найден, `FATAL`/`VerifyError` нет, `Log.d` вырезан. Для T-4/T-5: `-dontwarn androidx.window.extensions.**`/`sidecar.**` (R8 AGP 9), `lint disable ExpiredTargetSdkVersion` (targetSdk 28), ТВ-атрибуты манифеста (banner, touchscreen/leanback required=false). Подробности — `stack-spike.md`.
- T-4 (2026-11-30): каркас без Compose (OD-2): `MainActivity` — платформенная `Activity`, а не `ComponentActivity` (androidx.activity не одобрен отдельно; в T-10 вместе с `activity-compose`). KGP 2.4.21 закреплён через `alias(libs.plugins.kotlin.android) apply false` в корневом `build.gradle.kts` (`buildEnvironment`: `2.2.10 -> 2.4.21`); compose-плагин объявлен в каталоге, не применён. Алиасы объявлены `exported=true` (AC-143). Release без R8 и неподписан до T-5. В `.gitignore` добавлено `!tools/launcher_build/` (`tools/*` игнорировался). Проверено в временном AVD API 28 (порт 5584, удалён): установка, `MainActivity` и `MarketActivity` стартуют, FATAL 0, versionCode 100.
- T-3 (2026-11-30): `daemon-contract.md` (T-2/LR1) на момент запуска не существовал, поэтому `check_parity.py` без `--require-contract` печатает предупреждение и не падает; после T-2 включить `--require-contract` в `ci_checks.py` и добавить недостающие ключи в `parity.md`. Источник «убрана» — дословные имена из таблицы спецификации (21 строка).
- T-5 (2026-11-30): release — R8 + `shrinkResources`, `Log.v/d` вырезаны (проверено `apkanalyzer dex code` по классу с временным `Log.d`: вызова нет, `Log.w` остался; проба откатена). Подпись: `checkReleaseSigning` вешается на `validateSigningRelease`; без любой из `OPENSTATION_KEYSTORE_PATH/_PASS`, `OPENSTATION_KEY_ALIAS/_PASS` или с несуществующим файлом сборка падает с сообщением, debug-ключа нет; с временным ключом (scratchpad, удалён) release 22 826 Б, debug 942 337 Б. `release-cert.sha256` не создан (P1): `verify_apk_signer.py --mode next` отказывает без него — `build_firmware.ps1 -Launcher next` заработает после создания ключа владельцем. `.ps1` не запускались (нет `pwsh`), проверены чтением. `check_dex.py`: у `MainActivity`/`StationAudioService` FQN совпадают с legacy намеренно — в `ALLOWED_SHARED`; на release R8 переименует остальное, поэтому проверка сильнее на debug. После LR4 проверки добавляются в `ci_checks.py` (в нём уже `dex` — пропуск без собранного release APK — и `unittest`), `ci.yml` больше не правится. Следующий: T-6.
- T-6 (2026-11-30): `:design`, `:daemon`, `:player-api`, `:player` — Android-библиотеки с пустыми манифестами; `:app` → `:player` только `runtimeOnly` (в `releaseCompileClasspath` `:app` проекта `:player` нет, в runtime есть). `check_modules.py` гонит `gradlew <module>:dependencies --configuration release{Compile,Runtime}Classpath` по одному вызову на пару (`--configuration` в одном вызове не разделяет повторные задачи) и добавлен в `ci_checks.py` вместе с grep литералов демона (тесты `daemon/src/test` тоже под запретом — адрес сервера в тестах T-7 задавать только через порт). `PlayerContractTest` читает исходники `launcher/` из теста (подъём от `user.dir` до каталога с `launcher/`), а не из Gradle: `check_isolation.py` запрещает `../launcher` в `*.gradle.kts`; без `launcher/` (после L5) тест пропускается. Список строк снят с `launcher/` напрямую — `daemon-contract.md` (T-2) ещё нет; после него сверить список.
