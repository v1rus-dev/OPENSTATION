package com.openstation.launcher.design

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** AC-107: переключатель «Signal · точечные цифры» меняет только шрифт и трекинг цифровых стилей. */
class SignalNumeralsTest {
    private val unit = FrameUnit.forWindowWidthDp(960f)

    @Test fun onUsesDotoWithTabularFigures() {
        val s = PaperTypography(unit, signalNumerals = true).clock
        assertSame(PaperFonts.doto, s.fontFamily)
        assertEquals(FontWeight.ExtraBold, s.fontWeight)
        assertEquals(0.em, s.letterSpacing)
        assertEquals("tnum", s.fontFeatureSettings)
    }

    @Test fun offUsesManropeExtraBoldWithNegativeTracking() {
        val s = PaperTypography(unit, signalNumerals = false).clock
        assertSame(PaperFonts.manrope, s.fontFamily)
        assertEquals(FontWeight.ExtraBold, s.fontWeight)
        assertEquals((-0.02).em, s.letterSpacing)
        assertNull(s.fontFeatureSettings)
    }

    @Test fun togglingKeepsSizeAndLineHeight() {
        for (size in listOf(SignalNumerals.Clock, SignalNumerals.Temperature, SignalNumerals.ValueMedium, SignalNumerals.Code)) {
            val on = PaperTypography(unit, true).numeral(size)
            val off = PaperTypography(unit, false).numeral(size)
            assertEquals(on.fontSize, off.fontSize)
            assertEquals(on.lineHeight, off.lineHeight)
        }
    }

    @Test fun nonNumeralStylesDoNotDependOnToggle() {
        val on = PaperTypography(unit, true)
        val off = PaperTypography(unit, false)
        assertEquals(on.body, off.body)
        assertEquals(on.label, off.label)
    }

    @Test fun clockSizeIs150FramePixels() {
        assertEquals(150f * 0.5f, PaperTypography(unit, true).clock.fontSize.value, 0.001f)
    }
}
