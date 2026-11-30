package com.openstation.launcher.design

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-113: контраст каждой пары текст/фон из токенов `:design` не ниже 4,5:1. */
class ContrastTest {
    private val c = PaperSignalColors

    private fun lin(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    private fun luminance(x: Color) = 0.2126 * lin(x.red) + 0.7152 * lin(x.green) + 0.0722 * lin(x.blue)
    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = luminance(a).let { la -> luminance(b).let { lb -> if (la >= lb) la to lb else lb to la } }
        return (hi + 0.05) / (lo + 0.05)
    }

    /** Пары, на которых текст реально показывается (по макетам). */
    private val pairs: List<Triple<String, Color, Color>> = listOf(
        Triple("text/background", c.text, c.background),
        Triple("text/card", c.text, c.card),
        Triple("text/cardInset", c.text, c.cardInset),
        Triple("text/button", c.text, c.button),
        Triple("textSecondary/background", c.textSecondary, c.background),
        Triple("textSecondary/card", c.textSecondary, c.card),
        Triple("textSecondary/cardInset", c.textSecondary, c.cardInset),
        Triple("textSecondary/button", c.textSecondary, c.button),
        Triple("textSecondary/offline", c.textSecondary, c.offlineSurface),
        Triple("textTertiary/background", c.textTertiary, c.background),
        Triple("textTertiary/card", c.textTertiary, c.card),
        Triple("onAccent/accent", c.onAccent, c.accent),
        Triple("onAccent/text (залитая пилюля)", c.onAccent, c.text),
        Triple("accent/background", c.accent, c.background),
        Triple("accent/card", c.accent, c.card),
        Triple("error/background", c.error, c.background),
        Triple("error/card", c.error, c.card),
        Triple("error/errorContainer", c.error, c.errorContainer),
        Triple("success/successContainer", c.success, c.successContainer),
        Triple("warning/warningContainer", c.warning, c.warningContainer),
        Triple("text/errorContainer", c.text, c.errorContainer),
    )

    @Test fun everyTextBackgroundPairMeetsAA() {
        val failing = pairs.filter { (_, fg, bg) -> ratio(fg, bg) < 4.5 }
            .map { (n, fg, bg) -> "%s = %.2f".format(n, ratio(fg, bg)) }
        assertTrue("пары ниже 4,5:1: $failing", failing.isEmpty())
    }

    @Test fun knownRatiosMatchExtraction() {
        // Сверка с расчётами extraction §1.1 (±0,1): защита формулы контраста от опечаток.
        assertEquals(15.3, ratio(c.text, c.card), 0.2)
        assertEquals(5.8, ratio(c.onAccent, c.accent), 0.2)
    }

    @Test fun secondaryTextOnAccentIsKnownBadPair() {
        // Ловушка из extraction: #A8A29A на акценте = 1,23 — метка на акцентной карточке берёт onAccent.
        assertTrue(ratio(c.textSecondary, c.accent) < 4.5)
    }
}
