# Stack research — TV launcher rewrite (condensed by orchestrator from source-researcher report, 2026-11-30)

Channels: maven-mcp (Google Maven, Maven Central, OSV), developer.android.com, perfetto.dev, coil changelog, AAR manifests (T1). Not available: Context7, `android` CLI, real device, issue trackers.

## Versions (T1) and minSdk (from AAR manifests)
| Artifact | Latest stable | minSdk | AAR size |
|---|---|---|---|
| androidx.compose:compose-bom | 2026.11.01 (ui 1.13.0, 2026-11-18; material3 1.5.0) | ui: 24 | ui-android 4.15 MB |
| androidx.tv:tv-material | 1.1.0 (2026-05-06) | 23 | 647 KB |
| androidx.tv:tv-foundation | 1.0.0 — фактически пуст (TvLazy* удалены; LazyRow/LazyColumn + BringIntoViewSpec) | 23 | 9 KB |
| androidx.activity:activity-compose | 1.13.0 | 23 | 144 KB |
| androidx.media3:media3-exoplayer / -session / -datasource | 1.11.1 (2026-09-10); 1.12.0-rc01 поднимает minSdk до 24 | 23 | 1.70 MB / 954 KB / 169 KB |
| androidx.leanback:leanback | 1.2.0, помечен deprecated («Use Compose for TV»), но 1.3.0-alpha02 вышла 2026-06-17 | 21 | 1.34 MB |
| androidx.leanback:leanback-grid | 1.0.0 (HorizontalGridView без fragments), 1.1.0-alpha02 | — | — |
| androidx.recyclerview:recyclerview | 1.4.0 | 21 | 452 KB |
| androidx.constraintlayout:constraintlayout | 2.2.2 | — | — |
| androidx.core:core-ktx | 1.19.1 | 23 | 1.60 MB |
| androidx.profileinstaller:profileinstaller | 1.4.1 | 21 | 54 KB |
| androidx.metrics:metrics-performance (JankStats) | 1.0.0 | 23 | 50 KB |
| androidx.benchmark:benchmark-macro-junit4 | 1.5.0 (эмулятор не годится) | 24 | — |
| io.coil-kt.coil3:coil / coil-compose | 3.6.3 (2026-09-18) | 23 | 480 KB |
| com.github.bumptech.glide:glide | 5.0.10 | 23 | 730 KB |

Compose compiler: артефакт заморожен на 1.5.15 (Kotlin 1.9.25); для Kotlin 2.0+ — Gradle-плагин `org.jetbrains.kotlin.plugin.compose`. Минимальный Kotlin для Compose 1.13 не получен.
OSV: 0 advisories по 12 основным артефактам; транзитивные не проверены.

## Performance facts
- Google hero benchmark (Pixel 6, R8, full AOT): Compose 1.13 TTID 147.65 ms vs Views 152.87; TTFD 202.79 vs 180.32 (+12.5 %); jank при скролле lazy grid = Views. Данных по A53/2 ГБ нет. T4-анекдоты: на дешёвых ТВ Compose лагает заметнее (LazyColumn с вложенными LazyRow).
- Запуск Compose: стоимость в первой композиции; смягчение — плоская иерархия, отложенный некритичный UI.
- Baseline Profiles без Play на API 28: ProfileInstaller кладёт профиль в `cur`, компиляция при `bg-dexopt` (idle, «likely overnight»). Принудительно: `adb shell cmd package compile -f -m speed-profile <pkg>` либо `install-multiple app.apk app.dm` (API 28–30). Эффект на нашей прошивке не проверен; демон с root может вызвать `cmd package compile` после установки APK.
- tv-material: glow включён с API 28; фикс 1.0.1 про рендер ExoPlayer на Surface на старых API.

## Media3
- Player + MediaSession в `MediaSessionService`; UI — `MediaController`. `foregroundServiceType="mediaPlayback"`. До API 33 уведомление формирует `MediaNotification.Provider`. Пауза > 10 мин — выход из foreground.
- `android:process` для сервиса в документации не описан — проверять эмпирически (спайк).
- Кастомный DataSource: `DefaultMediaSourceFactory.setDataSourceFactory(...)` / `ProgressiveMediaSource.Factory`; готового AES-CTR нет (свой DataSource вместо локального HTTP-прокси).
- Audio offload: `AudioOffloadPreferences` + `setIsGaplessSupportRequired`; мин. API и gapless MP3 не подтверждены.

## Measurement on API 28
- Perfetto: `adb shell setprop persist.traced.enable 1`; конфиг только бинарный protobuf (`--txt` не работает на P).
- `dumpsys gfxinfo <pkg> framestats`; `am start -W` (TotalTime/WaitTime); `reportFullyDrawn` / `ReportDrawn*`.
- JankStats требует hardware-accelerated окно. Macrobenchmark: non-debuggable + profileable, не эмулятор.

## Fonts
- Variable fonts c API 26 → на API 28 работают; downloadable fonts требуют GMS → бандлить в `res/font`.
- Manrope (wght 200–800), JetBrains Mono, Doto (wght 100–900, ROND 0–100) — все SIL OFL 1.1.

## Contradictions / gaps
- Leanback deprecated vs новые альфы; Compose-for-TV docs «API 21+» vs AAR 23/24 (верить AAR).
- ProfileInstaller: «API 29+» vs «API 24+» на разных страницах.
- Нет измерений на S905X2; hardware bitmaps Coil/Glide на API 28 не подтверждены.
