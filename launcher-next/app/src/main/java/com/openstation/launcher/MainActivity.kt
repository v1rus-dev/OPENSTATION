package com.openstation.launcher

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.openstation.launcher.app.IntentRouter
import com.openstation.launcher.app.AppContainer
import com.openstation.launcher.app.LauncherApp
import com.openstation.launcher.app.installKeyInterceptor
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
        container.startSaver()
        // Клавиши заставки — до Compose: фокус не трогается, закрывающая клавиша не доходит до экрана.
        installKeyInterceptor { container.saverKeys.handle(it.keyCode, it.action == KeyEvent.ACTION_DOWN) }
        setContent {
            PaperSignalTheme(container.settings.signalDigits) {
                LauncherApp(container.screenStack, gate = container.gate, home = container.home, apps = container.apps, saver = container.saverSetup)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        container.stationSource.start()
        container.saverController.setForeground(true)
    }

    override fun onStop() {
        container.saverController.setForeground(false)
        container.stationSource.stop()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        container.saverController.close()
        // HOME (без компонента) → главный экран и закрытие всех слоёв; алиас → его экран.
        container.screenStack.openByAlias(IntentRouter.route(intent))
    }
}
