package com.openstation.launcher.app.screensaver

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.openstation.launcher.app.home.ClockState
import com.openstation.launcher.app.home.NowPlaying
import com.openstation.launcher.app.home.WeatherInfo
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.focus.LocalAnimatorScale
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** AC-112 на настоящем хосте: состояния заставки (матрица S-01…S-06, S-08, S-09), слои, ночное затемнение, сдвиг. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class ScreensaverHostUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun ms(year: Int = 2026, hour: Int = 21) = ZonedDateTime.of(year, 11, 30, hour, 40, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    private val scope = TestScope()
    private lateinit var controller: ScreensaverController
    private var wallpapers = emptyList<Wallpaper>()
    private val track = NowPlaying("Кино", "Звезда по имени Солнце", "Кино", playing = true)

    private fun start(
        config: SaverConfig = SaverConfig(),
        now: Long = ms(),
        weather: WeatherInfo? = WeatherInfo(-3, "Облачно", "Москва"),
        playing: NowPlaying? = track,
        shown: Boolean = true,
        shift: Long = 0L,
        animatorScale: Float = 0f,
    ) {
        controller = ScreensaverController(scope, { 0 }, { SaverBlockers() }, { 4 }, listOf(0), nowMs = { 0L })
        val clock = ClockState({ now }, ZoneOffset.UTC)
        val decoder = WallpaperDecoder({ java.io.ByteArrayInputStream(ByteArray(0)) }, Dispatchers.Unconfined)
        rule.setContent {
            CompositionLocalProvider(LocalAnimatorScale provides animatorScale) {
                PaperSignalTheme {
                    ScreensaverHost(controller, config, wallpapers, decoder, clock, weather, playing, nowMs = { now }, zone = ZoneOffset.UTC, initialShiftIndex = shift) {
                        Box(Modifier.fillMaxSize().testTag("under"))
                    }
                }
            }
        }
        if (shown) rule.runOnUiThread { controller.showNow() }
        rule.waitForIdle()
    }


    private fun tag(t: String) = rule.onNodeWithTag(t)

    @Test fun hiddenByDefault_contentStays() {
        start(shown = false)
        tag(SaverTags.ROOT).assertDoesNotExist()
        tag("under").assertExists()
    }

    @Test fun shownDots_clockDateWeatherAndNowPlaying() {
        start()
        tag(SaverTags.ROOT).assertIsDisplayed()
        tag("under").assertExists() // экран под заставкой не размонтируется: фокус и состояние на месте
        tag(SaverTags.CLOCK).assertTextEquals("21:40")
        tag(SaverTags.DATE).assertTextEquals("ПОНЕДЕЛЬНИК · 30 НОЯБРЯ")
        tag(SaverTags.WEATHER).assertTextEquals("−3° ОБЛАЧНО")
        tag(SaverTags.NOW_PLAYING).assertExists()
        tag(SaverTags.SCRIM).assertExists()
    }

    private fun clockOf(style: ClockStyle) { start(SaverConfig(style = style)); tag(SaverTags.CLOCK).assertTextEquals("21:40") }
    @Test fun clockDots() = clockOf(ClockStyle.Dots)
    @Test fun clockThin() = clockOf(ClockStyle.Thin)
    @Test fun clockMono() = clockOf(ClockStyle.Mono)

    private fun clockBounds(p: ClockPosition) = run { start(SaverConfig(position = p)); tag(SaverTags.CLOCK).getBoundsInRoot() }

    @Test fun positionTopLeft() {
        val b = clockBounds(ClockPosition.TopLeft)
        assertTrue("слева сверху: $b", b.left < 480.dp && b.top < 270.dp)
    }

    @Test fun positionBottomLeft() {
        val b = clockBounds(ClockPosition.BottomLeft)
        assertTrue("слева снизу: $b", b.left < 480.dp && b.top > 270.dp)
    }

    @Test fun positionCenter() {
        val b = clockBounds(ClockPosition.Center)
        assertTrue("по центру: $b", b.left > 200.dp && b.right < 760.dp)
    }

    @Test fun dateLayerOff() {
        start(SaverConfig(showDate = false))
        tag(SaverTags.DATE).assertDoesNotExist(); tag(SaverTags.WEATHER).assertExists()
    }

    @Test fun weatherLayerOff() {
        start(SaverConfig(showWeather = false))
        tag(SaverTags.WEATHER).assertDoesNotExist(); tag(SaverTags.DATE).assertExists()
    }

    @Test fun nowPlayingLayerOff() {
        start(SaverConfig(showNowPlaying = false))
        tag(SaverTags.NOW_PLAYING).assertDoesNotExist()
    }

    @Test fun allLayersOffLeavesClockOnly() {
        start(SaverConfig(showDate = false, showWeather = false, showNowPlaying = false))
        tag(SaverTags.DATE).assertDoesNotExist(); tag(SaverTags.WEATHER).assertDoesNotExist()
        tag(SaverTags.NOW_PLAYING).assertDoesNotExist(); tag(SaverTags.CLOCK).assertExists()
    }

    @Test fun noWeatherNoMusicHidesTheirLayers() {
        start(weather = null, playing = null)
        tag(SaverTags.WEATHER).assertDoesNotExist(); tag(SaverTags.NOW_PLAYING).assertDoesNotExist()
    }

    @Test fun pausedMusicHidesNowPlaying() {
        start(playing = track.copy(playing = false))
        tag(SaverTags.NOW_PLAYING).assertDoesNotExist()
    }

    @Test fun nightDimAt23() { start(now = ms(hour = 23)); tag(SaverTags.NIGHT).assertExists() }
    @Test fun noNightDimByDay() { start(now = ms(hour = 12)); tag(SaverTags.NIGHT).assertDoesNotExist() }
    @Test fun noNightDimBefore2024() { start(now = ms(year = 2023, hour = 23)); tag(SaverTags.NIGHT).assertDoesNotExist() }
    @Test fun noNightDimWhenDisabled() { start(SaverConfig(nightDim = false), now = ms(hour = 23)); tag(SaverTags.NIGHT).assertDoesNotExist() }

    @Test fun burnInShiftMovesClockBlockWithinLimits() {
        // (+24, −24) fpx; окно 960 dp → 1 fpx = 0,5 dp. Сравнение с несдвинутым — через положение «по центру» в той же раскладке.
        val unshifted = run { start(shift = 0L); tag(SaverTags.CLOCK).getBoundsInRoot() }
        rule.activityRule.scenario.recreate()
        start(shift = 1L)
        val b = tag(SaverTags.CLOCK).getBoundsInRoot()
        assertEquals(12f, b.left.value - unshifted.left.value, 0.6f)
        assertEquals(-12f, b.top.value - unshifted.top.value, 0.6f)
    }

    @Test fun rootHasAccessibleDescriptionFromResource() {
        start()
        tag(SaverTags.ROOT).assertContentDescriptionEquals("Заставка")
    }

    @Test fun closeRemovesLayerAndWorksWithAnimationsOn() {
        start(animatorScale = 1f)
        tag(SaverTags.ROOT).assertExists()
        rule.runOnUiThread { controller.close() }
        rule.waitForIdle()
        tag(SaverTags.ROOT).assertDoesNotExist()
    }

    @Test fun clockTextIsExposedToAccessibility() {
        start()
        val node = tag(SaverTags.CLOCK).fetchSemanticsNode()
        assertTrue(SemanticsProperties.Text in node.config)
    }
}
