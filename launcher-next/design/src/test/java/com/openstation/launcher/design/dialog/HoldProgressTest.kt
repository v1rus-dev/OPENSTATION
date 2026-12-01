package com.openstation.launcher.design.dialog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-145 (D-05, D-06): прогресс удержания 1,5 с, сброс отпусканием, автоповтор не считается. */
class HoldProgressTest {
    private val hp = HoldProgress()

    @Test fun progressGrowsLinearlyAndCompletesOnce() {
        assertTrue(hp.onKeyDown(isRepeat = false, nowMs = 1_000))
        assertEquals(0f, hp.fraction(1_000), 0f)
        assertEquals(0.5f, hp.fraction(1_750), 0.001f)
        assertFalse(hp.pollCompleted(2_499))
        assertTrue(hp.pollCompleted(2_500))
        assertEquals(1f, hp.fraction(9_000), 0f)
        assertFalse("второй раз за то же удержание — нет", hp.pollCompleted(2_600))
    }

    @Test fun releaseResetsProgress() {
        hp.onKeyDown(false, 0)
        assertEquals(0.4f, hp.fraction(600), 0.001f)
        hp.onKeyUp()
        assertEquals(0f, hp.fraction(700), 0f)
        assertFalse(hp.isHolding)
        assertFalse(hp.pollCompleted(5_000))
    }

    @Test fun newPressAfterReleaseStartsFromZero() {
        hp.onKeyDown(false, 0); hp.onKeyUp()
        assertTrue(hp.onKeyDown(false, 10_000))
        assertEquals(0f, hp.fraction(10_000), 0f)
        assertTrue(hp.pollCompleted(11_500))
    }

    @Test fun autoRepeatNeitherStartsNorExtends() {
        assertFalse("автоповтор без нажатия не начинает удержание", hp.onKeyDown(isRepeat = true, nowMs = 0))
        assertFalse(hp.isHolding)
        hp.onKeyDown(false, 100)
        assertFalse("автоповтор не перезапускает отсчёт", hp.onKeyDown(isRepeat = true, nowMs = 900))
        assertFalse("повторное нажатие без отпускания тоже", hp.onKeyDown(isRepeat = false, nowMs = 1_000))
        assertTrue(hp.pollCompleted(1_600))
    }

    @Test fun cancelEqualsRelease() {
        hp.onKeyDown(false, 0); hp.cancel()
        assertEquals(0f, hp.fraction(1_000), 0f)
    }

    @Test fun idleHasZeroProgress() {
        assertEquals(0f, hp.fraction(123), 0f)
        assertFalse(hp.pollCompleted(123))
    }
}
