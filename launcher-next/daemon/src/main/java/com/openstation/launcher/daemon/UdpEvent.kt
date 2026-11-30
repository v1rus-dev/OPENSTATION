package com.openstation.launcher.daemon

import org.json.JSONObject

/**
 * Команды демона по UDP (порт [DaemonEndpoints.UDP_COMMAND_PORT]) после разбора и приведения значений к допустимым
 * диапазонам. Набор — команды `StationAudioService.handleUdpJson` в `launcher/` (заморозка `d82751706b`), кроме
 * убранных спецификацией `style_sync` и `startup_show`: они разбираются как неизвестные.
 */
sealed interface UdpEvent {
    data object RemoteVoiceStart : UdpEvent
    data object RemoteVoiceStop : UdpEvent

    /** [bands] — ровно 10 значений либо `null`. */
    data class Eq(val preset: String, val bassBoost: Int, val bands: List<Float>?) : UdpEvent

    /** Полезная нагрузка DSP передаётся `:player` как есть. */
    data class Dsp(val payload: JSONObject) : UdpEvent

    data class WeatherEvent(
        val valid: Boolean,
        val temp: Int,
        val condition: String,
        val conditionText: String,
        val city: String,
    ) : UdpEvent

    data class Launch(val packageName: String) : UdpEvent
    data object LaunchMarket : UdpEvent
    data class Cec(val action: String) : UdpEvent

    /** [steps] 1..5; [dir] ≥ 0 — громче. */
    data class VolumeStep(val dir: Int, val steps: Int, val showUi: Boolean, val showOsd: Boolean) : UdpEvent

    /** [percent] 0..100. */
    data class VolumeSet(val percent: Int, val showUi: Boolean, val showOsd: Boolean) : UdpEvent
    data class AudioRoute(val route: String) : UdpEvent
    data object GoHome : UdpEvent
    data object FindRemote : UdpEvent
    data class PairRemote(val force: Boolean) : UdpEvent
    data object ForgetRemote : UdpEvent
    data object SetupRemote : UdpEvent
    data object RefreshApps : UdpEvent
    data class Bluetooth(val action: String, val durationSec: Int) : UdpEvent

    /** [query] обрезан до 240 символов. */
    data class LaunchYoutube(val query: String, val play: Boolean) : UdpEvent
    data class LaunchMusic(val tab: String, val openLogin: Boolean) : UdpEvent
    data class PlayMyWave(val mood: String, val seed: String, val openUi: Boolean) : UdpEvent
    data class PlayQuery(val query: String, val openUi: Boolean) : UdpEvent

    /** Токен в [toString] маскируется, чтобы не попасть в лог. */
    data class MusicOauth(val token: String, val autoPlay: Boolean) : UdpEvent {
        override fun toString() = "MusicOauth(token=***, autoPlay=$autoPlay)"
    }
    data class MusicDuck(val duck: Boolean) : UdpEvent

    /** `SEEK_BY` — [seconds] ≠ 0 в −600..600, иначе [seconds] = `null`. */
    data class MusicAction(val action: String, val seconds: Int?) : UdpEvent
    data class AssistantEvent(
        val state: String,
        val liveUser: String,
        val liveModel: String,
        val lastModel: String,
        val lastError: String,
    ) : UdpEvent

    data class VoiceLevel(val state: String, val ttsRms: Float, val micRms: Float) : UdpEvent
}
