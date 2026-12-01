package com.openstation.launcher.app.home

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Часы и дата главного экрана. [time] и [date] — состояние Compose, которое читают только в фазе отрисовки
 * ([LiveText]): тик перерисовывает текст, но не запускает рекомпозицию (plan §6, метрика `home-clock-fast`).
 * Обновление — раз в минуту; [withSeconds] — раз в секунду (запись каталога для замера).
 */
@Stable
class ClockState(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    val withSeconds: Boolean = false,
    locale: Locale = Locale.forLanguageTag("ru"),
) {
    private val timeFormat = DateTimeFormatter.ofPattern(if (withSeconds) "HH:mm:ss" else "HH:mm", locale)
    // «Понедельник · 30 ноября»: день недели с заглавной (в ru он строчный), месяц — в родительном падеже.
    private val dateFormat = DateTimeFormatter.ofPattern("EEEE · d MMMM", locale)
    private val periodMs = if (withSeconds) 1_000L else 60_000L

    var time by mutableStateOf("")
        private set
    var date by mutableStateOf("")
        private set

    init { refresh() }

    /** Пересчитывает строки; состояние записывается только при изменении (иначе лишняя перерисовка). */
    fun refresh() {
        val at = Instant.ofEpochMilli(nowMs()).atZone(zone)
        val t = timeFormat.format(at)
        if (t != time) time = t
        val d = dateFormat.format(at).replaceFirstChar { it.titlecase(Locale.forLanguageTag("ru")) }
        if (d != date) date = d
    }

    /** Цикл обновления до отмены: просыпается на границе минуты (секунды). */
    suspend fun run() {
        while (true) {
            refresh()
            delay(periodMs - nowMs() % periodMs)
        }
    }
}
