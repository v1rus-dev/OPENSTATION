package com.openstation.launcher.app.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.openstation.launcher.R
import com.openstation.launcher.app.nav.LAYER_INITIAL_FOCUS
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.tvFocusable
import com.openstation.launcher.design.fpx

/**
 * Меню плитки по долгому OK (AC-111, кадр ТВ 08): слой-меню поверх сетки. Пункты — [MenuItem]; первый («Открыть»)
 * получает начальный фокус слоя, «Удалить» — последний, опасный. Закрепление меняет подпись («Закрепить на главном» /
 * «Открепить»). Выбор пункта закрывает слой и выполняет действие; Back закрывает слой, фокус возвращается на плитку.
 */
@Composable
fun AppMenu(holder: AppsStateHolder, stack: ScreenStack) {
    val t = PaperSignalTheme
    val pkg by holder.menuPkg.collectAsState()
    val state by holder.state.collectAsState()
    val p = pkg ?: return
    val entry = (state as? AppsState.Content)?.apps?.firstOrNull { it.pkg == p }
    Box(Modifier.fillMaxSize().testTag("layer-" + AppsKeys.MENU_LAYER), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(620.fpx).background(t.colors.card, t.shapes.card).padding(Tokens.PadMenu.fpx),
            verticalArrangement = Arrangement.spacedBy(Tokens.Gap12.fpx),
        ) {
            BasicText(
                stringResource(R.string.apps_menu_title, entry?.label ?: p).uppercase(),
                style = t.typography.label.copy(color = t.colors.textSecondary),
                modifier = Modifier.padding(horizontal = Tokens.Gap16.fpx, vertical = Tokens.Gap12.fpx),
                maxLines = 1,
            )
            MenuItem.entries.forEachIndexed { i, item ->
                val label = when (item) {
                    MenuItem.Open -> R.string.apps_menu_open
                    MenuItem.Pin -> if (entry?.pinned == true) R.string.apps_menu_unpin else R.string.apps_menu_pin
                    MenuItem.Move -> R.string.apps_menu_move
                    MenuItem.Hide -> R.string.apps_menu_hide
                    MenuItem.About -> R.string.apps_menu_about
                    MenuItem.Delete -> R.string.apps_menu_delete
                }
                MenuRow(
                    text = stringResource(label),
                    danger = item == MenuItem.Delete,
                    focusKey = if (i == 0) LAYER_INITIAL_FOCUS else AppsKeys.menuItem(item),
                ) {
                    stack.dismissLayer()
                    holder.onMenuItem(item, p)
                }
            }
        }
    }
}

@Composable
private fun MenuRow(text: String, danger: Boolean, focusKey: String, onClick: () -> Unit) {
    val t = PaperSignalTheme
    Row(
        Modifier.fillMaxWidth().height(Tokens.MenuItemHeight.fpx)
            .tvFocusable(t.shapes.row, onClick, focusKey = focusKey)
            .background(t.colors.button, t.shapes.row)
            .padding(horizontal = Tokens.PillPadX.fpx)
            .semantics(mergeDescendants = true) { role = Role.Button },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        BasicText(text, style = t.typography.bodyStrong.copy(color = if (danger) t.colors.error else t.colors.text), maxLines = 1)
        // Опасное действие помечено и словом, не только цветом.
        if (danger) BasicText(stringResource(R.string.apps_menu_danger), style = t.typography.label.copy(color = t.colors.error))
    }
}
