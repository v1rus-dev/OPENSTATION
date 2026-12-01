package com.openstation.launcher.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.openstation.launcher.app.apps.AppMenu
import com.openstation.launcher.app.apps.AppsKeys
import com.openstation.launcher.app.apps.AppsPlatform
import com.openstation.launcher.app.apps.AppsRepository
import com.openstation.launcher.app.apps.AppsScreen
import com.openstation.launcher.app.apps.AppsStateHolder
import com.openstation.launcher.app.apps.InstalledAppsSource
import com.openstation.launcher.app.apps.AppsPrefs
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
import com.openstation.launcher.app.screensaver.SaverSetup
import com.openstation.launcher.app.screensaver.ScreensaverHost
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.openstation.launcher.daemon.StationState
import com.openstation.launcher.daemon.StationStatus
import kotlinx.coroutines.Dispatchers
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
    apps: AppsStateHolder = rememberIdleApps(stack, gate),
    saver: SaverSetup? = null,
) {
    val open: (Screen) -> Unit = remember(stack) { { stack.push(it) } }
    val launchApp: (String) -> Unit = remember(apps) { { pkg -> apps.open(pkg) } }
    SaverFrame(saver, home, clock) { NavHost(
        stack = stack,
        screenContent = {
            when (it) {
                Screen.HOME -> HomeScreen(home, clock, open, onLaunchApp = launchApp)
                Screen.APPS -> AppsScreen(apps, stack)
                else -> StubScreen(it, stack)
            }
        },
        layerContent = {
            when (it.id) {
                ConfirmGate.LAYER_ID -> ConfirmLayer(gate)
                AppsKeys.MENU_LAYER -> AppMenu(apps, stack)
                else -> StubLayer(it, stack)
            }
        },
    ) }
}

/** Заставка поверх приложения; без [saver] (тесты навигации) — только содержимое. */
@Composable
private fun SaverFrame(saver: SaverSetup?, home: HomeStateHolder, clock: ClockState, content: @Composable () -> Unit) {
    if (saver == null) return content()
    val homeState by home.state.collectAsState()
    val wallpapers by saver.wallpapers.collectAsState()
    ScreensaverHost(saver.controller, saver.config, wallpapers, saver.decoder, clock, homeState.weather, homeState.nowPlaying, content = content)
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

/** Держатель «Приложений» с пустым источником (тесты навигации и записи каталога без своих данных): состояние «Приложений нет». */
@Composable
private fun rememberIdleApps(stack: ScreenStack, gate: ConfirmGate): AppsStateHolder {
    val scope = rememberCoroutineScope()
    return remember(scope, stack, gate) {
        val prefs = object : AppsPrefs {
            override var hiddenApps: Set<String> = emptySet()
            override var appOrder: List<String> = emptyList()
            override var pinnedApps: List<String> = emptyList()
            override var lastUsed: Map<String, Long> = emptyMap()
        }
        val repo = AppsRepository(scope, Dispatchers.Default, InstalledAppsSource { emptyList() }, prefs, cacheSync = {}, launcherPackage = "")
        val platform = object : AppsPlatform {
            override fun launch(pkg: String) = false
            override fun showDetails(pkg: String) = false
        }
        AppsStateHolder(scope, repo, gate, uninstall = { com.openstation.launcher.daemon.DaemonResult.Ok(Unit) }, platform = platform, io = Dispatchers.Default)
            .also { it.start() }
    }
}
