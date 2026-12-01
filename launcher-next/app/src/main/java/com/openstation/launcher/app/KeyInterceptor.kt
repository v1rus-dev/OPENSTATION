package com.openstation.launcher.app

import android.app.Activity
import android.view.KeyEvent
import android.view.Window

/**
 * Перехват клавиш до Compose через `Window.Callback`: `ComponentActivity.dispatchKeyEvent` — закрытый API (lint
 * RestrictedApi), а `onKeyDown` вызывается только для не обработанных клавиш. [handler] вернул `true` — событие поглощено.
 */
fun Activity.installKeyInterceptor(handler: (KeyEvent) -> Boolean) {
    val original = window.callback
    window.callback = object : Window.Callback by original {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean = handler(event) || original.dispatchKeyEvent(event)
    }
}
