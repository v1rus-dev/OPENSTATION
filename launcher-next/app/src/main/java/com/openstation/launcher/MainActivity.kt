package com.openstation.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.openstation.launcher.app.Destination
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
    private var destination by mutableStateOf(Destination.HOME)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        destination = IntentRouter.route(intent)
        setContent { PaperSignalTheme(container.settings.signalDigits) { LauncherApp(destination) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        destination = IntentRouter.route(intent)
    }
}
