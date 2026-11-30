# Спайк сборочного стека `launcher-next/` (T-0)

Дата: 2026-11-30. Scratch-проект вне репозитория (`launcher-spike/{A,B}`), не коммитится. Хост: JDK 21 (`/usr/lib/jvm/java-21-openjdk`), target 17.

## Вердикт

**Выбрана связка A** (выполнены критерии 1–5 `plan.md` §2).

Пины для T-4:

| Что | Значение |
|---|---|
| AGP | 9.5.1 |
| Gradle wrapper | 9.9.1, `distributionSha256Sum=d8a18a7a841dd5df825d35a685fad6f2d7f12ac0c280e57b67c27b4a520ba228` (с `services.gradle.org/distributions/gradle-9.9.1-bin.zip.sha256`) |
| Kotlin (KGP) | 2.4.21, явно (`buildscript { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21") }`); `buildEnvironment`: `kotlin-gradle-plugin:2.2.10 -> 2.4.21` |
| Compose compiler plugin | `org.jetbrains.kotlin.plugin.compose` 2.4.21 |
| compileSdk | `compileSdk { version = release(37) { minorApiLevel = 1 } }` (`platforms;android-37.1` поставлена `sdkmanager`) |
| BOM / activity / tv | `compose-bom:2026.11.01`, `activity-compose:1.13.0`, `tv-material:1.1.0` |
| JVM target | `compileOptions` 17 + `kotlin { compilerOptions { jvmTarget = JVM_17 } }` |

Связка B (AGP 9.3.1, Gradle 9.5.0, KGP 2.4.21) тоже прошла 1–3 и 5 — запасной вариант, ничем от A не отличается по результату; OD-6 не нужен.

## Результаты

Команда: `./gradlew assembleDebug assembleRelease testDebugUnitTest lintDebug --warning-mode all`.

| | A | B |
|---|---|---|
| сборка (итог) | BUILD SUCCESSFUL | BUILD SUCCESSFUL |
| чистая сборка (после `clean`, кэш Gradle тёплый) | 18 с | 24 с |
| `buildEnvironment` | KGP 2.4.21 (2.2.10 -> 2.4.21) | KGP 2.4.21 (2.2.10 -> 2.4.21) |
| unit-тест | 1/1 | 1/1 |
| предупреждения Gradle/KGP/AGP (`--warning-mode all`) | нет | нет |
| флаг подавления `compileSdk 37.1` | не нужен | не нужен |
| debug APK | 10 269 315 Б | 10 269 291 Б |
| release APK (R8 + shrinkResources) | 713 268 Б | 713 268 Б |
| lint | только Warning «доступен Gradle 9.9.3» | то же для 9.9.3 |

Первая холодная сборка A (загрузка Gradle 9.9.1, AGP, зависимостей): 2 м 21 с (с ошибками, см. ниже).

KGP 2.4.21 официально поддерживает AGP ≤ 9.3.1 — для A (AGP 9.5.1) предупреждение о несовместимости не выдано ни в обычном режиме, ни при `--warning-mode all`.

### Запуск release в эмуляторе

AVD `os28` занят M1, не использовался. Создан временный AVD `os28spike` (`system-images;android-28;google_apis;x86_64`, `tv_1080p`), порт 5584, `-no-window -no-snapshot`, затем остановлен и удалён. Release APK обеих связок (подпись временным ключом): установка Success, `am start -W` Status ok (406 мс / 473 мс), `uiautomator dump` содержит `resource-id="spike_tag" text="spike-1"`, `FATAL`/`VerifyError` в logcat 0, строка `Log.d("Spike","onCreate")` в logcat отсутствует (`-assumenosideeffects` работает).

## Находки для T-4 / T-5 (то, что пришлось добавить в спайк)

1. **R8 падает на release** (`Missing classes detected`, AGP 9 строже): `androidx.window.extensions.*` и `androidx.window.sidecar.*` (тянутся Compose/activity). Решение — `-dontwarn androidx.window.extensions.**` и `-dontwarn androidx.window.sidecar.**` в `proguard-rules.pro` (AGP сам предлагает `-dontwarn` по классам в `missing_rules.txt`). Правило не флаг подавления компиляции; внести в T-5.
2. **lint** падает на `ExpiredTargetSdkVersion` (`targetSdk 28`, `lintVitalRelease` валит `assembleRelease`). Нужен `android { lint { disable += "ExpiredTargetSdkVersion" } }` — осознанное решение (прошивка Mi Box 4, API 28); внести в T-4 с комментарием.
3. **lint манифеста** (ТВ): `MissingTvBanner`, `ImpliedTouchscreenHardware`, `MissingLeanbackSupport` — в манифесте T-4 нужны `android:banner`/`android:icon`, `uses-feature touchscreen required=false` и `leanback required=false`; `launcher/` их, вероятно, уже содержит — сверить.
4. KGP задавать явно: без этого AGP 9.x тянет KGP 2.2.10 (виден в `buildEnvironment`).
5. Compose в AGP 9: `org.jetbrains.kotlin.android` не применяется (встроенный Kotlin), `org.jetbrains.kotlin.plugin.compose` 2.4.21 применяется и работает; `kotlin { compilerOptions { jvmTarget } }` принят.

## Источники и что не проверено

- developer.android.com/build/releases/about-agp (матрица AGP/Gradle), developer.android.com/build/releases/agp-9-5-0-release-notes, kotlinlang.org gradle-configure-project (совместимость KGP) — прочитаны в плане 2026-11-30; в T-0 release notes AGP 9.5 перечитаны выборочно (поиск 37.1/built-in Kotlin/compileSdk), полностью постранично — нет. Синтаксис minor `compileSdk` подтверждён сборкой.
- Не проверено: поведение на реальном Mi Box 4 (API 28, arm); сборка многомодульного проекта; `kotlinx.*`, org.json — вне спайка; Gradle 9.9.3 / AGP 9.5.3 (новее пинов) не пробовались.
