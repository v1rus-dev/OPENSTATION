package com.openstation.launcher.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class PaperSignalThemeTest {
    @get:Rule val rule = createComposeRule()

    private fun measuredFrame(content: @Composable () -> Unit): Pair<Float, Float> {
        var frameDp = 0f
        var windowDp = 0f
        rule.setContent {
            PaperSignalTheme {
                frameDp = 1920.fpx.value
                windowDp = LocalWindowInfo.current.containerSize.width / LocalDensity.current.density
                content()
            }
        }
        rule.waitForIdle()
        return frameDp to windowDp
    }

    @Test @Config(qualifiers = "w1280dp-h720dp-mdpi")
    fun frameEqualsWindowAt1280dp() {
        val (frame, window) = measuredFrame {}
        assertEquals(window, frame, 1f)
    }

    @Test @Config(qualifiers = "w960dp-h540dp-xhdpi")
    fun frameEqualsWindowAt960dp() {
        val (frame, window) = measuredFrame {}
        assertEquals(window, frame, 1f)
    }

    @Test fun themeProvidesColorsAndDotoNumeralsByDefault() {
        var typo: PaperTypography? = null
        rule.setContent { PaperSignalTheme { typo = PaperSignalTheme.typography; assertSame(PaperSignalColors, PaperSignalTheme.colors) } }
        rule.waitForIdle()
        assertSame(PaperFonts.doto, typo!!.clock.fontFamily)
    }

    @Test fun toggleOffSwitchesNumeralsToManrope() {
        var typo: PaperTypography? = null
        rule.setContent { PaperSignalTheme(signalNumerals = false) { typo = PaperSignalTheme.typography } }
        rule.waitForIdle()
        assertSame(PaperFonts.manrope, typo!!.clock.fontFamily)
    }
}
