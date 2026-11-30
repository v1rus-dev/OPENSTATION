package com.openstation.launcher.design

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em

/**
 * «Signal · точечные цифры» (AC-107): включено — Doto 800 (точечная матрица, табличные цифры, трекинг 0);
 * выключено — Manrope 800 с трекингом −0,02em. Размер, цвет и раскладка не меняются; кольцо и точечные мотивы
 * переключателем не затрагиваются. Применяется ко всем цифровым стилям (часы, температура, проценты, код, таймер).
 */
object SignalNumerals {
    /** Размеры цифровых стилей, fpx. */
    const val Clock = 150f
    const val Temperature = 96f
    const val ValueLarge = 72f
    const val ValueMedium = 64f
    const val Timer = 120f
    const val Code = 240f

    fun family(signalOn: Boolean): FontFamily = if (signalOn) PaperFonts.doto else PaperFonts.manrope

    fun style(unit: FrameUnit, sizeFpx: Float, signalOn: Boolean): TextStyle = TextStyle(
        fontFamily = family(signalOn),
        fontWeight = FontWeight.ExtraBold,
        fontSize = unit.sp(sizeFpx),
        // Межстрочный интервал 1: цифры без «воздуха» (как .doto в styles.css).
        lineHeight = unit.sp(sizeFpx),
        letterSpacing = if (signalOn) 0.em else (-0.02).em,
        fontFeatureSettings = if (signalOn) "tnum" else null,
    )
}
