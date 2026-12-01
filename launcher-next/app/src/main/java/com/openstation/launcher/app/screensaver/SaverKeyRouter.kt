package com.openstation.launcher.app.screensaver

/**
 * Маршрутизация клавиш на уровне Activity (`dispatchKeyEvent`): работает при любом состоянии фокуса Compose и не
 * двигает его, поэтому после выхода из заставки фокус остаётся там, где был (AC-112).
 * [handle] возвращает `true`, если клавиша поглощена и дальше не передаётся.
 */
class SaverKeyRouter(private val controller: ScreensaverController) {
    // Клавиши, закрывшие заставку: их повторы и отпускание не должны дойти до экрана под ней.
    private val closedBy = HashSet<Int>()

    fun handle(keyCode: Int, isDown: Boolean): Boolean {
        if (controller.state.value is SaverState.Hidden) {
            if (keyCode in closedBy) {
                if (!isDown) closedBy.remove(keyCode)
                return true
            }
            if (isDown) controller.onUserActivity()
            return false
        }
        return when (ScreensaverKeyPolicy.actionFor(keyCode)) {
            SaverKeyAction.PassThrough -> false
            SaverKeyAction.Previous -> { if (isDown) controller.step(-1); true }
            SaverKeyAction.Next -> { if (isDown) controller.step(1); true }
            SaverKeyAction.Close -> {
                if (isDown) { closedBy += keyCode; controller.close() }
                true
            }
        }
    }
}
