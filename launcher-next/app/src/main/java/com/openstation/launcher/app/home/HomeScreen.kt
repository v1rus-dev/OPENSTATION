package com.openstation.launcher.app.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.openstation.launcher.app.nav.Screen
import com.openstation.launcher.catalog.RecompositionProbe
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.tvFocusable
import com.openstation.launcher.design.fpx

/**
 * Главный экран (AC-110, кадр ТВ 01): верхняя строка и фиксированная колонка рядов из [HomeRowModel.build].
 * Вложенных ленивых списков нет. Время читается только в фазе отрисовки ([LiveText]), поэтому тик часов не
 * рекомпозирует ни корень, ни ряды (метрика `recomp_check.py`). Начальный фокус — «Алиса» (`Screen.HOME`).
 *
 * Состояния (матрица H-*): loading — содержимое без погоды/статусов и без баннера (ASSUMPTION в progress.md);
 * нет связи — баннер в слоте верхней строки (не фокусируется, фокус не переносится); нет погоды — блок скрыт;
 * нет приложений — плитка «Все приложения». Back на главном ничего не делает (`NavHost`).
 */
@Composable
fun HomeScreen(
    holder: HomeStateHolder,
    clock: ClockState,
    onOpen: (Screen) -> Unit,
    onLaunchApp: (String) -> Unit = NoLaunch,
    onChip: (String, String) -> Unit = NoChip,
) {
    RecompositionProbe("home.root")
    val state by holder.state.collectAsState()
    val rows = remember(state) { HomeRowModel.build(state) }
    val actions = remember(holder, onOpen, onLaunchApp, onChip) {
        HomeActions(onAlice = { holder.onAlice() }, onOpen = onOpen, onLaunchApp = onLaunchApp, onChip = onChip, player = holder.player)
    }
    LaunchedEffect(clock) { clock.run() }
    val compact = state.extraRows.isNotEmpty()
    Column(
        Modifier.fillMaxSize().testTag(Screen.HOME.tag).padding(horizontal = Tokens.MarginX.fpx, vertical = Tokens.MarginY.fpx),
        verticalArrangement = Arrangement.spacedBy((if (compact) Tokens.Gap16 else Tokens.Gap32).fpx),
    ) {
        TopBar(clock, state.weather, state.status, state.banner, compact)
        rows.forEach { row -> key(row.key) { HomeRow(row, actions) } }
    }
}

private val NoLaunch: (String) -> Unit = {}
private val NoChip: (String, String) -> Unit = { _, _ -> }

/** Один ряд по описанию. Новый вид ряда — новая ветка здесь, остальные ряды не затрагиваются. */
@Composable
private fun HomeRow(row: HomeRowModel, actions: HomeActions) {
    RecompositionProbe("home.row.${row.key}")
    when (row) {
        is HomeRowModel.Hero -> Row(
            Modifier.fillMaxWidth().height((if (row.compact) 250f else 300f).fpx),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx),
        ) {
            AliceCard(row.aliceAvailable, actions.onAlice, Modifier.weight(5f))
            NowPlayingCard(row.nowPlaying, row.compact, actions.player, Modifier.weight(7f))
        }
        is HomeRowModel.Apps -> AppsRow(row.apps, row.compact, actions.onLaunchApp) { actions.onOpen(Screen.APPS) }
        is HomeRowModel.Chips -> ChipsRow(row, actions.onChip)
        HomeRowModel.Quick -> QuickAccessRow(actions.onOpen)
    }
}

/** Ряд пилюль с заголовком слева (умный дом: «Избранное», «Сценарии»). */
@Composable
private fun ChipsRow(row: HomeRowModel.Chips, onChip: (String, String) -> Unit) {
    val t = PaperSignalTheme
    Row(Modifier.fillMaxWidth().height(72.fpx), horizontalArrangement = Arrangement.spacedBy(Tokens.Gap16.fpx), verticalAlignment = Alignment.CenterVertically) {
        BasicText(row.title.uppercase(), style = t.typography.label.copy(color = t.colors.textSecondary), modifier = Modifier.width(240.fpx), maxLines = 2)
        row.items.forEach { item ->
            key(item.id) {
                Row(
                    Modifier.weight(1f).height(72.fpx)
                        .tvFocusable(t.shapes.pill, { onChip(row.key, item.id) }, focusKey = HomeKeys.chip(row.key, item.id))
                        .background(t.colors.card, t.shapes.pill)
                        .semantics(mergeDescendants = true) { role = Role.Button },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) { BasicText(item.label, style = t.typography.bodyStrong.copy(color = t.colors.text), maxLines = 1) }
            }
        }
    }
}
