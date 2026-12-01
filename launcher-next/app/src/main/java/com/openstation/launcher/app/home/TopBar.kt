package com.openstation.launcher.app.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.openstation.launcher.R
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.fpx
import kotlin.math.abs

/**
 * Верхняя строка главного: часы и дата слева, баннер в середине (слот фиксированной высоты — появление баннера
 * не сдвигает ряды), погода и статусы справа. Ничего здесь не фокусируется. Нет погоды — блок скрыт (H-06).
 */
@Composable
fun TopBar(clock: ClockState, weather: WeatherInfo?, status: StatusInfo, banner: HomeBanner?, compact: Boolean) {
    val t = PaperSignalTheme
    Row(
        Modifier.fillMaxWidth().height((if (compact) 150f else 200f).fpx),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            LiveText(
                text = { clock.time },
                template = if (clock.withSeconds) "00:00:00" else "00:00",
                style = t.typography.numeral(CLOCK_SIZE),
                color = t.colors.text,
                modifier = Modifier.testTag(CLOCK_TAG),
                probe = "home.clock",
            )
            Spacer(Modifier.height(Tokens.Gap12.fpx))
            // Метка `.tl`: верхний регистр; образец — самая длинная дата.
            LiveText(
                text = { clock.date.uppercase() },
                template = "ВОСКРЕСЕНЬЕ · 30 СЕНТЯБРЯ",
                style = t.typography.label,
                color = t.colors.textSecondary,
                modifier = Modifier.testTag(DATE_TAG),
            )
        }
        Box(Modifier.weight(1f).padding(horizontal = Tokens.Gap32.fpx), contentAlignment = Alignment.Center) {
            if (banner is HomeBanner.Offline) ConnectionBanner()
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Tokens.Gap12.fpx)) {
            if (weather != null) WeatherBlock(weather)
            StatusRow(status)
        }
    }
}

private const val CLOCK_SIZE = 120f
const val CLOCK_TAG = "home.clock"
const val DATE_TAG = "home.date"
const val WEATHER_TAG = "home.weather"

/** «−3°»: настоящий минус (U+2212), как в макете. */
internal fun formatTemp(tempC: Int): String = if (tempC < 0) "−${abs(tempC)}°" else "$tempC°"

@Composable
private fun WeatherBlock(w: WeatherInfo) {
    val t = PaperSignalTheme
    Row(
        Modifier.testTag(WEATHER_TAG).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(formatTemp(w.tempC), style = t.typography.numeral(88f).copy(color = t.colors.text))
        Column {
            BasicText(w.conditionText, style = t.typography.bodyStrong.copy(color = t.colors.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(w.city.uppercase(), style = t.typography.label.copy(color = t.colors.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Wi-Fi, «Микрофон выключен», громкость: значок + подпись (статус не только цветом, AC-113). */
@Composable
private fun StatusRow(s: StatusInfo) {
    val t = PaperSignalTheme
    Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx), verticalAlignment = Alignment.CenterVertically) {
        if (s.wifi) StatusItem(HomeIcon.Wifi, stringResource(R.string.home_status_wifi), t.colors.textSecondary, "home.status.wifi")
        if (s.micMuted) StatusItem(HomeIcon.MicOff, stringResource(R.string.home_status_mic_muted), t.colors.warning, "home.status.mic")
        s.volumePercent?.let { StatusItem(HomeIcon.Volume, stringResource(R.string.home_status_volume, it), t.colors.textSecondary, "home.status.volume") }
    }
}

@Composable
private fun StatusItem(icon: HomeIcon, label: String, tint: Color, tag: String) {
    val t = PaperSignalTheme
    Row(
        Modifier.testTag(tag).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Tokens.Gap12.fpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeIconView(icon, 32.fpx, tint)
        BasicText(label, style = t.typography.caption.copy(color = tint), maxLines = 1)
    }
}
