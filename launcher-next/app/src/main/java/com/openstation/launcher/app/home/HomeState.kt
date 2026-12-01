package com.openstation.launcher.app.home

import android.graphics.drawable.Drawable
import androidx.compose.runtime.Immutable

/** Связь со станцией: [Loading] — первый опрос ещё не завершён (экран уже показывает содержимое, баннера нет). */
enum class Connection { Loading, Online, Offline }

/** Погода из `/api/weather`; нет данных — блок скрыт (H-06). */
@Immutable
data class WeatherInfo(val tempC: Int, val conditionText: String, val city: String)

/** Строка состояния верхней панели: каждый элемент показывается, только если известен. */
@Immutable
data class StatusInfo(val wifi: Boolean = false, val micMuted: Boolean = false, val volumePercent: Int? = null)

/** Текущий трек. [source] — строка-метка над названием (например «Яндекс Музыка · Моя волна»), приходит от плеера. */
@Immutable
data class NowPlaying(val source: String, val title: String, val artist: String, val playing: Boolean, val progress: Float = 0f)

/** Кандидат в ряд «Приложения»; выбор и порядок — [selectHomeApps]. [icon] — `null`: плитка рисует первую букву. */
@Immutable
data class HomeApp(val id: String, val label: String, val pinned: Boolean = false, val lastUsedMs: Long = 0L, val icon: Drawable? = null)

/** Элемент ряда-«чипов» (умный дом: избранное, сценарии). */
@Immutable
data class ChipItem(val id: String, val label: String)

/** Баннеры верхней панели. Сейчас только потеря связи; баннер ремонта misc (T-44) добавится сюда же. */
sealed interface HomeBanner {
    data object Offline : HomeBanner
}

/** Состояние ассистента на главном; «слушает» (H-03, T-32) пока не используется. */
enum class AssistantUi { Idle, Listening }

/** Всё, что нужно отрисовать главному экрану, кроме времени (часы — [ClockState], чтобы тик не менял это состояние). */
@Immutable
data class HomeState(
    val connection: Connection = Connection.Loading,
    val weather: WeatherInfo? = null,
    val status: StatusInfo = StatusInfo(),
    val nowPlaying: NowPlaying? = null,
    val apps: List<HomeApp> = emptyList(),
    /** Дополнительные ряды между «Приложениями» и быстрым доступом (умный дом, T-47). */
    val extraRows: List<HomeRowModel.Chips> = emptyList(),
    val assistant: AssistantUi = AssistantUi.Idle,
) {
    val banner: HomeBanner? get() = if (connection == Connection.Offline) HomeBanner.Offline else null
}
