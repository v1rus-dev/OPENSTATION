package com.openstation.launcher.design

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-107: токены совпадают с extraction §1 / Open Design; минимум кегля 24 fpx. */
class TokensTest {
    private val c = PaperSignalColors

    @Test fun coreColors() {
        assertEquals(Color(0xFF0B0A09), c.background)
        assertEquals(Color(0xFFF1EEE8), c.text)
        assertEquals(Color(0xFFA8A29A), c.textSecondary)
        assertEquals(Color(0xFF1A1816), c.card)
        assertEquals(Color(0xFF2A2723), c.button)
        assertEquals(Color(0xFF3A3631), c.track)
        assertEquals(Color(0xFFFF5A36), c.accent)
        assertEquals(Color(0xFF161616), c.onAccent)
        assertEquals(Color(0xFFFF8A75), c.error)
    }

    @Test fun marginsAndRadii() {
        assertEquals(54f, Tokens.MarginY)
        assertEquals(96f, Tokens.MarginX)
        assertEquals(28f, Tokens.RadiusCard)
        assertEquals(44f, Tokens.RadiusPanel)
    }

    @Test fun focusTokens() {
        assertEquals(3f, Tokens.FocusStroke)
        assertEquals(5f, Tokens.FocusOffset)
        assertEquals(1.04f, Tokens.FocusScale)
        assertEquals(1.08f, Tokens.LongPressScale)
    }

    @Test fun typeScaleAndStylesAreAtLeast24Fpx() {
        assertTrue(Tokens.TypeScale.all { it >= Tokens.MinFontSize })
        val unit = FrameUnit.forWindowWidthDp(960f)
        val typo = PaperTypography(unit, true)
        // 24 fpx при окне 960 dp = 12 dp: сравниваем в fpx через единицу.
        typo.allTextStyles.forEach { assertTrue(it.fontSize.value / unit.dpPerFpx >= 24f - 0.001f) }
    }

    @Test fun controlsAreNotLargerThanMockup() {
        assertTrue(Tokens.PillHeight <= 80f)
        assertTrue(Tokens.CircleButton <= 80f)
    }
}
