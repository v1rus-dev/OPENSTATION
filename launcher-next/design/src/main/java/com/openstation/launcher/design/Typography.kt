package com.openstation.launcher.design

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em

/** Шрифты в APK (SIL OFL 1.1, тексты лицензий — `assets/licenses/`): переменные файлы, вес задаётся осью `wght`. */
object PaperFonts {
    private fun variable(resId: Int, weights: List<Int>, extra: List<FontVariation.Setting> = emptyList()) = FontFamily(
        weights.map { w ->
            Font(resId, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w), *extra.toTypedArray()))
        },
    )

    val manrope: FontFamily = variable(R.font.manrope, listOf(400, 500, 600, 700, 800))
    /** Вес 300 для «тонких» часов заставки (ось `wght` переменного файла). */
    val manropeLight: FontFamily = variable(R.font.manrope, listOf(300))
    val mono: FontFamily = variable(R.font.jetbrains_mono, listOf(500, 600, 700))

    // ROND = 0: прямоугольные точки, как в макете (Doto по умолчанию — ось округлости 0).
    val doto: FontFamily = variable(R.font.doto, listOf(800), listOf(FontVariation.Setting("ROND", 0f)))
}

/**
 * Шкала типографики ТВ (fpx, минимум 24). Manrope — основной текст, JetBrains Mono — метки и технические подписи,
 * цифры — [SignalNumerals]. Размеры из tv.css/tv2.css; ступени 26/30/34 сохранены (макет их использует).
 */
@Immutable
class PaperTypography(private val unit: FrameUnit, val signalNumerals: Boolean) {
    private fun manrope(size: Float, weight: Int, lh: Float = 1.25f, ls: Float = 0f) = TextStyle(
        fontFamily = PaperFonts.manrope,
        fontWeight = FontWeight(weight),
        fontSize = unit.sp(size),
        lineHeight = unit.sp(size * lh),
        letterSpacing = ls.em,
    )

    private fun mono(size: Float, weight: Int, ls: Float) = TextStyle(
        fontFamily = PaperFonts.mono,
        fontWeight = FontWeight(weight),
        fontSize = unit.sp(size),
        lineHeight = unit.sp(size * 1.25f),
        letterSpacing = ls.em,
    )

    val body = manrope(28f, 400)
    val bodyStrong = manrope(28f, 700)
    val caption = manrope(26f, 400, 1.3f)
    val chip = manrope(30f, 700)
    val titleSmall = manrope(32f, 800, 1.15f)
    val titleMedium = manrope(36f, 800, 1.2f)
    val titleLarge = manrope(42f, 800, 1.2f)
    val headline = manrope(48f, 700, 1.2f)
    val display = manrope(56f, 800, 1.1f)
    val screenTitle = manrope(64f, 800, 1.05f, -0.02f)

    /** Метка `.tl`: вызывающий приводит текст к верхнему регистру. */
    val label = mono(24f, 600, 0.08f)
    val tag = mono(24f, 600, 0.06f)
    val mono = mono(28f, 500, 0f)

    private val numerals = HashMap<Float, TextStyle>()

    /** Цифровой стиль произвольного размера (fpx): Doto либо Manrope 800 по переключателю. */
    fun numeral(sizeFpx: Float): TextStyle = numerals.getOrPut(sizeFpx) { SignalNumerals.style(unit, sizeFpx, signalNumerals) }

    val clock get() = numeral(SignalNumerals.Clock)
    val temperature get() = numeral(SignalNumerals.Temperature)
    val valueLarge get() = numeral(SignalNumerals.ValueLarge)
    val valueMedium get() = numeral(SignalNumerals.ValueMedium)
    val timer get() = numeral(SignalNumerals.Timer)
    val code get() = numeral(SignalNumerals.Code)

    /** Все именованные текстовые стили (без цифр) — для проверки минимума кегля. */
    val allTextStyles: List<TextStyle> get() = listOf(body, bodyStrong, caption, chip, titleSmall, titleMedium, titleLarge, headline, display, screenTitle, label, tag, mono)
}

val LocalPaperTypography = staticCompositionLocalOf { PaperTypography(FrameUnit.forWindowWidthDp(FrameUnit.FRAME_WIDTH_FPX), true) }
