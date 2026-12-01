package com.openstation.launcher.app.home

import android.util.Log

/** Команды плееру из карточки «Сейчас играет». До L3 (плеер) — заглушка. */
interface PlayerCommands {
    fun previous()
    fun playPause()
    fun next()
    fun like()
    fun myWave()
}

/** Заглушка L1: команда только пишется в лог (`Log.i` — `Log.d` вырезается R8, AC-102). */
object LoggingPlayerCommands : PlayerCommands {
    private const val TAG = "PlayerCommands"
    private fun log(name: String) { Log.i(TAG, "no-op: $name") }
    override fun previous() = log("previous")
    override fun playPause() = log("playPause")
    override fun next() = log("next")
    override fun like() = log("like")
    override fun myWave() = log("myWave")
}
