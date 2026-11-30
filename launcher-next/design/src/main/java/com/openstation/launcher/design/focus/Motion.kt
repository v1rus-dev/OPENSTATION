package com.openstation.launcher.design.focus

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Длительности и кривая движения (AC-109, AC-113). При системном масштабе анимаций 0 (`ANIMATOR_DURATION_SCALE`)
 * все длительности равны 0 — анимации выключены.
 */
object Motion {
    const val FocusMs = 200
    const val TransitionMs = 150

    /** cubic-bezier(.23, 1, .32, 1) из макета. */
    val Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** Масштаб 0 выключает анимации; иной положительный масштаб длительность не меняет (задана макетом). */
    fun durationMs(baseMs: Int, animatorScale: Float): Int = if (animatorScale == 0f) 0 else baseMs

    fun animatorScale(context: Context): Float =
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
}

/** Масштаб анимаций, действующий в композиции; по умолчанию читается из системных настроек, в тестах подменяется. */
val LocalAnimatorScale = compositionLocalOf<Float?> { null }

@Composable
fun rememberAnimatorScale(): Float {
    LocalAnimatorScale.current?.let { return it }
    val context = LocalContext.current
    // Читается один раз на композицию; смена настройки в рантайме подхватится при следующем запуске экрана.
    return remember(context) { Motion.animatorScale(context) }
}

@Composable
fun motionDurationMs(baseMs: Int): Int = Motion.durationMs(baseMs, rememberAnimatorScale())
