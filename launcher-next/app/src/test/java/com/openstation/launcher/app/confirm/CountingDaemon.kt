package com.openstation.launcher.app.confirm

import com.openstation.launcher.daemon.DaemonClient
import com.openstation.launcher.daemon.DaemonEndpoints
import com.openstation.launcher.daemon.DaemonLogger
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * Локальный HTTP-сервер вместо демона (порт 0) и настоящий [DaemonClient] к нему: считает все обращения.
 * `DaemonClient` — final-класс, поэтому фейк — это сервер, а не подкласс (адрес — только через порт, AC-103).
 */
class CountingDaemon : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val hits = AtomicInteger()
    val requests: Int get() = hits.get()

    /** «МЕТОД путь» каждого обращения по порядку (query и тела не сохраняются). */
    val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
    val client: DaemonClient

    init {
        server.createContext("/") { ex ->
            hits.incrementAndGet()
            calls.add(ex.requestMethod + " " + ex.requestURI.path)
            ex.requestBody.readBytes()
            val body = "{}".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.write(body)
            ex.close()
        }
        server.start()
        client = DaemonClient(
            DaemonEndpoints(apiPort = server.address.port),
            logger = object : DaemonLogger { // android.util.Log в JVM-тесте недоступен
                override fun d(message: String) {}
                override fun w(message: String) {}
            },
        )
    }

    override fun close() = server.stop(0)
}
