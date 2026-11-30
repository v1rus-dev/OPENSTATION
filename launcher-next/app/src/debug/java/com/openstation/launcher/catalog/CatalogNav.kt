package com.openstation.launcher.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.openstation.launcher.app.StubLayer
import com.openstation.launcher.app.StubScreen
import com.openstation.launcher.app.TvPill
import com.openstation.launcher.app.nav.Layer
import com.openstation.launcher.app.nav.NavHost
import com.openstation.launcher.app.nav.Screen
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.FocusMemory
import com.openstation.launcher.design.focus.LocalFocusMemory
import com.openstation.launcher.design.fpx

/** Кнопки в трёх состояниях: обычная, с фокусом, ещё одна обычная — индикатор фокуса и масштаб 1,04. */
@Composable
fun CatalogFocusStates() = CatalogPage {
    val t = PaperSignalTheme
    val memory = remember { FocusMemory() }
    LaunchedEffect(Unit) { memory.requestFocus("f2") }
    BasicText("Состояния фокуса", style = t.typography.screenTitle.copy(color = t.colors.text))
    CompositionLocalProvider(LocalFocusMemory provides memory) {
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Gap48.fpx)) {
            TvPill("Обычная", "f1", Modifier.width(300.fpx)) {}
            TvPill("В фокусе", "f2", Modifier.width(300.fpx)) {}
            TvPill("Обычная", "f3", Modifier.width(300.fpx)) {}
        }
    }
}

/** Навигационные записи: экраны навигации на заглушках, чтобы снять кадр на устройстве. */
@Composable
fun CatalogNavScreen(screen: Screen, withMenu: Boolean = false) {
    val stack = remember { ScreenStack().also { s -> if (screen != Screen.HOME) s.push(screen); if (withMenu) s.pushLayer(Layer.Menu("menu-demo")) } }
    NavHost(stack, screenContent = { StubScreen(it, stack) }, layerContent = { StubLayer(it, stack) })
}
