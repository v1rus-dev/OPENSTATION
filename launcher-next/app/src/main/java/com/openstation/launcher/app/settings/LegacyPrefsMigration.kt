package com.openstation.launcher.app.settings

import android.content.Context
import android.content.SharedPreferences

/** Доступ к файлам `SharedPreferences` старого лаунчера; внедряется ради тестов (временный каталог, сбои записи). */
interface LegacyPrefsEnvironment {
    fun open(name: String): SharedPreferences

    /** Удаляет файл целиком; `false` — не удалось. */
    fun delete(name: String): Boolean
}

class AndroidLegacyPrefsEnvironment(context: Context) : LegacyPrefsEnvironment {
    private val appContext = context.applicationContext
    override fun open(name: String): SharedPreferences = appContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    override fun delete(name: String): Boolean = appContext.deleteSharedPreferences(name)
}

/**
 * Одноразовый перенос настроек `launcher/` в [target] (AC-105), вызывается при старте процесса UI до первого чтения
 * настроек. Порядок: прочитать файлы UI по [MigrationMap] → одной синхронной записью (`commit`) положить ключи и флаг
 * [SettingsKeys.LEGACY_MIGRATION_DONE] → только после успешной записи удалить старые файлы UI. Сбой записи — файлы
 * остаются, флага нет, перенос повторится при следующем запуске. Файлы процесса `:player` (`ym_mod`) не открываются.
 *
 * Уже заданные в [target] ключи не перезаписываются.
 */
class LegacyPrefsMigration(
    private val target: SharedPreferences,
    private val legacy: LegacyPrefsEnvironment,
) {
    sealed interface Result {
        data object AlreadyDone : Result
        data class Migrated(val copiedKeys: Set<String>, val deletedFiles: Set<String>) : Result
        data object Failed : Result
    }

    fun run(): Result {
        if (target.getBoolean(SettingsKeys.LEGACY_MIGRATION_DONE, false)) return Result.AlreadyDone
        val copied = LinkedHashMap<String, Any>()
        try {
            for (file in MigrationMap.uiFiles) {
                if (file.keys.isEmpty()) continue
                val all = legacy.open(file.name).all
                for (key in file.keys) {
                    val raw = all[key.legacyKey] ?: continue
                    if (!matches(key.type, raw) || target.contains(key.newKey)) continue
                    val value = key.sanitize(raw) ?: continue
                    copied[key.newKey] = value
                }
            }
        } catch (_: RuntimeException) {
            return Result.Failed
        }
        val editor = target.edit()
        for ((k, v) in copied) {
            when (v) {
                is Int -> editor.putInt(k, v)
                is String -> editor.putString(k, v)
                is Boolean -> editor.putBoolean(k, v)
                is Set<*> -> editor.putStringSet(k, v.filterIsInstance<String>().toSet())
            }
        }
        editor.putBoolean(SettingsKeys.LEGACY_MIGRATION_DONE, true)
        val written = try { editor.commit() } catch (_: RuntimeException) { false }
        if (!written) return Result.Failed
        // Запись подтверждена — старые файлы UI больше не нужны, в том числе файлы убранных функций.
        val deleted = MigrationMap.uiFiles.map { it.name }.filter { legacy.delete(it) }.toSet()
        return Result.Migrated(copied.keys, deleted)
    }

    private fun matches(type: PrefType, v: Any): Boolean = when (type) {
        PrefType.INT -> v is Int
        PrefType.STRING -> v is String
        PrefType.BOOL -> v is Boolean
        PrefType.STRING_SET -> v is Set<*> && v.all { it is String }
    }
}
