package com.openstation.launcher.app.home

import androidx.compose.runtime.Stable
import com.openstation.launcher.app.nav.Screen

/** Ключи фокуса главного экрана (они же `testTag`, их читают `walk.py` и тесты). */
object HomeKeys {
    const val ALICE = "alice"
    const val NP_PREV = "np.prev"
    const val NP_PLAY = "np.play"
    const val NP_NEXT = "np.next"
    const val NP_LIKE = "np.like"
    const val NP_WAVE = "np.wave"
    const val APPS_ALL = "apps.all"
    fun app(id: String) = "app.$id"
    fun chip(rowKey: String, id: String) = "chip.$rowKey.$id"
    val QUICK_MUSIC = "quick.music"
    val QUICK_APPS = "quick.apps"
    val QUICK_TIMERS = "quick.timers"
    val QUICK_SETTINGS = "quick.settings"
}

/** Действия экрана одним устойчивым объектом: лямбды не пересоздаются, поэтому ряды не рекомпозируются зря. */
@Stable
class HomeActions(
    val onAlice: () -> Unit,
    val onOpen: (Screen) -> Unit,
    val onLaunchApp: (String) -> Unit,
    val onChip: (rowKey: String, id: String) -> Unit,
    val player: PlayerCommands,
)
