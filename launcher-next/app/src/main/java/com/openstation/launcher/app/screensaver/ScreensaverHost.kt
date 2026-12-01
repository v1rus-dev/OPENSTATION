package com.openstation.launcher.app.screensaver

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.Color
import com.openstation.launcher.R
import com.openstation.launcher.app.home.ClockState
import com.openstation.launcher.app.home.HomeIcon
import com.openstation.launcher.app.home.HomeIconView
import com.openstation.launcher.app.home.NowPlaying
import com.openstation.launcher.app.home.WeatherInfo
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.motionDurationMs
import com.openstation.launcher.design.fpx
import java.time.ZoneId
import kotlinx.coroutines.delay

/** Кроссфейд обоев, мс (AC-112: не больше 400). */
const val SAVER_CROSSFADE_MS = 400

/** Доля высоты кадра под нижним скримом (AC-112: нижние 40 %) и его предельная непрозрачность. */
const val SCRIM_HEIGHT_FRACTION = 0.4f
const val SCRIM_MAX_ALPHA = 0.55f

/**
 * Заставка поверх [content] (AC-112). Рисуется только в состоянии [SaverState.Showing]; содержимое под ней
 * остаётся в композиции, поэтому фокус и состояние экрана не теряются. Клавиши — не здесь, а в [SaverKeyRouter].
 */
@Composable
fun ScreensaverHost(
    controller: ScreensaverController,
    config: SaverConfig,
    wallpapers: List<Wallpaper>,
    decoder: WallpaperDecoder,
    clock: ClockState,
    weather: WeatherInfo?,
    track: NowPlaying?,
    nowMs: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    initialShiftIndex: Long = 0L,
    content: @Composable () -> Unit,
) {
    val state by controller.state.collectAsState()
    Box(Modifier.fillMaxSize()) {
        content()
        val showing = state as? SaverState.Showing
        if (showing != null) SaverLayer(controller, showing, config, wallpapers, decoder, clock, weather, track, nowMs, zone, initialShiftIndex)
    }
}

@Composable
private fun SaverLayer(
    controller: ScreensaverController,
    showing: SaverState.Showing,
    config: SaverConfig,
    wallpapers: List<Wallpaper>,
    decoder: WallpaperDecoder,
    clock: ClockState,
    weather: WeatherInfo?,
    track: NowPlaying?,
    nowMs: () -> Long,
    zone: ZoneId,
    initialShiftIndex: Long,
) {
    val colors = PaperSignalTheme.colors
    val slideshow = remember { WallpaperSlideshow() }
    val fade = remember { Animatable(1f) }
    val fadeMs = motionDurationMs(SAVER_CROSSFADE_MS)
    val description = stringResource(R.string.saver_description)

    // Смена обоев: декодирование вне главного потока; нечитаемый — следующий, но не больше одного круга.
    LaunchedEffect(showing.index, wallpapers) {
        slideshow.finishFade()
        if (wallpapers.isEmpty()) return@LaunchedEffect
        var bitmap = decoder.decode(wallpapers[Math.floorMod(showing.index, wallpapers.size)])
        var tried = 1
        while (bitmap == null && tried < wallpapers.size) {
            bitmap = decoder.decode(wallpapers[Math.floorMod(showing.index + tried, wallpapers.size)])
            tried++
        }
        slideshow.swap(bitmap)
        fade.snapTo(0f)
        fade.animateTo(1f, tween(fadeMs))
        slideshow.finishFade()
    }
    // Слайд-шоу: следующий кадр через период; ручная смена перезапускает отсчёт (ключ — index).
    LaunchedEffect(showing.index, config.slideshowSeconds) {
        delay(config.slideshowSeconds * 1000L)
        controller.step(1)
    }
    // Сдвиг от выгорания: раз в минуту новое положение блока часов.
    var shiftIndex by remember(initialShiftIndex) { mutableLongStateOf(initialShiftIndex) }
    LaunchedEffect(showing.startedAtMs) {
        while (true) {
            delay(BurnInShift.PERIOD_MS)
            shiftIndex++
        }
    }
    val (dx, dy) = BurnInShift.offset(shiftIndex)
    val unit = PaperSignalTheme.frame

    Box(
        Modifier.fillMaxSize().background(colors.background).testTag(SaverTags.ROOT)
            .semantics { contentDescription = description },
    ) {
        slideshow.fading?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        slideshow.current?.let { Image(it, null, Modifier.fillMaxSize().alpha(if (slideshow.fading != null) fade.value else 1f), contentScale = ContentScale.Crop) }
        // Нижний скрим: 0 → 0,55 цвета фона на нижних 40 % кадра.
        Box(Modifier.fillMaxSize().testTag(SaverTags.SCRIM)) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(SCRIM_HEIGHT_FRACTION)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, colors.background.copy(alpha = SCRIM_MAX_ALPHA)))),
            )
        }
        val align = when (config.position) {
            ClockPosition.TopLeft -> Alignment.TopStart
            ClockPosition.BottomLeft -> Alignment.BottomStart
            ClockPosition.Center -> Alignment.Center
        }
        Box(
            Modifier.fillMaxSize()
                .offset { IntOffset(unit.dp(dx.toFloat()).roundToPx(), unit.dp(dy.toFloat()).roundToPx()) }
                .padding(start = 96.fpx, end = 96.fpx, top = 110.fpx, bottom = 110.fpx),
        ) {
            SaverClock(config, clock, weather, Modifier.align(align))
            val np = track?.takeIf { config.showNowPlaying && it.playing }
            if (np != null) {
                Row(
                    Modifier.align(Alignment.BottomEnd).testTag(SaverTags.NOW_PLAYING),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Gap16.fpx),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HomeIconView(HomeIcon.Music, 36.fpx, colors.accent)
                    BasicText(
                        stringResource(R.string.saver_now_playing, np.title, np.artist),
                        style = PaperSignalTheme.typography.bodyStrong.copy(color = colors.text),
                        maxLines = 1,
                    )
                }
            }
        }
        // Ночное затемнение: слой 0,35 цвета фона с 22:00 до 07:00 (если время станции синхронизировано).
        val night = NightDim.alpha(nowMs(), zone, config.nightDim)
        if (night > 0f) Box(Modifier.fillMaxSize().background(colors.background.copy(alpha = night)).testTag(SaverTags.NIGHT))
    }
}
