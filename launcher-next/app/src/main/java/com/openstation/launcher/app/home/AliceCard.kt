package com.openstation.launcher.app.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.tvFocusable
import com.openstation.launcher.design.fpx

/**
 * Карточка «Алиса» (AC-110): начальный фокус экрана, OK вызывает ассистента. Значок-кольцо, заголовок «Алиса»,
 * подсказка действия. Без связи — тёмный вид «Нет сети / Алиса недоступна» (фокусируется так же: фокус не прыгает).
 */
@Composable
fun AliceCard(available: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = PaperSignalTheme
    val bg = if (available) t.colors.accent else t.colors.card
    val fg = if (available) t.colors.onAccent else t.colors.text
    val secondary = if (available) t.colors.onAccent else t.colors.textSecondary
    Row(
        modifier.fillMaxHeight()
            .tvFocusable(t.shapes.card, onClick, focusKey = HomeKeys.ALICE)
            .background(bg, t.shapes.card)
            .padding(Tokens.PadCard.fpx)
            .semantics(mergeDescendants = true) { role = Role.Button },
        horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AssistantRing(140.fpx, fg, lit = if (available) 24 else 6)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Gap12.fpx)) {
            BasicText(
                stringResource(if (available) R.string.home_alice_label_ready else R.string.home_alice_label_offline).uppercase(),
                style = t.typography.label.copy(color = secondary),
            )
            BasicText(
                stringResource(if (available) R.string.home_alice_title else R.string.home_alice_offline_title),
                style = t.typography.titleLarge.copy(color = fg),
            )
            BasicText(
                stringResource(if (available) R.string.home_alice_prompt else R.string.home_alice_offline_hint),
                style = t.typography.caption.copy(color = secondary),
            )
            if (available) BasicText(stringResource(R.string.home_alice_hint), style = t.typography.caption.copy(color = secondary))
        }
    }
}
