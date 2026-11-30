package com.openstation.launcher.daemon

import org.json.JSONArray
import org.json.JSONObject

/**
 * Перечни возможностей станции из `/api/capabilities` (голоса, маршруты звука, пресеты эквалайзера, режимы кольца,
 * действия кнопок). Копия данных `StationCapabilities` из `launcher/` (`d82751706b`) без подписей для экрана
 * (`routeLabel`, `eqLabel`, `ringModeLabel`): локализованные подписи — строковые ресурсы `:app`, T-8/L4a — и без
 * синглтона с сетевым вызовом: данные приходят от [DaemonClient.capabilities].
 *
 * @property voices пары (id, подпись «id (жен./муж.)»).
 */
data class StationCapabilities(
    val voices: List<Pair<String, String>> = DEFAULT_VOICES,
    val audioRoutes: List<String> = listOf("auto", "speakers", "headphones", "both", "hdmi"),
    val eqPresets: List<String> = listOf("balanced", "flat", "bass_boost", "vocal", "night", "rock", "electronic"),
    val ringModes: List<String> = listOf("music", "rainbow", "solid", "breathe", "spinner", "off"),
    val inputActions: List<String> = listOf(
        "play_pause", "next", "prev", "assistant", "stop_alarm",
        "mic_mute", "led_cycle", "bt_toggle", "vol_up", "vol_down", "launcher", "none",
    ),
) {
    /** Значения из [cap] поверх текущих; отсутствующие или пустые поля остаются прежними. */
    fun merged(cap: JSONObject): StationCapabilities {
        val voicesArr = cap.optJSONArray("voices")
        val parsedVoices = ArrayList<Pair<String, String>>()
        if (voicesArr != null) {
            for (i in 0 until voicesArr.length()) {
                val o = voicesArr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                if (id.isEmpty()) continue
                val gender = if (o.optString("gender", "") == "male") "муж." else "жен."
                parsedVoices.add(id to "$id ($gender)")
            }
        }
        return copy(
            voices = parsedVoices.ifEmpty { voices },
            audioRoutes = strList(cap.optJSONArray("audioRoutes")).ifEmpty { audioRoutes },
            eqPresets = strList(cap.optJSONArray("eqPresets")).filter { it != "custom" }.ifEmpty { eqPresets },
            ringModes = strList(cap.optJSONArray("ledModes")).filter { it != "voice" }.ifEmpty { ringModes },
            inputActions = strList(cap.optJSONArray("inputActions")).ifEmpty { inputActions },
        )
    }

    companion object {
        val DEFAULT_VOICES: List<Pair<String, String>> = listOf(
            "Aoede" to "Aoede (жен.)",
            "Kore" to "Kore (жен.)",
            "Leda" to "Leda (живой)",
            "Zephyr" to "Zephyr (лёгк.)",
            "Puck" to "Puck (муж.)",
            "Charon" to "Charon (глуб.)",
            "Fenrir" to "Fenrir (энерг.)",
            "Orus" to "Orus (ровн.)",
        )

        private fun strList(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty() && s !in out) out.add(s)
            }
            return out
        }
    }
}
