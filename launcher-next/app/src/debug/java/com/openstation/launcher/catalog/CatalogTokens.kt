package com.openstation.launcher.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.fpx

/** Страница каталога: фон темы, поля безопасной зоны. */
@Composable
internal fun CatalogPage(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(PaperSignalTheme.colors.background)
            .padding(horizontal = Tokens.MarginX.fpx, vertical = Tokens.MarginY.fpx),
        verticalArrangement = Arrangement.spacedBy(Tokens.Gap16.fpx),
    ) { content() }
}

@Composable
private fun Swatch(name: String, color: Color, modifier: Modifier = Modifier) {
    val t = PaperSignalTheme
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Gap16.fpx)) {
        Box(Modifier.size(56.fpx).background(color, t.shapes.row))
        BasicText(name, style = t.typography.mono.copy(color = t.colors.text))
    }
}

@Composable
fun CatalogColors() = CatalogPage {
    val c = PaperSignalTheme.colors
    BasicText("Цвета", style = PaperSignalTheme.typography.screenTitle.copy(color = c.text))
    val entries = listOf(
        "background" to c.background, "card" to c.card, "cardInset" to c.cardInset, "button" to c.button, "track" to c.track,
        "text" to c.text, "textSecondary" to c.textSecondary, "textTertiary" to c.textTertiary,
        "accent" to c.accent, "onAccent" to c.onAccent, "error" to c.error, "errorContainer" to c.errorContainer,
        "success" to c.success, "successContainer" to c.successContainer, "warning" to c.warning, "warningContainer" to c.warningContainer,
        "danger" to c.danger, "offlineSurface" to c.offlineSurface, "offlineBorder" to c.offlineBorder,
    )
    // Три колонки, чтобы все токены поместились в кадр 1080.
    entries.chunked((entries.size + 2) / 3).let { cols ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx)) {
            cols.forEach { col ->
                Column(Modifier.width(560.fpx), verticalArrangement = Arrangement.spacedBy(Tokens.Gap12.fpx)) {
                    col.forEach { (n, v) -> Swatch(n, v) }
                }
            }
        }
    }
}

@Composable
private fun Sample(label: String, style: TextStyle, text: String) {
    val c = PaperSignalTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx)) {
        BasicText(label, Modifier.width(280.fpx), style = PaperSignalTheme.typography.label.copy(color = c.textSecondary))
        BasicText(text, style = style.copy(color = c.text), maxLines = 1)
    }
}

@Composable
fun CatalogTypography() = CatalogPage {
    val t = PaperSignalTheme.typography
    Sample("screenTitle 64", t.screenTitle, "Заголовок экрана")
    Sample("display 56", t.display, "Алиса")
    Sample("headline 48", t.headline, "Ответ ассистента")
    Sample("titleLarge 42", t.titleLarge, "Звезда по имени Солнце")
    Sample("titleMedium 36", t.titleMedium, "Заголовок карточки")
    Sample("titleSmall 32", t.titleSmall, "Название плитки")
    Sample("chip 30", t.chip, "Быстрый доступ")
    Sample("bodyStrong 28", t.bodyStrong, "Основной текст, жирный")
    Sample("body 28", t.body, "Основной текст")
    Sample("caption 26", t.caption, "Подпись второго уровня")
    Sample("mono 28", t.mono, "192.168.1.141:5555")
    Sample("label 24", t.label, "МЕТКА · ЯНДЕКС МУЗЫКА")
    Sample("tag 24", t.tag, "ПРИЁМНИК РАБОТАЕТ")
}

@Composable
fun CatalogNumerals() = CatalogPage {
    val t = PaperSignalTheme.typography
    val c = PaperSignalTheme.colors
    BasicText(if (t.signalNumerals) "Signal · точечные цифры: вкл" else "Signal · точечные цифры: выкл", style = t.label.copy(color = c.textSecondary))
    BasicText("21:40", style = t.clock.copy(color = c.text))
    Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Gap48.fpx), verticalAlignment = Alignment.CenterVertically) {
        BasicText("−3°", style = t.temperature.copy(color = c.text))
        BasicText("60%", style = t.valueLarge.copy(color = c.accent))
        BasicText("23°", style = t.valueMedium.copy(color = c.text))
        BasicText("0123456789", style = t.numeral(56f).copy(color = c.text))
    }
    Box(Modifier.height(Tokens.Gap16.fpx))
    BasicText("48 291", style = t.code.copy(color = c.text))
}
