package com.openstation.launcher.app

import androidx.compose.runtime.Composable
import com.openstation.launcher.app.nav.NavHost
import com.openstation.launcher.app.nav.ScreenStack

/** Корень приложения: навигация по стеку экранов. */
@Composable
fun LauncherApp(stack: ScreenStack) {
    NavHost(
        stack = stack,
        screenContent = { StubScreen(it, stack) },
        layerContent = { StubLayer(it, stack) },
    )
}
