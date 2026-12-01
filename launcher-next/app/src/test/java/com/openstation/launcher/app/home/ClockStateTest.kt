package com.openstation.launcher.app.home

import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ClockStateTest {
    private val utc = ZoneId.of("UTC")
    // 2026-11-30 21:40:07 UTC, понедельник.
    private val base = 1_796_074_807_000L

    @Test fun formatsTimeAndRussianDate() {
        val c = ClockState({ base }, utc)
        assertEquals("21:40", c.time)
        assertEquals("Понедельник · 30 ноября", c.date)
    }

    @Test fun secondsMode() {
        assertEquals("21:40:07", ClockState({ base }, utc, withSeconds = true).time)
    }

    @Test fun zoneIsApplied() {
        assertEquals("00:40", ClockState({ base }, ZoneId.of("Europe/Moscow"), locale = Locale.forLanguageTag("ru")).time)
    }

    @Test fun refreshUpdatesOnlyWhenChanged() {
        var now = base
        val c = ClockState({ now }, utc)
        now += 20_000 // та же минута
        c.refresh()
        assertEquals("21:40", c.time)
        now += 60_000
        c.refresh()
        assertEquals("21:41", c.time)
    }

    @Test fun midnightChangesDate() {
        var now = 1_796_083_140_000L // 2026-11-30 23:59:00
        val c = ClockState({ now }, utc)
        assertEquals("Понедельник · 30 ноября", c.date)
        now += 60_000
        c.refresh()
        assertEquals("00:00", c.time)
        assertEquals("Вторник · 1 декабря", c.date)
    }

    @Test fun runTicksOnMinuteBoundaryInVirtualTime() = runTest {
        val c = ClockState({ base + currentTime }, utc)
        val job = launch { c.run() }
        runCurrent()
        assertEquals("21:40", c.time)
        advanceTimeBy(52_999) // до границы минуты (21:41:00) 53 с
        runCurrent()
        assertEquals("21:40", c.time)
        advanceTimeBy(2)
        runCurrent()
        assertEquals("21:41", c.time)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals("21:42", c.time)
        job.cancel()
    }

    @Test fun runInSecondsModeTicksEverySecond() = runTest {
        val c = ClockState({ base + currentTime }, utc, withSeconds = true)
        val job = launch { c.run() }
        runCurrent()
        assertEquals("21:40:07", c.time)
        advanceTimeBy(1_000); runCurrent()
        assertEquals("21:40:08", c.time)
        advanceTimeBy(3_000); runCurrent()
        assertEquals("21:40:11", c.time)
        job.cancel()
    }
}
