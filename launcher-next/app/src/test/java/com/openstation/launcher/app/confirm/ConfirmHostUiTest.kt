package com.openstation.launcher.app.confirm

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.openstation.launcher.app.LauncherApp
import com.openstation.launcher.app.nav.LAYER_INITIAL_FOCUS
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.dialog.ConfirmDialogKeys
import com.openstation.launcher.design.focus.LocalAnimatorScale
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** AC-145 (D-01, D-02) на настоящем хосте: диалог слоем поверх NavHost, фокус на «Отмене», Back и OK. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class ConfirmHostUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val stack = ScreenStack()
    private val gate = ConfirmGate(stack)
    private val scope = MainScope()

    private fun start() = rule.setContent {
        CompositionLocalProvider(LocalAnimatorScale provides 0f) { PaperSignalTheme { LauncherApp(stack, gate) } }
    }

    private fun ask(spec: DialogSpec) = scope.async(Dispatchers.Main, start = CoroutineStart.UNDISPATCHED) { gate.confirm(spec) }

    @Test fun d01_dialogShowsParamsAndFocusIsOnCancel() {
        start(); rule.waitForIdle()
        val r = ask(ConfirmDialogPolicy.spec("post_apps_uninstall", mapOf("name" to "Фото")))
        rule.waitForIdle()
        rule.onNodeWithText("Удалить приложение?").assertIsDisplayed()
        rule.onNodeWithText("Фото").assertIsDisplayed()
        rule.onNodeWithText("Отмена").assertIsDisplayed()
        rule.onNodeWithText("Подтвердить").assertIsDisplayed()
        rule.onNodeWithTag(LAYER_INITIAL_FOCUS).assertIsFocused()
        // OK на безопасной кнопке — отмена; демону вызова нет (результат Cancelled).
        rule.onNodeWithTag(LAYER_INITIAL_FOCUS).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertEquals(ConfirmResult.Cancelled, runBlocking { r.await() })
    }

    @Test fun d02_backCancels() {
        start(); rule.waitForIdle()
        val r = ask(ConfirmDialogPolicy.spec("post_apps_uninstall", mapOf("name" to "Фото")))
        rule.waitForIdle()
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(ConfirmResult.Cancelled, runBlocking { r.await() })
        rule.onNodeWithText("Удалить приложение?").assertDoesNotExist()
    }

    @Test fun confirmButtonConfirmsOnlyByUserAction() {
        start(); rule.waitForIdle()
        val r = ask(ConfirmDialogPolicy.spec("post_ota_install", mapOf("version" to "2.1")))
        rule.waitForIdle()
        assertTrue(r.isActive)
        rule.onNodeWithTag(LAYER_INITIAL_FOCUS).performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithTag(ConfirmDialogKeys.Confirm).assertIsFocused()
        rule.onNodeWithTag(ConfirmDialogKeys.Confirm).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertEquals(ConfirmResult.Confirmed(false), runBlocking { r.await() })
    }

    @Test fun mismatchWarningTextIsShownWithHold() {
        start(); rule.waitForIdle()
        val steps = ConfirmDialogPolicy.miscFlashSteps("00053", MiscChip.INTEL)
        val r = ask(steps[1])
        rule.waitForIdle()
        rule.onNodeWithText("Выбранная ревизия (00053) не совпадает с обнаруженным чипом (Intel). Запись неподходящей ревизии может отключить Wi-Fi и Bluetooth").assertIsDisplayed()
        rule.onNodeWithText("Удерживайте OK").assertIsDisplayed()
        rule.onNodeWithTag(LAYER_INITIAL_FOCUS).assertIsFocused()
        rule.onNodeWithTag(LAYER_INITIAL_FOCUS).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertEquals(ConfirmResult.Cancelled, runBlocking { r.await() })
    }
}
