package com.openstation.launcher.daemon

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Слушатель UDP-команд демона на loopback ([DaemonEndpoints.UDP_COMMAND_PORT]).
 * В L0–L1 не подключён: порт 8086 принадлежит службе станции (AC-124); приёмник включается в L3.
 *

 * [run] занимает порт и работает до отмены корутины; закрытие сокета при отмене — в `finally`.
 */
class UdpEventReceiver(
    private val endpoints: DaemonEndpoints = DaemonEndpoints(),
    private val parser: UdpCommandParser = UdpCommandParser(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutableEvents = MutableSharedFlow<UdpEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<UdpEvent> = mutableEvents

    @Volatile
    var boundPort: Int = -1
        private set

    suspend fun run() = withContext(io) {
        val socket = DatagramSocket(null)
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(InetAddress.getByName(DaemonEndpoints.HOST), endpoints.udpCommandPort))
            boundPort = socket.localPort
            // На 1 байт больше лимита, чтобы отличить «ровно лимит» от «сверх лимита».
            val buf = ByteArray(DaemonEndpoints.MAX_UDP_COMMAND_BYTES + 1)
            // receive() не прерывается отменой корутины: короткий тайм-аут даёт проверять отмену.
            socket.soTimeout = RECEIVE_POLL_MS
            while (true) {
                ensureActive()
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                parser.parse(packet.data, packet.length)?.let { mutableEvents.tryEmit(it) }
            }
        } finally {
            boundPort = -1
            socket.close()
        }
    }

    private companion object {
        const val RECEIVE_POLL_MS = 200
    }
}
