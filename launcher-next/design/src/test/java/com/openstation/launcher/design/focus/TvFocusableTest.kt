package com.openstation.launcher.design.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import com.openstation.launcher.design.PaperSignalTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class TvFocusableTest {
    @get:Rule val rule = createComposeRule()
    private var clicks = 0
    private var longs = 0

    private fun content(animatorScale: Float? = null) = rule.setContent {
        CompositionLocalProvider(LocalAnimatorScale provides animatorScale) {
            PaperSignalTheme {
                Row {
                    Box(Modifier.size(80.dp).testTag("a").tvFocusable(PaperSignalTheme.shapes.card, onClick = { clicks++ }, onLongClick = { longs++ }).background(PaperSignalTheme.colors.card))
                    Box(Modifier.size(80.dp).testTag("b").tvFocusable(PaperSignalTheme.shapes.card, onClick = { clicks += 10 }).background(PaperSignalTheme.colors.card))
                }
            }
        }
    }

    @Test fun dpadRightMovesFocusBetweenElements() {
        content()
        rule.onNodeWithTag("a").requestFocus()
        rule.onNodeWithTag("a").assertIsFocused()
        rule.onNodeWithTag("a").performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithTag("b").assertIsFocused()
        rule.onNodeWithTag("a").assertIsNotFocused()
    }

    @Test fun okPressClicksOnRelease() {
        content()
        rule.onNodeWithTag("a").requestFocus()
        rule.onNodeWithTag("a").performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertEquals(1, clicks); assertEquals(0, longs)
    }

    @Test fun enterKeyAlsoClicks() {
        content()
        rule.onNodeWithTag("b").requestFocus()
        rule.onNodeWithTag("b").performKeyInput { pressKey(Key.Enter) }
        assertEquals(10, clicks)
    }

    @Test fun longOkFiresAfterThresholdWhileHeld() {
        content()
        rule.onNodeWithTag("a").requestFocus()
        // Без автопродвижения: иначе ожидание простоя доиграет таймер 460 мс само.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("a").performKeyInput { keyDown(Key.DirectionCenter) }
        rule.mainClock.advanceTimeBy(400)
        assertEquals(0, longs)
        rule.mainClock.advanceTimeBy(100)
        assertEquals(1, longs)
        rule.onNodeWithTag("a").performKeyInput { keyUp(Key.DirectionCenter) }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(0, clicks); assertEquals(1, longs)
    }

    @Test fun worksWithAnimationsDisabled() {
        content(animatorScale = 0f)
        rule.onNodeWithTag("a").requestFocus()
        rule.onNodeWithTag("a").assertIsFocused()
    }
}
