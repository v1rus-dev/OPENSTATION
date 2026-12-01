package com.openstation.launcher.app.home

import androidx.compose.runtime.Stable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Источник текущего трека. L1 — пусто («Ничего не играет»); настоящий источник — плеер (L3). */
interface NowPlayingSource {
    val nowPlaying: StateFlow<NowPlaying?>
}

/** Источник с заданным значением; по умолчанию пуст. [flow] можно менять (тесты, каталог). */
@Stable
class FixedNowPlayingSource(initial: NowPlaying? = null) : NowPlayingSource {
    val flow = MutableStateFlow(initial)
    override val nowPlaying: StateFlow<NowPlaying?> get() = flow
}

/** Приложения-кандидаты для главного; реальный репозиторий подставляет T-15. */
interface HomeAppsSource {
    val apps: StateFlow<List<HomeApp>>
}

@Stable
class FixedHomeAppsSource(initial: List<HomeApp> = emptyList()) : HomeAppsSource {
    val flow = MutableStateFlow(initial)
    override val apps: StateFlow<List<HomeApp>> get() = flow
}

/** Погода; `null` — нет данных, блок скрыт. */
interface WeatherSource {
    val weather: StateFlow<WeatherInfo?>
}

@Stable
class FixedWeatherSource(initial: WeatherInfo? = null) : WeatherSource {
    val flow = MutableStateFlow(initial)
    override val weather: StateFlow<WeatherInfo?> get() = flow
}
