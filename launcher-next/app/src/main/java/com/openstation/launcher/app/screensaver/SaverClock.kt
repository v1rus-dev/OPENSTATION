package com.openstation.launcher.app.screensaver

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import com.openstation.launcher.app.home.ClockState
import com.openstation.launcher.app.home.LiveText
import com.openstation.launcher.app.home.WeatherInfo
import com.openstation.launcher.app.home.formatTemp
import com.openstation.launcher.design.PaperFonts
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.SignalNumerals
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.fpx

object SaverTags {
    const val ROOT = "screensaver"
    const val CLOCK = "saver.clock"
    const val DATE = "saver.date"
    const val WEATHER = "saver.weather"
    const val NOW_PLAYING = "saver.now"
    const val NIGHT = "saver.night"
    const val SCRIM = "saver.scrim"
}

/** Размеры часов, fpx: «Точечные» — как в макете ТВ 05; для «Тонких» и «Моно» макет размера не задаёт. */
private fun clockSize(style: ClockStyle) = when (style) {
    ClockStyle.Dots -> 300f
    ClockStyle.Thin -> 280f
    ClockStyle.Mono -> 200f
}

@Composable
private fun clockTextStyle(style: ClockStyle): TextStyle {
    val unit = PaperSignalTheme.frame
    val size = clockSize(style)
    return remember(style, unit) {
        when (style) {
            // «Точечные» — всегда Doto, независимо от переключателя «Signal»: это выбранный стиль часов.
            ClockStyle.Dots -> SignalNumerals.style(unit, size, true).copy(lineHeight = unit.sp(size * 0.9f))
            ClockStyle.Thin -> TextStyle(
                fontFamily = PaperFonts.manropeLight, fontWeight = FontWeight(300),
                fontSize = unit.sp(size), lineHeight = unit.sp(size), letterSpacing = (-0.02).em,
            )
            ClockStyle.Mono -> TextStyle(
                fontFamily = PaperFonts.mono, fontWeight = FontWeight(600),
                fontSize = unit.sp(size), lineHeight = unit.sp(size), letterSpacing = 0.em,
            )
        }
    }
}

/** Метка заставки: Mono 30/600, трекинг .08em (tv.css `.sv-row`); регистр задаёт вызывающий. */
@Composable
fun saverLabelStyle(): TextStyle {
    val base = PaperSignalTheme.typography.mono
    val unit = PaperSignalTheme.frame
    return remember(base, unit) { base.copy(fontSize = unit.sp(30f), fontWeight = FontWeight(600), letterSpacing = 0.08.em) }
}

/** Блок часов заставки: время, затем (по слоям) дата и погода. Цвета — токены темы. */
@Composable
fun SaverClock(
    config: SaverConfig,
    clock: ClockState,
    weather: WeatherInfo?,
    modifier: Modifier = Modifier,
) {
    val t = PaperSignalTheme
    val horizontal = if (config.position == ClockPosition.Center) Alignment.CenterHorizontally else Alignment.Start
    val labelStyle = saverLabelStyle()
    Column(modifier, horizontalAlignment = horizontal) {
        LiveText(
            text = { clock.time },
            template = "00:00",
            style = clockTextStyle(config.style),
            color = t.colors.text,
            modifier = Modifier.testTag(SaverTags.CLOCK),
        )
        val weatherInfo = weather?.takeIf { config.showWeather }
        if (config.showDate || weatherInfo != null) {
            Spacer(Modifier.height(Tokens.Gap24.fpx))
            Row(horizontalArrangement = Arrangement.spacedBy(56.fpx), verticalAlignment = Alignment.CenterVertically) {
                if (config.showDate) {
                    LiveText(
                        text = { clock.date.uppercase() },
                        template = "ВОСКРЕСЕНЬЕ · 30 СЕНТЯБРЯ",
                        style = labelStyle,
                        color = t.colors.text,
                        modifier = Modifier.testTag(SaverTags.DATE),
                    )
                }
                if (weatherInfo != null) {
                    BasicText(
                        "${formatTemp(weatherInfo.tempC)} ${weatherInfo.conditionText}".uppercase(),
                        style = labelStyle.copy(color = t.colors.text),
                        maxLines = 1,
                        modifier = Modifier.testTag(SaverTags.WEATHER),
                    )
                }
            }
        }
    }
}
