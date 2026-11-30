package com.openstation.launcher

/**
 * Decisions for the post-upgrade security notice (AC-8), the persistent residual-ADB banner and the
 * network-ADB switch. Pure so it can be unit-tested; the status JSON is parsed by
 * [SecurityNoticeController].
 */
internal object SecurityNoticePolicy {

    enum class Banner { NONE, RESIDUAL_ADB, REBOOT_HINT }

    /**
     * Show the modal notice only while the daemon still reports it as pending and nothing is already
     * on screen. While the acknowledgement POST is in flight the daemon still says `pending=true`, so
     * [ackInFlight] stops the next status poll from re-opening the dialog. If the POST fails, the flag
     * is cleared and the notice comes back on the next poll (it is not lost).
     */
    fun shouldShowNotice(pending: Boolean, dialogShowing: Boolean, ackInFlight: Boolean): Boolean =
        pending && !dialogShowing && !ackInFlight

    /**
     * `adbTcpResidual` (the old ADB TCP watchdog could not be stopped) wins over the milder
     * `rebootHint` (ADB TCP was on before the upgrade). Both disappear as soon as the daemon reports
     * `false`; the user cannot dismiss the banner.
     */
    fun banner(adbTcpResidual: Boolean, rebootHint: Boolean): Banner = when {
        adbTcpResidual -> Banner.RESIDUAL_ADB
        rebootHint -> Banner.REBOOT_HINT
        else -> Banner.NONE
    }

    enum class NoticePart { MAIN, WYOMING_RESTORE }

    /**
     * Paragraphs of the notice. The Wyoming paragraph (how to turn it back on) is added only when the
     * daemon reports that the `wyoming_disable_v1` migration switched it off
     * (`upgradeNotice.wyomingDisabledByMigration`); a station that never had Wyoming on gets no extra line.
     */
    fun noticeParts(wyomingDisabledByMigration: Boolean): List<NoticePart> =
        if (wyomingDisabledByMigration) listOf(NoticePart.MAIN, NoticePart.WYOMING_RESTORE)
        else listOf(NoticePart.MAIN)

    /** Body of `POST /api/system/wifi_adb` for the switch: flip the currently reported state. */
    fun adbToggleAction(currentlyEnabled: Boolean): String =
        if (currentlyEnabled) "disable" else "enable"

    /** Body of `POST /api/config` that acknowledges the notice. */
    const val ACK_BODY = """{"ui":{"securityNoticeShown":true}}"""
}
