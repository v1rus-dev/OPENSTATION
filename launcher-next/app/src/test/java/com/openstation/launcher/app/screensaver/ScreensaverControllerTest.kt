package com.openstation.launcher.app.screensaver

import android.view.KeyEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScreensaverControllerTest {
    private var minutes = 5
    private var blockers = SaverBlockers()
    private var wallpapers = 4

    private fun TestScope.controller() = ScreensaverController(
        scope = this, idleMinutes = { minutes }, blockers = { blockers }, wallpaperCount = { wallpapers },
        minutesOptions = listOf(0, 1, 5, 10, 15, 30, 60), nowMs = { currentTime },
    )

    private fun ScreensaverController.shown() = state.value is SaverState.Showing
    private fun ScreensaverController.index() = (state.value as SaverState.Showing).index

    @Test fun startsAfterIdleOnlyInForeground() = runTest {
        val c = controller()
        advanceTimeBy(10 * 60_000L)
        assertFalse("не на переднем плане — не запускается", c.shown())
        c.setForeground(true)
        advanceTimeBy(5 * 60_000L - 1); runCurrent()
        assertFalse(c.shown())
        advanceTimeBy(1); runCurrent()
        assertTrue(c.shown())
        c.setForeground(false)
        assertFalse("уход с экрана закрывает", c.shown())
    }

    @Test fun offNeverStarts() = runTest {
        minutes = 0
        val c = controller(); c.setForeground(true)
        advanceTimeBy(24 * 3_600_000L); runCurrent()
        assertFalse(c.shown())
    }

    @Test fun oneMinuteOption() = runTest {
        minutes = 1
        val c = controller(); c.setForeground(true)
        advanceTimeBy(60_000); runCurrent()
        assertTrue(c.shown())
    }

    @Test fun activityRestartsCountdown() = runTest {
        val c = controller(); c.setForeground(true)
        advanceTimeBy(4 * 60_000L); c.onUserActivity()
        advanceTimeBy(4 * 60_000L); runCurrent()
        assertFalse(c.shown())
        advanceTimeBy(60_000L); runCurrent()
        assertTrue(c.shown())
    }

    @Test fun dialogBlocksStartAndCountdownRestarts() = runTest {
        val c = controller(); c.setForeground(true)
        blockers = SaverBlockers(dialogOrMenuOpen = true)
        advanceTimeBy(5 * 60_000L); runCurrent()
        assertFalse("при диалоге не запускается", c.shown())
        blockers = SaverBlockers(musicPlaying = true)
        advanceTimeBy(5 * 60_000L); runCurrent()
        assertTrue("музыка не мешает", c.shown())
    }

    @Test fun showNowIgnoresTimerAndBlockers() = runTest {
        val c = controller(); c.setForeground(true)
        blockers = SaverBlockers(dialogOrMenuOpen = true)
        c.showNow()
        assertTrue(c.shown())
        assertEquals(0, c.index())
    }

    @Test fun stepWrapsAroundAndIgnoredWhenHidden() = runTest {
        val c = controller()
        c.step(1)
        assertFalse(c.shown())
        c.showNow()
        c.step(-1); assertEquals(3, c.index())
        c.step(1); assertEquals(0, c.index())
        wallpapers = 0
        c.step(1); assertEquals(0, c.index())
    }

    @Test fun closeRearmsTimer() = runTest {
        val c = controller(); c.setForeground(true)
        c.showNow(); c.close()
        assertFalse(c.shown())
        advanceTimeBy(5 * 60_000L); runCurrent()
        assertTrue(c.shown())
    }

    @Test fun assistantAndAlarmCloseShownSaver() = runTest {
        for (b in listOf(SaverBlockers(assistantActive = true), SaverBlockers(alarmRinging = true))) {
            blockers = SaverBlockers()
            val c = controller(); c.setForeground(true); c.showNow()
            c.onBlockersChanged()
            assertTrue("без события остаётся", c.shown())
            blockers = b
            c.onBlockersChanged()
            assertFalse(b.toString(), c.shown())
            c.setForeground(false)
        }
    }

    @Test fun keyRouterFollowsAcceptanceCriteria() = runTest {
        val c = controller(); val r = SaverKeyRouter(c)
        // Заставки нет: клавиши проходят и сбрасывают отсчёт.
        c.setForeground(true)
        advanceTimeBy(4 * 60_000L)
        assertFalse(r.handle(KeyEvent.KEYCODE_DPAD_DOWN, true))
        advanceTimeBy(4 * 60_000L); runCurrent()
        assertFalse(c.shown())
        advanceTimeBy(60_000L); runCurrent()
        assertTrue(c.shown())
        // ← / → меняют обои и поглощаются.
        assertTrue(r.handle(KeyEvent.KEYCODE_DPAD_RIGHT, true)); assertEquals(1, c.index())
        assertTrue(r.handle(KeyEvent.KEYCODE_DPAD_LEFT, true)); assertEquals(0, c.index())
        assertTrue(r.handle(KeyEvent.KEYCODE_DPAD_LEFT, false)); assertEquals("отпускание не меняет", 0, c.index())
        // Громкость и медиа проходят, заставка остаётся.
        assertFalse(r.handle(KeyEvent.KEYCODE_VOLUME_UP, true)); assertTrue(c.shown())
        assertFalse(r.handle(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, true)); assertTrue(c.shown())
        // Любая другая закрывает и дальше не передаётся: ни нажатие, ни повтор, ни отпускание.
        assertTrue(r.handle(KeyEvent.KEYCODE_DPAD_CENTER, true)); assertFalse(c.shown())
        assertTrue("повтор удержания", r.handle(KeyEvent.KEYCODE_DPAD_CENTER, true))
        assertTrue("отпускание", r.handle(KeyEvent.KEYCODE_DPAD_CENTER, false))
        assertFalse("следующее нажатие проходит", r.handle(KeyEvent.KEYCODE_DPAD_CENTER, true))
    }
}
