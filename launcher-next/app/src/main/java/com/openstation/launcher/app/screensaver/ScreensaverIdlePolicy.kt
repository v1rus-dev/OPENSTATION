package com.openstation.launcher.app.screensaver

/**
 * Что сейчас происходит в лаунчере (AC-112). Любой из флагов, кроме [musicPlaying], запрещает запуск заставки;
 * [assistantActive] и [alarmRinging] дополнительно закрывают уже показанную.
 */
data class SaverBlockers(
    val dialogOrMenuOpen: Boolean = false,
    val wizardActive: Boolean = false,
    val updateInstalling: Boolean = false,
    val textInputActive: Boolean = false,
    val assistantActive: Boolean = false,
    val alarmRinging: Boolean = false,
    /** Музыка запуску не мешает (AC-112) — поле есть, чтобы это было видно и проверялось тестом. */
    val musicPlaying: Boolean = false,
)

object ScreensaverIdlePolicy {
    /** Время простоя до заставки; `null` — «Выключена» или недопустимое значение. */
    fun delayMillis(minutes: Int, options: List<Int>): Long? =
        if (minutes > 0 && minutes in options) minutes * 60_000L else null

    fun canStart(b: SaverBlockers): Boolean =
        !(b.dialogOrMenuOpen || b.wizardActive || b.updateInstalling || b.textInputActive || b.assistantActive || b.alarmRinging)

    /** Событие ассистента или звонок будильника закрывают показанную заставку. */
    fun mustClose(b: SaverBlockers): Boolean = b.assistantActive || b.alarmRinging
}
