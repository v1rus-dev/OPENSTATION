package com.openstation.launcher.app.nav

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.pressKey
import com.openstation.launcher.app.Destination
import com.openstation.launcher.app.LauncherApp
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.focus.LocalAnimatorScale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** AC-109: D-pad, Back (диалог → меню → экран), Home, восстановление фокуса, открытие по алиасу — на Compose UI. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class NavHostTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val stack = ScreenStack()

    private fun start() = rule.setContent {
        // Анимации выключены: тест проверяет логику, а не кадры (длительности — MotionTest).
        CompositionLocalProvider(LocalAnimatorScale provides 0f) { PaperSignalTheme { LauncherApp(stack) } }
    }

    private fun back() = rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    private fun key(tag: String, k: Key) = rule.onNodeWithTag(tag).performKeyInput { pressKey(k) }
    private fun focused(key: String) = rule.onNodeWithTag(key).assertIsFocused()

    @Test fun homeHasInitialFocusOnAlice() {
        start(); rule.waitForIdle()
        rule.onNodeWithTag(Screen.HOME.tag).assertIsDisplayed()
        focused("alice")
    }

    @Test fun dpadMovesDownToAppsRowAndOkOpensScreen() {
        start(); rule.waitForIdle()
        // Нет приложений: под «Алисой» плитка «Все приложения» — OK открывает экран приложений.
        rule.onNodeWithTag(Screen.HOME.tag).performKeyInput { pressKey(Key.DirectionDown) }
        rule.waitForIdle()
        focused("apps.all")
        rule.onNodeWithTag(Screen.HOME.tag).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertEquals(Screen.APPS, stack.state.value.top.screen)
        rule.onNodeWithTag(Screen.APPS.tag).assertIsDisplayed()
    }

    @Test fun focusReturnsToTileAfterBack() {
        start(); rule.waitForIdle()
        rule.onNodeWithTag("quick.timers").requestFocus()
        rule.waitForIdle()
        rule.onNodeWithTag(Screen.HOME.tag).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertEquals(Screen.TIMERS, stack.state.value.top.screen)
        back(); rule.waitForIdle()
        assertEquals(listOf(Screen.HOME), stack.state.value.entries.map { it.screen })
        assertEquals("quick.timers", stack.state.value.top.focusKey)
        focused("quick.timers")
    }

    @Test fun backOnHomeDoesNothing() {
        start(); rule.waitForIdle()
        back(); rule.waitForIdle()
        rule.onNodeWithTag(Screen.HOME.tag).assertIsDisplayed()
        assertEquals(1, stack.state.value.entries.size)
    }

    @Test fun stubScreenFocusesBackAndBackButtonPops() {
        start(); stack.push(Screen.SETTINGS); rule.waitForIdle()
        focused("back")
        rule.onNodeWithTag(Screen.SETTINGS.tag).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        rule.onNodeWithTag(Screen.HOME.tag).assertIsDisplayed()
    }

    @Test fun longOkOpensMenuAndBackClosesLayerFirst() {
        start(); stack.push(Screen.SETTINGS); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag(Screen.SETTINGS.tag).performKeyInput { keyDown(Key.DirectionCenter) }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithTag(Screen.SETTINGS.tag).performKeyInput { keyUp(Key.DirectionCenter) }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onNodeWithTag("layer-menu-demo").assertIsDisplayed()
        focused("layer.initial")
        stack.push(Screen.APPS) // под слоем игнорируется
        assertEquals(2, stack.state.value.entries.size)
        back(); rule.waitForIdle()
        rule.onNodeWithTag("layer-menu-demo").assertDoesNotExist()
        rule.onNodeWithTag(Screen.SETTINGS.tag).assertIsDisplayed()
    }

    @Test fun layerTrapsFocus() {
        start(); stack.pushLayer(Layer.Menu(MENU)); rule.waitForIdle()
        focused("layer.initial")
        rule.onNodeWithTag("layer.initial").performKeyInput { pressKey(Key.DirectionLeft); pressKey(Key.DirectionUp); pressKey(Key.DirectionDown); pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        focused("layer.initial")
    }

    @Test fun homeClosesLayersAndStack() {
        start(); stack.push(Screen.APPS); rule.waitForIdle()
        stack.home(); rule.waitForIdle()
        rule.onNodeWithTag(Screen.HOME.tag).assertIsDisplayed()
        focused("alice")
    }

    @Test fun aliasOpensScreenOverHome() {
        start(); stack.openByAlias(Destination.YANDEX_MUSIC); rule.waitForIdle()
        rule.onNodeWithTag(Screen.YANDEX_MUSIC.tag).assertIsDisplayed()
        back(); rule.waitForIdle()
        rule.onNodeWithTag(Screen.HOME.tag).assertIsDisplayed()
    }

    private companion object { const val MENU = "menu-demo" }
}
