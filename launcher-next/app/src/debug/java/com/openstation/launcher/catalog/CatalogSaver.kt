package com.openstation.launcher.catalog

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.openstation.launcher.R
import com.openstation.launcher.app.TvPill
import com.openstation.launcher.app.home.ClockState
import com.openstation.launcher.app.home.NowPlaying
import com.openstation.launcher.app.home.WeatherInfo
import com.openstation.launcher.app.screensaver.BitmapBounds
import com.openstation.launcher.app.screensaver.ClockPosition
import com.openstation.launcher.app.screensaver.ClockStyle
import com.openstation.launcher.app.screensaver.SaverBlockers
import com.openstation.launcher.app.screensaver.SaverConfig
import com.openstation.launcher.app.screensaver.SaverKeyRouter
import com.openstation.launcher.app.screensaver.ScreensaverController
import com.openstation.launcher.app.screensaver.ScreensaverHost
import com.openstation.launcher.app.screensaver.Wallpaper
import com.openstation.launcher.app.screensaver.WallpaperCatalog
import com.openstation.launcher.app.screensaver.WallpaperDecoder
import com.openstation.launcher.app.screensaver.WallpaperValidator
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.focus.FocusMemory
import com.openstation.launcher.design.focus.LocalFocusMemory
import com.openstation.launcher.design.fpx
import java.time.ZoneOffset
import java.time.ZonedDateTime
import android.content.Context
import kotlinx.coroutines.Dispatchers

/** Сценарии записей каталога заставки (AC-112, матрица S-*); данные фейковые, время зафиксировано. */
enum class SaverScenario { Dots, Thin, Mono, Light, Night, Shift, ShowNow, OwnWalls }

/** Роутер клавиш активной записи `saver-show-now`/`saver-own-walls`: `CatalogActivity.dispatchKeyEvent` передаёт ему клавиши. */
object CatalogSaverKeys {
    @Volatile var router: SaverKeyRouter? = null
}

private val BuiltinIds = listOf(R.drawable.wall_builtin_1, R.drawable.wall_builtin_2, R.drawable.wall_builtin_3, R.drawable.wall_builtin_4)
private fun fixedMs(hour: Int) = ZonedDateTime.of(2026, 11, 30, hour, 40, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

@Composable
fun CatalogSaver(s: SaverScenario) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val hour = if (s == SaverScenario.Night) 23 else 21
    val now = remember(hour) { fixedMs(hour) }
    val config = SaverConfig(
        style = when (s) { SaverScenario.Thin -> ClockStyle.Thin; SaverScenario.Mono -> ClockStyle.Mono; else -> ClockStyle.Dots },
        position = when (s) { SaverScenario.Thin -> ClockPosition.TopLeft; SaverScenario.Mono -> ClockPosition.Center; else -> ClockPosition.BottomLeft },
    )
    val wallpapers = remember(s) {
        if (s == SaverScenario.OwnWalls) {
            WallpaperCatalog(context.getExternalFilesDir("wallpapers"), BuiltinIds, WallpaperValidator(BitmapBounds)).load()
        } else BuiltinIds.map { Wallpaper.Builtin(it) }
    }
    val decoder = remember { WallpaperDecoder({ context.resources.openRawResource(it) }, Dispatchers.IO) }
    val controller = remember(s) {
        ScreensaverController(scope, { 0 }, { SaverBlockers() }, { wallpapers.size }, listOf(0), nowMs = { now }).also { c ->
            if (s != SaverScenario.ShowNow) {
                c.showNow()
                if (s == SaverScenario.Light) c.step(3) // дюны — светлые обои: виден скрим
            }
        }
    }
    val router = remember(controller) { SaverKeyRouter(controller) }
    LaunchedEffect(router) { CatalogSaverKeys.router = router }
    val clock = remember(now) { ClockState(nowMs = { now }, zone = ZoneOffset.UTC) }
    val track = remember { NowPlaying("Кино", "Звезда по имени Солнце", "Кино", playing = true) }
    PaperSignalTheme {
        ScreensaverHost(
            controller, config, wallpapers, decoder, clock, WeatherInfo(-3, "Облачно", "Москва"), track,
            nowMs = { now }, zone = ZoneOffset.UTC, initialShiftIndex = if (s == SaverScenario.Shift) 1L else 0L,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val memory = remember { FocusMemory() }
                LaunchedEffect(Unit) { memory.requestFocus("show") }
                CompositionLocalProvider(LocalFocusMemory provides memory) {
                    TvPill(stringResource(R.string.saver_show_now), "show", Modifier.width(520.fpx)) { controller.showNow() }
                }
            }
        }
    }
}
