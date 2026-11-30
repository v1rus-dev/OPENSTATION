package com.openstation.launcher.daemon

import android.util.Log

/**
 * Приёмник логов `:daemon`. В сообщения попадают только метод, путь (без query), код и длительность;
 * тела запросов/ответов и значения заголовков не передаются (проверяет `DaemonClientTest`).
 */
interface DaemonLogger {
    fun d(message: String)
    fun w(message: String)

    object Android : DaemonLogger {
        private const val TAG = "Daemon"
        override fun d(message: String) { Log.d(TAG, message) }
        override fun w(message: String) { Log.w(TAG, message) }
    }
}
