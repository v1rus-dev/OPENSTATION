package com.openstation.launcher.design.dialog

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.LocalFocusMemory
import com.openstation.launcher.design.focus.Motion
import com.openstation.launcher.design.focus.focusIndicator
import com.openstation.launcher.design.focus.motionDurationMs
import com.openstation.launcher.design.fpx

private val HoldKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

/**
 * Кнопка с удержанием OK (AC-145): пока OK зажата, заполняется кольцо и фон кнопки; по достижении
 * [durationMs] один раз вызывается [onConfirm]. Отпускание (KEY_UP) и потеря фокуса сбрасывают прогресс; автоповтор
 * клавиши (`repeatCount > 0`) удержанием не считается — [HoldProgress]. Прогресс отдан как `ProgressBarRangeInfo`
 * узла [ConfirmDialogKeys.Progress].
 *
 * [previewProgress] — фиксированный прогресс без реакции на клавиши (каталог/скриншоты).
 */
@Composable
fun HoldToConfirm(
    label: String,
    holdingLabel: String,
    onConfirm: () -> Unit,
    focusKey: String,
    modifier: Modifier = Modifier,
    durationMs: Long = HoldProgress.DEFAULT_DURATION_MS,
    previewProgress: Float? = null,
) {
    val t = PaperSignalTheme
    val shape = t.shapes.pill
    val memory = LocalFocusMemory.current
    val hold = remember(durationMs) { HoldProgress(durationMs) }
    val currentConfirm by rememberUpdatedState(onConfirm)
    var pressed by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val fraction = remember { mutableFloatStateOf(0f) }

    // Прогресс считается по времени кадра: тот же отсчёт, что и у анимаций, и управляемый часами тестов.
    LaunchedEffect(pressed) {
        if (!pressed) { fraction.floatValue = 0f; return@LaunchedEffect }
        val start = withFrameMillis { it }
        hold.onKeyDown(isRepeat = false, nowMs = start)
        while (hold.isHolding) {
            val now = withFrameMillis { it }
            fraction.floatValue = hold.fraction(now)
            if (hold.pollCompleted(now)) currentConfirm()
        }
    }

    val shown = previewProgress ?: fraction.floatValue
    val active = previewProgress != null || pressed
    val requester = memory?.requesterFor(focusKey)
    val duration = motionDurationMs(Motion.FocusMs)
    Box(
        modifier.height(Tokens.PillHeight.fpx)
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) memory?.report(focusKey) else { pressed = false; hold.cancel() }
            }
            .onKeyEvent { e ->
                if (previewProgress != null || e.key !in HoldKeys) return@onKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown -> if (e.nativeKeyEvent.repeatCount == 0) pressed = true
                    KeyEventType.KeyUp -> { pressed = false; hold.onKeyUp() }
                }
                true
            }
            .focusIndicator(shape = shape, visible = focused, durationMs = duration)
            .focusable()
            .testTag(focusKey)
            .clip(shape)
            .background(t.colors.errorContainer, shape),
        contentAlignment = Alignment.Center,
    ) {
        // Заливка слева направо цветом опасного действия — как в кадре ТВ 10.
        Box(Modifier.fillMaxHeight().fillMaxWidth(shown).align(Alignment.CenterStart).background(t.colors.danger))
        Row(
            Modifier.padding(horizontal = Tokens.PillPadX.fpx),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Gap12.fpx),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HoldRing(shown, Modifier.testTag(ConfirmDialogKeys.Progress))
            BasicText(if (active) holdingLabel else label, style = t.typography.bodyStrong.copy(color = t.colors.text))
        }
    }
}

/** Кольцо прогресса удержания: дорожка и дуга от верха по часовой стрелке. */
@Composable
internal fun HoldRing(fraction: Float, modifier: Modifier = Modifier) {
    val t = PaperSignalTheme
    val trackColor = t.colors.track
    val arcColor = t.colors.text
    val stroke = 6.fpx
    Canvas(
        modifier.size(Tokens.IconSize.fpx).semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) },
    ) {
        val w = stroke.toPx()
        val inset = w / 2f
        val box = Size(size.width - w, size.height - w)
        drawArc(trackColor, 0f, 360f, useCenter = false, topLeft = Offset(inset, inset), size = box, style = Stroke(w))
        if (fraction > 0f) {
            drawArc(arcColor, -90f, 360f * fraction, useCenter = false, topLeft = Offset(inset, inset), size = box, style = Stroke(w, cap = StrokeCap.Butt))
        }
    }
}
