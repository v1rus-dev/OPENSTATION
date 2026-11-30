package com.openstation.launcher.design

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Цвета Paper × Signal (ТВ всегда тёмный): `docs/design/2026-11-30-tv-paper-signal-extraction.md` §1 и Open Design
 * `openstation-paper-signal` (tv*.css). Глубина передаётся только сменой тона (AC-108): bg → card → button → track.
 */
@Immutable
class PaperColors(
    val background: Color,
    val text: Color,
    val textSecondary: Color,
    /** Третичный светлый текст (подсказки, «Введите этот код…»). */
    val textTertiary: Color,
    val card: Color,
    /** Вложенная поверхность на карточке (строки таймеров, мастер). */
    val cardInset: Color,
    val button: Color,
    val track: Color,
    val accent: Color,
    /** Текст и иконки на акценте; метка `textSecondary` на акценте недопустима (контраст 1,23). */
    val onAccent: Color,
    val error: Color,
    val errorContainer: Color,
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    /** Заполнение кнопки с удержанием. */
    val danger: Color,
    val offlineSurface: Color,
    val offlineBorder: Color,
    /** Затемнение фона под оверлеем. */
    val scrim: Color,
)

val PaperSignalColors = PaperColors(
    background = Color(0xFF0B0A09),
    text = Color(0xFFF1EEE8),
    textSecondary = Color(0xFFA8A29A),
    textTertiary = Color(0xFFD8D3CB),
    card = Color(0xFF1A1816),
    cardInset = Color(0xFF26231F),
    button = Color(0xFF2A2723),
    track = Color(0xFF3A3631),
    accent = Color(0xFFFF5A36),
    onAccent = Color(0xFF161616),
    error = Color(0xFFFF8A75),
    errorContainer = Color(0xFF4A2420),
    success = Color(0xFF7FE3B0),
    successContainer = Color(0xFF173A2A),
    warning = Color(0xFFF2B544),
    warningContainer = Color(0xFF4A3A1E),
    danger = Color(0xFFD64B3F),
    offlineSurface = Color(0xFF141210),
    offlineBorder = Color(0xFF4A453F),
    scrim = Color(0xB80B0A09), // rgba(11,10,9,.72)
)

val LocalPaperColors = staticCompositionLocalOf { PaperSignalColors }
