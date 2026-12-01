package com.openstation.launcher.app.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.openstation.launcher.R
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.tvFocusable
import com.openstation.launcher.design.fpx

/**
 * «Сейчас играет» (AC-110). Пусто (L1) — «Ничего не играет» и небольшая кнопка «Моя волна»; с треком — название,
 * исполнитель, четыре кнопки управления и полоса прогресса. Команды — [PlayerCommands].
 */
@Composable
fun NowPlayingCard(nowPlaying: NowPlaying?, compact: Boolean, player: PlayerCommands, modifier: Modifier = Modifier) {
    val t = PaperSignalTheme
    Row(
        modifier.fillMaxHeight().background(t.colors.card, t.shapes.card).padding(Tokens.PadCard.fpx),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(if (compact) 160f else 188f, idle = nowPlaying == null)
        Column(Modifier.weight(1f)) {
            if (nowPlaying == null) IdleContent(player) else PlayingContent(nowPlaying, player)
        }
    }
}

@Composable
private fun Cover(sizeFpx: Float, idle: Boolean) {
    val t = PaperSignalTheme
    Box(Modifier.size(sizeFpx.fpx).background(t.colors.cardInset, t.shapes.cover), contentAlignment = Alignment.Center) {
        // Обложки в L1 нет: значок ноты вместо неё (декоративный, смысл — в тексте рядом).
        HomeIconView(HomeIcon.Music, (sizeFpx * 0.4f).fpx, if (idle) t.colors.textSecondary else t.colors.text)
    }
}

@Composable
private fun IdleContent(player: PlayerCommands) {
    val t = PaperSignalTheme
    BasicText(stringResource(R.string.home_np_label_idle).uppercase(), style = t.typography.label.copy(color = t.colors.textSecondary))
    BasicText(stringResource(R.string.home_np_idle_title), style = t.typography.titleSmall.copy(color = t.colors.text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = Tokens.Gap12.fpx))
    BasicText(stringResource(R.string.home_np_idle_hint), style = t.typography.caption.copy(color = t.colors.textSecondary), modifier = Modifier.padding(top = 4.fpx))
    Row(
        Modifier.padding(top = Tokens.Gap16.fpx).height(Tokens.PillXsHeight.fpx)
            .tvFocusable(t.shapes.pill, { player.myWave() }, focusKey = HomeKeys.NP_WAVE)
            .background(t.colors.button, t.shapes.pill)
            .padding(horizontal = Tokens.Gap24.fpx)
            .semantics(mergeDescendants = true) { role = Role.Button },
        horizontalArrangement = Arrangement.spacedBy(Tokens.Gap12.fpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeIconView(HomeIcon.Music, 30.fpx, t.colors.text)
        BasicText(stringResource(R.string.home_np_my_wave), style = t.typography.bodyStrong.copy(color = t.colors.text))
    }
}

@Composable
private fun PlayingContent(np: NowPlaying, player: PlayerCommands) {
    val t = PaperSignalTheme
    BasicText(np.source.uppercase(), style = t.typography.label.copy(color = t.colors.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    BasicText(np.title, style = t.typography.titleSmall.copy(color = t.colors.text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.fpx))
    BasicText(np.artist, style = t.typography.caption.copy(color = t.colors.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    Row(Modifier.padding(top = Tokens.Gap16.fpx).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Gap12.fpx), verticalAlignment = Alignment.CenterVertically) {
        CircleControl(HomeIcon.Prev, stringResource(R.string.home_np_prev), HomeKeys.NP_PREV, false) { player.previous() }
        CircleControl(
            if (np.playing) HomeIcon.Pause else HomeIcon.Play,
            stringResource(if (np.playing) R.string.home_np_pause else R.string.home_np_play),
            HomeKeys.NP_PLAY, true,
        ) { player.playPause() }
        CircleControl(HomeIcon.Next, stringResource(R.string.home_np_next), HomeKeys.NP_NEXT, false) { player.next() }
        CircleControl(HomeIcon.Heart, stringResource(R.string.home_np_like), HomeKeys.NP_LIKE, false) { player.like() }
        Box(Modifier.weight(1f).height(Tokens.ProgressHeight.fpx).background(t.colors.track, t.shapes.pill)) {
            Box(Modifier.fillMaxWidth(np.progress.coerceIn(0f, 1f)).fillMaxHeight().background(t.colors.text, t.shapes.pill))
        }
    }
}

/** Круглая кнопка управления 64 fpx; `contentDescription` обязателен — значок без подписи. */
@Composable
private fun CircleControl(icon: HomeIcon, description: String, key: String, accent: Boolean, onClick: () -> Unit) {
    val t = PaperSignalTheme
    Box(
        Modifier.size(Tokens.CircleButtonXs.fpx)
            .tvFocusable(t.shapes.circle, onClick, focusKey = key)
            .background(if (accent) t.colors.accent else t.colors.button, t.shapes.circle)
            .semantics { contentDescription = description; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) { HomeIconView(icon, 32.fpx, if (accent) t.colors.onAccent else t.colors.text) }
}
