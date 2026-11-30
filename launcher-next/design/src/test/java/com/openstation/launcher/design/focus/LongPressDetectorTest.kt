package com.openstation.launcher.design.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Фейковые часы: задачи срабатывают только при [advance]. */
private class FakeScheduler : LongPressScheduler {
    private class Task(val at: Long, val action: () -> Unit) { var cancelled = false }
    private val tasks = mutableListOf<Task>()
    var now = 0L
        private set

    override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
        val t = Task(now + delayMs, action)
        tasks += t
        return { t.cancelled = true }
    }

    fun advance(ms: Long) {
        now += ms
        tasks.filter { !it.cancelled && it.at <= now }.also { tasks.removeAll(it) }.forEach { it.action() }
    }
}

class LongPressDetectorTest {
    private val clock = FakeScheduler()
    private var short = 0
    private var long = 0
    private val armed = mutableListOf<Boolean>()

    private fun detector(withLong: Boolean = true) = LongPressDetector(
        scheduler = clock,
        onShortPress = { short++ },
        onLongPress = if (withLong) ({ long++ }) else null,
        onLongArmedChanged = { armed += it },
    )

    @Test fun shortPressFiresOnReleaseBeforeThreshold() {
        val d = detector()
        d.onKeyDown(false); clock.advance(459); d.onKeyUp()
        assertEquals(1, short); assertEquals(0, long)
    }

    @Test fun longPressFiresAtExactly460msNotOnRelease() {
        val d = detector()
        d.onKeyDown(false)
        clock.advance(459); assertEquals(0, long)
        clock.advance(1); assertEquals(1, long)
        assertTrue(d.isLong)
        d.onKeyUp()
        assertEquals(0, short); assertEquals(1, long)
        assertEquals(listOf(true, false), armed)
    }

    @Test fun autoRepeatIsIgnored() {
        val d = detector()
        d.onKeyDown(false)
        repeat(10) { clock.advance(30); d.onKeyDown(true) }
        assertEquals(0, long)
        clock.advance(200)
        assertEquals(1, long)
        d.onKeyDown(true); d.onKeyDown(true); d.onKeyUp()
        assertEquals(1, long); assertEquals(0, short)
    }

    @Test fun longFiresOnlyOncePerPress() {
        val d = detector()
        d.onKeyDown(false); clock.advance(5000)
        assertEquals(1, long)
    }

    @Test fun cancelOnFocusLossProducesNothing() {
        val d = detector()
        d.onKeyDown(false); clock.advance(100); d.cancel(); clock.advance(1000)
        assertEquals(0, short); assertEquals(0, long)
        assertFalse(d.isLong)
    }

    @Test fun cancelAfterLongResetsArmedState() {
        val d = detector()
        d.onKeyDown(false); clock.advance(500); d.cancel()
        assertEquals(listOf(true, false), armed)
        d.onKeyUp()
        assertEquals(0, short)
    }

    @Test fun withoutLongHandlerPressIsShortEvenWhenHeldLong() {
        val d = detector(withLong = false)
        d.onKeyDown(false); clock.advance(2000); d.onKeyUp()
        assertEquals(1, short); assertEquals(0, long)
        assertTrue(armed.isEmpty())
    }

    @Test fun secondPressAfterReleaseWorks() {
        val d = detector()
        d.onKeyDown(false); clock.advance(500); d.onKeyUp()
        d.onKeyDown(false); clock.advance(100); d.onKeyUp()
        assertEquals(1, long); assertEquals(1, short)
    }

    @Test fun keyUpWithoutDownIsIgnored() {
        val d = detector()
        d.onKeyUp()
        assertEquals(0, short)
    }
}
