package com.openstation.launcher.app.home

import androidx.compose.runtime.Stable
import com.openstation.launcher.daemon.StationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * Держатель состояния главного экрана: собирает [HomeState] из состояния станции и источников данных. Опрос и
 * повтор раз в 5 с при потере связи — в `StationStateSource` (его [station] сюда приходит готовым).
 * Состояние считается из текущих значений всех источников, поэтому первый кадр уже содержит данные, а равные
 * состояния не публикуются повторно (появление баннера не трогает остальные части — они `equals`).
 *
 * [assist] — действие кнопки «Алиса» (`POST /api/assistant/trigger`).
 */
@Stable
class HomeStateHolder(
    private val scope: CoroutineScope,
    private val station: StateFlow<StationState>,
    private val nowPlaying: NowPlayingSource,
    private val apps: HomeAppsSource,
    private val weather: WeatherSource,
    private val wifi: StateFlow<Boolean> = MutableStateFlow(false),
    private val extraRows: StateFlow<List<HomeRowModel.Chips>> = MutableStateFlow(emptyList()),
    private val assist: suspend () -> Unit,
    val player: PlayerCommands = LoggingPlayerCommands,
) {
    private val _state = MutableStateFlow(compute())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    init {
        val sources: List<Flow<Any?>> = listOf(station, nowPlaying.nowPlaying, apps.apps, weather.weather, wifi, extraRows)
        scope.launch { merge(*sources.toTypedArray()).collect { _state.value = compute() } }
    }

    private fun compute(): HomeState {
        val st = station.value
        val connected = st as? StationState.Connected
        return HomeState(
            connection = when (st) {
                is StationState.Connecting -> Connection.Loading
                is StationState.Disconnected -> Connection.Offline
                is StationState.Connected -> Connection.Online
            },
            weather = weather.weather.value,
            status = StatusInfo(
                wifi = wifi.value,
                micMuted = connected?.status?.micMuted ?: false,
                volumePercent = connected?.status?.volumePercent,
            ),
            nowPlaying = nowPlaying.nowPlaying.value,
            apps = selectHomeApps(apps.apps.value),
            extraRows = extraRows.value,
        )
    }

    /** OK на «Алисе». Ответ демона не важен: ошибку связи экран показывает баннером. */
    fun onAlice(): Job = scope.launch { assist() }
}
