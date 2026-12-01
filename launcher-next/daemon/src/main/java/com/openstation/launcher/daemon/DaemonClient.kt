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
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * HTTP-клиент локального демона на `HttpURLConnection` (без OkHttp), AC-104.
 *
 * Инварианты безопасности: только loopback-литерал из [DaemonEndpoints] и прямое соединение ([Proxy.NO_PROXY]);
 * редиректы не выполняются (3xx → [DaemonError.Http]); размер ответа ограничен; таймауты на каждом запросе;
 * в лог — метод, путь без query, код, длительность. Вызовы выполняются на внедряемом [io].
 *
 * Типизированные методы — по одному на путь `docs/plans/tv-launcher-rewrite/daemon-contract.md`; таймауты каждого
 * пути — [CallTimeouts] из таблицы контракта. Пути убранных и отложенных функций ([EXCLUDED_PATHS]) методов не имеют.
 * [get]/[post] — общий низкий уровень (тесты, будущие пути).
 */
class DaemonClient(
    private val endpoints: DaemonEndpoints = DaemonEndpoints(),
    private val auth: AuthHeaderProvider = AuthHeaderProvider.None,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val logger: DaemonLogger = DaemonLogger.Android,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    // --- GET ---

    suspend fun status(): DaemonResult<JSONObject> = get(PATH_STATUS, timeouts = CallTimeouts.STATUS)

    suspend fun capabilities(): DaemonResult<JSONObject> = get(PATH_CAPABILITIES, timeouts = CallTimeouts.STATUS)

    /** DSP-нагрузка начального состояния: `plugins[id=dsp].runtime.androidPayload`. */
    suspend fun plugins(): DaemonResult<JSONObject> = get("/api/plugins", timeouts = CallTimeouts.FAST)

    suspend fun weather(): DaemonResult<JSONObject> = get("/api/weather?silent=1", timeouts = CallTimeouts.WEATHER)

    suspend fun otaStatus(): DaemonResult<JSONObject> = get("/api/ota/status", timeouts = CallTimeouts.OTA_STATUS)

    suspend fun musicProvider(): DaemonResult<JSONObject> = get("/api/music/provider", timeouts = CallTimeouts.MEDIUM_SYMMETRIC)

    suspend fun miscStatus(): DaemonResult<JSONObject> = get("/api/misc/status", timeouts = CallTimeouts.MISC_STATUS)

    // --- POST: музыка, экран, звук ---

    suspend fun setMusicProvider(provider: String) =
        post("/api/music/provider", JSONObject().put("provider", provider), timeouts = CallTimeouts.MEDIUM_SYMMETRIC)

    /** Снимок плеера как есть (`PlayerSnapshot.toJson()` в `:player`); частота вызова — на стороне плеера (≥ 3 с). */
    suspend fun musicState(snapshot: JSONObject) = post("/api/music/state", snapshot, timeouts = CallTimeouts.PUSH)

    suspend fun screenText(text: String, durationMs: Int = 4_800, r: Int = 0, g: Int = 220, b: Int = 255) = post(
        "/api/screen/text",
        JSONObject().put("text", text).put("durationMs", durationMs).put("r", r).put("g", g).put("b", b),
        timeouts = CallTimeouts.PUSH,
    )

    suspend fun volumeState(percent: Int, max: Int, showOsd: Boolean) = post(
        "/api/audio/volume_state",
        JSONObject().put("percent", percent).put("max", max).put("showOsd", showOsd),
        timeouts = CallTimeouts.VOLUME_PUSH,
    )

    suspend fun audioEq(preset: String, bassBoost: Int, bands: List<Float>) = post(
        "/api/audio/eq",
        JSONObject().put("preset", preset).put("bassBoost", bassBoost)
            .put("bands", JSONArray().apply { bands.forEach { put(it.toDouble()) } }),
        timeouts = CallTimeouts.FAST,
    )

    suspend fun audioRoute(route: String) = post("/api/audio/route", JSONObject().put("route", route), timeouts = CallTimeouts.FAST)

    // --- POST: Bluetooth, пульт ---

    suspend fun bluetoothDeviceEvent(event: String, device: String) = post(
        "/api/bluetooth/device_event",
        JSONObject().put("event", event).put("device", device),
        timeouts = CallTimeouts.STATUS,
    )

    suspend fun bluetoothAdapterState(enabled: Boolean, discoverable: Boolean) = post(
        "/api/bluetooth/adapter_state",
        JSONObject().put("enabled", enabled).put("discoverable", discoverable),
        timeouts = CallTimeouts.STATUS,
    )

    suspend fun bluetoothToggle() = post("/api/bluetooth/toggle", timeouts = CallTimeouts.FAST)

    /** [cmd]: `wakeup` или `standby`. */
    suspend fun remoteCec(cmd: String) = post("/api/remote/cec", JSONObject().put("cmd", cmd), timeouts = CallTimeouts.FAST)

    suspend fun remoteFind() = post("/api/remote/find", timeouts = CallTimeouts.FAST)

    // --- POST: конфигурация ---

    /** Патч `{секция: {ключ: значение}}` (ключи — раздел «Ключи POST /api/config» контракта). */
    suspend fun patchConfig(patch: JSONObject) = post("/api/config", patch, timeouts = CallTimeouts.FAST)

    // --- POST: ассистент ---

    /** [reason]: `launcher` или `assist_button`. */
    suspend fun assistantTrigger(reason: String) =
        post("/api/assistant/trigger", JSONObject().put("reason", reason), timeouts = CallTimeouts.FAST)

    suspend fun assistantStop() = post("/api/assistant/stop", timeouts = CallTimeouts.FAST)

    suspend fun assistantAgentMode(enabled: Boolean) =
        post("/api/assistant/agent_mode", JSONObject().put("enabled", enabled), timeouts = CallTimeouts.WIZARD)

    /** Проверка связи ассистента; [geminiApiKey] — необязательный ключ из поля ввода (в лог не попадает). */
    suspend fun assistantTest(geminiApiKey: String? = null) = post(
        "/api/assistant/test",
        JSONObject().apply { if (!geminiApiKey.isNullOrBlank()) put("geminiApiKey", geminiApiKey) },
        timeouts = CallTimeouts.ASSISTANT_TEST,
    )

    suspend fun wyomingTrigger(durationMs: Int = 6_000) =
        post("/api/wyoming/trigger", JSONObject().put("duration", durationMs), timeouts = CallTimeouts.SECOND)

    // --- POST: OTA, мастер, система ---

    suspend fun otaCheck() = post("/api/ota/check", timeouts = CallTimeouts.FAST)

    suspend fun otaInstall(force: Boolean) = post("/api/ota/install", JSONObject().put("force", force), timeouts = CallTimeouts.FAST)

    suspend fun setupComplete() = post("/api/setup/complete", timeouts = CallTimeouts.WIZARD)

    suspend fun setupDismissOtaWizard() = post("/api/setup/dismiss_ota_wizard", timeouts = CallTimeouts.WIZARD)

    suspend fun systemDns(mode: String, host: String) =
        post("/api/system/dns", JSONObject().put("mode", mode).put("host", host), timeouts = CallTimeouts.WIZARD)

    /** [action]: `enable` или `disable`; демон чинит adbd синхронно — чтение до 20 с. */
    suspend fun systemWifiAdb(action: String) =
        post("/api/system/wifi_adb", JSONObject().put("action", action), timeouts = CallTimeouts.WIFI_ADB)

    // --- POST: ремонт misc ---

    suspend fun miscFlash(revision: String, confirm: Boolean = true) = post(
        "/api/misc/flash",
        JSONObject().put("revision", revision).put("confirm", confirm),
        timeouts = CallTimeouts.MISC_FLASH,
    )

    suspend fun miscDismiss() = post("/api/misc/dismiss", timeouts = CallTimeouts.FAST)

    // --- POST: приложения, будильники, таймеры ---

    /** Список установленных приложений для ассистента: массив `{package, label, leanback}`. */
    suspend fun appsCache(apps: JSONArray) = request("POST", "/api/apps/cache", apps.toString(), endpoints.maxResponseBytes, CallTimeouts.FAST)

    /** Удаление приложения демоном (`pm uninstall`); вызывать только после подтверждения пользователя (AC-145). */
    suspend fun appsUninstall(packageName: String) =
        post("/api/apps/uninstall", JSONObject().put("package", packageName), timeouts = CallTimeouts.UNINSTALL)

    suspend fun saveAlarms(alarms: JSONArray) = post("/api/alarms", JSONObject().put("alarms", alarms), timeouts = CallTimeouts.FAST)

    suspend fun stopAlarm() = post("/api/alarms/stop", timeouts = CallTimeouts.FAST)

    suspend fun snoozeAlarm(minutes: Int) = post("/api/alarms/snooze", JSONObject().put("minutes", minutes), timeouts = CallTimeouts.FAST)

    suspend fun createTimer(seconds: Int, label: String = "") =
        post("/api/timers", JSONObject().put("seconds", seconds).put("label", label), timeouts = CallTimeouts.FAST)

    suspend fun cancelTimer(id: String) = post("/api/timers/cancel", JSONObject().put("id", id), timeouts = CallTimeouts.FAST)

    // --- низкий уровень ---

    suspend fun get(
        path: String,
        maxBytes: Int = endpoints.maxResponseBytes,
        timeouts: CallTimeouts? = null,
    ): DaemonResult<JSONObject> = request("GET", path, null, maxBytes, timeouts)

    suspend fun post(
        path: String,
        body: JSONObject? = null,
        maxBytes: Int = endpoints.maxResponseBytes,
        timeouts: CallTimeouts? = null,
    ): DaemonResult<JSONObject> = request("POST", path, (body ?: JSONObject()).toString(), maxBytes, timeouts)

    private suspend fun request(
        method: String,
        path: String,
        body: String?,
        maxBytes: Int,
        timeouts: CallTimeouts?,
    ): DaemonResult<JSONObject> =
        withContext(io) {
            val startedAt = nanoTime()
            var code = -1
            val result = try {
                val conn = endpoints.url(path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
                try {
                    conn.instanceFollowRedirects = false
                    conn.useCaches = false
                    conn.connectTimeout = timeouts?.connectMs ?: endpoints.connectTimeoutMs
                    conn.readTimeout = timeouts?.readMs ?: endpoints.readTimeoutMs
                    conn.requestMethod = method
                    conn.setRequestProperty("Accept", "application/json")
                    auth.authorization()?.takeIf { it.isNotEmpty() }?.let { conn.setRequestProperty("Authorization", it) }
                    if (body != null) {
                        val bytes = body.toByteArray(Charsets.UTF_8)
                        conn.doOutput = true
                        conn.setRequestProperty("Content-Type", "application/json")
                        conn.setFixedLengthStreamingMode(bytes.size)
                        conn.outputStream.use { it.write(bytes) }
                    }
                    code = conn.responseCode
                    handle(conn, code, maxBytes)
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

    private fun handle(conn: HttpURLConnection, code: Int, maxBytes: Int): DaemonResult<JSONObject> = when {
        code in 200..299 -> {
            val bytes = readBounded(conn.inputStream, maxBytes, conn.contentLengthLong, nanoTime())
            val text = bytes.toString(Charsets.UTF_8)
            DaemonResult.Ok(if (text.isBlank()) JSONObject() else JsonGuard.parseObject(text))
        }
        // Редиректы не выполняются и тело не читается.
        code in 300..399 -> DaemonError.Http(code)
        else -> {
            val errorBody = conn.errorStream?.let {
                try { readBounded(it, MAX_ERROR_BODY_BYTES, -1L, nanoTime()) } catch (_: Exception) { null }
            }
            mapError(code, errorBody?.toString(Charsets.UTF_8), conn.getHeaderField("Retry-After"))
        }
    }

    /**
     * Читает поток целиком, но не больше [max] байт; превышение → [TooLargeException]. Срок [DaemonEndpoints.totalTimeoutMs]
     * считается от начала чтения тела ([bodyStartedAt]), а не от запроса: долгий ответ демона (`wifi_adb`, до 20 с)
     * не должен считаться «капающим» сервером.
     */
    private fun readBounded(stream: InputStream, max: Int, declaredLength: Long, bodyStartedAt: Long): ByteArray {
        if (declaredLength > max) throw TooLargeException()
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > max) throw TooLargeException()
                out.write(buf, 0, n)
                if ((nanoTime() - bodyStartedAt) / 1_000_000 > endpoints.totalTimeoutMs) throw TotalTimeoutException()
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

        /**
         * Пары «метод путь» контракта, у которых нет метода: функции убраны спецификацией («Убранные функции») либо
         * отложены (установка из маркета, AC-129; WebView Spotify). `DaemonContractCoverageTest` сверяет их с контрактом.
         */
        val EXCLUDED_PATHS = setOf(
            "POST /api/assistant/update_announcement",
            "POST /api/system/startup_show",
            "POST /api/apps/install_path",
            "GET /spotify.html",
        )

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
