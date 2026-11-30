package com.openstation.launcher.app

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import com.openstation.launcher.R
import com.openstation.launcher.daemon.AssistButtonAction
import com.openstation.launcher.daemon.DaemonClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Перехватывает ASSIST / VOICE_COMMAND и передаёт триггер демону (`AssistButtonAction`). Минимальная версия (T-9):
 * extras входящего Intent не читаются (AC-143); экран закрывается сразу, запрос живёт в процессном скоупе.
 */
class VoiceAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Toast.makeText(this, R.string.assist_toast, Toast.LENGTH_SHORT).show()
        // Activity экспортирована: не чаще одного триггера за раз и раз в [MIN_INTERVAL_MS] (защита от цикла запусков).
        val now = SystemClock.elapsedRealtime()
        if (busy.compareAndSet(false, true)) {
            if (now - lastTriggerAt >= MIN_INTERVAL_MS) {
                lastTriggerAt = now
                processScope.launch {
                    try { AssistButtonAction(DaemonClient()).run() } finally { busy.set(false) }
                }
            } else {
                busy.set(false)
            }
        }
        finish()
    }

    private companion object {
        // Запрос должен пережить Activity, которая закрывается сразу; вызовы DaemonClient сами уходят на IO.
        val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val busy = AtomicBoolean(false)
        const val MIN_INTERVAL_MS = 2_500L
        @Volatile var lastTriggerAt = -MIN_INTERVAL_MS
    }
}
