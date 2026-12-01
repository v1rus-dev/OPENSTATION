package com.openstation.launcher.app.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Значки главного экрана, нарисованные в сетке 24×24 (векторных ресурсов и иконочных библиотек в проекте нет). */
enum class HomeIcon { Wifi, MicOff, Volume, Music, Apps, Timer, Cog, Alert, Prev, Next, Pause, Play, Heart }

/** Значок размером [size]; смысл передаёт подпись рядом или `contentDescription` владельца — сам значок декоративен. */
@Composable
fun HomeIconView(icon: HomeIcon, size: Dp, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension / 24f
        withTransform({ scale(s, s, pivot = Offset.Zero) }) { drawIcon(icon, color) }
    }
}

private val LINE = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.drawIcon(icon: HomeIcon, c: Color) {
    when (icon) {
        HomeIcon.Wifi -> {
            for (r in listOf(6f, 11f)) drawArc(c, 225f, 90f, false, Offset(12f - r, 20f - r), Size(2 * r, 2 * r), style = LINE)
            drawCircle(c, 1.6f, Offset(12f, 20f))
        }
        HomeIcon.MicOff -> {
            drawRoundRect(c, Offset(9f, 3f), Size(6f, 10f), CornerRadius(3f), style = LINE)
            drawArc(c, 0f, 180f, false, Offset(5f, 5f), Size(14f, 14f), style = LINE)
            drawLine(c, Offset(12f, 19f), Offset(12f, 22f), 2f, StrokeCap.Round)
            drawLine(c, Offset(4f, 3f), Offset(20f, 21f), 2f, StrokeCap.Round)
        }
        HomeIcon.Volume -> {
            val p = Path().apply { moveTo(4f, 9f); lineTo(8f, 9f); lineTo(13f, 5f); lineTo(13f, 19f); lineTo(8f, 15f); lineTo(4f, 15f); close() }
            drawPath(p, c)
            drawArc(c, -45f, 90f, false, Offset(8f, 7f), Size(10f, 10f), style = LINE)
        }
        HomeIcon.Music -> {
            drawCircle(c, 3f, Offset(8f, 18f))
            drawLine(c, Offset(11f, 18f), Offset(11f, 5f), 2f, StrokeCap.Round)
            drawLine(c, Offset(11f, 5f), Offset(19f, 8f), 2f, StrokeCap.Round)
        }
        HomeIcon.Apps -> for (x in listOf(3f, 14f)) for (y in listOf(3f, 14f)) {
            drawRoundRect(c, Offset(x, y), Size(7f, 7f), CornerRadius(2f), style = LINE)
        }
        HomeIcon.Timer -> {
            drawCircle(c, 8f, Offset(12f, 13f), style = LINE)
            drawLine(c, Offset(12f, 13f), Offset(12f, 8f), 2f, StrokeCap.Round)
            drawLine(c, Offset(9f, 2f), Offset(15f, 2f), 2f, StrokeCap.Round)
        }
        HomeIcon.Cog -> {
            drawCircle(c, 4f, Offset(12f, 12f), style = LINE)
            for (i in 0 until 8) {
                val a = i * PI / 4
                drawLine(c, Offset(12f + 7f * cos(a).toFloat(), 12f + 7f * sin(a).toFloat()), Offset(12f + 10f * cos(a).toFloat(), 12f + 10f * sin(a).toFloat()), 2.4f, StrokeCap.Round)
            }
        }
        HomeIcon.Alert -> {
            val p = Path().apply { moveTo(12f, 3f); lineTo(22f, 20f); lineTo(2f, 20f); close() }
            drawPath(p, c, style = LINE)
            drawLine(c, Offset(12f, 9f), Offset(12f, 14f), 2f, StrokeCap.Round)
            drawCircle(c, 1.2f, Offset(12f, 17f))
        }
        HomeIcon.Prev -> {
            drawLine(c, Offset(6f, 5f), Offset(6f, 19f), 2.4f, StrokeCap.Round)
            drawPath(Path().apply { moveTo(19f, 5f); lineTo(19f, 19f); lineTo(9f, 12f); close() }, c)
        }
        HomeIcon.Next -> {
            drawLine(c, Offset(18f, 5f), Offset(18f, 19f), 2.4f, StrokeCap.Round)
            drawPath(Path().apply { moveTo(5f, 5f); lineTo(5f, 19f); lineTo(15f, 12f); close() }, c)
        }
        HomeIcon.Pause -> {
            drawRoundRect(c, Offset(6f, 5f), Size(4f, 14f), CornerRadius(1f))
            drawRoundRect(c, Offset(14f, 5f), Size(4f, 14f), CornerRadius(1f))
        }
        HomeIcon.Play -> drawPath(Path().apply { moveTo(7f, 4f); lineTo(7f, 20f); lineTo(19f, 12f); close() }, c)
        HomeIcon.Heart -> {
            val p = Path().apply {
                moveTo(12f, 21f)
                cubicTo(5f, 15f, 2f, 11f, 2f, 8f)
                cubicTo(2f, 5f, 4f, 3f, 7f, 3f)
                cubicTo(9f, 3f, 11f, 4f, 12f, 6f)
                cubicTo(13f, 4f, 15f, 3f, 17f, 3f)
                cubicTo(20f, 3f, 22f, 5f, 22f, 8f)
                cubicTo(22f, 11f, 19f, 15f, 12f, 21f)
                close()
            }
            drawPath(p, c, style = LINE)
        }
    }
}

/** Кольцо ассистента из 24 точек (как в макете): [lit] точек закрашены, остальные — с прозрачностью [offAlpha]. */
@Composable
fun AssistantRing(size: Dp, color: Color, lit: Int = 24, offAlpha: Float = 0.25f, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2f * 0.86f
        val dot = this.size.minDimension * 0.045f
        for (i in 0 until 24) {
            val a = 2 * PI * i / 24 - PI / 2
            drawCircle(
                if (i < lit) color else color.copy(alpha = offAlpha),
                dot,
                Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat()),
            )
        }
    }
}
