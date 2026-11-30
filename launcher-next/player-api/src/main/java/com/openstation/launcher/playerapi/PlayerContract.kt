package com.openstation.launcher.playerapi

/**
 * Контракт между `:app` и процессом `:player`: строки Intent-действий, ключей extras и команд.
 * Значения совпадают со строками старого `launcher/` (заморозка `d82751706b`); сверяет `PlayerContractTest`.
 * Менять значения нельзя: их шлёт демон/прошивка и принимают оба лаунчера на одном устройстве.
 */
object PlayerContract {
    /** `StationAudioService.ACTION_SET_EQ` — применить пресет эквалайзера. */
    const val ACTION_SET_EQ = "com.openstation.launcher.SET_EQ"
    const val EXTRA_PRESET = "preset"

    /** `StationAudioService.ACTION_MUSIC_CMD` — команда службе плеера (в `launcher/` называется так же, как действие экрана). */
    const val ACTION_SERVICE_MUSIC_CMD = "com.openstation.launcher.SERVICE_MUSIC_CMD"

    /** `YandexMusicActivity.ACTION_MUSIC_CMD` — команда от экрана музыки. */
    const val ACTION_MUSIC_CMD = "com.openstation.launcher.MUSIC_CMD"

    /** `YandexMusicPlayer.ACTION_MUSIC_STATE` — широковещательный снимок состояния плеера. */
    const val ACTION_MUSIC_STATE = "com.openstation.launcher.MUSIC_STATE"
    const val EXTRA_SNAPSHOT_JSON = "snapshot_json"

    // Extras команд ACTION_SERVICE_MUSIC_CMD.
    const val EXTRA_CMD = "cmd"
    const val EXTRA_MOOD = "mood"
    const val EXTRA_SEED = "seed"
    const val EXTRA_QUERY = "query"
    const val EXTRA_ACTION = "action"
    const val EXTRA_TOKEN = "token"
    const val EXTRA_AUTO_PLAY = "autoPlay"

    // Значения extra `cmd`.
    const val CMD_PLAY_MY_WAVE = "play_my_wave"
    const val CMD_PLAY_QUERY = "play_query"
    const val CMD_ACTION = "action"
    const val CMD_OAUTH = "oauth"

    // Значения extra `action` (регистр не важен, `StationAudioService.handleMusicAction`).
    val MUSIC_ACTIONS: List<String> = listOf(
        "PLAY", "PLAY_PAUSE", "TOGGLE", "RESUME", "PLAY_ONLY", "PAUSE", "STOP",
        "MOVE_FORWARD", "NEXT", "MOVE_BACKWARD", "PREV", "PREVIOUS",
        "LIKE", "DISLIKE", "PLAY_LIKED", "LIKED", "PLAY_CHART", "CHART",
        "MY_WAVE", "PLAY_MY_WAVE", "WAVE",
    )
}
