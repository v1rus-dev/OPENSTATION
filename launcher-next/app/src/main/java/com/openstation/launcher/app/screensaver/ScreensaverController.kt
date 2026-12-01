package com.openstation.launcher.app.screensaver

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Автомат заставки (AC-112): отсчёт простоя, запуск, смена обоев, закрытие. Время — только через [delay] и
 * [nowMs] (тесты на виртуальном времени). Работает на одном (главном) потоке.
 *
 * Простой отсчитывается только пока лаунчер на экране ([setForeground]); любая клавиша ([onUserActivity])
 * начинает отсчёт заново. Если к концу срока запуск запрещён ([ScreensaverIdlePolicy.canStart]), срок
 * отсчитывается заново: занятый диалогом пользователь не «простаивает».
 */
class ScreensaverController(
    private val scope: CoroutineScope,
    private val idleMinutes: () -> Int,
    private val blockers: () -> SaverBlockers,
    private val wallpaperCount: () -> Int,
    private val minutesOptions: List<Int>,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<SaverState>(SaverState.Hidden)
    val state: StateFlow<SaverState> = _state

    private var foreground = false
    private var timer: Job? = null

    fun setForeground(value: Boolean) {
        foreground = value
        if (value) rearm() else {
            timer?.cancel()
            _state.value = SaverState.Hidden
        }
    }

    /** Нажатие клавиши вне заставки: начать отсчёт заново. */
    fun onUserActivity() {
        if (_state.value is SaverState.Hidden) rearm()
    }

    /** «Показать сейчас»: без ожидания и без проверки запретов — это явное действие пользователя. */
    fun showNow() {
        timer?.cancel()
        _state.value = SaverState.Showing(0, nowMs())
    }

    fun close() {
        if (_state.value is SaverState.Hidden) return
        _state.value = SaverState.Hidden
        rearm()
    }

    /** Смена обоев на [delta] (±1); при пустом списке — без действия. */
    fun step(delta: Int) {
        val s = _state.value as? SaverState.Showing ?: return
        val n = wallpaperCount()
        if (n <= 0) return
        _state.value = s.copy(index = Math.floorMod(s.index + delta, n))
    }

    /** Состояние запретов изменилось: ассистент или звонок закрывают показанную заставку. */
    fun onBlockersChanged() {
        if (_state.value is SaverState.Showing && ScreensaverIdlePolicy.mustClose(blockers())) close()
    }

    private fun rearm() {
        timer?.cancel()
        if (!foreground) return
        val ms = ScreensaverIdlePolicy.delayMillis(idleMinutes(), minutesOptions) ?: return
        timer = scope.launch {
            delay(ms)
            if (ScreensaverIdlePolicy.canStart(blockers())) {
                _state.value = SaverState.Showing(0, nowMs())
            } else {
                rearm()
            }
        }
    }
}
