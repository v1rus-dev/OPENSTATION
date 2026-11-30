package com.openstation.launcher

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * UI side of AC-8 and the M0 ADB controls: the post-upgrade security dialog, the "About security"
 * item, the persistent residual-ADB banner and the "network ADB" switch with its confirmation.
 * Decisions live in [SecurityNoticePolicy]; [onStatus] is fed with each `/api/status` payload.
 * All methods run on the main thread.
 */
internal class SecurityNoticeController(
    private val activity: Activity,
    private val handler: Handler,
) {
    private var banner: TextView? = null
    private var adbChipText: TextView? = null
    private var noticeDialog: AlertDialog? = null
    private var ackInFlight = false
    private var adbEnabled = false
    private var adbKnown = false

    /** Banner strip for the top of the launcher; hidden until the daemon reports a reboot hint. */
    fun createBanner(): TextView {
        val tv = TextView(activity).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#E6B3261E"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
            elevation = dp(40).toFloat()
            isFocusable = false
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }
        banner = tv
        return tv
    }

    /** The chip that shows and flips the network-ADB state; its label follows [onStatus]. */
    fun bindAdbChip(label: TextView) {
        adbChipText = label
        renderAdbChip()
    }

    /** Last `upgradeNotice.wyomingDisabledByMigration`; also used by the "About security" item. */
    private var wyomingDisabledByMigration = false

    fun onStatus(root: JSONObject) {
        val notice = root.optJSONObject("upgradeNotice")
        val pending = notice?.optBoolean("pending", false) ?: false
        wyomingDisabledByMigration = notice?.optBoolean("wyomingDisabledByMigration", false) ?: false
        val sec = root.optJSONObject("security")
        val kind = SecurityNoticePolicy.banner(
            adbTcpResidual = sec?.optBoolean("adbTcpResidual", false) ?: false,
            rebootHint = sec?.optBoolean("rebootHint", false) ?: false
        )
        if (!pending) ackInFlight = false
        renderBanner(kind)
        root.optJSONObject("wifiAdb")?.let {
            adbEnabled = it.optBoolean("enabled", false)
            adbKnown = true
            renderAdbChip()
        }
        if (SecurityNoticePolicy.shouldShowNotice(pending, noticeDialog != null, ackInFlight)) {
            showNotice(acknowledge = true)
        }
    }

    /** "About security" item: same text as the notice, no acknowledgement. */
    fun showAbout() {
        if (noticeDialog != null) return
        showNotice(acknowledge = false)
    }

    private fun showNotice(acknowledge: Boolean) {
        if (activity.isFinishing || activity.isDestroyed) return
        val body = TextView(activity).apply {
            text = SecurityNoticePolicy.noticeParts(wyomingDisabledByMigration).joinToString("\n\n") {
                activity.getString(
                    when (it) {
                        SecurityNoticePolicy.NoticePart.MAIN -> R.string.security_notice_text
                        SecurityNoticePolicy.NoticePart.WYOMING_RESTORE -> R.string.security_notice_wyoming
                    }
                )
            }
            textSize = 22f
            setPadding(dp(24), dp(12), dp(24), dp(8))
        }
        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.security_notice_title)
            .setView(body)
            .setPositiveButton(R.string.security_notice_ok) { _, _ ->
                if (acknowledge) acknowledge()
            }
            .setCancelable(false)
            .create()
        dlg.setOnDismissListener { if (noticeDialog === dlg) noticeDialog = null }
        noticeDialog = dlg
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            textSize = 20f
            requestFocus()
        }
    }

    private fun acknowledge() {
        ackInFlight = true
        thread(isDaemon = true) {
            val ok = postJson("http://127.0.0.1:8080/api/config", SecurityNoticePolicy.ACK_BODY, 2000) != null
            // Success: stay "in flight" until a status reports pending=false (a poll started before the
            // POST may still say true). Failure: the daemon keeps pending=true, so the next poll re-shows it.
            if (!ok) handler.post { ackInFlight = false }
        }
    }

    /** Confirmation (focus on "Cancel") before flipping network ADB through `/api/system/wifi_adb`. */
    fun confirmToggleAdb() {
        if (activity.isFinishing || activity.isDestroyed) return
        val action = SecurityNoticePolicy.adbToggleAction(adbEnabled)
        val enabling = action == "enable"
        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.adb_confirm_title)
            .setMessage(if (enabling) R.string.adb_confirm_enable_text else R.string.adb_confirm_disable_text)
            .setPositiveButton(if (enabling) R.string.adb_confirm_enable else R.string.adb_confirm_disable) { _, _ ->
                applyAdb(action)
            }
            .setNegativeButton(R.string.adb_confirm_cancel, null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
    }

    private fun applyAdb(action: String) {
        thread(isDaemon = true) {
            // The daemon repairs adbd synchronously and may take several seconds to answer.
            val resp = postJson("http://127.0.0.1:8080/api/system/wifi_adb", JSONObject().put("action", action).toString(), 20000)
            handler.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                val st = resp?.let { runCatching { JSONObject(it) }.getOrNull() }
                if (st == null) {
                    Toast.makeText(activity, R.string.adb_toggle_failed, Toast.LENGTH_SHORT).show()
                } else {
                    onStatus(st)
                }
            }
        }
    }

    private fun renderBanner(kind: SecurityNoticePolicy.Banner) {
        val tv = banner ?: return
        when (kind) {
            SecurityNoticePolicy.Banner.NONE -> tv.visibility = View.GONE
            SecurityNoticePolicy.Banner.RESIDUAL_ADB -> {
                tv.setText(R.string.security_banner_residual_adb)
                tv.visibility = View.VISIBLE
            }
            SecurityNoticePolicy.Banner.REBOOT_HINT -> {
                tv.setText(R.string.security_banner_reboot_hint)
                tv.visibility = View.VISIBLE
            }
        }
    }

    private fun renderAdbChip() {
        val tv = adbChipText ?: return
        val state = activity.getString(
            if (!adbKnown) R.string.adb_state_off
            else if (adbEnabled) R.string.adb_state_on else R.string.adb_state_off
        )
        tv.text = activity.getString(R.string.adb_toggle_label, state)
    }

    private fun postJson(url: String, body: String, timeoutMs: Int): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 900
                readTimeout = timeoutMs
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else null
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()
}
