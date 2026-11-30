package com.openstation.launcher.app.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class MigrationMapTest {
    private val expectedNames = setOf(
        "openstation_ui", "openstation_launcher_prefs", "openstation_apps_prefs", "openstation_widgets",
        "openstation_remote_prefs", "openstation_update_intro", "openstation_market_prefs", "ym_mod",
    )

    @Test fun mapListsEveryLegacyFileExactlyOnce() {
        assertEquals(8, MigrationMap.files.size)
        assertEquals(expectedNames, MigrationMap.files.map { it.name }.toSet())
    }

    @Test fun ownersFollowAc105() {
        val player = MigrationMap.files.filter { it.owner == PrefsOwner.PLAYER }.map { it.name }
        assertEquals(listOf("ym_mod"), player)
        assertTrue(MigrationMap.uiFiles.none { it.name == "ym_mod" })
        assertTrue("файлы :player ничего не переносят", MigrationMap.files.filter { it.owner == PrefsOwner.PLAYER }.all { it.keys.isEmpty() })
    }

    @Test fun targetKeysAreUniqueKnownAndNeverInLegacyFileName() {
        val newKeys = MigrationMap.files.flatMap { it.keys }.map { it.newKey }
        assertEquals(newKeys.size, newKeys.toSet().size)
        val known = SettingsKeys::class.java.declaredFields.filter { it.type == String::class.java }
            .map { it.also { f -> f.isAccessible = true }.get(null) as String }.toSet()
        assertTrue(known.containsAll(newKeys))
        assertTrue("целевой файл не совпадает ни с одним старым", SettingsKeys.FILE_NAME !in expectedNames)
    }

    @Test fun dropFilesStateTheirReason() {
        for (f in MigrationMap.files) if (f.keys.isEmpty() && f.owner == PrefsOwner.UI) assertTrue(f.name, !f.removedReason.isNullOrBlank())
    }

    @Test fun mapMatchesFileListInDaemonContract() {
        val text = contract()
        assumeTrue("daemon-contract.md не найден", text != null)
        val section = text!!.substringAfter("## Файлы SharedPreferences лаунчера").substringBefore("## Расхождения")
        val names = Regex("""^### (\w+)""", RegexOption.MULTILINE).findAll(section).map { it.groupValues[1] }.toSet()
        assertEquals(expectedNames, names)
    }

    @Test fun legacyKeysMatchContractTables() {
        val text = contract()
        assumeTrue("daemon-contract.md не найден", text != null)
        for (file in MigrationMap.files) {
            val section = text!!.substringAfter("### ${file.name}").substringBefore("\n### ")
            for (key in file.keys) assertTrue("${key.legacyKey} не описан в разделе ${file.name}", section.contains("| ${key.legacyKey} |") || section.contains("| ${key.legacyKey}, "))
        }
    }

    private fun contract(): String? {
        var dir: File? = File(System.getProperty("user.dir") ?: return null).absoluteFile
        while (dir != null) {
            File(dir, "docs/plans/tv-launcher-rewrite/daemon-contract.md").takeIf { it.isFile }?.let { return it.readText() }
            dir = dir.parentFile
        }
        return null
    }
}
