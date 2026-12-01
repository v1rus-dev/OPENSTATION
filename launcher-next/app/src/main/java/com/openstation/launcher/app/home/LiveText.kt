package com.openstation.launcher.app.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import com.openstation.launcher.catalog.RecompositionProbe
import com.openstation.launcher.catalog.drawProbe

/**
 * Текст, который читает [text] только в фазе отрисовки: смена значения перерисовывает этот узел, но не
 * рекомпозирует ни его, ни родителей (часы, plan §6). Размер — по самому широкому образцу [template], поэтому
 * раскладка при смене текста не меняется. Текст доступен тестам и службам доступности через semantics.
 * [probe] — тег счётчиков метрики (debug): рекомпозиции `<probe>.text`, отрисовки `<probe>.draw`.
 */
@Composable
fun LiveText(
    text: () -> String,
    template: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    probe: String? = null,
) {
    if (probe != null) RecompositionProbe("$probe.text")
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val box = remember(template, style, density) { measurer.measure(template, style).size }
    val styled = remember(style, color) { style.copy(color = color) }
    Spacer(
        modifier
            .size(with(density) { box.width.toDp() }, with(density) { box.height.toDp() })
            .semantics { this.text = AnnotatedString(text()) }
            .then(if (probe != null) Modifier.drawProbe("$probe.draw") else Modifier)
            .drawBehind { drawText(measurer, text(), style = styled) },
    )
}
