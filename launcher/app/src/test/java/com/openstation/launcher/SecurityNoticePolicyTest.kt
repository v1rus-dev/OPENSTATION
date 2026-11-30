package com.openstation.launcher

import com.openstation.launcher.SecurityNoticePolicy.Banner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityNoticePolicyTest {

    @Test
    fun noticeShownWhenPendingAndIdle() {
        assertTrue(SecurityNoticePolicy.shouldShowNotice(pending = true, dialogShowing = false, ackInFlight = false))
    }

    @Test
    fun noticeNotShownOnFreshInstallOrAfterAck() {
        assertFalse(SecurityNoticePolicy.shouldShowNotice(pending = false, dialogShowing = false, ackInFlight = false))
    }

    @Test
    fun noticeNotReopenedWhileDialogIsOnScreen() {
        assertFalse(SecurityNoticePolicy.shouldShowNotice(pending = true, dialogShowing = true, ackInFlight = false))
    }

    @Test
    fun noticeNotReopenedWhileAckIsInFlight() {
        // Daemon still reports pending=true until the POST lands.
        assertFalse(SecurityNoticePolicy.shouldShowNotice(pending = true, dialogShowing = false, ackInFlight = true))
    }

    @Test
    fun noticeReturnsAfterFailedAck() {
        // Failed POST clears ackInFlight; pending stays true, so the next poll shows it again.
        assertTrue(SecurityNoticePolicy.shouldShowNotice(pending = true, dialogShowing = false, ackInFlight = false))
    }

    @Test
    fun bannerFollowsAdbTcpResidual() {
        assertEquals(Banner.RESIDUAL_ADB, SecurityNoticePolicy.banner(adbTcpResidual = true, rebootHint = false))
        assertEquals(Banner.NONE, SecurityNoticePolicy.banner(adbTcpResidual = false, rebootHint = false))
    }

    @Test
    fun bannerResidualWinsOverRebootHint() {
        assertEquals(Banner.RESIDUAL_ADB, SecurityNoticePolicy.banner(adbTcpResidual = true, rebootHint = true))
    }

    @Test
    fun bannerShowsRebootHintAlone() {
        assertEquals(Banner.REBOOT_HINT, SecurityNoticePolicy.banner(adbTcpResidual = false, rebootHint = true))
    }

    @Test
    fun noticeMentionsWyomingOnlyWhenMigrationDisabledIt() {
        assertEquals(
            listOf(SecurityNoticePolicy.NoticePart.MAIN, SecurityNoticePolicy.NoticePart.WYOMING_RESTORE),
            SecurityNoticePolicy.noticeParts(wyomingDisabledByMigration = true)
        )
        assertEquals(
            listOf(SecurityNoticePolicy.NoticePart.MAIN),
            SecurityNoticePolicy.noticeParts(wyomingDisabledByMigration = false)
        )
    }

    @Test
    fun adbToggleFlipsReportedState() {
        assertEquals("disable", SecurityNoticePolicy.adbToggleAction(currentlyEnabled = true))
        assertEquals("enable", SecurityNoticePolicy.adbToggleAction(currentlyEnabled = false))
    }

    @Test
    fun ackBodySetsOnlySecurityNoticeShown() {
        assertEquals("""{"ui":{"securityNoticeShown":true}}""", SecurityNoticePolicy.ACK_BODY)
    }
}
