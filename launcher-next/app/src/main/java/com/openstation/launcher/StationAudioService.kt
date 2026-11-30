package com.openstation.launcher

import android.app.Service
import android.content.Intent
import android.os.IBinder

/** Заглушка L0 (T-4): имя компонента из daemon-contract сохранено, логики нет (плеер — L2). */
class StationAudioService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}
