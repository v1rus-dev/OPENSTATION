package com.openstation.launcher.design.dialog

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import android.os.SystemClock
import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.focus.FocusMemory
import com.openstation.launcher.design.focus.LocalAnimatorScale
import com.openstation.launcher.design.focus.LocalFocusMemory
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** AC-145: состояния D-01 (обычный), D-04 (hold готов), D-05 (идёт удержание), D-06 (сброс, автоповтор). */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class ConfirmDialogUiTest {
    @get:Rule val rule = createComposeRule()
    private var confirms = 0
    private var cancels = 0

    private val params = listOf(DialogParam("Приложение", "Фото"), DialogParam("Данные", "Будут удалены безвозвратно"))

    private fun show(kind: ConfirmKind, focus: String = ConfirmDialogKeys.Cancel, danger: Boolean = false) = rule.setContent {
        val memory = remember { FocusMemory() }
        LaunchedEffect(Unit) { memory.requestFocus(focus) }
        CompositionLocalProvider(LocalAnimatorScale provides 0f, LocalFocusMemory provides memory) {
            PaperSignalTheme {
                ConfirmDialog(
                    title = "Удалить приложение?", params = params, cancelLabel = "Отмена", confirmLabel = "Подтвердить",
                    kind = kind, onConfirm = { confirms++ }, onCancel = { cancels++ },
                    eyebrow = if (danger) "Опасное действие" else null, danger = danger,
                )
            }
        }
    }

    private val hold = ConfirmKind.Hold("Удерживайте OK", "Удерживайте…", "Удерживайте OK 1,5 секунды")
    // sendApplyNotifications: при выключенном автопродвижении часов запись состояния из обработчика клавиши не доходит до композиции сама.
    private fun okDown(n: SemanticsNodeInteraction) { n.performKeyInput { keyDown(Key.DirectionCenter) }; Snapshot.sendApplyNotifications() }
    private fun okUp(n: SemanticsNodeInteraction) { n.performKeyInput { keyUp(Key.DirectionCenter) }; Snapshot.sendApplyNotifications() }
    private fun okRepeat(n: SemanticsNodeInteraction, count: Int) {
        val t = SystemClock.uptimeMillis()
        n.performKeyPress(KeyEvent(NativeKeyEvent(t, t, NativeKeyEvent.ACTION_DOWN, NativeKeyEvent.KEYCODE_DPAD_CENTER, count)))
    }
    private fun progress() = rule.onNodeWithTag(ConfirmDialogKeys.Progress).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

    @Test fun d01_normalFocusOnSafeActionAndBodyHasParams() {
        show(ConfirmKind.Normal); rule.waitForIdle()
        rule.onNodeWithTag(ConfirmDialogKeys.Cancel).assertIsFocused()
        rule.onNodeWithText("Удалить приложение?").assertIsDisplayed()
        rule.onNodeWithText("Приложение").assertIsDisplayed()
        rule.onNodeWithText("Фото").assertIsDisplayed()
        rule.onNodeWithText("Будут удалены безвозвратно").assertIsDisplayed()
        rule.onNodeWithText("Подтвердить").assertIsDisplayed()
    }

    @Test fun d01_okOnCancelCancelsAndConfirmNeedsExplicitOk() {
        show(ConfirmKind.Normal); rule.waitForIdle()
        rule.onNodeWithTag(ConfirmDialogKeys.Cancel).performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals(1, cancels); assertEquals(0, confirms)
        rule.onNodeWithTag(ConfirmDialogKeys.Cancel).performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithTag(ConfirmDialogKeys.Confirm).assertIsFocused()
        rule.onNodeWithTag(ConfirmDialogKeys.Confirm).performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals(1, confirms)
    }

    @Test fun d04_holdReadyShowsHintAndFocusOnCancel() {
        show(hold, danger = true); rule.waitForIdle()
        rule.onNodeWithTag(ConfirmDialogKeys.Cancel).assertIsFocused()
        rule.onNodeWithText("Удерживайте OK").assertIsDisplayed()
        rule.onNodeWithText("Опасное действие").assertIsDisplayed()
        rule.onNodeWithText("Удерживайте OK 1,5 секунды").assertIsDisplayed()
        assertEquals(0f, progress(), 0f)
    }

    @Test fun d04_shortOkOnHoldButtonDoesNotConfirm() {
        show(hold, focus = ConfirmDialogKeys.Confirm); rule.waitForIdle()
        rule.onNodeWithTag(ConfirmDialogKeys.Confirm).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertEquals(0, confirms)
    }

    @Test fun d05_holdingFillsRingAndConfirmsAfter1500ms() {
        show(hold, focus = ConfirmDialogKeys.Confirm); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val btn = rule.onNodeWithTag(ConfirmDialogKeys.Confirm)
        okDown(btn)
        repeat(10) { rule.mainClock.advanceTimeByFrame() }; rule.mainClock.advanceTimeBy(750)
        val mid = progress()
        assert(mid in 0.3f..0.7f) { "прогресс на середине удержания: $mid" }
        rule.onNodeWithText("Удерживайте…").assertIsDisplayed()
        assertEquals(0, confirms)
        rule.mainClock.advanceTimeBy(900)
        assertEquals(1, confirms)
        rule.mainClock.advanceTimeBy(2_000) // удержание продолжается — второй раз не вызывается
        assertEquals(1, confirms)
        okUp(btn)
    }

    @Test fun d06_releaseResetsProgressAndDoesNotConfirm() {
        show(hold, focus = ConfirmDialogKeys.Confirm); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val btn = rule.onNodeWithTag(ConfirmDialogKeys.Confirm)
        okDown(btn)
        repeat(10) { rule.mainClock.advanceTimeByFrame() }; rule.mainClock.advanceTimeBy(800)
        assert(progress() > 0.3f)
        okUp(btn)
        rule.mainClock.advanceTimeBy(100)
        assertEquals(0f, progress(), 0f)
        rule.mainClock.advanceTimeBy(3_000)
        assertEquals(0, confirms)
    }

    @Test fun d06_autoRepeatDoesNotCountAsHold() {
        show(hold, focus = ConfirmDialogKeys.Confirm); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val btn = rule.onNodeWithTag(ConfirmDialogKeys.Confirm)
        // Только автоповторы (repeatCount > 0) без начального нажатия удержание не начинают.
        okRepeat(btn, 1); Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(2_000)
        assertEquals(0f, progress(), 0f); assertEquals(0, confirms)
        // Нажатие + автоповторы: отсчёт идёт с первого нажатия, повторы его не перезапускают и не ускоряют.
        okDown(btn)
        repeat(10) { rule.mainClock.advanceTimeByFrame() }
        okRepeat(btn, 1); Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(500)
        val mid = progress()
        assert(mid in 0.2f..0.6f) { "автоповтор не должен сбрасывать отсчёт: $mid" }
        assertEquals(0, confirms)
        rule.mainClock.advanceTimeBy(1_200)
        assertEquals(1, confirms)
        okUp(btn)
    }

    @Test fun previewProgressIsShownWithoutKeys() {
        show(ConfirmKind.Hold("Удерживайте OK", "Удерживайте…", null, previewProgress = 0.62f), focus = ConfirmDialogKeys.Confirm)
        rule.waitForIdle()
        assertEquals(0.62f, progress(), 0.001f)
    }
}
