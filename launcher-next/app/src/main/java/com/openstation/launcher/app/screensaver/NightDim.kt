package com.openstation.launcher.app.screensaver

import java.time.Instant
import java.time.ZoneId

/** Ночное затемнение (AC-112): слой 0,35 с 22:00 до 07:00; не применяется при годе < 2024 (время станции не синхронизировано). */
object NightDim {
    const val ALPHA = 0.35f
    const val START_HOUR = 22
    const val END_HOUR = 7
    const val MIN_YEAR = 2024

    fun alpha(nowMs: Long, zone: ZoneId, enabled: Boolean): Float {
        if (!enabled) return 0f
        val at = Instant.ofEpochMilli(nowMs).atZone(zone)
        if (at.year < MIN_YEAR) return 0f
        val h = at.hour
        return if (h >= START_HOUR || h < END_HOUR) ALPHA else 0f
    }
}
