package com.openstation.launcher.app.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.openstation.launcher.R
import com.openstation.launcher.app.nav.Screen
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.tvFocusable
import com.openstation.launcher.design.fpx

/** Быстрый доступ (AC-110): «Музыка», «Приложения», «Таймеры», «Настройки» открывают экраны. */
@Composable
fun QuickAccessRow(onOpen: (Screen) -> Unit) {
    val t = PaperSignalTheme
    Column {
        BasicText(
            stringResource(R.string.home_quick_label).uppercase(),
            style = t.typography.label.copy(color = t.colors.textSecondary),
            modifier = Modifier.padding(bottom = 14.fpx),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx)) {
            QuickTile(HomeIcon.Music, R.string.screen_music, HomeKeys.QUICK_MUSIC, Screen.MUSIC, onOpen, Modifier.weight(1f))
            QuickTile(HomeIcon.Apps, R.string.screen_apps, HomeKeys.QUICK_APPS, Screen.APPS, onOpen, Modifier.weight(1f))
            QuickTile(HomeIcon.Timer, R.string.screen_timers, HomeKeys.QUICK_TIMERS, Screen.TIMERS, onOpen, Modifier.weight(1f))
            QuickTile(HomeIcon.Cog, R.string.screen_settings, HomeKeys.QUICK_SETTINGS, Screen.SETTINGS, onOpen, Modifier.weight(1f))
        }
    }
}

@Composable
private fun QuickTile(icon: HomeIcon, label: Int, key: String, target: Screen, onOpen: (Screen) -> Unit, modifier: Modifier) {
    val t = PaperSignalTheme
    Row(
        modifier.height(120.fpx)
            .tvFocusable(t.shapes.card, { onOpen(target) }, focusKey = key)
            .background(t.colors.card, t.shapes.card)
            .semantics(mergeDescendants = true) { role = Role.Button },
        horizontalArrangement = Arrangement.spacedBy(20.fpx, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeIconView(icon, 48.fpx, t.colors.text)
        BasicText(stringResource(label), style = t.typography.titleSmall.copy(color = t.colors.text), maxLines = 1)
    }
}
