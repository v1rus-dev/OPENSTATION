package com.openstation.launcher.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.openstation.launcher.R
import com.openstation.launcher.app.nav.Layer
import com.openstation.launcher.app.nav.LAYER_INITIAL_FOCUS
import com.openstation.launcher.app.nav.Screen
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.tvFocusable
import com.openstation.launcher.design.fpx

internal const val MENU_DEMO = "menu-demo"

private fun Screen.titleRes(): Int = when (this) {
    Screen.HOME -> R.string.screen_home
    Screen.APPS -> R.string.screen_apps
    Screen.MUSIC -> R.string.screen_music
    Screen.TIMERS -> R.string.screen_timers
    Screen.SETTINGS -> R.string.screen_settings
    Screen.YANDEX_MUSIC -> R.string.screen_yandex_music
    Screen.REMOTE_SETUP -> R.string.screen_remote_setup
}

/** Кнопка-пилюля (80 fpx) с фокусом ТВ. */
@Composable
internal fun TvPill(text: String, focusKey: String, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val t = PaperSignalTheme
    Box(
        modifier.height(Tokens.PillHeight.fpx).defaultMinSize(minWidth = 240.fpx)
            .tvFocusable(t.shapes.pill, onClick, onLongClick, focusKey)
            .background(t.colors.button, t.shapes.pill)
            .padding(horizontal = Tokens.PillPadX.fpx),
        contentAlignment = Alignment.Center,
    ) { BasicText(text, style = t.typography.bodyStrong.copy(color = t.colors.text)) }
}

/**
 * Временный экран L1: заглушка «Появится позже» с Back. Главный — `HomeScreen` (T-14); настоящие остальные экраны —
 * T-15 и далее.
 */
@Composable
fun StubScreen(screen: Screen, stack: ScreenStack) {
    val t = PaperSignalTheme
    Column(
        Modifier.fillMaxSize().testTag(screen.tag).padding(horizontal = Tokens.MarginX.fpx, vertical = Tokens.MarginY.fpx),
        verticalArrangement = Arrangement.spacedBy(Tokens.Gap28.fpx),
    ) {
        BasicText(stringResource(screen.titleRes()), style = t.typography.screenTitle.copy(color = t.colors.text))
        BasicText(stringResource(R.string.placeholder_soon), style = t.typography.body.copy(color = t.colors.textSecondary))
        // Долгое OK на «Назад» открывает демо-меню: проверка слоёв навигации (AC-109) на экранах-заглушках.
        TvPill(stringResource(R.string.action_back), "back", onLongClick = { stack.pushLayer(Layer.Menu(MENU_DEMO)) }) { stack.back() }
    }
}

/** Слой-меню для проверки навигации: один пункт «Закрыть». */
@Composable
fun StubLayer(layer: Layer, stack: ScreenStack) {
    val t = PaperSignalTheme
    Box(Modifier.fillMaxSize().testTag("layer-" + layer.id), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(620.fpx).background(t.colors.card, t.shapes.card).padding(Tokens.PadMenu.fpx),
            verticalArrangement = Arrangement.spacedBy(Tokens.Gap12.fpx),
        ) {
            BasicText(stringResource(R.string.menu_title), style = t.typography.label.copy(color = t.colors.textSecondary))
            TvPill(stringResource(R.string.menu_close), LAYER_INITIAL_FOCUS, Modifier.fillMaxWidth().height(Tokens.MenuItemHeight.fpx)) { stack.dismissLayer() }
        }
    }
}
