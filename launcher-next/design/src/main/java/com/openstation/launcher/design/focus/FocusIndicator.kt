package com.openstation.launcher.design.focus

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.LayoutDirection
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.fpx

/**
 * Индикатор фокуса (AC-109): обводка 3 fpx цветом текста с отступом 5 fpx снаружи элемента, рисуется поверх
 * содержимого без изменения раскладки; появляется за [durationMs] с кривой макета.
 */
@Composable
fun Modifier.focusIndicator(shape: Shape, visible: Boolean, durationMs: Int = Motion.FocusMs): Modifier {
    val color = PaperSignalTheme.colors.text
    val strokePx = Tokens.FocusStroke.fpx
    val offsetPx = Tokens.FocusOffset.fpx
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(durationMs, easing = Motion.Easing), label = "focusAlpha")
    return drawWithContent {
        drawContent()
        if (alpha > 0f) {
            val stroke = strokePx.toPx()
            // Обводка снаружи: центр линии смещён на отступ + половину толщины.
            val grow = offsetPx.toPx() + stroke / 2f
            val size = Size(this.size.width + 2 * grow, this.size.height + 2 * grow)
            val radius = outerRadius(shape, this.size, layoutDirection, this, grow)
            drawRoundRect(
                color = color,
                topLeft = Offset(-grow, -grow),
                size = size,
                cornerRadius = CornerRadius(radius),
                style = Stroke(stroke),
                alpha = alpha,
            )
        }
    }
}

/** Радиус обводки: радиус формы элемента + расстояние до обводки (для скруглённых прямоугольников и пилюль). */
private fun outerRadius(shape: Shape, size: Size, dir: LayoutDirection, density: androidx.compose.ui.unit.Density, grow: Float): Float {
    val base = when (val o = shape.createOutline(size, dir, density)) {
        is Outline.Rounded -> o.roundRect.topLeftCornerRadius.x
        is Outline.Rectangle -> 0f
        is Outline.Generic -> size.minDimension / 2f
    }
    return base + grow
}
