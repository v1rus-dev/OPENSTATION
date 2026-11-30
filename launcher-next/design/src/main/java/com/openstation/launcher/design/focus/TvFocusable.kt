package com.openstation.launcher.design.focus

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.zIndex
import com.openstation.launcher.design.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val EnterKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

/**
 * Фокусируемый элемент ТВ (AC-109): индикатор фокуса ([focusIndicator]), масштаб 1,04 (1,08 при длинном OK) через
 * `graphicsLayer`, OK по отпусканию, длинное OK по таймеру 460 мс ([LongPressDetector]). Размеры в раскладке не меняются.
 *
 * [focusKey] — ключ для восстановления фокуса через [LocalFocusMemory]; без него элемент всё равно фокусируется.
 */
@Composable
fun Modifier.tvFocusable(
    shape: Shape,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    focusKey: String? = null,
    enabled: Boolean = true,
): Modifier {
    val memory = LocalFocusMemory.current
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    var longArmed by remember { mutableStateOf(false) }
    val currentOnClick by rememberUpdatedStateOf(onClick)
    val currentOnLong by rememberUpdatedStateOf(onLongClick)
    val scheduler = remember(scope) {
        object : LongPressScheduler {
            override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
                val job = scope.launch { delay(delayMs); action() }
                return { job.cancel() }
            }
        }
    }
    val detector = remember(scheduler, onLongClick != null) {
        LongPressDetector(
            scheduler = scheduler,
            onShortPress = { currentOnClick() },
            onLongPress = if (onLongClick != null) ({ currentOnLong?.invoke() }) else null,
            onLongArmedChanged = { longArmed = it },
        )
    }
    val duration = motionDurationMs(Motion.FocusMs)
    val scale by animateFloatAsState(
        targetValue = when { longArmed -> Tokens.LongPressScale; focused -> Tokens.FocusScale; else -> 1f },
        animationSpec = tween(duration, easing = Motion.Easing),
        label = "focusScale",
    )
    val requester = if (focusKey != null && memory != null) memory.requesterFor(focusKey) else null

    return this
        .zIndex(if (focused) 1f else 0f)
        .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused && focusKey != null) memory?.report(focusKey) else if (!it.isFocused) detector.cancel()
        }
        .onKeyEvent { e ->
            if (!enabled || e.key !in EnterKeys) return@onKeyEvent false
            when (e.type) {
                KeyEventType.KeyDown -> detector.onKeyDown(isRepeat = e.nativeKeyEvent.repeatCount > 0)
                KeyEventType.KeyUp -> detector.onKeyUp()
            }
            true
        }
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .focusIndicator(shape = shape, visible = focused, durationMs = duration)
        .focusable(enabled)
        // testTag = ключ фокуса: по нему `walk.py` и тесты находят элемент.
        .then(if (focusKey != null) Modifier.testTag(focusKey) else Modifier)
}

@Composable
private fun <T> rememberUpdatedStateOf(value: T) = androidx.compose.runtime.rememberUpdatedState(value)
