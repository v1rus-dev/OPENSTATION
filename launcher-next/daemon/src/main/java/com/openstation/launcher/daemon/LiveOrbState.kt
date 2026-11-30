package com.openstation.launcher.daemon

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Состояние ассистента, получаемое из UDP (`assistant_event`, `voice_level`) и `/api/status`, для оверлея L3.
 * Адаптация `LiveOrbState` из `launcher/` (`AliceOrbView.kt`, заморозка `d82751706b`): без стилей часов/визуализатора,
 * спектра, погоды и `Handler`/слушателей — вместо них неизменяемый [Snapshot] в [StateFlow]; без
 * `AssistantDisplayPolicy` (выбор текста — забота экрана). Логика обновлений и отметок времени — прежняя.
 *
 * @param clock монотонные миллисекунды (в приложении — `SystemClock::elapsedRealtime`).
 */
class LiveOrbState(private val clock: () -> Long) {

    data class Snapshot(
        val assistantState: String = "idle",
        val liveUserText: String = "",
        val liveModelText: String = "",
        val lastModelText: String = "",
        val lastError: String = "",
        val lastActiveAtMs: Long = 0L,
        val lastReplyAtMs: Long = 0L,
        val ttsRms: Float = 0f,
        val micRms: Float = 0f,
        val assistantName: String = DEFAULT_NAME,
        val assistantVoice: String = DEFAULT_VOICE,
    )

    private val mutable = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = mutable

    fun updateAssistantPersona(name: String?, voice: String?) {
        val cleanName = name?.trim().orEmpty()
        val cleanVoice = voice?.trim().orEmpty()
        mutable.update { cur ->
            cur.copy(
                assistantName = cleanName.ifEmpty { cur.assistantName },
                assistantVoice = cleanVoice.ifEmpty { cur.assistantVoice },
            )
        }
    }

    fun updateAssistantEvent(event: UdpEvent.AssistantEvent) = updateAssistantEvent(
        event.state, event.liveUser, event.liveModel, event.lastModel, event.lastError,
    )

    fun updateAssistantEvent(state: String, liveUser: String, liveModel: String, lastModel: String, error: String) {
        val now = clock()
        mutable.update { cur ->
            val prev = cur.assistantState
            var lastActive = cur.lastActiveAtMs
            var lastReply = cur.lastReplyAtMs
            var lastModelText = cur.lastModelText
            var lastError = cur.lastError
            if (state != "idle" && state != "error") lastActive = now
            if (lastModel.isNotBlank()) {
                if (lastModel != lastModelText && (state != "idle" || prev != "idle")) lastReply = now
                lastModelText = lastModel
            } else if (liveModel.isNotBlank()) {
                if (liveModel != lastModelText) lastReply = now
                lastModelText = liveModel
            } else if (state == "connecting" && prev == "idle") {
                // Новый голосовой ход сбрасывает устаревший текст прошлого разговора.
                lastModelText = ""
                lastError = ""
            }
            if (error.isNotBlank()) {
                if (error != lastError && (state != "idle" || prev != "idle")) lastReply = now
                lastError = error
            }
            var tts = cur.ttsRms
            var mic = cur.micRms
            if (state == "idle") {
                if (prev != "idle" && (lastModelText.isNotBlank() || lastError.isNotBlank())) lastReply = now
                tts = 0f
                mic = 0f
            }
            cur.copy(
                assistantState = state,
                liveUserText = liveUser,
                liveModelText = liveModel,
                lastModelText = lastModelText,
                lastError = lastError,
                lastActiveAtMs = lastActive,
                lastReplyAtMs = lastReply,
                ttsRms = tts,
                micRms = mic,
            )
        }
    }

    fun updateVoiceLevel(event: UdpEvent.VoiceLevel) = updateVoiceLevel(event.state, event.ttsRms, event.micRms)

    fun updateVoiceLevel(state: String, tts: Float, mic: Float) {
        val now = clock()
        mutable.update { cur ->
            var next = cur
            if (state.isNotEmpty()) {
                if (state != cur.assistantState && state == "idle" &&
                    (cur.lastModelText.isNotBlank() || cur.lastError.isNotBlank())
                ) {
                    next = next.copy(lastReplyAtMs = now)
                }
                next = next.copy(assistantState = state)
                if (state != "idle" && state != "error") next = next.copy(lastActiveAtMs = now)
            }
            next.copy(ttsRms = tts.coerceIn(0f, 1f), micRms = mic.coerceIn(0f, 1f))
        }
    }

    companion object {
        // Умолчания имени и голоса ассистента — как в launcher/ (`Алиса`, `Aoede`).
        const val DEFAULT_NAME = "Алиса"
        const val DEFAULT_VOICE = "Aoede"
    }
}
