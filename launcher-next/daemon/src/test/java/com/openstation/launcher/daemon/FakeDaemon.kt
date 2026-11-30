package com.openstation.launcher.daemon

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Локальный HTTP-сервер на свободном порту (порт 0): адрес в тестах не пишется литералом. */
class FakeDaemon : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val hits = ConcurrentHashMap<String, AtomicInteger>()
    val port: Int get() = server.address.port

    init {
        server.executor = Executors.newCachedThreadPool()
        server.start()
    }

    fun on(path: String, handler: (HttpExchange) -> Unit) {
        server.createContext(path) { ex ->
            hits.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
            try { handler(ex) } finally { ex.close() }
        }
    }

    fun hitCount(path: String): Int = hits[path]?.get() ?: 0

    fun json(path: String, code: Int = 200, body: String, headers: Map<String, String> = emptyMap()) = on(path) { ex ->
        ex.requestBody.readBytes()
        headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
        ex.responseHeaders.add("Content-Type", "application/json")
        val bytes = body.toByteArray()
        ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) ex.responseBody.write(bytes)
    }

    fun endpoints(readTimeoutMs: Int = 2_000, maxResponseBytes: Int = 1 shl 20, totalTimeoutMs: Long = 5_000L) =
        DaemonEndpoints(apiPort = port, readTimeoutMs = readTimeoutMs, maxResponseBytes = maxResponseBytes, totalTimeoutMs = totalTimeoutMs)

    override fun close() = server.stop(0)
}

class RecordingLogger : DaemonLogger {
    val lines = java.util.Collections.synchronizedList(ArrayList<String>())
    override fun d(message: String) { lines.add(message) }
    override fun w(message: String) { lines.add(message) }
}
