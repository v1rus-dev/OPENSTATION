package com.openstation.launcher.daemon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UdpCommandParserTest {
    private val logger = RecordingLogger()
    private val parser = UdpCommandParser(logger)

    private fun parse(json: String) = parser.parse(json.toByteArray())

    /** Команда → ожидаемое событие (минимальная нагрузка, умолчания legacy). Каждая команда парсера — одна строка. */
    private val table: List<Pair<String, UdpEvent>> = listOf(
        """{"cmd":"remote_voice_start"}""" to UdpEvent.RemoteVoiceStart,
        """{"cmd":"remote_voice_stop"}""" to UdpEvent.RemoteVoiceStop,
        """{"cmd":"eq"}""" to UdpEvent.Eq("balanced", 20, null),
        """{"cmd":"eq","preset":"rock","bassBoost":35,"bands":[1,2,3,4,5,6,7,8,9,10,11]}""" to
            UdpEvent.Eq("rock", 35, listOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f)),
        """{"cmd":"eq","bands":[1,2,3]}""" to UdpEvent.Eq("balanced", 20, null),
        """{"cmd":"weather_event"}""" to UdpEvent.WeatherEvent(false, 0, "sunny", "", ""),
        """{"cmd":"weather_event","valid":true,"temp":-5,"condition":"snow","conditionText":"Снег","city":"Москва"}""" to
            UdpEvent.WeatherEvent(true, -5, "snow", "Снег", "Москва"),
        """{"cmd":"launch","package":"org.example.app"}""" to UdpEvent.Launch("org.example.app"),
        """{"cmd":"launch_market"}""" to UdpEvent.LaunchMarket,
        """{"cmd":"cec","action":"wake"}""" to UdpEvent.Cec("wake"),
        """{"cmd":"volume_step"}""" to UdpEvent.VolumeStep(1, 1, false, true),
        """{"cmd":"volume_step","dir":-1,"steps":99,"showUi":true,"showOsd":false}""" to UdpEvent.VolumeStep(-1, 5, true, false),
        """{"cmd":"volume_step","steps":0}""" to UdpEvent.VolumeStep(1, 1, false, true),
        """{"cmd":"volume_set"}""" to UdpEvent.VolumeSet(50, false, true),
        """{"cmd":"volume_set","percent":250}""" to UdpEvent.VolumeSet(100, false, true),
        """{"cmd":"volume_set","percent":-3,"showUi":true}""" to UdpEvent.VolumeSet(0, true, true),
        """{"cmd":"audio_route"}""" to UdpEvent.AudioRoute("auto"),
        """{"cmd":"audio_route","route":"hdmi"}""" to UdpEvent.AudioRoute("hdmi"),
        """{"cmd":"go_home"}""" to UdpEvent.GoHome,
        """{"cmd":"find_remote"}""" to UdpEvent.FindRemote,
        """{"cmd":"pair_remote"}""" to UdpEvent.PairRemote(true),
        """{"cmd":"pair_remote","force":false}""" to UdpEvent.PairRemote(false),
        """{"cmd":"forget_remote"}""" to UdpEvent.ForgetRemote,
        """{"cmd":"setup_remote"}""" to UdpEvent.SetupRemote,
        """{"cmd":"refresh_apps"}""" to UdpEvent.RefreshApps,
        """{"cmd":"bluetooth"}""" to UdpEvent.Bluetooth("discoverable", 300),
        """{"cmd":"bluetooth","action":"off","duration":60}""" to UdpEvent.Bluetooth("off", 60),
        """{"cmd":"launch_youtube","query":"cats","play":true}""" to UdpEvent.LaunchYoutube("cats", true),
        """{"cmd":"launch_youtube"}""" to UdpEvent.LaunchYoutube("", false),
        """{"cmd":"launch_music"}""" to UdpEvent.LaunchMusic("", false),
        """{"cmd":"launch_music","tab":"auth","openLogin":true}""" to UdpEvent.LaunchMusic("auth", true),
        """{"cmd":"play_my_wave"}""" to UdpEvent.PlayMyWave("any", "", false),
        """{"cmd":"play_my_wave","mood":"calm","seed":"user:x","openUi":true}""" to UdpEvent.PlayMyWave("calm", "user:x", true),
        """{"cmd":"play_query","query":"jazz","openUi":true}""" to UdpEvent.PlayQuery("jazz", true),
        """{"cmd":"play_query"}""" to UdpEvent.PlayQuery("", false),
        """{"cmd":"music_oauth","token":"  tok  ","autoPlay":true}""" to UdpEvent.MusicOauth("tok", true),
        """{"cmd":"music_duck","duck":true}""" to UdpEvent.MusicDuck(true),
        """{"cmd":"music_duck"}""" to UdpEvent.MusicDuck(false),
        """{"cmd":"music_action","action":"NEXT"}""" to UdpEvent.MusicAction("NEXT", null),
        """{"cmd":"music_action","action":"SEEK_BY","seconds":-30}""" to UdpEvent.MusicAction("SEEK_BY", -30),
        """{"cmd":"assistant_event"}""" to UdpEvent.AssistantEvent("idle", "", "", "", ""),
        """{"cmd":"assistant_event","state":"speaking","liveUser":"a","liveModel":"b","lastModel":"c","lastError":"d"}""" to
            UdpEvent.AssistantEvent("speaking", "a", "b", "c", "d"),
        """{"cmd":"voice_level","state":"listening","ttsRms":0.5,"micRms":0.25}""" to UdpEvent.VoiceLevel("listening", 0.5f, 0.25f),
        """{"cmd":"voice_level"}""" to UdpEvent.VoiceLevel("", 0f, 0f),
    )

    @Test fun everyCommandInTable() {
        for ((json, expected) in table) assertEquals(json, expected, parse(json))
    }

    @Test fun dspKeepsPayload() {
        val e = parse("""{"cmd":"dsp","enabled":true}""") as UdpEvent.Dsp
        assertTrue(e.payload.getBoolean("enabled"))
    }

    @Test fun everyCommandIsCoveredByTable() {
        val commands = listOf(
            "remote_voice_start", "remote_voice_stop", "eq", "dsp", "weather_event", "launch", "launch_market", "cec",
            "volume_step", "volume_set", "audio_route", "go_home", "find_remote", "pair_remote", "forget_remote",
            "setup_remote", "refresh_apps", "bluetooth", "launch_youtube", "launch_music", "play_my_wave", "play_query",
            "music_oauth", "music_duck", "music_action", "assistant_event", "voice_level",
        )
        val covered = table.map { Regex(""""cmd":"(\w+)"""").find(it.first)!!.groupValues[1] }.toSet() + "dsp"
        assertEquals(commands.toSet(), covered)
    }

    @Test fun removedAndUnknownCommandsGiveNull() {
        for (cmd in listOf("style_sync", "startup_show", "nope", "")) {
            assertNull(cmd, parse("""{"cmd":"$cmd"}"""))
        }
        assertNull(parse("{}"))
    }

    @Test fun malformedPayloadsGiveNull() {
        assertNull(parse("""{"cmd":"launch"}"""))
        assertNull(parse("""{"cmd":"launch","package":""}"""))
        assertNull(parse("""{"cmd":"music_oauth","token":"   "}"""))
        assertNull(parse("""{"cmd":"music_action"}"""))
        assertNull(parse("""{"cmd":"music_action","action":"SEEK_BY","seconds":0}"""))
        assertNull(parse("""{"cmd":"music_action","action":"SEEK_BY","seconds":601}"""))
        assertNull(parse("""{"cmd":"music_action","action":"SEEK_BY","seconds":-601}"""))
    }

    @Test fun notJsonGivesNullAndLog() {
        assertNull(parse("not json at all"))
        assertNull(parse("[1,2]"))
        assertNull(parser.parse(byteArrayOf(0xFF.toByte(), 0x00, 0x7B)))
        assertTrue(logger.lines.size >= 3)
    }

    @Test fun oversizePacketGivesNull() {
        val head = """{"cmd":"go_home","pad":""""
        val bytes = (head + "a".repeat(DaemonEndpoints.MAX_UDP_COMMAND_BYTES) + "\"}").toByteArray()
        assertTrue(bytes.size > DaemonEndpoints.MAX_UDP_COMMAND_BYTES)
        assertNull(parser.parse(bytes))
        // Ровно на пределе — ещё принимается.
        val ok = (head + "a".repeat(DaemonEndpoints.MAX_UDP_COMMAND_BYTES - head.length - 2) + "\"}").toByteArray()
        assertEquals(DaemonEndpoints.MAX_UDP_COMMAND_BYTES, ok.size)
        assertEquals(UdpEvent.GoHome, parser.parse(ok))
    }

    @Test fun lengthParameterLimitsParsedRange() {
        val buf = """{"cmd":"go_home"}garbage""".toByteArray()
        assertEquals(UdpEvent.GoHome, parser.parse(buf, """{"cmd":"go_home"}""".length))
    }

    @Test fun logNeverContainsPayload() {
        parse("""{"cmd":"music_oauth","token":"SECRETTOKEN"}""")
        parse("""{"cmd":"unknown_SECRETCMD","token":"SECRETTOKEN"}""")
        parse("SECRETTOKEN not json")
        val all = logger.lines.joinToString("\n")
        assertFalse(all, all.contains("SECRET"))
        assertTrue(logger.lines.isNotEmpty())
        assertNotNull(all)
    }

    @Test fun oauthEventToStringMasksToken() {
        val e = parse("""{"cmd":"music_oauth","token":"SECRETTOKEN"}""")!!
        assertFalse(e.toString().contains("SECRET"))
    }

    @Test fun deeplyNestedJsonGivesNullWithoutStackOverflow() {
        val deep = "[".repeat(30_000)
        assertNull(parser.parse("""{"cmd":"go_home","x":$deep}""".toByteArray()))
    }
}
