package com.openstation.launcher.app.home

import com.openstation.launcher.app.confirm.CountingDaemon
import com.openstation.launcher.daemon.AssistButtonAction
import com.openstation.launcher.daemon.DaemonError
import com.openstation.launcher.daemon.StationState
import com.openstation.launcher.daemon.StationStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeStateHolderTest {
    private val station = MutableStateFlow<StationState>(StationState.Connecting)
    private val playing = FixedNowPlayingSource()
    private val apps = FixedHomeAppsSource()
    private val weather = FixedWeatherSource()
    private val wifi = MutableStateFlow(false)
    private val extra = MutableStateFlow<List<HomeRowModel.Chips>>(emptyList())
    private var assisted = 0

    private fun TestScope.holder() = HomeStateHolder(
        CoroutineScopeOf(this), station, playing, apps, weather, wifi, extra, assist = { assisted++ },
    )

    @Suppress("FunctionName")
    private fun CoroutineScopeOf(s: TestScope) = kotlinx.coroutines.CoroutineScope(UnconfinedTestDispatcher(s.testScheduler))

    private fun connected(mic: Boolean = false, vol: Int? = 42) = StationState.Connected(StationStatus(micMuted = mic, volumePercent = vol))

    @Test fun h02_firstPollPendingIsLoadingContentWithoutBanner() = runTest {
        val s = holder().state.value
        assertEquals(Connection.Loading, s.connection)
        assertNull(s.banner)
        assertNull(s.nowPlaying) // L1: «Ничего не играет»
    }

    @Test fun h04_disconnectedShowsBannerAndRecovers() = runTest {
        val h = holder()
        station.value = StationState.Disconnected(DaemonError.NoConnection)
        assertEquals(HomeBanner.Offline, h.state.value.banner)
        station.value = connected()
        assertNull(h.state.value.banner)
        assertEquals(Connection.Online, h.state.value.connection)
    }

    @Test fun h06_noWeatherThenWeatherAppears() = runTest {
        val h = holder()
        station.value = connected()
        assertNull(h.state.value.weather)
        weather.flow.value = WeatherInfo(-3, "Облачно", "Москва")
        assertEquals(-3, h.state.value.weather?.tempC)
    }

    @Test fun h07_micMutedAndVolumeFromStation() = runTest {
        val h = holder()
        station.value = connected(mic = true, vol = 17)
        assertTrue(h.state.value.status.micMuted)
        assertEquals(17, h.state.value.status.volumePercent)
        station.value = StationState.Disconnected()
        assertFalse(h.state.value.status.micMuted)
        assertNull(h.state.value.status.volumePercent)
    }

    @Test fun h09_appsPinnedFirstUpToSix() = runTest {
        val h = holder()
        apps.flow.value = (1..8).map { HomeApp("a$it", "a$it", pinned = it == 8, lastUsedMs = it.toLong()) }
        assertEquals(listOf("a8", "a7", "a6", "a5", "a4", "a3"), h.state.value.apps.map { it.id })
    }

    @Test fun h08_noAppsGivesEmptyList() = runTest {
        assertTrue(holder().state.value.apps.isEmpty())
    }

    @Test fun nowPlayingAppearsWithoutTouchingOtherParts() = runTest {
        val h = holder()
        station.value = connected()
        val before = h.state.value
        playing.flow.value = NowPlaying("Моя волна", "Трек", "Исполнитель", true, 0.5f)
        val after = h.state.value
        assertEquals("Трек", after.nowPlaying?.title)
        assertEquals(before.copy(nowPlaying = after.nowPlaying), after)
    }

    @Test fun h11_bannerAppearanceChangesNothingExceptConnection() = runTest {
        val h = holder()
        apps.flow.value = listOf(HomeApp("x", "X"))
        station.value = connected()
        val online = h.state.value
        station.value = StationState.Disconnected()
        val offline = h.state.value
        // Ряды приложений и быстрого доступа в модели не меняются — фокус на них не теряется.
        assertEquals(online.apps, offline.apps)
        val rowsOn = HomeRowModel.build(online)
        val rowsOff = HomeRowModel.build(offline)
        assertEquals(rowsOn.map { it.key }, rowsOff.map { it.key })
        assertEquals(rowsOn[1], rowsOff[1])
        assertEquals(rowsOn[2], rowsOff[2])
    }

    @Test fun extraRowsAreRelayed() = runTest {
        val h = holder()
        extra.value = listOf(HomeRowModel.Chips("favorites", "Избранное", emptyList()))
        assertEquals(listOf("hero", "apps", "favorites", "quick"), HomeRowModel.build(h.state.value).map { it.key })
    }

    @Test fun wifiFlag() = runTest {
        val h = holder()
        wifi.value = true
        assertTrue(h.state.value.status.wifi)
    }

    @Test fun aliceOkCallsAssist() = runTest {
        val h = holder()
        h.onAlice().join()
        assertEquals(1, assisted)
    }

    @Test fun aliceOkPostsAssistantTriggerToDaemon() = runTest {
        CountingDaemon().use { daemon ->
            val assist = AssistButtonAction(daemon.client)
            val h = HomeStateHolder(CoroutineScopeOf(this), station, playing, apps, weather, assist = { assist.run() })
            h.onAlice().join()
            // Фейк отвечает 200 на любой путь: одно обращение — `POST /api/assistant/trigger` (без fallback на Wyoming).
            assertEquals(listOf("POST /api/assistant/trigger"), daemon.calls.toList())
        }
    }
}
