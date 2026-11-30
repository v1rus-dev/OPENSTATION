package com.openstation.launcher.app.nav

/**
 * Экраны лаунчера. [tag] — `testTag` корня экрана (его проверяет `walk.py` по `uiautomator dump`),
 * [initialFocusKey] — ключ элемента с начальным фокусом (AC-109: у каждого экрана он задан).
 */
enum class Screen(val tag: String, val initialFocusKey: String) {
    HOME("screen-home", "tile.music"),
    APPS("screen-apps", "back"),
    MUSIC("screen-music", "back"),
    TIMERS("screen-timers", "back"),
    SETTINGS("screen-settings", "back"),
    YANDEX_MUSIC("screen-yandex-music", "back"),
    REMOTE_SETUP("screen-remote-setup", "back"),
}
