package com.openstation.launcher.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Единица кадра (D-3): `1 fpx = ширина окна в dp / 1920`. Макеты нарисованы в кадре 1920×1080; при любой плотности
 * (эмулятор 960 dp, Mi Box 1280 dp) 1920 fpx = ширина окна, так что кадр выглядит одинаково.
 */
class FrameUnit(val dpPerFpx: Float) {
    init { require(dpPerFpx > 0f) { "единица кадра должна быть положительной" } }

    fun dp(fpx: Float): Dp = (fpx * dpPerFpx).dp

    /** Размер текста: масштаб шрифта системы не применяется — `sp` здесь равен `dp` (ТВ, размер задан макетом). */
    fun sp(fpx: Float): TextUnit = (fpx * dpPerFpx).sp

    companion object {
        const val FRAME_WIDTH_FPX = 1920f
        const val FRAME_HEIGHT_FPX = 1080f

        fun forWindowWidthDp(widthDp: Float): FrameUnit = FrameUnit(widthDp / FRAME_WIDTH_FPX)
    }
}

val LocalFrameUnit = compositionLocalOf { FrameUnit.forWindowWidthDp(FrameUnit.FRAME_WIDTH_FPX) }

val Int.fpx: Dp @Composable @ReadOnlyComposable get() = LocalFrameUnit.current.dp(this.toFloat())
val Float.fpx: Dp @Composable @ReadOnlyComposable get() = LocalFrameUnit.current.dp(this)
val Int.fsp: TextUnit @Composable @ReadOnlyComposable get() = LocalFrameUnit.current.sp(this.toFloat())
