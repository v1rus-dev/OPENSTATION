# Progress: ТВ-лаунчер `launcher-next/` — L0 и L1

> Plan: ./plan.md · Tasks: ./tasks.md

## Status

Зависимости: T-0 → T-4 → T-5 → T-6 → T-7 → T-8 → T-9 → T-10 → [P3] → T-11 → … → T-18; параллельно T-1 → T-2 → T-3 → T-P3. Запуски: LR0 (T-0) · LR1 (T-1, T-2) · LR2 (T-3, T-P3) · LR3 (T-4) · LR4 (T-5, после коммита M1 T-14) · LR5 (T-6, T-7) · LR6 (T-8, T-9) · LR7 (T-10) · LR8 (T-11, T-12) · LR9 (T-13, T-14) · LR10 (T-15) · LR11 (T-16) · LR12 (T-17) · LR13 (T-18).

### L0 — основание
- [x] T-0 — Спайк сборочного стека (связка A/B), `stack-spike.md` — выбрана A (2026-11-30)
- [x] T-1 — Инструменты замеров и эмуляция демона (2026-12-01): `tools/launcher_perf/` (56 тестов, `daemon_stub.py --self-test`), входят в `ci_checks.py`
- [~] T-2 — Baseline старого лаунчера и контракт демона (AC-101) — `daemon-contract.md` готов (2026-12-01); `baseline.md` ЧАСТИЧНЫЙ: протокольные замеры (кадры, медианы старта, PSS, простой, underrun за навигацию) и эмуляторные замеры пропущены по решению владельца; есть размеры APK, единичные старт/PSS, спайк underrun
- [ ] T-3 — Матрица паритета (AC-142) — частично (2026-11-30): функции UX и UDP-команды готовы, `check_parity.py` зелёный; ключи и UDP сверены с `daemon-contract.md`, `--require-contract` включён в `ci_checks.py` (2026-12-01)
- [x] T-4 — Каркас `launcher-next/`, заморозка `launcher/` (AC-102 часть, AC-141) (2026-11-30)
- [x] T-5 — Подпись, R8, `-Launcher legacy|next`, CI (AC-102, AC-141) (2026-11-30); отпечаток форка и реальный ключ — P1 (владелец)
- [x] T-6 — Модули и границы (AC-103) (2026-11-30)
- [ ] T-7 — `DaemonClient`, `StationStateSource`, разбор UDP (AC-104) — частично (2026-11-30): клиент, ошибки, опрос `/api/status`, разбор UDP, копии `LiveOrbState`/`StationCapabilities`/`LocalNetworkAddress` и тесты готовы, security-ревью пройдено; типизированные методы на каждый путь, сверка UDP-команд и интервалов — после `daemon-contract.md` (T-2, LR1)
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
- [x] OD-3 — дизайн утверждён владельцем 2026-12-01 (P3): кадры ТВ 01–48, «Обратная связь железа», мастер (8 шагов), настройки, «Ассистент» — Open Design `openstation-paper-signal`; UI-задачи L1 разблокированы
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
- T-7 (2026-11-30, частично): `DaemonClient` на `HttpURLConnection` с `Proxy.NO_PROXY`, loopback-литерал только в `DaemonEndpoints`, без редиректов, лимит 1 МБ (по `Content-Length` и по чтению, обрыв тела раньше `Content-Length` — `NoConnection`: JDK отдаёт EOF молча), общий срок чтения `totalTimeoutMs` 5 с, ошибки v1 (`error.code`: `confirmation_busy`→409; 428 `confirmId/expiresInSec/operation`; 429 `retryAfterSec`/`Retry-After`). Сделано без `daemon-contract.md`: `status()`/`capabilities()` вместо методов на каждый путь контракта; интервалы опроса 5 с/2 с и список UDP-команд сняты с `launcher/` (`style_sync`, `startup_show` — неизвестные, убраны спецификацией). `LiveOrbState` адаптирован (неизменяемый `Snapshot` в `StateFlow`, без стилей/спектра/погоды/`Handler`), `StationCapabilities` — данные без подписей (подписи — ресурсы `:app`). Манифест `:daemon` объявляет `INTERNET` и `ACCESS_NETWORK_STATE` (lint `MissingPermission` для `LocalNetworkAddress`). Зависимости: `kotlinx-coroutines-android:1.11.0` (`api`), `kotlinx-coroutines-test:1.11.0`, `org.json:json:20260814` (тесты). Тесты `:daemon` 53 (включая `UdpEventReceiver` на порту 0 и `FakeDaemon` на `com.sun.net.httpserver`); три прогона подряд стабильны. Адрес/порты в тестах — только через `DaemonEndpoints`/порт 0 (`check_modules.py` грепает и `daemon/src/test`).
- T-7 security-ревью (Opus, 2026-11-30): 0 BLOCK, 2 MAJOR, 3 MINOR. MAJOR-1 (вложенный JSON → `StackOverflowError`) исправлен: `JsonGuard` ограничивает глубину 64 до `org.json` (HTTP и UDP), тесты. MINOR-3 (устаревшая запись после `stop()`) исправлен `ensureActive()`. Открыто: MAJOR-2 — UDP 8086 принимает команды (`launch`, `music_oauth`, `bluetooth`, `pair_remote`) от любого локального приложения: до подключения `UdpEventReceiver` в L3 нужна аутентификация пакета (HMAC общим секретом M2a + nonce), внести в `daemon-contract.md`; MINOR-1 — токен M2a не слать на порт без проверки владельца (захват 8080 при остановленном демоне); MINOR-2 — `totalTimeoutMs` не покрывает фазу заголовков (`responseCode`), добавить watchdog с `disconnect()` при T-9/M2a.
- T-1/T-2 (2026-12-01, LR1): замеры на Mi Box 4 (192.168.1.141), эмулятор не использовался (решение владельца). Mi Box: MIBOX4, Android 9, armeabi-v7a, 60,000004 Гц, ОЗУ 2 ГБ; HOME остался `com.google.android.tvlauncher`, `com.openstation.launcher` установлен только на время работы и удалён, список пакетов совпал с исходным. Старый APK: 30 254 540 Б (release), единичные старты 2,6–4,8 с, PSS 48–59 МБ. Полный `measure.py all` оборван по решению владельца и ничего не сохранил (результат пишется в конце прогона) — медианы протокола не сняты; перезапуск ≈ 20 мин (`tools/launcher_perf/README.md`). Ловушки: (1) без `install -g` `am start -W` меряет диалог разрешений; (2) baseline демона «чистый» — лаунчер открывает мастер и диалог перепрошивки `misc` (не нажимать OK!), для замеров `daemon_stub.py --set ...`; (3) порт 8080 хоста занят — `adb reverse tcp:8080 tcp:18081`; (4) `adb shell input keyevent` на Mi Box ≈ 1 с на нажатие вместе с паузой — один прогон сценария ≈ 70 с, `all` ≈ 20+ мин; (5) `mediaserver` не читает `/data/local/tmp` (SELinux) — файл для спайка на `/sdcard`; (6) `uiautomator dump` во время анимации возвращает null root. Underrun: метод — счётчик дорожки по session id из `dumpsys media.player` (`baseline.md`). Реальный трек в лаунчере без Яндекс-токена не воспроизвести — открыт вопрос. Сценарий `scenarios/legacy_nav.txt`: 3 круга × 20 нажатий (главный→приложения→музыка→настройки→главный), без OK/HOME; проверен вручную на Mi Box. `tools/*` в `.gitignore` — добавлено исключение `!tools/launcher_perf/`.
