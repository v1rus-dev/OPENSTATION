package com.openstation.launcher.daemon

import org.json.JSONObject

/** Состояние связи со станцией и последний разобранный `/api/status`. */
sealed interface StationState {
    /** Начальное состояние до первого ответа. */
    data object Connecting : StationState

    /** Потеря связи или ошибка; [error] — последняя причина (`null` — не было). Повтор каждые 5 с. */
    data class Disconnected(val error: DaemonError? = null) : StationState

    data class Connected(val status: StationStatus) : StationState
}

/**
 * Подмножество `/api/status`, нужное экранам L0–L1 (поля и умолчания — из опроса `MainActivity.pollDaemonStatus`
 * в `launcher/`, заморозка `d82751706b`). Контракт `daemon-contract.md` перечисляет `/api/status` как «прошивка, config, audio, assistant, music, ota, timers/alarms, miscRepair»; поля music/ota/timers/alarms/miscRepair добавляются вместе с экранами, которым они нужны (L2+).
 */
data class StationStatus(
    val firmwareVersion: String = "",
    val assistant: AssistantStatus = AssistantStatus(),
    val micMuted: Boolean = false,
    val volumePercent: Int? = null,
    val outputRoute: String = "",
    val eqPreset: String = "",
    val ledRingMode: String = "",
    val postOtaWizardPending: Boolean = false,
    val postOtaWizardVersion: String = "",
    val postOtaChangelog: String = "",
) {
    companion object {
        fun fromJson(root: JSONObject): StationStatus {
            val cfg = root.optJSONObject("config")
            val audio = root.optJSONObject("audio")
            val audioCfg = cfg?.optJSONObject("audio")
            val ast = root.optJSONObject("assistant")
            return StationStatus(
                firmwareVersion = root.optString("firmwareVersion", "").trim(),
                assistant = AssistantStatus(
                    state = ast?.optString("state", "idle")?.ifBlank { "idle" } ?: "idle",
                    liveUserText = ast?.optString("liveUserText", "") ?: "",
                    liveModelText = ast?.optString("liveModelText", "") ?: "",
                    lastModelText = ast?.optString("lastModelText", "") ?: "",
                    lastError = ast?.optString("lastError", "") ?: "",
                ),
                micMuted = audioCfg?.optBoolean("micMuted", false) ?: false,
                volumePercent = audio?.takeIf { it.has("volumePercent") }?.optInt("volumePercent"),
                outputRoute = audioCfg?.optString("outputRoute", "") ?: "",
                eqPreset = audioCfg?.optString("eqPreset", "") ?: "",
                ledRingMode = cfg?.optJSONObject("ledRing")?.optString("mode", "") ?: "",
                postOtaWizardPending = root.optBoolean("postOtaWizardPending", false),
                postOtaWizardVersion = root.optString("postOtaWizardVersion", "").trim(),
                postOtaChangelog = root.optString("postOtaChangelog", "").trim(),
            )
        }
    }
}

data class AssistantStatus(
    val state: String = "idle",
    val liveUserText: String = "",
    val liveModelText: String = "",
    val lastModelText: String = "",
    val lastError: String = "",
)
