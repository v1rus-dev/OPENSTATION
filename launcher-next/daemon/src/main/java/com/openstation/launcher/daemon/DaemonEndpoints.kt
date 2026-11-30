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
