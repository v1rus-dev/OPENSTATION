package com.openstation.launcher.app.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter

/**
 * Приёмник `PACKAGE_ADDED/REMOVED/CHANGED`. Регистрируется в рантайме ([register]) на время жизни процесса UI и в
 * манифест не попадает (AC-143: экспортированных компонентов не добавляем). Данные события (имя пакета) не читаются:
 * любое событие — повод обновить список.
 */
class PackageEventsReceiver(private val onChange: () -> Unit) : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in ACTIONS) onChange()
    }

    fun register(context: Context) {
        val filter = IntentFilter().apply {
            ACTIONS.forEach { addAction(it) }
            addDataScheme("package")
        }
        context.applicationContext.registerReceiver(this, filter)
    }

    fun unregister(context: Context) {
        runCatching { context.applicationContext.unregisterReceiver(this) }
    }

    companion object {
        val ACTIONS = setOf(Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED, Intent.ACTION_PACKAGE_CHANGED)
    }
}
