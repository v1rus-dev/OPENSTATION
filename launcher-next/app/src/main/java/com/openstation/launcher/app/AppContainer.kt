package com.openstation.launcher.app

import android.content.Context
import com.openstation.launcher.app.settings.SettingsStore

/**
 * Ручное DI (plan §6): одно место, где собираются держатели состояния. Живёт столько же, сколько процесс UI;
 * ViewModel-Compose не используется.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val settings: SettingsStore by lazy { SettingsStore.create(appContext) }
}
