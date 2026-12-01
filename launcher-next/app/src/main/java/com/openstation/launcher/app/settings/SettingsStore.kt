package com.openstation.launcher.app.settings

import android.content.Context
import android.content.SharedPreferences

/**
 * Единственное хранилище настроек UI (AC-105) поверх одного `SharedPreferences`. Используется только в процессе UI:
 * процессу `:player` принадлежат `ym_mod` и состояние EQ/DSP, общих между процессами prefs нет.
 * Настройки станции — конфигурация демона, не здесь.
 */
class SettingsStore(private val prefs: SharedPreferences) {

    /** Таймер заставки в минутах (0 — выключена). Новая установка — [DEFAULT_SCREENSAVER_MINUTES]. */
    var screensaverIdleMinutes: Int
        get() = prefs.getInt(SettingsKeys.SCREENSAVER_IDLE_MINUTES, DEFAULT_SCREENSAVER_MINUTES)
            .takeIf { it in SCREENSAVER_OPTIONS } ?: DEFAULT_SCREENSAVER_MINUTES
        set(value) {
            require(value in SCREENSAVER_OPTIONS) { "недопустимый таймер заставки" }
            prefs.edit().putInt(SettingsKeys.SCREENSAVER_IDLE_MINUTES, value).apply()
        }

    /** «Signal · точечные цифры» (AC-107): по умолчанию включено, как в макетах. */
    var signalDigits: Boolean
        get() = prefs.getBoolean(SettingsKeys.SIGNAL_DIGITS, true)
        set(value) { prefs.edit().putBoolean(SettingsKeys.SIGNAL_DIGITS, value).apply() }

    /** Часы заставки: стиль (имя [com.openstation.launcher.app.screensaver.ClockStyle]); неизвестное → умолчание. */
    var saverClockStyle: String
        get() = prefs.getString(SettingsKeys.SAVER_CLOCK_STYLE, null) ?: "Dots"
        set(value) { prefs.edit().putString(SettingsKeys.SAVER_CLOCK_STYLE, value).apply() }

    /** Положение часов заставки (имя `ClockPosition`); умолчание — слева снизу. */
    var saverClockPosition: String
        get() = prefs.getString(SettingsKeys.SAVER_CLOCK_POSITION, null) ?: "BottomLeft"
        set(value) { prefs.edit().putString(SettingsKeys.SAVER_CLOCK_POSITION, value).apply() }

    var saverShowDate: Boolean
        get() = prefs.getBoolean(SettingsKeys.SAVER_SHOW_DATE, true)
        set(value) { prefs.edit().putBoolean(SettingsKeys.SAVER_SHOW_DATE, value).apply() }

    var saverShowWeather: Boolean
        get() = prefs.getBoolean(SettingsKeys.SAVER_SHOW_WEATHER, true)
        set(value) { prefs.edit().putBoolean(SettingsKeys.SAVER_SHOW_WEATHER, value).apply() }

    var saverShowNowPlaying: Boolean
        get() = prefs.getBoolean(SettingsKeys.SAVER_SHOW_NOW_PLAYING, true)
        set(value) { prefs.edit().putBoolean(SettingsKeys.SAVER_SHOW_NOW_PLAYING, value).apply() }

    /** Ночное затемнение 22:00–07:00 (AC-112): по умолчанию включено, отключаемо. */
    var saverNightDim: Boolean
        get() = prefs.getBoolean(SettingsKeys.SAVER_NIGHT_DIM, true)
        set(value) { prefs.edit().putBoolean(SettingsKeys.SAVER_NIGHT_DIM, value).apply() }

    /** Период слайд-шоу, секунды: 30, 60 или 300 (AC-112); иное → 300. */
    var saverSlideshowSeconds: Int
        get() = prefs.getInt(SettingsKeys.SAVER_SLIDESHOW_SECONDS, 300).takeIf { it in SLIDESHOW_OPTIONS } ?: 300
        set(value) {
            require(value in SLIDESHOW_OPTIONS) { "недопустимый период слайд-шоу" }
            prefs.edit().putInt(SettingsKeys.SAVER_SLIDESHOW_SECONDS, value).apply()
        }

