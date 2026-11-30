package com.openstation.launcher.design

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape

/** Формы: карточка 28, панель/диалог 44, строка 24, обложка 20; пилюля и круг — полукруг по высоте. */
@Immutable
class PaperShapes(unit: FrameUnit) {
    val card: Shape = RoundedCornerShape(unit.dp(Tokens.RadiusCard))
    val panel: Shape = RoundedCornerShape(unit.dp(Tokens.RadiusPanel))
    val row: Shape = RoundedCornerShape(unit.dp(Tokens.RadiusRow))
    val cover: Shape = RoundedCornerShape(unit.dp(Tokens.RadiusCover))
    val thumb: Shape = RoundedCornerShape(unit.dp(Tokens.RadiusThumb))
    val pill: Shape = RoundedCornerShape(percent = 50)
    val circle: Shape = CircleShape
}

val LocalPaperShapes = staticCompositionLocalOf { PaperShapes(FrameUnit.forWindowWidthDp(FrameUnit.FRAME_WIDTH_FPX)) }
