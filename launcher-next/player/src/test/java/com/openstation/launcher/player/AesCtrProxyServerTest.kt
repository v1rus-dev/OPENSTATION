package com.openstation.launcher.player

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import kotlin.concurrent.thread
import java.util.Collections
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket

class AesCtrProxyServerTest {
    private val key = ByteArray(16) { it.toByte() }
    private val plain = ByteArray(4096) { (it % 251).toByte() }

    private fun testRange(upstreamSupportsRange: Boolean) {
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16)))
        val encrypted = cipher.doFinal(plain)
        val upstream = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val serverThread = thread(isDaemon = true) {
            val socket = upstream.accept()
            val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
            var range: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
            }
            val output = socket.getOutputStream()
            if (range != null && upstreamSupportsRange) {
                val bits = range.removePrefix("bytes=").split("-")
                val start = bits[0].toInt()
                val end = bits.getOrNull(1)?.toIntOrNull()?.coerceAtMost(encrypted.lastIndex) ?: encrypted.lastIndex
                val bytes = encrypted.copyOfRange(start, end + 1)
                output.write("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $start-$end/${encrypted.size}\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                output.write(bytes)
            } else {
                output.write("HTTP/1.1 200 OK\r\nContent-Length: ${encrypted.size}\r\nConnection: close\r\n\r\n".toByteArray())
                output.write(encrypted)
            }
            output.flush()
            socket.close()
        }
        val proxy = AesCtrProxyServer(allowCleartextUpstream = true)
        try {
            val hex = key.joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val target = proxy.registerStream("http://${InetAddress.getLoopbackAddress().hostAddress}:${upstream.localPort}/audio", hex, "flac")
            val client = URL(target).openConnection() as HttpURLConnection
            client.setRequestProperty("Range", "bytes=37-99")
            client.readTimeout = 3000
            assertEquals(206, client.responseCode)
            assertEquals("bytes 37-99/4096", client.getHeaderField("Content-Range"))
            assertArrayEquals(plain.copyOfRange(37, 100), client.inputStream.use { it.readBytes() })
            client.disconnect()
        } finally {
            proxy.stop()
            upstream.close()
            serverThread.join(3000)
        }
    }

    @Test fun decryptsRangeWhenUpstreamHonorsRange() = testRange(true)
    @Test fun decryptsRangeWhenUpstreamIgnoresRange() = testRange(false)

    @Test fun concurrentStartsUseOneListeningPort() {
        val proxy = AesCtrProxyServer(allowCleartextUpstream = true)
        val ports = Collections.synchronizedList(mutableListOf<Int>())
        try {
            val workers = (1..20).map { thread { ports.add(proxy.start()) } }
            workers.forEach { it.join() }
            assertEquals(20, ports.size)
            assertEquals(1, ports.toSet().size)
        } finally {
            proxy.stop()
        }
    }

    // --- AC-143 ---

    private fun hex() = key.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private fun lo() = InetAddress.getLoopbackAddress()

    @Test fun streamPathContains128BitRandomHexId() {
        val proxy = AesCtrProxyServer(allowCleartextUpstream = true)
        try {
            val url = proxy.registerStream("https://upstream.example/a", hex(), "mp3")
            val m = Regex("^http://[^/]+/stream/([0-9a-f]{32})\\.mp3$").matchEntire(url)
            assertTrue(url, m != null)
            val ids = (1..200).map { Regex("/stream/([0-9a-f]{32})").find(proxy.registerStream("https://u.example/$it", hex(), "mp3"))!!.groupValues[1] }
            // Случайные идентификаторы не повторяются (200 из 2^128) и используют все 16 старших полубайтов, а не счётчик.
            assertEquals(200, ids.toSet().size)
            assertTrue(ids.map { it[0] }.toSet().size > 4)
        } finally {
            proxy.stop()
        }
    }

    private fun rawStatus(port: Int, request: String): String =
        Socket(lo(), port).use { s ->
            s.soTimeout = 3000
            s.getOutputStream().write(request.toByteArray()); s.getOutputStream().flush()
            s.getInputStream().bufferedReader(Charsets.US_ASCII).readLine().orEmpty()
        }

    @Test fun otherPathsAreNotFound() {
        val proxy = AesCtrProxyServer(allowCleartextUpstream = true)
        try {
            val url = proxy.registerStream("https://upstream.example/a", hex(), "flac")
            val port = proxy.port
            val id = Regex("/stream/([0-9a-f]{32})").find(url)!!.groupValues[1]
            val bad = listOf(
                "/", "/stream/", "/stream/" + "0".repeat(32) + ".flac", "/stream/$id", "/stream/${id.take(31)}.flac",
                "/x/stream/$id.flac", "/stream/$id.flac/extra", "/stream/${id.uppercase()}.flac", "/$id.flac",
                "/stream/" + java.util.UUID.randomUUID().toString() + ".flac",
            )
            for (path in bad) {
                val line = rawStatus(port, "GET $path HTTP/1.1\r\nHost: x\r\n\r\n")
                assertTrue("$path -> $line", line.contains(" 404 "))
            }
            // Неизвестный путь — 404 и для не-GET: метод не раскрывает наличие потока.
            assertTrue(rawStatus(port, "POST /nope HTTP/1.1\r\n\r\n").contains(" 404 "))
            // Известный путь, неподдерживаемый метод — 405.
            assertTrue(rawStatus(port, "POST /stream/$id.flac HTTP/1.1\r\n\r\n").contains(" 405 "))
        } finally {
            proxy.stop()
        }
    }

    @Test fun addressesAreNeverLogged() {
        val lines = Collections.synchronizedList(mutableListOf<String>())
        val proxy = AesCtrProxyServer({ lines.add(it) }, allowCleartextUpstream = true)
        val upstream = ServerSocket(0, 4, lo())
        val serverThread = thread(isDaemon = true) {
            try {
                val socket = upstream.accept()
                socket.getInputStream().bufferedReader(Charsets.US_ASCII).let { r -> while (r.readLine()?.isNotEmpty() == true) {} }
                socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\nabcd".toByteArray())
                socket.close()
            } catch (_: Exception) {}
        }
        val upstreamUrl = "http://${lo().hostAddress}:${upstream.localPort}/secret-upstream-path"
        try {
            val url = proxy.registerStream(upstreamUrl, hex(), "flac")
            val port = proxy.port
            val id = Regex("/stream/([0-9a-f]{32})").find(url)!!.groupValues[1]
            (URL(url).openConnection() as HttpURLConnection).apply { readTimeout = 3000 }.inputStream.use { it.readBytes() }
            proxy.stop() // закрытие слушающего сокета провоцирует ошибку accept → единственный путь записи в лог
            serverThread.join(3000)
            for (l in lines) {
                assertFalse(l, l.contains(port.toString()) || l.contains(id) || l.contains("secret-upstream-path") || l.contains(lo().hostAddress.orEmpty()))
            }
        } finally {
            proxy.stop()
            upstream.close()
        }
    }

    // --- устойчивость к локальному перебору порта (ревью T-9) ---

    private fun closedWithoutResponse(port: Int, payload: ByteArray): Boolean =
        Socket(lo(), port).use { sock ->
            sock.soTimeout = 4000
            try { sock.getOutputStream().write(payload); sock.getOutputStream().flush() } catch (_: java.io.IOException) {}
            try { sock.getInputStream().read() < 0 } catch (_: java.io.IOException) { true }
        }

    @Test fun oversizedRequestLineIsDroppedWithoutResponse() {
        val proxy = AesCtrProxyServer()
        try {
            proxy.registerStream("https://upstream.example/a", hex(), "mp3")
            assertTrue(closedWithoutResponse(proxy.port, ("GET /" + "a".repeat(20_000) + " HTTP/1.1\r\n\r\n").toByteArray()))
        } finally { proxy.stop() }
    }

    @Test fun headerFloodIsDroppedWithoutResponse() {
        val proxy = AesCtrProxyServer()
        try {
            proxy.registerStream("https://upstream.example/a", hex(), "mp3")
            val flood = "GET / HTTP/1.1\r\n" + "X: y\r\n".repeat(200) + "\r\n"
            assertTrue(closedWithoutResponse(proxy.port, flood.toByteArray()))
        } finally { proxy.stop() }
    }

    @Test fun cleartextUpstreamIsRejectedByDefault() {
        val proxy = AesCtrProxyServer()
        try {
            for (u in listOf("http://upstream.example/a", "ftp://x/a", "file:///etc/passwd", "/relative")) {
                try { proxy.registerStream(u, hex(), "mp3"); throw AssertionError("принят $u") } catch (_: IllegalArgumentException) {}
            }
            proxy.registerStream("https://upstream.example/a", hex(), "mp3")
        } finally { proxy.stop() }
    }

    @Test fun connectionsBeyondPoolLimitAreClosedNotQueued() {
        val proxy = AesCtrProxyServer()
        try {
            proxy.registerStream("https://upstream.example/a", hex(), "mp3")
            // Молчащие соединения занимают все рабочие потоки (8); девятое закрывается сервером сразу.
            val idle = (1..8).map { Socket(lo(), proxy.port) }
            Thread.sleep(300)
            val extra = Socket(lo(), proxy.port).apply { soTimeout = 3000 }
            assertTrue(extra.getInputStream().read() < 0)
            extra.close(); idle.forEach { it.close() }
        } finally { proxy.stop() }
    }
}
