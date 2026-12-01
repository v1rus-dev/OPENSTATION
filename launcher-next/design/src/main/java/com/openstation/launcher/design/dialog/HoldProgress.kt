package com.openstation.launcher.design.dialog

/**
 * Чистая логика удержания OK (AC-145): время передаётся снаружи, без часов и Compose — проверяется unit-тестом.
 *
 * Удержание начинается с первого нажатия (`isRepeat = false`), отпускание сбрасывает прогресс, автоповтор клавиши
 * (`repeatCount > 0`) ни начинает, ни продлевает удержание: учитываются только нажатие и отпускание.
 * Не потокобезопасен: вызовы с главного потока.
 */
class HoldProgress(val durationMs: Long = DEFAULT_DURATION_MS) {
    init { require(durationMs > 0) { "длительность удержания должна быть положительной" } }

    private var startMs: Long? = null
    private var completed = false

    /** `true`, пока клавиша удерживается (включая момент после завершения — до отпускания). */
    val isHolding: Boolean get() = startMs != null

    /** Нажатие OK в момент [nowMs]; возвращает `true`, если удержание началось. Автоповтор игнорируется. */
    fun onKeyDown(isRepeat: Boolean, nowMs: Long): Boolean {
        if (isRepeat || startMs != null) return false
        startMs = nowMs
        completed = false
        return true
    }

    /** Отпускание OK: прогресс сбрасывается. */
    fun onKeyUp() = reset()

    /** Потеря фокуса и т. п.: то же, что отпускание. */
    fun cancel() = reset()

    /** Доля удержания 0..1 на момент [nowMs]; вне удержания 0. */
    fun fraction(nowMs: Long): Float {
        val s = startMs ?: return 0f
        return ((nowMs - s).toFloat() / durationMs).coerceIn(0f, 1f)
    }

    /**
     * `true` ровно один раз за удержание — когда набрано [durationMs]. Подтверждение вызывается по этому признаку;
     * повторное удержание без отпускания его не повторяет.
     */
    fun pollCompleted(nowMs: Long): Boolean {
        val s = startMs ?: return false
        if (completed || nowMs - s < durationMs) return false
        completed = true
        return true
    }

    private fun reset() { startMs = null; completed = false }

    companion object {
        const val DEFAULT_DURATION_MS = 1_500L
    }
}
