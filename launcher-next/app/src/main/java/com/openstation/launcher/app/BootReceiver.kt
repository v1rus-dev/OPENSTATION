package com.openstation.launcher.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Приёмник загрузки. Не экспортирован (манифест), действие проверяется и в коде (AC-143): чужой явный Intent
 * с другим действием игнорируется. Запуск службы станции — L3 (AC-124); пока служба — заглушка, стартовать нечего.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!isBootAction(intent.action)) return
    }

    companion object {
        fun isBootAction(action: String?): Boolean =
            action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_LOCKED_BOOT_COMPLETED
    }
}
