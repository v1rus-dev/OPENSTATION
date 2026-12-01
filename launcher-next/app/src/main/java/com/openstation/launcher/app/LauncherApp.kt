package com.openstation.launcher.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.openstation.launcher.app.confirm.ConfirmGate
import com.openstation.launcher.app.confirm.ConfirmLayer
import com.openstation.launcher.app.home.ClockState
import com.openstation.launcher.app.home.FixedHomeAppsSource
import com.openstation.launcher.app.home.FixedNowPlayingSource
import com.openstation.launcher.app.home.FixedWeatherSource
import com.openstation.launcher.app.home.HomeScreen
import com.openstation.launcher.app.home.HomeStateHolder
import com.openstation.launcher.app.nav.NavHost
import com.openstation.launcher.app.nav.Screen
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.daemon.StationState
import com.openstation.launcher.daemon.StationStatus
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Корень приложения: навигация по стеку экранов; слой подтверждения ([ConfirmGate]) рисуется поверх.
 * [home] по умолчанию — держатель с пустыми источниками (для тестов навигации); приложение передаёт настоящий.
 */
@Composable
fun LauncherApp(
    stack: ScreenStack,
    gate: ConfirmGate = remember(stack) { ConfirmGate(stack) },
    home: HomeStateHolder = rememberIdleHome(),
    clock: ClockState = remember { ClockState() },
) {
    val open: (Screen) -> Unit = remember(stack) { { stack.push(it) } }
    NavHost(
        stack = stack,
        screenContent = { if (it == Screen.HOME) HomeScreen(home, clock, open) else StubScreen(it, stack) },
        layerContent = { if (it.id == ConfirmGate.LAYER_ID) ConfirmLayer(gate) else StubLayer(it, stack) },
    )
}

@Composable
private fun rememberIdleHome(): HomeStateHolder {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        HomeStateHolder(
            scope, MutableStateFlow(StationState.Connected(StationStatus())),
            FixedNowPlayingSource(), FixedHomeAppsSource(), FixedWeatherSource(), assist = {},
        )
    }
}
