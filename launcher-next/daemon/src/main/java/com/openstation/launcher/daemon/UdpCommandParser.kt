package com.openstation.launcher.daemon

import org.json.JSONObject

/**
 * Разбор UDP-команды демона (JSON с полем `cmd`) в [UdpEvent].
 *
 * Не-JSON, пакет больше [DaemonEndpoints.MAX_UDP_COMMAND_BYTES], неизвестная команда и команда без обязательных
 * полей дают `null` и строку в лог без содержимого пакета (в нём бывают токены).
 * Значения и умолчания — как в `launcher/` (`StationAudioService.handleUdpJson`).
 */
class UdpCommandParser(private val logger: DaemonLogger = DaemonLogger.Android) {

    fun parse(bytes: ByteArray, length: Int = bytes.size): UdpEvent? {
        if (length > DaemonEndpoints.MAX_UDP_COMMAND_BYTES) {
            logger.w("udp: packet too large ($length bytes), dropped")
            return null
        }
        val obj = try {
            JsonGuard.parseObject(String(bytes, 0, length, Charsets.UTF_8))
        } catch (_: Exception) {
            logger.w("udp: not a JSON object, dropped")
            return null
        }
        val event = try {
            parseObject(obj)
        } catch (_: Exception) {
            null
        }
        if (event == null) logger.w("udp: unknown or malformed command, dropped")
        return event
    }

    private fun parseObject(o: JSONObject): UdpEvent? = when (o.optString("cmd")) {
        "remote_voice_start" -> UdpEvent.RemoteVoiceStart
        "remote_voice_stop" -> UdpEvent.RemoteVoiceStop
        "eq" -> {
            val arr = o.optJSONArray("bands")
            // Как в legacy: полосы принимаются, только если их не меньше 10; берутся первые 10.
            val bands = if (arr != null && arr.length() >= 10) List(10) { i -> arr.optDouble(i, 0.0).toFloat() } else null
            UdpEvent.Eq(o.optString("preset", "balanced"), o.optInt("bassBoost", 20), bands)
        }
        "dsp" -> UdpEvent.Dsp(o)
        "weather_event" -> UdpEvent.WeatherEvent(
            valid = o.optBoolean("valid", false),
            temp = o.optInt("temp", 0),
            condition = o.optString("condition", "sunny"),
            conditionText = o.optString("conditionText", ""),
            city = o.optString("city", ""),
        )
        "launch" -> o.optString("package").takeIf { it.isNotEmpty() }?.let { UdpEvent.Launch(it) }
        "launch_market" -> UdpEvent.LaunchMarket
        "cec" -> UdpEvent.Cec(o.optString("action"))
        "volume_step" -> UdpEvent.VolumeStep(
            dir = o.optInt("dir", 1),
            steps = o.optInt("steps", 1).coerceIn(1, 5),
            showUi = o.optBoolean("showUi", false),
            showOsd = o.optBoolean("showOsd", true),
        )
        "volume_set" -> UdpEvent.VolumeSet(
            percent = o.optInt("percent", 50).coerceIn(0, 100),
            showUi = o.optBoolean("showUi", false),
            showOsd = o.optBoolean("showOsd", true),
        )
        "audio_route" -> UdpEvent.AudioRoute(o.optString("route", "auto"))
        "go_home" -> UdpEvent.GoHome
        "find_remote" -> UdpEvent.FindRemote
        "pair_remote" -> UdpEvent.PairRemote(o.optBoolean("force", true))
        "forget_remote" -> UdpEvent.ForgetRemote
        "setup_remote" -> UdpEvent.SetupRemote
        "refresh_apps" -> UdpEvent.RefreshApps
        "bluetooth" -> UdpEvent.Bluetooth(o.optString("action", "discoverable"), o.optInt("duration", 300))
        "launch_youtube" -> UdpEvent.LaunchYoutube(o.optString("query").take(240), o.optBoolean("play", false))
        "launch_music" -> UdpEvent.LaunchMusic(o.optString("tab", ""), o.optBoolean("openLogin", false))
        "play_my_wave" -> UdpEvent.PlayMyWave(o.optString("mood", "any"), o.optString("seed", ""), o.optBoolean("openUi", false))
        "play_query" -> UdpEvent.PlayQuery(o.optString("query", ""), o.optBoolean("openUi", false))
        "music_oauth" -> o.optString("token", "").trim().takeIf { it.isNotEmpty() }
            ?.let { UdpEvent.MusicOauth(it, o.optBoolean("autoPlay", false)) }
        "music_duck" -> UdpEvent.MusicDuck(o.optBoolean("duck", false))
        "music_action" -> {
            val act = o.optString("action", "")
            if (act == "SEEK_BY") {
                val seconds = o.optInt("seconds", 0)
                if (seconds in -600..600 && seconds != 0) UdpEvent.MusicAction(act, seconds) else null
            } else if (act.isNotEmpty()) {
                UdpEvent.MusicAction(act, null)
            } else {
                null
            }
        }
        "assistant_event" -> UdpEvent.AssistantEvent(
            state = o.optString("state", "idle"),
            liveUser = o.optString("liveUser", ""),
            liveModel = o.optString("liveModel", ""),
            lastModel = o.optString("lastModel", ""),
            lastError = o.optString("lastError", ""),
        )
        "voice_level" -> UdpEvent.VoiceLevel(
            state = o.optString("state", ""),
            ttsRms = o.optDouble("ttsRms", 0.0).toFloat(),
            micRms = o.optDouble("micRms", 0.0).toFloat(),
        )
        else -> null
    }
}
