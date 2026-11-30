package com.openstation.launcher.app.settings

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyPrefsMigrationTest {
    private class FakeEnv(val files: MutableMap<String, FakeSharedPreferences>) : LegacyPrefsEnvironment {
        val opened = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        override fun open(name: String): SharedPreferences { opened.add(name); return files.getOrPut(name) { FakeSharedPreferences() } }
        override fun delete(name: String): Boolean { deleted.add(name); return files.remove(name) != null }
    }

    private fun legacyFiles() = mutableMapOf(
        "openstation_ui" to FakeSharedPreferences(mapOf(
            "screensaver_idle_minutes" to 15, "screensaver_scene" to "earth", "wallpaper_theme_id" to "x", "anim_speed_mode" to "SMOOTH",
        )),
        "openstation_launcher_prefs" to FakeSharedPreferences(mapOf("wizard_dismissed_ver" to 2)),
        "openstation_apps_prefs" to FakeSharedPreferences(mapOf("hidden_apps" to setOf("a.a", " "), "app_order" to """["b.b","a.a"]""")),
        "openstation_widgets" to FakeSharedPreferences(mapOf("widget_eq" to true)),
        "openstation_remote_prefs" to FakeSharedPreferences(mapOf("yndx_remote_mac" to "AA:BB", "yndx_remote_name" to "Remote")),
        "openstation_update_intro" to FakeSharedPreferences(mapOf("announced_version" to "1")),
        "openstation_market_prefs" to FakeSharedPreferences(mapOf("catalog_url" to "u")),
        "ym_mod" to FakeSharedPreferences(mapOf("oauth_token" to "secret")),
    )

    @Test fun migratesUiKeysOnceAndDeletesUiFilesOnly() {
        val target = FakeSharedPreferences()
        val env = FakeEnv(legacyFiles())
        val result = LegacyPrefsMigration(target, env).run() as LegacyPrefsMigration.Result.Migrated
        val store = SettingsStore(target)
        assertEquals(15, store.screensaverIdleMinutes)
        assertEquals(2, store.wizardDismissedVersion)
        assertEquals(setOf("a.a"), store.hiddenApps)
        assertEquals(listOf("b.b", "a.a"), store.appOrder)
        assertEquals("AA:BB" to "Remote", store.rememberedRemote)
        assertTrue(target.getBoolean(SettingsKeys.LEGACY_MIGRATION_DONE, false))
        assertEquals(7, result.deletedFiles.size)
        assertEquals(listOf("ym_mod"), env.files.keys.toList())
        assertEquals("токен :player не тронут", "secret", env.files["ym_mod"]!!.getString("oauth_token", null))
        assertFalse("ym_mod не открывался", "ym_mod" in env.opened)
        assertFalse("ключи убранных функций не перенесены", target.data.keys.any { it in setOf("screensaver_scene", "wallpaper_theme_id", "anim_speed_mode", "widget_eq") })
    }

    @Test fun repeatRunIsNoOp() {
        val target = FakeSharedPreferences()
        val env = FakeEnv(legacyFiles())
        LegacyPrefsMigration(target, env).run()
        val snapshot = target.data.toMap()
        val commits = target.commitCount
        env.opened.clear(); env.deleted.clear()
        // Между запусками старые файлы могли появиться вновь (откат на legacy): повтор их не читает и не трогает.
        env.files["openstation_ui"] = FakeSharedPreferences(mapOf("screensaver_idle_minutes" to 60))
        assertEquals(LegacyPrefsMigration.Result.AlreadyDone, LegacyPrefsMigration(target, env).run())
        assertEquals(snapshot, target.data)
        assertEquals(commits, target.commitCount)
        assertTrue(env.opened.isEmpty() && env.deleted.isEmpty())
    }

    @Test fun failedWriteKeepsLegacyFilesAndRetriesNextLaunch() {
        val target = FakeSharedPreferences().apply { failCommit = true }
        val env = FakeEnv(legacyFiles())
        assertEquals(LegacyPrefsMigration.Result.Failed, LegacyPrefsMigration(target, env).run())
        assertTrue(env.deleted.isEmpty())
        assertEquals(8, env.files.size)
        assertTrue(target.data.isEmpty())
        // Следующий запуск: запись проходит — перенос завершается.
        target.failCommit = false
        assertTrue(LegacyPrefsMigration(target, env).run() is LegacyPrefsMigration.Result.Migrated)
        assertEquals(15, SettingsStore(target).screensaverIdleMinutes)
    }

    @Test fun readFailureLeavesEverythingIntact() {
        val target = FakeSharedPreferences()
        val env = object : LegacyPrefsEnvironment {
            override fun open(name: String): SharedPreferences = throw IllegalStateException("диск недоступен")
            override fun delete(name: String): Boolean = throw AssertionError("удаление при сбое чтения")
        }
        assertEquals(LegacyPrefsMigration.Result.Failed, LegacyPrefsMigration(target, env).run())
        assertFalse(target.getBoolean(SettingsKeys.LEGACY_MIGRATION_DONE, false))
    }

    @Test fun freshInstallWritesOnlyFlagAndKeepsDefaults() {
        val target = FakeSharedPreferences()
        val env = FakeEnv(mutableMapOf())
        LegacyPrefsMigration(target, env).run()
        assertEquals(setOf(SettingsKeys.LEGACY_MIGRATION_DONE), target.data.keys)
        assertEquals(5, SettingsStore(target).screensaverIdleMinutes)
    }

    @Test fun legacyDefaultTimerIsNotPinnedWhenUserNeverChangedIt() {
        val target = FakeSharedPreferences()
        val files = legacyFiles().apply { this["openstation_ui"] = FakeSharedPreferences(mapOf("screensaver_scene" to "earth")) }
        LegacyPrefsMigration(target, FakeEnv(files)).run()
        assertEquals(5, SettingsStore(target).screensaverIdleMinutes)
    }

    @Test fun invalidAndMistypedValuesAreSkipped() {
        val target = FakeSharedPreferences()
        val files = legacyFiles().apply {
            this["openstation_ui"] = FakeSharedPreferences(mapOf("screensaver_idle_minutes" to 7))
            this["openstation_launcher_prefs"] = FakeSharedPreferences(mapOf("wizard_dismissed_ver" to "two"))
            this["openstation_apps_prefs"] = FakeSharedPreferences(mapOf("app_order" to "garbage", "hidden_apps" to "str"))
            this["openstation_remote_prefs"] = FakeSharedPreferences(mapOf("yndx_remote_mac" to " "))
        }
        LegacyPrefsMigration(target, FakeEnv(files)).run()
        assertEquals(setOf(SettingsKeys.LEGACY_MIGRATION_DONE), target.data.keys)
    }

    @Test fun existingNewValuesAreNotOverwritten() {
        val target = FakeSharedPreferences(mapOf(SettingsKeys.SCREENSAVER_IDLE_MINUTES to 30))
        LegacyPrefsMigration(target, FakeEnv(legacyFiles())).run()
        assertEquals(30, SettingsStore(target).screensaverIdleMinutes)
    }

    @Test fun partialDeleteFailureStillReportsMigration() {
        val target = FakeSharedPreferences()
        val env = object : LegacyPrefsEnvironment {
            val files = legacyFiles()
            override fun open(name: String): SharedPreferences = files.getValue(name)
            override fun delete(name: String): Boolean = name != "openstation_ui"
        }
        val result = LegacyPrefsMigration(target, env).run() as LegacyPrefsMigration.Result.Migrated
        assertFalse("openstation_ui" in result.deletedFiles)
        assertTrue(target.getBoolean(SettingsKeys.LEGACY_MIGRATION_DONE, false))
    }
}
