package com.openstation.launcher.daemon

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.SocketTimeoutException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/**
 * HTTP-клиент локального демона на `HttpURLConnection` (без OkHttp), AC-104.
 *
 * Инварианты безопасности: только loopback-литерал из [DaemonEndpoints] и прямое соединение ([Proxy.NO_PROXY]);
 * редиректы не выполняются (3xx → [DaemonError.Http]); размер ответа ограничен; таймауты на каждом запросе;
 * в лог — метод, путь без query, код, длительность. Вызовы выполняются на внедряемом [io].
 *
 * Типизированные методы по путям `daemon-contract.md` (T-2, ещё не создан) добавляются поверх [get]/[post];
 * пока есть [status] и [capabilities] — пути, которые лаунчер использует в L0–L1.
 */
class DaemonClient(
    private val endpoints: DaemonEndpoints = DaemonEndpoints(),
    private val auth: AuthHeaderProvider = AuthHeaderProvider.None,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val logger: DaemonLogger = DaemonLogger.Android,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    suspend fun status(): DaemonResult<JSONObject> = get(PATH_STATUS)

    suspend fun capabilities(): DaemonResult<JSONObject> = get(PATH_CAPABILITIES)

    suspend fun get(path: String, maxBytes: Int = endpoints.maxResponseBytes): DaemonResult<JSONObject> =
        request("GET", path, null, maxBytes)

    suspend fun post(
        path: String,
        body: JSONObject? = null,
        maxBytes: Int = endpoints.maxResponseBytes,
    ): DaemonResult<JSONObject> = request("POST", path, body, maxBytes)

    private suspend fun request(method: String, path: String, body: JSONObject?, maxBytes: Int): DaemonResult<JSONObject> =
        withContext(io) {
            val startedAt = nanoTime()
            var code = -1
            val result = try {
                val conn = endpoints.url(path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
                try {
                    conn.instanceFollowRedirects = false
                    conn.useCaches = false
                    conn.connectTimeout = endpoints.connectTimeoutMs
                    conn.readTimeout = endpoints.readTimeoutMs
                    conn.requestMethod = method
                    conn.setRequestProperty("Accept", "application/json")
                    auth.authorization()?.takeIf { it.isNotEmpty() }?.let { conn.setRequestProperty("Authorization", it) }
                    if (body != null) {
                        val bytes = body.toString().toByteArray(Charsets.UTF_8)
                        conn.doOutput = true
                        conn.setRequestProperty("Content-Type", "application/json")
                        conn.setFixedLengthStreamingMode(bytes.size)
                        conn.outputStream.use { it.write(bytes) }
                    }
                    code = conn.responseCode
                    handle(conn, code, maxBytes, startedAt)
                } finally {
                    conn.disconnect()
                }
            } catch (_: SocketTimeoutException) {
                DaemonError.Timeout
            } catch (_: TooLargeException) {
                DaemonError.TooLarge
            } catch (_: TotalTimeoutException) {
                DaemonError.Timeout
            } catch (_: JSONException) {
                DaemonError.Parse
            } catch (_: IOException) {
                DaemonError.NoConnection
            } catch (e: RuntimeException) {
                // Неверный путь/заголовок и прочее: в лог только класс — сообщение может содержать значения.
                logger.w("$method ${logPath(path)} failed: ${e.javaClass.simpleName}")
                DaemonError.NoConnection
            }
            logger.d("$method ${logPath(path)} -> $code in ${(nanoTime() - startedAt) / 1_000_000} ms")
            result
        }

    private fun handle(conn: HttpURLConnection, code: Int, maxBytes: Int, startedAt: Long): DaemonResult<JSONObject> = when {
        code in 200..299 -> {
            val bytes = readBounded(conn.inputStream, maxBytes, conn.contentLengthLong, startedAt)
            val text = bytes.toString(Charsets.UTF_8)
            DaemonResult.Ok(if (text.isBlank()) JSONObject() else JsonGuard.parseObject(text))
        }
        // Редиректы не выполняются и тело не читается.
        code in 300..399 -> DaemonError.Http(code)
        else -> {
            val errorBody = conn.errorStream?.let {
                try { readBounded(it, MAX_ERROR_BODY_BYTES, -1L, startedAt) } catch (_: Exception) { null }
            }
            mapError(code, errorBody?.toString(Charsets.UTF_8), conn.getHeaderField("Retry-After"))
        }
    }

    /** Читает поток целиком, но не больше [max] байт; превышение → [TooLargeException], срок → [TotalTimeoutException]. */
    private fun readBounded(stream: InputStream, max: Int, declaredLength: Long, startedAt: Long): ByteArray {
        if (declaredLength > max) throw TooLargeException()
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > max) throw TooLargeException()
                out.write(buf, 0, n)
                if ((nanoTime() - startedAt) / 1_000_000 > endpoints.totalTimeoutMs) throw TotalTimeoutException()
            }
            // HttpURLConnection отдаёт EOF без ошибки, если сервер оборвал тело раньше Content-Length: это обрыв, а не ответ.
            if (declaredLength >= 0 && out.size() < declaredLength) throw IOException("truncated body")
            return out.toByteArray()
        }
    }

    private class TooLargeException : IOException()
    private class TotalTimeoutException : IOException()

    companion object {
        const val PATH_STATUS = "/api/status"
        const val PATH_CAPABILITIES = "/api/capabilities"
        private const val MAX_ERROR_BODY_BYTES = 64 * 1024

        private fun logPath(path: String): String = path.substringBefore('?')

        /** Код ответа ≥ 400 → ошибка; [body] — тело ошибки v1 (`{"ok":false,"error":{"code":...}}`), если удалось прочитать. */
        internal fun mapError(code: Int, body: String?, retryAfterHeader: String?): DaemonError {
            val error = try {
                body?.takeIf { it.isNotBlank() }?.let { JsonGuard.parseObject(it).optJSONObject("error") }
            } catch (_: JSONException) {
                null
            }
            return when (code) {
                401 -> DaemonError.Unauthorized401
                403 -> DaemonError.Forbidden403
                428 -> DaemonError.ConfirmationRequired428(
                    confirmId = error?.optString("confirmId")?.takeIf { it.isNotEmpty() },
                    expiresInSec = error?.takeIf { it.has("expiresInSec") }?.optInt("expiresInSec"),
                    operation = error?.optString("operation")?.takeIf { it.isNotEmpty() },
                )
                429 -> DaemonError.Cooldown429(
                    error?.takeIf { it.has("retryAfterSec") }?.optInt("retryAfterSec")
                        ?: retryAfterHeader?.trim()?.toIntOrNull(),
                )
                409 -> if (error?.optString("code") == "confirmation_busy") DaemonError.ConfirmationBusy409 else DaemonError.Http(code)
                else -> DaemonError.Http(code)
            }
        }
    }
}
