package com.openstation.launcher.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.openstation.launcher.app.LauncherApp
import com.openstation.launcher.app.home.ChipItem
import com.openstation.launcher.app.home.ClockState
import com.openstation.launcher.app.home.FixedHomeAppsSource
import com.openstation.launcher.app.home.FixedNowPlayingSource
import com.openstation.launcher.app.home.FixedWeatherSource
import com.openstation.launcher.app.home.HomeApp
import com.openstation.launcher.app.home.HomeRowModel
import com.openstation.launcher.app.home.HomeStateHolder
import com.openstation.launcher.app.home.NowPlaying
import com.openstation.launcher.app.home.WeatherInfo
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.daemon.StationState
import com.openstation.launcher.daemon.StationStatus
import kotlinx.coroutines.flow.MutableStateFlow

/** Сценарии записей каталога главного экрана (AC-110, матрица H-*); данные — фейковые. */
enum class HomeScenario { Playing, Idle, Offline, NoWeather, MicMuted, NoApps, ClockFast, SmartRows, Banner }

private val FakeApps = listOf(
    HomeApp("ym", "Яндекс Музыка", pinned = true),
    HomeApp("tube", "Видео", pinned = true),
    HomeApp("kino", "Кинопоиск", lastUsedMs = 5),
    HomeApp("tv", "ТВ", lastUsedMs = 4),
    HomeApp("photo", "Фото", lastUsedMs = 3),
    HomeApp("files", "Файлы", lastUsedMs = 2),
    HomeApp("game", "Игры", lastUsedMs = 1),
)

private val FakeTrack = NowPlaying("Кино · Моя волна", "Звезда по имени Солнце", "Спокойное", playing = true, progress = 0.38f)

private val SmartRows = listOf(
    HomeRowModel.Chips("favorites", "Избранное", listOf(ChipItem("lamp", "Люстра"), ChipItem("ac", "Кондиционер"), ChipItem("blinds", "Шторы"), ChipItem("floor", "Торшер"))),
    HomeRowModel.Chips("scenes", "Сценарии", listOf(ChipItem("away", "Я ушёл"), ChipItem("movie", "Кино"), ChipItem("night", "Спокойной ночи"))),
)

@Composable
fun rememberCatalogHome(s: HomeScenario): HomeStateHolder {
    val scope = rememberCoroutineScope()
    return remember(scope, s) {
        val offline = s == HomeScenario.Offline || s == HomeScenario.Banner
        HomeStateHolder(
            scope = scope,
            station = MutableStateFlow(
                if (offline) StationState.Disconnected()
                else StationState.Connected(StationStatus(micMuted = s == HomeScenario.MicMuted, volumePercent = 42)),
            ),
            nowPlaying = FixedNowPlayingSource(if (s == HomeScenario.Idle || s == HomeScenario.NoApps) null else FakeTrack),
            apps = FixedHomeAppsSource(if (s == HomeScenario.NoApps) emptyList() else FakeApps),
            weather = FixedWeatherSource(if (s == HomeScenario.NoWeather) null else WeatherInfo(-3, "Облачно", "Москва")),
            wifi = MutableStateFlow(true),
            extraRows = MutableStateFlow(if (s == HomeScenario.SmartRows) SmartRows else emptyList()),
            assist = {},
        )
    }
}

/** Запись каталога: настоящий главный экран с фейковыми данными. `home-clock-fast` — часы с секундами (замер рекомпозиций). */
@Composable
fun CatalogHome(s: HomeScenario) {
    val stack = remember { ScreenStack() }
    val clock = remember(s) { ClockState(withSeconds = s == HomeScenario.ClockFast) }
    LauncherApp(stack, home = rememberCatalogHome(s), clock = clock)
}
