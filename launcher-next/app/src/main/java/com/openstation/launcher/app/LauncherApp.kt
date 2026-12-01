package com.openstation.launcher.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.openstation.launcher.app.confirm.ConfirmGate
import com.openstation.launcher.app.confirm.ConfirmLayer
import com.openstation.launcher.app.nav.NavHost
import com.openstation.launcher.app.nav.ScreenStack

/** Корень приложения: навигация по стеку экранов; слой подтверждения ([ConfirmGate]) рисуется поверх. */
@Composable
fun LauncherApp(stack: ScreenStack, gate: ConfirmGate = remember(stack) { ConfirmGate(stack) }) {
    NavHost(
        stack = stack,
        screenContent = { StubScreen(it, stack) },
        layerContent = { if (it.id == ConfirmGate.LAYER_ID) ConfirmLayer(gate) else StubLayer(it, stack) },
    )
}
