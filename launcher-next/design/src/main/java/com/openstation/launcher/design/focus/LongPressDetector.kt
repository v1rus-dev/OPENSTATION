package com.openstation.launcher.design.focus

/** Планировщик отложенного действия; в тестах — фейковые часы, в приложении — корутинная реализация. */
interface LongPressScheduler {
    /** Запланировать [action] через [delayMs]; возвращает функцию отмены. */
    fun schedule(delayMs: Long, action: () -> Unit): () -> Unit
}

/**
 * Длинное OK (AC-109): срабатывает по таймеру [thresholdMs] от первого нажатия (не по отпусканию); автоповтор
 * клавиши игнорируется. Короткое нажатие — по отпусканию до срабатывания таймера. После длинного отпускание
 * ничего не вызывает. Не потокобезопасен: все вызовы с главного потока.
 */
class LongPressDetector(
    private val scheduler: LongPressScheduler,
    private val onShortPress: () -> Unit,
    private val onLongPress: (() -> Unit)?,
    private val onLongArmedChanged: (Boolean) -> Unit = {},
    private val thresholdMs: Long = DEFAULT_THRESHOLD_MS,
) {
    private enum class State { IDLE, PRESSED, LONG }

    private var state = State.IDLE
    private var cancelTimer: (() -> Unit)? = null

    /** `true` с момента срабатывания длинного нажатия до отпускания (элемент увеличивается до 1,08). */
    val isLong: Boolean get() = state == State.LONG

    fun onKeyDown(isRepeat: Boolean) {
        if (isRepeat || state != State.IDLE) return
        state = State.PRESSED
        if (onLongPress != null) {
            cancelTimer = scheduler.schedule(thresholdMs) {
                if (state == State.PRESSED) {
                    state = State.LONG
                    cancelTimer = null
                    onLongArmedChanged(true)
                    onLongPress.invoke()
                }
            }
        }
    }

    fun onKeyUp() {
        val was = state
        reset()
        if (was == State.PRESSED) onShortPress()
    }

    /** Потеря фокуса или ухода элемента: ни короткого, ни длинного нажатия не будет. */
    fun cancel() = reset()

    private fun reset() {
        val wasLong = state == State.LONG
        cancelTimer?.invoke()
        cancelTimer = null
        state = State.IDLE
        if (wasLong) onLongArmedChanged(false)
    }

    companion object {
        const val DEFAULT_THRESHOLD_MS = 460L
    }
}
