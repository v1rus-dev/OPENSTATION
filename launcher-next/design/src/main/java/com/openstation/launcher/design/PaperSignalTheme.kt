package com.openstation.launcher.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

/** Доступ к токенам темы: `PaperSignalTheme.colors.accent` и т. д. Цвета и шрифты — только отсюда. */
object PaperSignalTheme {
    val colors: PaperColors @Composable @ReadOnlyComposable get() = LocalPaperColors.current
    val typography: PaperTypography @Composable @ReadOnlyComposable get() = LocalPaperTypography.current
    val shapes: PaperShapes @Composable @ReadOnlyComposable get() = LocalPaperShapes.current
    val frame: FrameUnit @Composable @ReadOnlyComposable get() = LocalFrameUnit.current
}

/**
 * Тема Paper × Signal. Единица кадра считается из ширины окна: 1920 fpx = ширина окна (AC-107).
 * [signalNumerals] — значение переключателя «Signal · точечные цифры» (из `SettingsStore`).
 */
@Composable
fun PaperSignalTheme(signalNumerals: Boolean = true, content: @Composable () -> Unit) {
    val density = LocalDensity.current.density
    val widthPx = LocalWindowInfo.current.containerSize.width
    val unit = remember(widthPx, density) {
        // До первого измерения контейнер может быть 0 — берём кадр 1:1, чтобы не падать на нулевой единице.
        if (widthPx > 0) FrameUnit.forWindowWidthDp(widthPx / density) else FrameUnit.forWindowWidthDp(FrameUnit.FRAME_WIDTH_FPX)
    }
    val typography = remember(unit, signalNumerals) { PaperTypography(unit, signalNumerals) }
    val shapes = remember(unit) { PaperShapes(unit) }
    CompositionLocalProvider(
        LocalFrameUnit provides unit,
        LocalPaperColors provides PaperSignalColors,
        LocalPaperTypography provides typography,
        LocalPaperShapes provides shapes,
        content = content,
    )
}