    /** Версия закрытого мастера; `null` — не закрывался. */
    var wizardDismissedVersion: Int?
        get() = if (prefs.contains(SettingsKeys.WIZARD_DISMISSED_VERSION)) prefs.getInt(SettingsKeys.WIZARD_DISMISSED_VERSION, 0) else null
        set(value) {
            val e = prefs.edit()
            if (value == null) e.remove(SettingsKeys.WIZARD_DISMISSED_VERSION) else e.putInt(SettingsKeys.WIZARD_DISMISSED_VERSION, value)
            e.apply()
        }

    var hiddenApps: Set<String>
        // Копия: набор, возвращённый SharedPreferences, нельзя изменять.
        get() = prefs.getStringSet(SettingsKeys.HIDDEN_APPS, emptySet())?.toSet() ?: emptySet()
        set(value) { prefs.edit().putStringSet(SettingsKeys.HIDDEN_APPS, value.filter { it.isNotBlank() }.toSet()).apply() }

    var appOrder: List<String>
        get() = AppOrderCodec.decode(prefs.getString(SettingsKeys.APP_ORDER, null))
        set(value) { prefs.edit().putString(SettingsKeys.APP_ORDER, AppOrderCodec.encode(value)).apply() }

    /** Закреплённые на главном (порядок закрепления). */
    var pinnedApps: List<String>
        get() = AppOrderCodec.decode(prefs.getString(SettingsKeys.PINNED_APPS, null))
        set(value) { prefs.edit().putString(SettingsKeys.PINNED_APPS, AppOrderCodec.encode(value)).apply() }

    /** Последний запуск приложений из лаунчера: пакет → мс (ряд «Приложения» главного, AC-110). */
    var appLastUsed: Map<String, Long>
        get() = try {
            val o = org.json.JSONObject(prefs.getString(SettingsKeys.APP_LAST_USED, null) ?: "{}")
            o.keys().asSequence().associateWith { o.optLong(it) }
        } catch (_: org.json.JSONException) {
            emptyMap()
        }
        set(value) {
            val o = org.json.JSONObject()
            value.forEach { (k, v) -> o.put(k, v) }
            prefs.edit().putString(SettingsKeys.APP_LAST_USED, o.toString()).apply()
        }

    /** Запомненный BLE-пульт: MAC и имя либо `null`. */
    val rememberedRemote: Pair<String, String?>?
        get() = prefs.getString(SettingsKeys.REMOTE_MAC, null)?.takeIf { it.isNotBlank() }
            ?.let { it to prefs.getString(SettingsKeys.REMOTE_NAME, null) }

    fun rememberRemote(mac: String, name: String?) {
        require(mac.isNotBlank()) { "пустой MAC" }
        prefs.edit().putString(SettingsKeys.REMOTE_MAC, mac).also {
            if (name.isNullOrBlank()) it.remove(SettingsKeys.REMOTE_NAME) else it.putString(SettingsKeys.REMOTE_NAME, name)
        }.apply()
    }

    fun forgetRemote() {
        prefs.edit().remove(SettingsKeys.REMOTE_MAC).remove(SettingsKeys.REMOTE_NAME).apply()
    }

    companion object {
        /** Новая установка — 5 минут (AC-105); у `launcher/` было 10. */
        const val DEFAULT_SCREENSAVER_MINUTES = 5

        /** Допустимые значения таймера, AC-112: 0 — выключено, 1…60 мин (в `launcher/` не было 1 мин — старые значения остаются допустимыми). */
        val SCREENSAVER_OPTIONS = listOf(0, 1, 5, 10, 15, 30, 60)

        val SLIDESHOW_OPTIONS = listOf(30, 60, 300)

        fun create(context: Context): SettingsStore =
            SettingsStore(context.applicationContext.getSharedPreferences(SettingsKeys.FILE_NAME, Context.MODE_PRIVATE))
    }
}
