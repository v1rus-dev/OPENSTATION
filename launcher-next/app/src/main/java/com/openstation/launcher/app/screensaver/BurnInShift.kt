package com.openstation.launcher.app.screensaver

/**
 * Защита от выгорания (AC-112): блок часов раз в 60 с смещается на ±24 fpx. Порядок обхода фиксирован
 * (без случайности — проверяемо тестом): каждое положение отличается от предыдущего, нулевое смещение — в начале.
 */
object BurnInShift {
    const val PERIOD_MS = 60_000L
    const val AMPLITUDE_FPX = 24

    private val steps = listOf(
        0 to 0, 24 to -24, -24 to 24, 24 to 24, -24 to -24, 0 to 24, -24 to 0, 24 to 0, 0 to -24,
    )

    /** Смещение (dx, dy) в fpx для минуты [index] с начала показа. */
    fun offset(index: Long): Pair<Int, Int> = steps[Math.floorMod(index, steps.size.toLong()).toInt()]

    fun indexAt(elapsedMs: Long): Long = elapsedMs / PERIOD_MS
}
