package com.openstation.launcher.app.screensaver

import androidx.compose.runtime.Immutable
import com.openstation.launcher.app.settings.SettingsStore

enum class ClockStyle { Dots, Thin, Mono }

enum class ClockPosition { TopLeft, BottomLeft, Center }

/** Настройки вида заставки (AC-112), снимок из [SettingsStore]. */
@Immutable
data class SaverConfig(
    val style: ClockStyle = ClockStyle.Dots,
    val position: ClockPosition = ClockPosition.BottomLeft,
    val showDate: Boolean = true,
    val showWeather: Boolean = true,
    val showNowPlaying: Boolean = true,
    val nightDim: Boolean = true,
    val slideshowSeconds: Int = 300,
) {
    companion object {
        fun from(s: SettingsStore) = SaverConfig(
            style = enumOrDefault(s.saverClockStyle, ClockStyle.Dots),
            position = enumOrDefault(s.saverClockPosition, ClockPosition.BottomLeft),
            showDate = s.saverShowDate,
            showWeather = s.saverShowWeather,
            showNowPlaying = s.saverShowNowPlaying,
            nightDim = s.saverNightDim,
            slideshowSeconds = s.saverSlideshowSeconds,
        )

        private inline fun <reified E : Enum<E>> enumOrDefault(name: String, default: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: default
    }
}

/** Состояние заставки: скрыта либо показана с обоями номер [index] (по модулю числа обоев). */
sealed interface SaverState {
    data object Hidden : SaverState
    data class Showing(val index: Int, val startedAtMs: Long) : SaverState
}
