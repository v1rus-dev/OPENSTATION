package com.openstation.launcher.app.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.openstation.launcher.R
import com.openstation.launcher.catalog.RecompositionProbe
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.tvFocusable
import com.openstation.launcher.design.fpx

/**
 * Ряд «Приложения» (AC-110, H-08/H-09): до [MAX_HOME_APPS] плиток в обычном `Row` (ряд короткий — ленивый список
 * не нужен); ширина плитки постоянна, недостающие места пусты. Нет приложений — одна плитка «Все приложения».
 * Каждая плитка — отдельная функция: при переходе фокуса рекомпозируются только уходящая и получающая плитки.
 */
@Composable
fun AppsRow(apps: List<HomeApp>, compact: Boolean, onLaunch: (String) -> Unit, onOpenAll: () -> Unit) {
    val t = PaperSignalTheme
    Column {
        BasicText(
            stringResource(R.string.home_apps_label).uppercase(),
            style = t.typography.label.copy(color = t.colors.textSecondary),
            modifier = Modifier.padding(bottom = 14.fpx),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx)) {
            if (apps.isEmpty()) {
                AppTile("all", stringResource(R.string.home_apps_all), null, compact, HomeKeys.APPS_ALL, Modifier.weight(1f), onOpenAll)
            } else {
                apps.forEach { app ->
                    key(app.id) { AppTile(app.id, app.label, app, compact, HomeKeys.app(app.id), Modifier.weight(1f)) { onLaunch(app.id) } }
                }
            }
            val free = MAX_HOME_APPS - maxOf(apps.size, 1)
            if (free > 0) Spacer(Modifier.weight(free.toFloat()))
        }
    }
}

@Composable
private fun AppTile(id: String, label: String, app: HomeApp?, compact: Boolean, focusKey: String, modifier: Modifier, onClick: () -> Unit) {
    RecompositionProbe("home.tile.$id")
    val t = PaperSignalTheme
    Column(
        modifier.height((if (compact) 112f else 148f).fpx)
            .tvFocusable(t.shapes.card, onClick, focusKey = focusKey)
            .background(t.colors.card, t.shapes.card)
            .padding(horizontal = 10.fpx)
            .semantics(mergeDescendants = true) { role = Role.Button },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.fpx else Tokens.Gap12.fpx, Alignment.CenterVertically),
    ) {
        AppIcon(app, label, if (compact) 56f else 72f)
        BasicText(
            label,
            style = t.typography.caption.copy(color = t.colors.text, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Значок приложения; источник не дал Drawable — первая буква названия на плашке из темы. */
@Composable
private fun AppIcon(app: HomeApp?, label: String, sizeFpx: Float) {
    val t = PaperSignalTheme
    val drawable = app?.icon
    if (drawable != null) {
        Canvas(Modifier.size(sizeFpx.fpx)) {
            drawIntoCanvas {
                drawable.setBounds(0, 0, size.width.toInt(), size.height.toInt())
                drawable.draw(it.nativeCanvas)
            }
        }
    } else {
        Box(Modifier.size(sizeFpx.fpx).background(t.colors.cardInset, t.shapes.cover), contentAlignment = Alignment.Center) {
            val glyph = label.firstOrNull()?.uppercaseChar()?.toString() ?: ""
            if (app == null) HomeIconView(HomeIcon.Apps, (sizeFpx * 0.55f).fpx, t.colors.text)
            else BasicText(glyph, style = t.typography.titleMedium.copy(color = t.colors.text))
        }
    }
}
