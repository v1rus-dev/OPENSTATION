package com.openstation.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.openstation.launcher.app.IntentRouter
import com.openstation.launcher.app.AppContainer
import com.openstation.launcher.app.LauncherApp
import com.openstation.launcher.design.PaperSignalTheme

/**
 * Единственная Activity лаунчера. Экран выбирается только по имени компонента-алиаса ([IntentRouter]); extras
 * входящего Intent не читаются (AC-143).
 */
class MainActivity : ComponentActivity() {
    private val container by lazy { AppContainer(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container.screenStack.openByAlias(IntentRouter.route(intent))
        container.startApps()
        setContent {
            PaperSignalTheme(container.settings.signalDigits) {
                LauncherApp(container.screenStack, gate = container.gate, home = container.home, apps = container.apps)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        container.stationSource.start()
    }

    override fun onStop() {
        container.stationSource.stop()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // HOME (без компонента) → главный экран и закрытие всех слоёв; алиас → его экран.
        container.screenStack.openByAlias(IntentRouter.route(intent))
    }
}
