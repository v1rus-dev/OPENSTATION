package com.openstation.launcher.daemon

import java.net.URL

/**
 * Единственное место адресов, портов, таймаутов и лимитов обращения к демону (AC-104).
 * Хост — только литерал loopback-адреса: без `localhost` и DNS. Порты демона 8086/8087/8092 нужны слушателям
 * и отправителям UDP (L2–L3); HTTP-клиент использует [apiPort].
 *
 * @param apiPort порт HTTP API; в тестах — порт локального сервера (порт 0 → реальный).
 * @param maxResponseBytes лимит размера ответа по умолчанию (1 МБ); методу с большим ответом лимит задаётся явно.
 * @param totalTimeoutMs общий срок чтения ответа: защита от «капающего» сервера, которого не ловит readTimeout.
 */
class DaemonEndpoints(
    val apiPort: Int = API_PORT,
    val udpCommandPort: Int = UDP_COMMAND_PORT,
    val connectTimeoutMs: Int = 800,
    val readTimeoutMs: Int = 800,
    val totalTimeoutMs: Long = 5_000L,
    val maxResponseBytes: Int = 1 shl 20,
) {
    /** URL запроса; [path] обязан начинаться с `/` и не содержать пробелов и управляющих символов. */
    fun url(path: String): URL {
        require(path.startsWith("/") && path.none { it.isWhitespace() || it.isISOControl() }) { "bad path" }
        return URL("http://$HOST:$apiPort$path")
    }

    companion object {
        const val HOST = "127.0.0.1"
        const val API_PORT = 8080
        const val UDP_COMMAND_PORT = 8086
        const val UDP_SPECTRUM_PORT = 8087
        const val UDP_VOICE_PORT = 8092

        /** Размер ограничителя разбора UDP-команды. */
        const val MAX_UDP_COMMAND_BYTES = 64 * 1024
    }
}

/**
 * Таймауты соединения/чтения одного пути (мс) — значения таблицы `daemon-contract.md` (по месту вызова в `launcher/`).
 * Лежат рядом с [DaemonEndpoints]: единственное место таймаутов (AC-104).
 */
class CallTimeouts(val connectMs: Int, val readMs: Int) {
    companion object {
        /** `/api/status`, `/api/capabilities`, Bluetooth-события. */
        val STATUS = CallTimeouts(800, 800)
        /** Короткие команды из `MainActivity` (`httpPostJson`). */
        val FAST = CallTimeouts(900, 900)
        val SECOND = CallTimeouts(1_000, 1_000)
        val PUSH = CallTimeouts(500, 600)
        val VOLUME_PUSH = CallTimeouts(500, 500)
        val OTA_STATUS = CallTimeouts(900, 1_200)
        val MISC_STATUS = CallTimeouts(1_500, 2_000)
        val MEDIUM_SYMMETRIC = CallTimeouts(3_000, 3_000)
        val WEATHER = CallTimeouts(2_500, 3_500)
        /** Общий `httpPostJson` мастера настройки. */
        val WIZARD = CallTimeouts(2_000, 4_000)
        /** `apps/uninstall`: демон ждёт `pm uninstall` до 45 с (`MarketInstaller.kt:313`). */
        val UNINSTALL = CallTimeouts(2_500, 50_000)
        val MISC_FLASH = CallTimeouts(2_000, 8_000)
        val ASSISTANT_TEST = CallTimeouts(2_000, 13_000)
        val WIFI_ADB = CallTimeouts(900, 20_000)
    }
}
