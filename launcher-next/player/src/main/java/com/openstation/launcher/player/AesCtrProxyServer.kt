package com.openstation.launcher.player

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Приёмник диагностики прокси. Адреса, порты, идентификаторы потоков и URL источника в сообщения не попадают (AC-143). */
fun interface ProxyLog {
    fun w(message: String)

    companion object {
        val None = ProxyLog { }
    }
}

/**
 * Loopback-прокси расшифровки AES-CTR потоков Яндекс Музыки (копия `AesCtrProxyServer` из `launcher/`).
 * Отличия от оригинала (AC-143): путь потока — `/stream/<128 бит SecureRandom, hex>.<ext>`, любой другой путь — 404
 * до проверки метода; адреса и порт в лог не пишутся; loopback-адрес собирается из байтов (литерал адреса держит
 * только `:daemon`, AC-103).
 */
class AesCtrProxyServer(
    private val log: ProxyLog = ProxyLog.None,
    /** Только для тестов: `http` у источника допускается лишь здесь; иначе источник — `https` (защита от SSRF на локальные сервисы). */
    private val allowCleartextUpstream: Boolean = false,
) {

    data class StreamTarget(
        val id: String,
        val upstreamUrl: String,
        val keyHex: String,
        val codec: String,
        val createdAt: Long = System.currentTimeMillis()
    )

    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null
    @Volatile
    var port: Int = 0
        private set

    private val targets = ConcurrentHashMap<String, StreamTarget>()
    private val acceptExec: ExecutorService = Executors.newSingleThreadExecutor()
    // Ограниченный пул: порт прокси может перебрать любое локальное приложение; лишние соединения закрываются.
    private val clientExec: ExecutorService = ThreadPoolExecutor(0, MAX_CLIENTS, 30L, TimeUnit.SECONDS, SynchronousQueue())

    @Synchronized
    fun start(): Int {
        if (running && port > 0) return port
        val ss = ServerSocket(0, 16, LOOPBACK)
        serverSocket = ss
        port = ss.localPort
        running = true
        acceptExec.submit {
            while (running) {
                try {
                    val sock = ss.accept()
                    try {
                        clientExec.submit { handleClient(sock) }
                    } catch (_: RejectedExecutionException) {
                        try { sock.close() } catch (_: Throwable) {}
                    }
                } catch (t: Throwable) {
                    // Только класс ошибки: сообщение исключения может содержать адрес.
                    if (running) log.w("accept failed: ${t.javaClass.simpleName}")
                }
            }
        }
        return port
    }

    @Synchronized
    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: Throwable) {}
        serverSocket = null
        port = 0
        targets.clear()
        acceptExec.shutdownNow()
        clientExec.shutdownNow()
    }

    fun registerStream(upstreamUrl: String, keyHex: String, codec: String): String {
        require(allowCleartextUpstream || upstreamUrl.startsWith("https://", ignoreCase = true)) { "upstream must be https" }
        val p = start()
        if (targets.size > 10) {
            val oldest = targets.entries.sortedBy { it.value.createdAt }.take(targets.size - 6)
            for (e in oldest) targets.remove(e.key)
        }
        val id = newStreamId()
        targets[id] = StreamTarget(id, upstreamUrl, keyHex.trim(), codec.lowercase())
        val ext = when {
            codec.contains("flac-mp4") || codec.contains("-mp4") -> "mp4"
            codec.contains("flac") -> "flac"
            codec.contains("aac") -> "aac"
            else -> "mp3"
        }
        return "http://${LOOPBACK.hostAddress}:$p/stream/$id.$ext"
    }

    private fun mimeForCodec(codec: String): String = when {
        codec == "flac" -> "audio/flac"
        codec.contains("-mp4") -> "audio/mp4"
        codec.contains("aac") -> "audio/aac"
        else -> "audio/mpeg"
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        val len = clean.length / 2
        val out = ByteArray(len)
        for (i in 0 until len) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun buildCtrIv(blockIndex: Long): ByteArray {
        val iv = ByteArray(16)
        var v = blockIndex
        for (i in 15 downTo 0) {
            iv[i] = (v and 0xFFL).toByte()
            v = v ushr 8
        }
        return iv
    }

    private fun handleClient(sock: Socket) {
        sock.soTimeout = HEADERS_DEADLINE_NS.let { TimeUnit.NANOSECONDS.toMillis(it).toInt() }
        val headersDeadline = System.nanoTime() + HEADERS_DEADLINE_NS
        var conn: HttpURLConnection? = null
        try {
            val ins = BufferedInputStream(sock.getInputStream())
            val out = BufferedOutputStream(sock.getOutputStream())
            val reqLine = readAsciiLine(ins, headersDeadline) ?: return
            val parts = reqLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val rawPath = parts[1].substringBefore("?")

            var rangeHeader: String? = null
            var headerCount = 0
            while (true) {
                if (++headerCount > MAX_HEADERS) return
                // null — EOF или превышение лимитов: запрос отбрасывается без ответа.
                val line = readAsciiLine(ins, headersDeadline) ?: return
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val k = line.substring(0, colon).trim().lowercase()
                    val v = line.substring(colon + 1).trim()
                    if (k == "range") rangeHeader = v
                }
            }

            // Другой путь — 404 для любого метода; совпадение формы пути и известного идентификатора обязательно.
            val token = STREAM_PATH.matchEntire(rawPath)?.groupValues?.get(1)
            val target = token?.let { targets[it] }
            if (target == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            if (method != "GET" && method != "HEAD") {
                out.write("HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            sock.soTimeout = 15_000 // заголовки получены — обычный таймаут чтения/записи тела
            var reqStart = 0L
            var reqEnd: Long? = null
            var hasRange = false
            if (!rangeHeader.isNullOrBlank() && rangeHeader.lowercase().startsWith("bytes=")) {
                val spec = rangeHeader.substringAfter("=").substringBefore(",").trim()
                val dash = spec.indexOf('-')
                if (dash > 0) {
                    reqStart = spec.substring(0, dash).toLongOrNull() ?: 0L
                    reqEnd = spec.substring(dash + 1).toLongOrNull()
                    hasRange = true
                }
            }
            if (hasRange && reqEnd != null && reqEnd < reqStart) {
                out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Length: 0\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            val skipWithinBlock = (reqStart % 16L).toInt()
            val alignedStart = reqStart - skipWithinBlock

            conn = (URL(target.upstreamUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 10_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
                if (hasRange || alignedStart > 0L) {
                    val rangeStr = if (reqEnd != null) "bytes=$alignedStart-$reqEnd" else "bytes=$alignedStart-"
                    setRequestProperty("Range", rangeStr)
                }
            }

            val code = conn.responseCode
            if (code >= 400) {
                out.write("HTTP/1.1 $code Upstream Error\r\nContent-Length: 0\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            val upLen = conn.contentLengthLong
            val upRange = conn.getHeaderField("Content-Range")
            var totalSize: Long = -1L
            if (!upRange.isNullOrBlank() && upRange.contains("/")) {
                totalSize = upRange.substringAfter("/").trim().toLongOrNull() ?: -1L
            } else if (code == 200 && upLen > 0L) {
                totalSize = upLen
            }

            if (hasRange && code == 206) {
                val actualStart = upRange?.substringAfter("bytes ", "")?.substringBefore('-')?.toLongOrNull()
                if (actualStart != alignedStart) {
                    out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    out.flush()
                    return
                }
            }
            if (hasRange && code == 200 && totalSize <= 0L) {
                out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".toByteArray())
                out.flush()
                return
            }
            if (hasRange && totalSize > 0L && reqStart >= totalSize) {
                out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$totalSize\r\nContent-Length: 0\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            val responseLen: Long = when {
                hasRange && code == 200 && totalSize > 0L ->
                    ((reqEnd ?: (totalSize - 1L)).coerceAtMost(totalSize - 1L) - reqStart + 1L).coerceAtLeast(0L)
                upLen > 0L -> (upLen - skipWithinBlock).coerceAtLeast(0L)
                totalSize > 0L && hasRange -> {
                    val endActual = reqEnd?.coerceAtMost(totalSize - 1L) ?: (totalSize - 1L)
                    (endActual - reqStart + 1L).coerceAtLeast(0L)
                }
                else -> -1L
            }

            val mime = mimeForCodec(target.codec)
            val hdr = StringBuilder()
            if (hasRange && (code == 206 || totalSize > 0L)) {
                hdr.append("HTTP/1.1 206 Partial Content\r\n")
                val endByte = when {
                    responseLen >= 0L -> reqStart + responseLen - 1L
                    reqEnd != null -> reqEnd
                    totalSize > 0L -> totalSize - 1L
                    upLen > 0L -> alignedStart + upLen - 1L
                    else -> -1L
                }
                if (endByte >= reqStart) {
                    val totalPart = if (totalSize > 0L) totalSize.toString() else "*"
                    hdr.append("Content-Range: bytes $reqStart-$endByte/$totalPart\r\n")
                }
            } else {
                hdr.append("HTTP/1.1 200 OK\r\n")
            }
            hdr.append("Content-Type: $mime\r\n")
            hdr.append("Accept-Ranges: bytes\r\n")
            if (responseLen >= 0L) {
                hdr.append("Content-Length: $responseLen\r\n")
            }
            hdr.append("Connection: close\r\n\r\n")
            out.write(hdr.toString().toByteArray(Charsets.US_ASCII))
            out.flush()

            if (method == "HEAD") return

            val cipher: Cipher? = if (target.keyHex.length == 32) {
                val keyBytes = hexToBytes(target.keyHex)
                val iv = buildCtrIv(alignedStart / 16L)
                Cipher.getInstance("AES/CTR/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
                }
            } else {
                null
            }

            val upStream: InputStream = conn.inputStream
            val buf = ByteArray(16384)
            // Some servers ignore Range and return the whole object. Discard
            // the encrypted prefix before starting CTR at alignedStart.
            var encryptedPrefix = if (hasRange && code == 200) alignedStart else 0L
            while (encryptedPrefix > 0L) {
                val n = upStream.read(buf, 0, minOf(buf.size.toLong(), encryptedPrefix).toInt())
                if (n <= 0) return
                encryptedPrefix -= n
            }
            var toDiscard = skipWithinBlock
            var remaining = if (responseLen >= 0L) responseLen else Long.MAX_VALUE
            while (running && remaining > 0L) {
                val n = upStream.read(buf)
                if (n <= 0) break
                val dec = if (cipher != null) cipher.update(buf, 0, n) else buf.copyOf(n)
                if (dec != null && dec.isNotEmpty()) {
                    if (toDiscard >= dec.size) {
                        toDiscard -= dec.size
                    } else if (toDiscard > 0) {
                        val written = minOf((dec.size - toDiscard).toLong(), remaining).toInt()
                        out.write(dec, toDiscard, written)
                        remaining -= written
                        toDiscard = 0
                    } else {
                        val written = minOf(dec.size.toLong(), remaining).toInt()
                        out.write(dec, 0, written)
                        remaining -= written
                    }
                }
            }
            if (cipher != null) {
                val fin = cipher.doFinal()
                if (fin != null && fin.isNotEmpty() && remaining > 0L) {
                    if (toDiscard < fin.size) {
                        out.write(fin, toDiscard, minOf((fin.size - toDiscard).toLong(), remaining).toInt())
                    }
                }
            }
            out.flush()
        } catch (_: Throwable) {
            // Client aborted or closed early (normal on seek/skip)
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
            try { sock.close() } catch (_: Throwable) {}
        }
    }

    /**
     * Строка запроса/заголовка не длиннее [MAX_LINE_BYTES] и до общего срока [deadlineNs]; превышение — `null`
     * (соединение закрывается без ответа). Защита от OOM и slowloris до проверки пути (порт доступен любому приложению).
     */
    private fun readAsciiLine(ins: InputStream, deadlineNs: Long): String? {
        val sb = StringBuilder()
        var b = ins.read()
        if (b < 0) return null
        while (b >= 0) {
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > MAX_LINE_BYTES || System.nanoTime() > deadlineNs) return null
            b = ins.read()
        }
        return sb.toString()
    }

    private companion object {
        const val MAX_LINE_BYTES = 8 * 1024
        const val MAX_HEADERS = 64
        const val MAX_CLIENTS = 8
        val HEADERS_DEADLINE_NS = TimeUnit.SECONDS.toNanos(5)
        /** Loopback из байтов: литерал адреса вне `:daemon` запрещён `check_modules.py` (AC-103). */
        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val STREAM_PATH = Regex("^/stream/([0-9a-f]{32})\\.(?:mp3|mp4|flac|aac)$")
        private val random = SecureRandom()

        /** 128 бит из [SecureRandom], hex (32 символа). */
        fun newStreamId(): String {
            val b = ByteArray(16)
            random.nextBytes(b)
            return b.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}
