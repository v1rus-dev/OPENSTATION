package com.openstation.launcher.app

import android.content.Intent

/** Экран, который открывает входящий запуск. Список растёт вместе с экранами (T-10+). */
enum class Destination { HOME, YANDEX_MUSIC, REMOTE_SETUP }

/**
 * Что IntentRouter знает о входящем запуске: только имя компонента, через который он пришёл. Extras в этот
 * интерфейс не входят намеренно (AC-143): их нельзя прочитать, а значит, они не могут влиять на выбор экрана.
 */
interface IncomingLaunch {
    /** Простое/полное имя класса компонента (для алиаса — имя алиаса); `null` — запуск без компонента (HOME и т.п.). */
    val componentClassName: String?
}

/** Выбор экрана по имени `activity-alias` (AC-143, AC-141). Неизвестное имя и запуск без компонента — главный экран. */
object IntentRouter {
    const val ALIAS_YANDEX_MUSIC = "YandexMusicActivity"
    const val ALIAS_REMOTE_SETUP = "RemoteSetupActivity"

    fun route(launch: IncomingLaunch): Destination = when (launch.componentClassName?.substringAfterLast('.')) {
        ALIAS_YANDEX_MUSIC -> Destination.YANDEX_MUSIC
        ALIAS_REMOTE_SETUP -> Destination.REMOTE_SETUP
        else -> Destination.HOME
    }

    fun route(intent: Intent): Destination = route(object : IncomingLaunch {
        override val componentClassName: String? get() = intent.component?.className
    })
}

/**
 * Возврат домой из служб — категорией HOME, а не extra `go_home` (AC-143; им пользовался
 * `StationAudioService.bringLauncherHome` в `launcher/`).
 */
object HomeIntent {
    val action: String = Intent.ACTION_MAIN
    val category: String = Intent.CATEGORY_HOME
    const val FLAGS: Int = Intent.FLAG_ACTIVITY_NEW_TASK

    fun create(): Intent = Intent(action).addCategory(category).addFlags(FLAGS)
}
