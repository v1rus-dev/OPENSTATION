package com.openstation.launcher.playerapi

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Значения [PlayerContract] совпадают со строками старого `launcher/` (AC-103). */
class PlayerContractTest {

    /** Константа контракта, файл `launcher/` и имя `const val` там; `legacyName == null` — строка встречается литералом. */
    private data class Entry(val value: String, val legacyFile: String, val legacyName: String?)

    private val entries = listOf(
        Entry(PlayerContract.ACTION_SET_EQ, "StationAudioService.kt", "ACTION_SET_EQ"),
        Entry(PlayerContract.EXTRA_PRESET, "StationAudioService.kt", "EXTRA_PRESET"),
        Entry(PlayerContract.ACTION_SERVICE_MUSIC_CMD, "StationAudioService.kt", "ACTION_MUSIC_CMD"),
        Entry(PlayerContract.ACTION_MUSIC_CMD, "YandexMusicActivity.kt", "ACTION_MUSIC_CMD"),
        Entry(PlayerContract.ACTION_MUSIC_STATE, "YandexMusicPlayer.kt", "ACTION_MUSIC_STATE"),
        Entry(PlayerContract.EXTRA_SNAPSHOT_JSON, "YandexMusicPlayer.kt", "EXTRA_SNAPSHOT_JSON"),
        Entry(PlayerContract.EXTRA_CMD, "StationAudioService.kt", null),
        Entry(PlayerContract.EXTRA_MOOD, "StationAudioService.kt", null),
        Entry(PlayerContract.EXTRA_SEED, "StationAudioService.kt", null),
        Entry(PlayerContract.EXTRA_QUERY, "StationAudioService.kt", null),
        Entry(PlayerContract.EXTRA_ACTION, "StationAudioService.kt", null),
        Entry(PlayerContract.EXTRA_TOKEN, "StationAudioService.kt", null),
        Entry(PlayerContract.EXTRA_AUTO_PLAY, "StationAudioService.kt", null),
        Entry(PlayerContract.CMD_PLAY_MY_WAVE, "StationAudioService.kt", null),
        Entry(PlayerContract.CMD_PLAY_QUERY, "StationAudioService.kt", null),
        Entry(PlayerContract.CMD_ACTION, "StationAudioService.kt", null),
        Entry(PlayerContract.CMD_OAUTH, "StationAudioService.kt", null),
    ) + PlayerContract.MUSIC_ACTIONS.map { Entry(it, "StationAudioService.kt", null) }

    // Читает файлы репозитория из теста (не из Gradle: check_isolation.py запрещает ../launcher в *.gradle.kts).
    // Gradle запускает тесты модуля с user.dir = каталог модуля; поднимаемся до каталога с launcher/.
    private fun legacySrc(): File? {
        var dir: File? = File(System.getProperty("user.dir") ?: return null).absoluteFile
        while (dir != null) {
            File(dir, "launcher/app/src/main/java/com/openstation/launcher").takeIf { it.isDirectory }?.let { return it }
            dir = dir.parentFile
        }
        return null
    }

    @Test
    fun constantsMatchLegacyLauncherStrings() {
        val src = legacySrc()
        assumeTrue("launcher/ отсутствует (после L5)", src != null)
        for (e in entries) {
            val text = File(src, e.legacyFile).readText()
            val needle = if (e.legacyName != null) "const val ${e.legacyName} = \"${e.value}\"" else "\"${e.value}\""
            assertTrue("${e.value} не найдено в ${e.legacyFile} как $needle", text.contains(needle))
        }
    }

    @Test
    fun literalValuesAreFixed() {
        // Независимая от launcher/ страховка: значения, которые шлют демон и прошивка.
        assertEquals("com.openstation.launcher.SET_EQ", PlayerContract.ACTION_SET_EQ)
        assertEquals("com.openstation.launcher.SERVICE_MUSIC_CMD", PlayerContract.ACTION_SERVICE_MUSIC_CMD)
        assertEquals("com.openstation.launcher.MUSIC_CMD", PlayerContract.ACTION_MUSIC_CMD)
        assertEquals("com.openstation.launcher.MUSIC_STATE", PlayerContract.ACTION_MUSIC_STATE)
        assertEquals(21, PlayerContract.MUSIC_ACTIONS.size)
        assertEquals(PlayerContract.MUSIC_ACTIONS.size, PlayerContract.MUSIC_ACTIONS.toSet().size)
    }
}
