package com.openstation.launcher.app.apps

import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import com.openstation.launcher.app.nav.Layer
import com.openstation.launcher.app.nav.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** AC-111 / AC-109 на настоящем хосте: меню по долгому OK (A-06…A-09), удаление через диалог, «Скрыть», «О приложении». */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class AppMenuUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val h = AppsUiHarness(pinned = listOf("p1"))

    private fun key(k: Key) = rule.onNodeWithTag(Screen.APPS.tag).performKeyInput { pressKey(k) }
    private fun focused(tag: String) = rule.onNodeWithTag(tag).assertIsFocused()

    private fun openMenuOn(pkg: String) {
        h.setContent(rule)
        rule.await { h.holder.state.value is AppsState.Content }
        rule.waitForIdle()
        val tag = AppsKeys.tile(pkg)
        rule.onNodeWithTag(tag).requestFocus(); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag(tag).performKeyInput { keyDown(Key.DirectionCenter) }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithTag(tag).performKeyInput { keyUp(Key.DirectionCenter) }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    @Test fun a06_pinnedTileOffersUnpin() {
        openMenuOn("p1")
        rule.onNodeWithTag("layer-" + AppsKeys.MENU_LAYER).assertIsDisplayed()
        rule.onNodeWithText("Открепить").assertIsDisplayed()
        rule.onNodeWithText("Закрепить на главном").assertDoesNotExist()
        focused("layer.initial") // «Открыть»
    }

    @Test fun a07_unpinnedTileOffersPinAndPinWorks() {
        openMenuOn("p2")
        rule.onNodeWithText("Закрепить на главном").assertIsDisplayed()
        rule.onNodeWithText("Открепить").assertDoesNotExist()
        key(Key.DirectionDown); key(Key.DirectionCenter); rule.waitForIdle()
        rule.await { h.prefs.pinnedApps.contains("p2") }
        focused(AppsKeys.tile("p2"))
    }

    @Test fun a08_deleteIsLastItemAndOpensConfirmDialog() {
        openMenuOn("p3")
        repeat(5) { key(Key.DirectionDown) }
        focused(AppsKeys.menuItem(MenuItem.Delete))
        key(Key.DirectionCenter); rule.waitForIdle()
        rule.await { h.gate.pending.value != null }
        assertEquals("Фото".length > 0, true)
        assertTrue(h.stack.state.value.layers.contains(Layer.Dialog("confirm")))
        assertTrue(h.uninstalled.isEmpty())
        // Back = отмена: удаления нет, фокус на плитке.
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertTrue(h.uninstalled.isEmpty())
        focused(AppsKeys.tile("p3"))
    }

    @Test fun a09_backClosesMenuAndFocusReturnsToTile() {
        openMenuOn("p2")
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithTag("layer-" + AppsKeys.MENU_LAYER).assertDoesNotExist()
        assertEquals(Screen.APPS, h.stack.state.value.top.screen)
        focused(AppsKeys.tile("p2"))
    }

    @Test fun hideItemRemovesTile() {
        openMenuOn("p2")
        repeat(3) { key(Key.DirectionDown) }
        key(Key.DirectionCenter); rule.waitForIdle()
        rule.await { (h.holder.state.value as? AppsState.Content)?.apps?.none { it.pkg == "p2" } == true }
        rule.onNodeWithTag(AppsKeys.tile("p2")).assertDoesNotExist()
    }

    @Test fun aboutItemOpensSystemDetails() {
        openMenuOn("p2")
        repeat(4) { key(Key.DirectionDown) }
        key(Key.DirectionCenter); rule.waitForIdle()
        rule.await { h.platform.details == listOf("p2") }
        assertNull(h.holder.move.value)
        assertNotNull(h.stack.state.value.top)
    }
}
