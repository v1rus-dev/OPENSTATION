package com.openstation.launcher.app.home

import androidx.compose.runtime.Immutable

/**
 * Описание ряда главного экрана (AC-110). Экран — фиксированная колонка по списку [build]; ряд знает только свои
 * данные, поэтому добавление ряда не меняет раскладку остальных. [key] — стабильный ключ композиции и ключ в тестах.
 * [compact] — плотная раскладка, когда рядов много (умный дом): меняет только высоты, не состав.
 */
@Immutable
sealed interface HomeRowModel {
    val key: String

    /** «Алиса» + «Сейчас играет». */
    data class Hero(val nowPlaying: NowPlaying?, val aliceAvailable: Boolean, val compact: Boolean) : HomeRowModel {
        override val key get() = KEY_HERO
    }

    data class Apps(val apps: List<HomeApp>, val compact: Boolean) : HomeRowModel {
        override val key get() = KEY_APPS
    }

    /** Ряд пилюль с заголовком из данных (его локализует поставщик ряда). */
    data class Chips(override val key: String, val title: String, val items: List<ChipItem>) : HomeRowModel

    data object Quick : HomeRowModel {
        override val key get() = KEY_QUICK
    }

    companion object {
        const val KEY_HERO = "hero"
        const val KEY_APPS = "apps"
        const val KEY_QUICK = "quick"

        /** Порядок рядов: Алиса/музыка → приложения → дополнительные → быстрый доступ. */
        fun build(state: HomeState): List<HomeRowModel> {
            val compact = state.extraRows.isNotEmpty()
            return buildList {
                add(Hero(state.nowPlaying, aliceAvailable = state.connection != Connection.Offline, compact = compact))
                add(Apps(state.apps, compact))
                addAll(state.extraRows)
                add(Quick)
            }
        }
    }
}

/** Ряд «Приложения» (H-09): закреплённые в заданном порядке, затем остальные по давности запуска, не больше [MAX_HOME_APPS]. */
fun selectHomeApps(all: List<HomeApp>): List<HomeApp> {
    val (pinned, rest) = all.partition { it.pinned }
    return (pinned + rest.sortedByDescending { it.lastUsedMs }).take(MAX_HOME_APPS)
}

const val MAX_HOME_APPS = 6
