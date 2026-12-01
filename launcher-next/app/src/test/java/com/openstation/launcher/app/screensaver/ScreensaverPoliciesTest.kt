package com.openstation.launcher.app.screensaver

import android.view.KeyEvent
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val Options = listOf(0, 1, 5, 10, 15, 30, 60)

class ScreensaverIdlePolicyTest {
    @Test fun delayForEveryOption() {
        assertNull("«Выключена»", ScreensaverIdlePolicy.delayMillis(0, Options))
        listOf(1, 5, 10, 15, 30, 60).forEach { assertEquals(it * 60_000L, ScreensaverIdlePolicy.delayMillis(it, Options)) }
        assertNull("недопустимое значение", ScreensaverIdlePolicy.delayMillis(7, Options))
        assertNull(ScreensaverIdlePolicy.delayMillis(-5, Options))
    }

    /** Табличный тест AC-112: что запрещает запуск (музыка — нет). */
    @Test fun startTable() {
        val table = listOf(
            SaverBlockers() to true,
            SaverBlockers(dialogOrMenuOpen = true) to false,
            SaverBlockers(wizardActive = true) to false,
            SaverBlockers(updateInstalling = true) to false,
            SaverBlockers(textInputActive = true) to false,
            SaverBlockers(assistantActive = true) to false,
            SaverBlockers(alarmRinging = true) to false,
            SaverBlockers(musicPlaying = true) to true,
            SaverBlockers(musicPlaying = true, dialogOrMenuOpen = true) to false,
        )
        table.forEach { (b, expected) -> assertEquals(b.toString(), expected, ScreensaverIdlePolicy.canStart(b)) }
    }

    @Test fun onlyAssistantAndAlarmCloseShownSaver() {
        assertTrue(ScreensaverIdlePolicy.mustClose(SaverBlockers(assistantActive = true)))
        assertTrue(ScreensaverIdlePolicy.mustClose(SaverBlockers(alarmRinging = true)))
        assertFalse(ScreensaverIdlePolicy.mustClose(SaverBlockers(dialogOrMenuOpen = true, musicPlaying = true)))
    }
}

class ScreensaverKeyPolicyTest {
    @Test fun arrowsChangeWallpaper() {
        assertEquals(SaverKeyAction.Previous, ScreensaverKeyPolicy.actionFor(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(SaverKeyAction.Next, ScreensaverKeyPolicy.actionFor(KeyEvent.KEYCODE_DPAD_RIGHT))
    }

    @Test fun volumeAndMediaPassThrough() {
        listOf(
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
        ).forEach { assertEquals(it.toString(), SaverKeyAction.PassThrough, ScreensaverKeyPolicy.actionFor(it)) }
    }

    @Test fun everythingElseCloses() {
        listOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_ASSIST,
            KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_POWER,
        ).forEach { assertEquals(it.toString(), SaverKeyAction.Close, ScreensaverKeyPolicy.actionFor(it)) }
    }
}

class NightDimTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private fun ms(y: Int, h: Int, m: Int = 0) = ZonedDateTime.of(y, 11, 30, h, m, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun dimsFrom22To07() {
        listOf(22 to 0, 23 to 59, 0 to 0, 3 to 0, 6 to 59).forEach { (h, m) ->
            assertEquals("$h:$m", 0.35f, NightDim.alpha(ms(2026, h, m), zone, true))
        }
        listOf(7 to 0, 12 to 0, 21 to 59).forEach { (h, m) -> assertEquals("$h:$m", 0f, NightDim.alpha(ms(2026, h, m), zone, true)) }
    }

    @Test fun disabledByUser() = assertEquals(0f, NightDim.alpha(ms(2026, 23), zone, false))

    /** Время станции не синхронизировано (год < 2024): затемнения нет, даже ночью. */
    @Test fun notAppliedBefore2024() {
        assertEquals(0f, NightDim.alpha(ms(2023, 23), zone, true))
        assertEquals(0f, NightDim.alpha(0L, ZoneId.of("UTC"), true))
        assertEquals(0.35f, NightDim.alpha(ms(2024, 23), zone, true))
    }
}

class BurnInShiftTest {
    @Test fun offsetsStayWithinAmplitude() {
        (0L..40L).forEach { i ->
            val (dx, dy) = BurnInShift.offset(i)
            assertTrue("$i: $dx,$dy", dx in -24..24 && dy in -24..24)
        }
    }

    @Test fun everyMinuteMovesBlock() {
        (0L..30L).forEach { i -> assertTrue("минута $i", BurnInShift.offset(i) != BurnInShift.offset(i + 1)) }
    }

    @Test fun periodIsOneMinute() {
        assertEquals(0L, BurnInShift.indexAt(59_999))
        assertEquals(1L, BurnInShift.indexAt(60_000))
        assertEquals(5L, BurnInShift.indexAt(5 * 60_000L + 1))
    }

    @Test fun startsUnshiftedAndCycles() {
        assertEquals(0 to 0, BurnInShift.offset(0))
        val n = (0L..100L).first { it > 0 && BurnInShift.offset(it) == BurnInShift.offset(0) }
        assertEquals(BurnInShift.offset(3), BurnInShift.offset(3 + n))
    }
}
