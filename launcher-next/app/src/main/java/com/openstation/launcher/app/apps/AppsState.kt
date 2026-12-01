package com.openstation.launcher.app.apps

import androidx.compose.runtime.Immutable

/** Приложение в сетке. [pinned] — закреплено на главном. */
@Immutable
data class AppEntry(val pkg: String, val label: String, val leanback: Boolean, val pinned: Boolean = false)

/** Состояние экрана «Приложения» (AC-111): скелетон, пусто, ошибка с «Повторить», содержимое. */
sealed interface AppsState {
    data object Loading : AppsState
    data object Empty : AppsState
    data object Error : AppsState

    @Immutable
    data class Content(val apps: List<AppEntry>) : AppsState
}

/** Ключи фокуса экрана (они же `testTag`). */
object AppsKeys {
    const val INITIAL = "apps.initial"
    const val BACK = "back"
    const val RETRY = "apps.retry"
    const val REFRESH = "apps.refresh"
    const val GRID = "apps.grid"
    const val MENU_LAYER = "apps-menu"
    fun tile(pkg: String) = "apps.tile.$pkg"
    fun menuItem(item: MenuItem) = "apps.menu.${item.name.lowercase()}"
}

/** Пункты меню плитки; порядок — как в макете ТВ 08 («Удалить» последним, опасное). */
enum class MenuItem { Open, Pin, Move, Hide, About, Delete }
