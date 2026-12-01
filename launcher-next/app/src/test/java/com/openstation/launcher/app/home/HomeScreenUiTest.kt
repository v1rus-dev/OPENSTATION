package com.openstation.launcher.app.home

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import com.openstation.launcher.app.LauncherApp
import com.openstation.launcher.app.confirm.CountingDaemon
import com.openstation.launcher.app.nav.Screen
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.catalog.RecompositionCounters
import com.openstation.launcher.daemon.AssistButtonAction
import com.openstation.launcher.daemon.StationState
import com.openstation.launcher.daemon.StationStatus
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.focus.LocalAnimatorScale
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** AC-110 на настоящем хосте: состояния матрицы H-* (содержимое, нет связи, нет погоды, mic, нет приложений, фокус, Back/Home) и метрика рекомпозиций. */
@OptIn(ExperimentalTestApi::class)
// Окно 16:9 как у ТВ-кадра (по умолчанию Robolectric — узкий портрет, ряды не помещаются).
@Config(qualifiers = "w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class HomeScreenUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val station = MutableStateFlow<StationState>(StationState.Connected(StationStatus(volumePercent = 42)))
    private val playing = FixedNowPlayingSource()
    private val apps = FixedHomeAppsSource()
    private val weather = FixedWeatherSource(WeatherInfo(-3, "Облачно", "Москва"))
    private val wifi = MutableStateFlow(true)
    private val stack = ScreenStack()
    private var nowMs = 1_796_074_807_000L // 2026-11-30 21:40:07 UTC
    private val clock = ClockState({ nowMs }, ZoneId.of("UTC"))
    private var assisted = 0
    private var holder = newHolder { assisted++ }

    private fun newHolder(assist: suspend () -> Unit) = HomeStateHolder(scope, station, playing, apps, weather, wifi, assist = assist)

    private fun start() {
        RecompositionCounters.reset()
        rule.setContent {
            CompositionLocalProvider(LocalAnimatorScale provides 0f) { PaperSignalTheme { LauncherApp(stack, home = holder, clock = clock) } }
        }
        rule.waitForIdle()
    }

    @After fun tearDown() = scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() ?: Unit

    private fun key(k: Key) = rule.onNodeWithTag(Screen.HOME.tag).performKeyInput { pressKey(k) }
    private fun back() = rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    private fun focused(tag: String) = rule.onNodeWithTag(tag).assertIsFocused()
    private val fiveApps get() = (1..5).map { HomeApp("a$it", "Прил$it", lastUsedMs = (10 - it).toLong()) }

    @Test fun h01_playingShowsTrackControlsAndInitialFocusOnAlice() {
        playing.flow.value = NowPlaying("Кино · Моя волна", "Звезда по имени Солнце", "Спокойное", true, 0.38f)
        apps.flow.value = fiveApps
        start()
        rule.onNodeWithText("Звезда по имени Солнце").assertIsDisplayed()
        rule.onNodeWithTag(HomeKeys.NP_PLAY).assertIsDisplayed()
        rule.onNodeWithTag(CLOCK_TAG).assertTextEquals("21:40")
        rule.onNodeWithTag(DATE_TAG).assertTextEquals("ПОНЕДЕЛЬНИК · 30 НОЯБРЯ")
        rule.onNodeWithTag(WEATHER_TAG).assertIsDisplayed()
        rule.onNodeWithText("−3°").assertIsDisplayed()
        focused(HomeKeys.ALICE)
    }

    @Test fun h02_idleShowsNothingPlayingWaveAndFocusOnAlice() {
        start()
        rule.onNodeWithText("Ничего не играет").assertIsDisplayed()
        rule.onNodeWithTag(HomeKeys.NP_WAVE).assertIsDisplayed()
        rule.onNodeWithText("АЛИСА · ГОТОВА").assertIsDisplayed()
        focused(HomeKeys.ALICE)
    }

    @Test fun h04_offlineShowsBannerAndAliceUnavailable() {
        station.value = StationState.Disconnected()
        start()
        rule.onNodeWithTag(BANNER_TAG).assertIsDisplayed()
        rule.onNodeWithText("Нет связи со станцией").assertIsDisplayed()
        rule.onNodeWithText("Алиса недоступна").assertIsDisplayed()
        focused(HomeKeys.ALICE)
    }

    @Test fun h06_noWeatherHidesBlock() {
        weather.flow.value = null
        start()
        rule.onNodeWithTag(WEATHER_TAG).assertDoesNotExist()
        rule.onNodeWithTag(CLOCK_TAG).assertIsDisplayed()
    }

    @Test fun h07_micMutedAndVolumeLabelsInTopBar() {
        station.value = StationState.Connected(StationStatus(micMuted = true, volumePercent = 42))
        start()
        rule.onNodeWithText("Микрофон выключен").assertIsDisplayed()
        rule.onNodeWithText("Громкость 42").assertIsDisplayed()
        rule.onNodeWithText("Wi-Fi").assertIsDisplayed()
    }

    @Test fun h07_noMicLabelWhenNotMuted() {
        start()
        rule.onNodeWithText("Микрофон выключен").assertDoesNotExist()
    }

    @Test fun h08_noAppsShowsAllAppsTileThatOpensApps() {
        start()
        rule.onNodeWithText("Все приложения").assertIsDisplayed()
        rule.onNodeWithTag(HomeKeys.APPS_ALL).requestFocus()
        rule.waitForIdle()
        key(Key.DirectionCenter); rule.waitForIdle()
        assertEquals(Screen.APPS, stack.state.value.top.screen)
    }

    @Test fun h09_appsRowShowsPinnedFirstMaxSix() {
        apps.flow.value = (1..9).map { HomeApp("a$it", "Прил$it", pinned = it == 9, lastUsedMs = it.toLong()) }
        start()
        rule.onNodeWithTag("app.a9").assertIsDisplayed()
        rule.onNodeWithTag("app.a8").assertIsDisplayed()
        rule.onNodeWithTag("app.a4").assertIsDisplayed()
        rule.onNodeWithTag("app.a3").assertDoesNotExist()
    }

    @Test fun quickAccessOpensScreens() {
        start()
        for ((tag, screen) in listOf(
            HomeKeys.QUICK_MUSIC to Screen.MUSIC, HomeKeys.QUICK_APPS to Screen.APPS,
            HomeKeys.QUICK_TIMERS to Screen.TIMERS, HomeKeys.QUICK_SETTINGS to Screen.SETTINGS,
        )) {
            rule.onNodeWithTag(tag).requestFocus(); rule.waitForIdle()
            key(Key.DirectionCenter); rule.waitForIdle()
            assertEquals(screen, stack.state.value.top.screen)
            // «Приложения» — настоящий экран (T-15), остальные — заглушки до своих задач.
            if (screen == Screen.APPS) rule.onNodeWithTag(Screen.APPS.tag).assertIsDisplayed()
            else rule.onNodeWithText("Появится позже").assertIsDisplayed()
            back(); rule.waitForIdle()
            focused(tag) // H-10: возврат на ту же плитку
        }
    }

    @Test fun h10_focusReturnsToSameAppTile() {
        apps.flow.value = fiveApps
        start()
        rule.onNodeWithTag("app.a3").requestFocus(); rule.waitForIdle()
        stack.push(Screen.APPS); rule.waitForIdle()
        rule.onNodeWithTag(Screen.APPS.tag).assertIsDisplayed()
        back(); rule.waitForIdle()
        focused("app.a3")
    }

    @Test fun h11_bannerAppearanceAndRemovalKeepFocus() {
        apps.flow.value = fiveApps
        start()
        rule.onNodeWithTag("app.a2").requestFocus(); rule.waitForIdle()
        station.value = StationState.Disconnected(); rule.waitForIdle()
        rule.onNodeWithTag(BANNER_TAG).assertIsDisplayed()
        focused("app.a2")
        station.value = StationState.Connected(StationStatus()); rule.waitForIdle()
        rule.onNodeWithTag(BANNER_TAG).assertDoesNotExist()
        focused("app.a2")
    }

    @Test fun h11_focusOnAliceSurvivesBannerToo() {
        start()
        station.value = StationState.Disconnected(); rule.waitForIdle()
        focused(HomeKeys.ALICE)
    }

    @Test fun h14_backOnHomeDoesNothingAndHomeReturns() {
        start()
        back(); rule.waitForIdle()
        rule.onNodeWithTag(Screen.HOME.tag).assertIsDisplayed()
        assertEquals(1, stack.state.value.entries.size)
        rule.onNodeWithTag(HomeKeys.QUICK_SETTINGS).requestFocus(); rule.waitForIdle()
        stack.push(Screen.SETTINGS); rule.waitForIdle()
        stack.home(); rule.waitForIdle()
        rule.onNodeWithTag(Screen.HOME.tag).assertIsDisplayed()
        focused(HomeKeys.QUICK_SETTINGS)
    }

    @Test fun backReachableInEveryState() {
        station.value = StationState.Disconnected()
        start()
        stack.push(Screen.APPS); rule.waitForIdle()
        back(); rule.waitForIdle()
        rule.onNodeWithTag(Screen.HOME.tag).assertIsDisplayed()
    }

    @Test fun aliceOkTriggersAssist() {
        start()
        focused(HomeKeys.ALICE)
        key(Key.DirectionCenter); rule.waitForIdle()
        rule.waitUntil(5_000) { assisted == 1 }
    }

    @Test fun aliceOkPostsTriggerToDaemon() {
        CountingDaemon().use { daemon ->
            val assist = AssistButtonAction(daemon.client)
            holder = newHolder { assist.run() }
            start()
            focused(HomeKeys.ALICE)
            key(Key.DirectionCenter); rule.waitForIdle()
            rule.waitUntil(5_000) { daemon.calls.isNotEmpty() }
            assertEquals(listOf("POST /api/assistant/trigger"), daemon.calls.toList())
        }
    }

    @Test fun playerButtonsCallCommands() {
        val calls = mutableListOf<String>()
        val p = object : PlayerCommands {
            override fun previous() { calls += "prev" }
            override fun playPause() { calls += "play" }
            override fun next() { calls += "next" }
            override fun like() { calls += "like" }
            override fun myWave() { calls += "wave" }
        }
        holder = HomeStateHolder(scope, station, playing, apps, weather, wifi, assist = {}, player = p)
        start()
        rule.onNodeWithTag(HomeKeys.NP_WAVE).requestFocus(); rule.waitForIdle()
        key(Key.DirectionCenter); rule.waitForIdle()
        playing.flow.value = NowPlaying("s", "t", "a", true, 0f); rule.waitForIdle()
        for (t in listOf(HomeKeys.NP_PREV, HomeKeys.NP_PLAY, HomeKeys.NP_NEXT, HomeKeys.NP_LIKE)) {
            rule.onNodeWithTag(t).requestFocus(); rule.waitForIdle()
            key(Key.DirectionCenter); rule.waitForIdle()
        }
        assertEquals(listOf("wave", "prev", "play", "next", "like"), calls)
    }

    // --- метрика рекомпозиций (plan §6), то же, что `recomp_check.py` меряет на устройстве ---

    private val rowTags = listOf("home.row.hero", "home.row.apps", "home.row.quick")

    @Test fun clockTickDoesNotRecomposeRootRowsOrClockText() {
        apps.flow.value = fiveApps
        start()
        val tags = listOf("home.root", "home.clock.text") + rowTags
        val before = tags.associateWith { RecompositionCounters.get(it) }
        rule.onRoot().captureToImage()
        val draws0 = RecompositionCounters.get("home.clock.draw")
        repeat(10) {
            rule.runOnIdle { nowMs += 60_000; clock.refresh() }
            rule.waitForIdle()
            rule.onRoot().captureToImage() // принудительно рисует кадр: без него Robolectric не вызывает draw-модификаторы
        }
        tags.forEach { assertEquals("рекомпозиции $it", before.getValue(it), RecompositionCounters.get(it)) }
        assertEquals("10:50 после 10 тиков", "21:50", clock.time)
        val draws = RecompositionCounters.get("home.clock.draw") - draws0
        assertTrue("отрисовок часов $draws", draws in 9..11)
    }

    @Test fun dpadAcrossAppsRecomposesAtMostTwoTilesPerPress() {
        apps.flow.value = (1..6).map { HomeApp("a$it", "Прил$it", lastUsedMs = (10 - it).toLong()) }
        start()
        rule.onNodeWithTag("app.a1").requestFocus(); rule.waitForIdle()
        val tiles = (1..6).map { "home.tile.a$it" }
        repeat(5) { press ->
            val tilesBefore = tiles.associateWith { RecompositionCounters.get(it) }
            val othersBefore = (listOf("home.root") + rowTags).associateWith { RecompositionCounters.get(it) }
            key(Key.DirectionRight); rule.waitForIdle()
            val changed = tiles.count { RecompositionCounters.get(it) != tilesBefore.getValue(it) }
            assertTrue("нажатие ${press + 1}: рекомпозиций плиток $changed", changed in 1..2)
            othersBefore.forEach { (t, v) -> assertEquals("нажатие ${press + 1}: $t", v, RecompositionCounters.get(t)) }
        }
        focused("app.a6")
    }
}
