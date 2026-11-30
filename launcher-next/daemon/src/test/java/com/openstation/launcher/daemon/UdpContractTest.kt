package com.openstation.launcher.daemon

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Таблица UDP-команд `daemon-contract.md` против [UdpCommandParser]: ни одна команда контракта не пропущена. */
class UdpContractTest {
    private val parser = UdpCommandParser(RecordingLogger())

    /** Минимальные пакеты команд, у которых есть обязательные поля. */
    private val required = mapOf(
        "launch" to """{"cmd":"launch","package":"a.b"}""",
        "music_oauth" to """{"cmd":"music_oauth","token":"t"}""",
        "music_action" to """{"cmd":"music_action","action":"NEXT"}""",
    )

    private fun contract(): String? {
        var dir: File? = File(System.getProperty("user.dir") ?: return null).absoluteFile
        while (dir != null) {
            File(dir, "docs/plans/tv-launcher-rewrite/daemon-contract.md").takeIf { it.isFile }?.let { return it.readText() }
            dir = dir.parentFile
        }
        return null
    }

    @Test fun everyContractCommandIsParsedOrRemoved() {
        val text = contract()
        assumeTrue("daemon-contract.md не найден", text != null)
        val section = text!!.substringAfter("## UDP: вход на 127.0.0.1:8086").substringBefore("### UDP: выход")
        // Строка таблицы: | `cmd` | поля | обработка | отправитель | статус |
        val rows = Regex("""^\| `(\w+)` \|(.*)\| ([^|]*) \|$""", RegexOption.MULTILINE).findAll(section).toList()
        assertTrue("в контракте ${rows.size} UDP-команд (ожидается 29)", rows.size == 29)
        for (row in rows) {
            val cmd = row.groupValues[1]
            val status = row.groupValues[3]
            val packet = required[cmd] ?: """{"cmd":"$cmd"}"""
            val event = parser.parse(packet.toByteArray())
            if (status.startsWith("убирается")) assertNull("$cmd убрана спецификацией", event)
            else assertNotNull("$cmd есть в контракте, но не разбирается", event)
        }
        assertEquals(setOf("style_sync", "startup_show"), rows.filter { it.groupValues[3].startsWith("убирается") }.map { it.groupValues[1] }.toSet())
    }
}
