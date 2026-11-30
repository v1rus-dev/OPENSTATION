package com.openstation.launcher.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FrameUnitTest {
    @Test fun frameWidthEqualsWindowWidthAt1280dp() {
        val u = FrameUnit.forWindowWidthDp(1280f)
        assertEquals(1280f, u.dp(1920f).value, 0.001f)
    }

    @Test fun frameWidthEqualsWindowWidthAt960dp() {
        val u = FrameUnit.forWindowWidthDp(960f)
        assertEquals(960f, u.dp(1920f).value, 0.001f)
        assertEquals(960f, u.sp(1920f).value, 0.001f)
    }

    @Test fun halfFrameIsHalfWindow() {
        assertEquals(480f, FrameUnit.forWindowWidthDp(960f).dp(960f).value, 0.001f)
    }

    @Test fun nonPositiveUnitIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { FrameUnit(0f) }
    }
}
