package com.openstation.launcher.daemon

/**
 * Кнопка ассистента (`VoiceAssistActivity`, ASSIST/VOICE_COMMAND): запуск ассистента демона, а если он недоступен
 * (ответ не 2xx, нет связи) — триггер Wyoming. Порядок и тела — как в `launcher/` (`VoiceAssistActivity`).
 */
class AssistButtonAction(private val client: DaemonClient) {
    /** `true`, если запрос принял ассистент; `false` — запрос ушёл на Wyoming (результат Wyoming не важен). */
    suspend fun run(): Boolean {
        if (client.assistantTrigger(REASON) is DaemonResult.Ok) return true
        client.wyomingTrigger()
        return false
    }

    companion object {
        const val REASON = "assist_button"
    }
}
