package com.openstation.launcher.design

/**
 * Числовые токены раскладки в fpx (пиксели кадра 1920×1080). Значения — из Open Design `openstation-paper-signal`
 * (tv.css, tv2.css) с учётом отзывов владельца: нормальные отступы карточек и диалогов, небольшие кнопки.
 * Использование: `Tokens.MarginX.fpx`.
 */
object Tokens {
    // Безопасные поля (5 %).
    const val MarginX = 96f
    const val MarginY = 54f

    // Промежутки.
    const val Gap12 = 12f
    const val Gap16 = 16f
    const val Gap24 = 24f
    const val Gap28 = 28f
    const val Gap32 = 32f
    const val Gap48 = 48f

    // Внутренние отступы поверхностей.
    const val PadTile = 24f
    const val PadCard = 28f
    const val PadCardLarge = 32f
    const val PadDialogTop = 48f
    const val PadDialogX = 56f
    const val PadDialogBottom = 56f
    const val PadMenu = 20f

    // Радиусы.
    const val RadiusCard = 28f
    const val RadiusPanel = 44f
    const val RadiusRow = 24f
    const val RadiusCover = 20f
    const val RadiusThumb = 16f

    // Размеры управляющих элементов (кнопки не крупнее макета).
    const val PillHeight = 80f
    const val PillSmHeight = 64f
    const val PillXsHeight = 56f
    const val PillPadX = 36f
    const val CircleButton = 80f
    const val CircleButtonSm = 72f
    const val CircleButtonXs = 64f
    const val MenuItemHeight = 80f
    const val DialogWidth = 1040f

    // Минимальные цели и толщины.
    const val IconSize = 44f
    const val ProgressHeight = 8f

    // Фокус (AC-109): обводка 3 fpx с отступом 5 fpx, масштаб 1,04; длинное OK — 1,08.
    const val FocusStroke = 3f
    const val FocusOffset = 5f
    const val FocusScale = 1.04f
    const val LongPressScale = 1.08f
    const val OfflineBorder = 2f

    /** Шкала кегля (fpx), минимум 24: меньше нельзя (AC-107). */
    val TypeScale: List<Float> = listOf(24f, 26f, 28f, 30f, 32f, 34f, 36f, 40f, 42f, 44f, 48f, 52f, 56f, 64f)
    const val MinFontSize = 24f
}
