package com.openstation.launcher.catalog

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Счётчики рекомпозиций по тегу (debug, plan §6); `recomp_check.py` читает logcat по тегу `RecompProbe`. */
object RecompositionCounters {
    private val counts = ConcurrentHashMap<String, AtomicInteger>()
    fun increment(tag: String): Int = counts.getOrPut(tag) { AtomicInteger() }.incrementAndGet()
    fun get(tag: String): Int = counts[tag]?.get() ?: 0
}

/** Ставится в точку, рекомпозиции которой считаются: каждое выполнение тела пишет в лог новое значение счётчика. */
@Composable
fun RecompositionProbe(tag: String) {
    SideEffect { Log.i("RecompProbe", "$tag=${RecompositionCounters.increment(tag)}") }
    remember(tag) { tag }
}
