package com.openstation.launcher.app

import android.content.Context
import com.openstation.launcher.app.home.DaemonWeatherSource
import com.openstation.launcher.app.home.FixedHomeAppsSource
import com.openstation.launcher.app.home.FixedNowPlayingSource
import com.openstation.launcher.app.home.HomeStateHolder
import com.openstation.launcher.app.home.WifiStatusSource
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.app.settings.SettingsStore
import com.openstation.launcher.daemon.AssistButtonAction
import com.openstation.launcher.daemon.DaemonClient
import com.openstation.launcher.daemon.StationStateSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Ручное DI (plan §6): одно место, где собираются держатели состояния. Живёт столько же, сколько процесс UI;
 * ViewModel-Compose не используется.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings: SettingsStore by lazy { SettingsStore.create(appContext) }

    /** Стек экранов: один на Activity (смена конфигурации обрабатывается без пересоздания, configChanges). */
    val screenStack = ScreenStack()

    val daemon: DaemonClient by lazy { DaemonClient() }

    /** Опрос `/api/status`; запускается и останавливается Activity (`onStart`/`onStop`). */
    val stationSource: StationStateSource by lazy { StationStateSource(daemon, scope) }

    /** Главный экран (T-14). Приложения и трек — пустые источники до T-15 и L3. */
    val home: HomeStateHolder by lazy {
        val assist = AssistButtonAction(daemon)
        HomeStateHolder(
            scope = scope,
            station = stationSource.state,
            nowPlaying = FixedNowPlayingSource(),
            apps = FixedHomeAppsSource(),
            weather = DaemonWeatherSource(daemon, scope),
            wifi = WifiStatusSource(appContext).connected,
            assist = { assist.run() },
        )
    }
}
