package com.openstation.launcher.catalog

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Счётчики рекомпозиций и отрисовок по тегу (debug, plan §6); `tools/launcher_nav/recomp_check.py` читает logcat
 * по тегу `RecompProbe`: строки вида `<tag>=<счётчик>` (рост значения = ещё одна рекомпозиция/отрисовка).
 */
object RecompositionCounters {
    private val counts = ConcurrentHashMap<String, AtomicInteger>()
    fun increment(tag: String): Int = counts.getOrPut(tag) { AtomicInteger() }.incrementAndGet()
    fun get(tag: String): Int = counts[tag]?.get() ?: 0
    fun reset() = counts.clear()
}

/**
 * Ставится в точку, рекомпозиции которой считаются: каждое выполнение тела пишет в лог новое значение счётчика.
 * `@NonRestartableComposable` — без него функция пропускалась бы вместе с неизменившимся родителем, и SideEffect
 * не срабатывал бы: считалась бы не рекомпозиция вызывающей области, а собственная.
 */
@Composable
@NonRestartableComposable
fun RecompositionProbe(tag: String) {
    SideEffect { Log.i("RecompProbe", "$tag=${RecompositionCounters.increment(tag)}") }
}

/** Считает отрисовки узла (каждый проход рисования пишет в лог новое значение счётчика [tag]). */
fun Modifier.drawProbe(tag: String): Modifier = drawBehind { Log.i("RecompProbe", "$tag=${RecompositionCounters.increment(tag)}") }
