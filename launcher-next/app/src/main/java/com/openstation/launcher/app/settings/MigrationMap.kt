package com.openstation.launcher.app.settings

/** Процесс-владелец файла `SharedPreferences` (AC-105): общих между процессами файлов нет. */
enum class PrefsOwner { UI, PLAYER }

/** Тип значения в `SharedPreferences`. */
enum class PrefType { INT, STRING, BOOL, STRING_SET }

/**
 * Что делает миграция с ключом: [newKey] — ключ в [SettingsKeys.FILE_NAME]; [sanitize] приводит значение к допустимому
 * (`null` — значение не переносится).
 */
class LegacyKey(
    val legacyKey: String,
    val type: PrefType,
    val newKey: String,
    val sanitize: (Any) -> Any? = { it },
)

/**
 * Файл `SharedPreferences` старого лаунчера. [keys] пуст, если ничего не переносится; [removedReason] — почему
 * (функция убрана или отложена спецификацией). Файлы владельца [PrefsOwner.PLAYER] миграция не открывает.
 */
class LegacyFile(
    val name: String,
    val owner: PrefsOwner,
    val keys: List<LegacyKey>,
    val removedReason: String? = null,
)

/**
 * Карта переноса файлов `SharedPreferences` старого `launcher/` (`docs/plans/tv-launcher-rewrite/daemon-contract.md`,
 * раздел «Файлы SharedPreferences»; снято grep-ом `getSharedPreferences|PreferenceManager|DataStore`).
 *
 * Файлов восемь, а не девять, как в AC-105: у EQ/DSP собственного файла нет — состояние приходит от демона (UDP `eq`/`dsp`,
 * `GET /api/plugins`). Девятого файла для переноса нет.
 *
 * Владельцы в `next`: `ym_mod` (токен Яндекс Музыки) — `:player` (L2), в L1 не трогается; остальные — процесс UI.
 */
object MigrationMap {
    private val screensaverOptions = setOf(0, 5, 10, 15, 30, 60)

    val files: List<LegacyFile> = listOf(
        LegacyFile(
            name = "openstation_ui",
            owner = PrefsOwner.UI,
            keys = listOf(
                // Таймер заставки переносится (AC-105); значение вне допустимого набора не переносится (остаётся умолчание 5).
                LegacyKey(
                    "screensaver_idle_minutes", PrefType.INT, SettingsKeys.SCREENSAVER_IDLE_MINUTES,
                ) { (it as Int).takeIf { v -> v in screensaverOptions } },
            ),
            // Остальные ключи файла (screensaver_scene, screensaver_last_auto_id, wallpaper_theme_id, anim_speed_mode)
            // относятся к убранным «мирам» заставки, темам главного и скорости анимации; в `next` их нет.
        ),
        LegacyFile(
            name = "openstation_launcher_prefs",
            owner = PrefsOwner.UI,
            keys = listOf(LegacyKey("wizard_dismissed_ver", PrefType.INT, SettingsKeys.WIZARD_DISMISSED_VERSION)),
        ),
        LegacyFile(
            name = "openstation_apps_prefs",
            owner = PrefsOwner.UI,
            keys = listOf(
                @Suppress("UNCHECKED_CAST")
                LegacyKey("hidden_apps", PrefType.STRING_SET, SettingsKeys.HIDDEN_APPS) { v ->
                    (v as Set<String>).filter { it.isNotBlank() }.toSet()
                },
                LegacyKey("app_order", PrefType.STRING, SettingsKeys.APP_ORDER) { v -> AppOrderCodec.normalize(v as String) },
            ),
        ),
        LegacyFile(
            name = "openstation_widgets",
            owner = PrefsOwner.UI,
            keys = emptyList(),
            removedReason = "виджеты главного убраны спецификацией",
        ),
        LegacyFile(
            name = "openstation_remote_prefs",
            owner = PrefsOwner.UI,
            keys = listOf(
                LegacyKey("yndx_remote_mac", PrefType.STRING, SettingsKeys.REMOTE_MAC) { (it as String).takeIf { v -> v.isNotBlank() } },
                LegacyKey("yndx_remote_name", PrefType.STRING, SettingsKeys.REMOTE_NAME) { (it as String).takeIf { v -> v.isNotBlank() } },
            ),
        ),
        LegacyFile(
            name = "openstation_update_intro",
            owner = PrefsOwner.UI,
            keys = emptyList(),
            removedReason = "озвучка анонса обновления убрана спецификацией",
        ),
        LegacyFile(
            name = "openstation_market_prefs",
            owner = PrefsOwner.UI,
            keys = emptyList(),
            removedReason = "маркет отложен (AC-129)",
        ),
        LegacyFile(
            name = "ym_mod",
            owner = PrefsOwner.PLAYER,
            keys = emptyList(),
            removedReason = null,
        ),
    )

    /** Файлы процесса UI: их миграция читает и удаляет после успешной записи. */
    val uiFiles: List<LegacyFile> get() = files.filter { it.owner == PrefsOwner.UI }
}
