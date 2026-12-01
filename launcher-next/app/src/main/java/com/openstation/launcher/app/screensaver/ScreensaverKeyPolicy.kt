package com.openstation.launcher.app.screensaver

import android.view.KeyEvent

/** Что делать с клавишей, пока заставка на экране. */
enum class SaverKeyAction {
    /** ← : предыдущие обои; клавиша поглощается. */
    Previous,

    /** → : следующие обои; клавиша поглощается. */
    Next,

    /** Громкость и медиаклавиши: работают как обычно, заставку не закрывают, в приложение не передаются. */
    PassThrough,

    /** Любая другая: закрывает заставку и дальше не передаётся. */
    Close,
}

object ScreensaverKeyPolicy {
    private val passThrough = setOf(
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
    )

    fun actionFor(keyCode: Int): SaverKeyAction = when {
        keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> SaverKeyAction.Previous
        keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> SaverKeyAction.Next
        keyCode in passThrough -> SaverKeyAction.PassThrough
        else -> SaverKeyAction.Close
    }
}
