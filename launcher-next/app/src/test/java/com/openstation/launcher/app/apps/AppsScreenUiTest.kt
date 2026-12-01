package com.openstation.launcher.app.apps

import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import com.openstation.launcher.app.nav.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** AC-111 на настоящем хосте: A-01 сетка и начальный фокус, A-02 загрузка, A-03 пусто, A-04 ошибка, A-05 режим перемещения. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class AppsScreenUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val h = AppsUiHarness()

    private fun focused(tag: String) = rule.onNodeWithTag(tag).assertIsFocused()
    private fun key(k: Key) = rule.onNodeWithTag(Screen.APPS.tag).performKeyInput { pressKey(k) }
    private fun awaitLoaded() { rule.await { h.holder.state.value !is AppsState.Loading }; rule.waitForIdle() }

    private fun longOk(tag: String) {
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag(tag).performKeyInput { keyDown(Key.DirectionCenter) }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithTag(tag).performKeyInput { keyUp(Key.DirectionCenter) }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    @Test fun a01_gridHasSixColumnsAndInitialFocusOnFirstTile() {
        h.setContent(rule); awaitLoaded()
        rule.onNodeWithTag(Screen.APPS.tag).assertIsDisplayed()
        focused(AppsKeys.tile("p1"))
        val top = { n: Int -> rule.onNodeWithTag(AppsKeys.tile("p$n")).getBoundsInRoot().top }
        // p1 в фокусе и масштабирован (граница в корне больше), поэтому ряд сверяем по p2…p6.
        assertEquals(top(2), top(6))
        assertTrue(top(7) > top(2))
        rule.onNodeWithText("14 установлено", substring = true, ignoreCase = true).assertIsDisplayed()
    }

    @Test fun a02_loadingShowsSkeletonAndBackIsFocused() {
        h.setContent(rule, start = false); rule.waitForIdle()
        rule.onNodeWithTag("apps.skeleton").assertIsDisplayed()
        focused(AppsKeys.BACK)
    }

    @Test fun a03_emptyShowsMessageAndBackStaysReachable() {
        h.source.list = emptyList()
        h.setContent(rule); awaitLoaded()
        rule.onNodeWithText("Приложений нет").assertIsDisplayed()
        focused(AppsKeys.REFRESH)
        rule.onNodeWithTag(AppsKeys.BACK).assertIsDisplayed()
    }

    @Test fun a04_errorFocusesRetryAndRetryReloads() {
        h.source.fail = true
        h.setContent(rule); awaitLoaded()
        rule.onNodeWithText("Не удалось загрузить приложения").assertIsDisplayed()
        focused(AppsKeys.RETRY)
        h.source.fail = false
        key(Key.DirectionCenter)
        rule.await { h.holder.state.value is AppsState.Content }
        rule.waitForIdle()
        focused(AppsKeys.tile("p1"))
    }

    @Test fun backPillReturnsHomeInEveryState() {
        h.source.fail = true
        h.setContent(rule); awaitLoaded()
        rule.onNodeWithTag(AppsKeys.BACK).requestFocus(); key(Key.DirectionCenter); rule.waitForIdle()
        assertEquals(Screen.HOME, h.stack.state.value.top.screen)
    }

    @Test fun a05_moveModeShowsHintMovesTileAndOkSaves() {
        h.setContent(rule); awaitLoaded()
        rule.onNodeWithTag(AppsKeys.tile("p1")).requestFocus(); longOk(AppsKeys.tile("p1"))
        // Меню: Открыть → Закрепить → Переместить (D, D, OK).
        key(Key.DirectionDown); key(Key.DirectionDown); key(Key.DirectionCenter); rule.waitForIdle()
        rule.onNodeWithText("Стрелки — переместить · OK — готово · Назад — отмена").assertIsDisplayed()
        assertNotNull(h.holder.move.value)
        focused(AppsKeys.tile("p1"))
        key(Key.DirectionRight); rule.waitForIdle()
        assertEquals(1, h.holder.move.value?.index)
        focused(AppsKeys.tile("p1")) // фокус остаётся на плитке в руке
        key(Key.DirectionCenter); rule.waitForIdle()
        assertNull(h.holder.move.value)
        rule.await { h.prefs.appOrder.take(2) == listOf("p2", "p1") }
        rule.onNodeWithText("Стрелки — переместить · OK — готово · Назад — отмена").assertDoesNotExist()
    }

    @Test fun a05_backCancelsMoveWithoutLeavingScreen() {
        h.setContent(rule); awaitLoaded()
        h.holder.startMove("p1"); rule.waitForIdle()
        key(Key.DirectionRight)
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertNull(h.holder.move.value)
        assertTrue(h.prefs.appOrder.isEmpty())
        assertEquals(Screen.APPS, h.stack.state.value.top.screen)
    }
}
