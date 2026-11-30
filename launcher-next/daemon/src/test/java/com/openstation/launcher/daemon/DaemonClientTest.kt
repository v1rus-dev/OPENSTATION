package com.openstation.launcher.daemon

import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DaemonClientTest {
    private lateinit var daemon: FakeDaemon
    private val logger = RecordingLogger()

    @Before fun setUp() { daemon = FakeDaemon() }
    @After fun tearDown() { daemon.close() }

    private fun client(
        endpoints: DaemonEndpoints = daemon.endpoints(),
        auth: AuthHeaderProvider = AuthHeaderProvider.None,
    ) = DaemonClient(endpoints, auth, Dispatchers.IO, logger)

    private fun <T> run(block: suspend () -> T): T = runBlocking { block() }

    // --- успех ---

    @Test fun statusAndCapabilitiesOk() {
        daemon.json("/api/status", body = """{"firmwareVersion":"1.2"}""")
        daemon.json("/api/capabilities", body = """{"audioRoutes":["auto"]}""")
        val c = client()
        assertEquals("1.2", ((run { c.status() }) as DaemonResult.Ok).value.getString("firmwareVersion"))
        assertEquals(1, ((run { c.capabilities() }) as DaemonResult.Ok).value.getJSONArray("audioRoutes").length())
    }

    @Test fun postSendsJsonBodyAndContentType() {
        val seen = AtomicReference<String>()
        val type = AtomicReference<String>()
        daemon.on("/api/config") { ex ->
            seen.set(String(ex.requestBody.readBytes()))
            type.set(ex.requestHeaders.getFirst("Content-Type"))
            ex.sendResponseHeaders(204, -1)
        }
        val r = run { client().post("/api/config", JSONObject().put("a", 1)) }
        assertTrue(r is DaemonResult.Ok)
        assertEquals("""{"a":1}""", seen.get())
        assertEquals("application/json", type.get())
    }

    @Test fun hostHeaderIsLoopbackLiteral() {
        val host = AtomicReference<String>()
        daemon.on("/api/status") { ex ->
            host.set(ex.requestHeaders.getFirst("Host"))
            ex.sendResponseHeaders(200, 2); ex.responseBody.write("{}".toByteArray())
        }
        run { client().status() }
        assertEquals("${DaemonEndpoints.HOST}:${daemon.port}", host.get())
    }

    // --- заголовок авторизации ---

    @Test fun authProviderCalledBeforeEachRequestAndHeaderSent() {
        val header = AtomicReference<String?>()
        daemon.on("/api/status") { ex ->
            header.set(ex.requestHeaders.getFirst("Authorization"))
            ex.sendResponseHeaders(200, 2); ex.responseBody.write("{}".toByteArray())
        }
        val calls = AtomicInteger()
        val c = client(auth = { "Bearer secret-token-${calls.incrementAndGet()}" })
        run { c.status() }
        assertEquals("Bearer secret-token-1", header.get())
        run { c.status() }
        assertEquals("Bearer secret-token-2", header.get())
        assertEquals(2, calls.get())
    }

    @Test fun noAuthHeaderWhenProviderEmpty() {
        val header = AtomicReference<String?>("unset")
        daemon.on("/api/status") { ex ->
            header.set(ex.requestHeaders.getFirst("Authorization"))
            ex.sendResponseHeaders(200, 2); ex.responseBody.write("{}".toByteArray())
        }
        run { client().status() }
        assertNull(header.get())
    }

    // --- ошибки ---

    @Test fun errorMapping() {
        daemon.json("/e401", 401, """{"ok":false,"error":{"code":"unauthorized","message":"x"}}""")
        daemon.json("/e403", 403, """{"ok":false,"error":{"code":"insufficient_scope","message":"x"}}""")
        daemon.json("/e428", 428, """{"ok":false,"error":{"code":"physical_confirmation_required","message":"x","confirmId":"c1","expiresInSec":30,"operation":"ota"}}""")
        daemon.json("/e409busy", 409, """{"ok":false,"error":{"code":"confirmation_busy","message":"x"}}""")
        daemon.json("/e409other", 409, """{"ok":false,"error":{"code":"clients_limit","message":"x"}}""")
        daemon.json("/e429body", 429, """{"ok":false,"error":{"code":"rate_limited","message":"x","retryAfterSec":7}}""")
        daemon.json("/e429hdr", 429, "not json", mapOf("Retry-After" to "3"))
        daemon.json("/e500", 500, "")
        val c = client()
        assertEquals(DaemonError.Unauthorized401, run { c.get("/e401") })
        assertEquals(DaemonError.Forbidden403, run { c.get("/e403") })
        assertEquals(DaemonError.ConfirmationRequired428("c1", 30, "ota"), run { c.post("/e428") })
        assertEquals(DaemonError.ConfirmationBusy409, run { c.post("/e409busy") })
        assertEquals(DaemonError.Http(409), run { c.post("/e409other") })
        assertEquals(DaemonError.Cooldown429(7), run { c.post("/e429body") })
        assertEquals(DaemonError.Cooldown429(3), run { c.post("/e429hdr") })
        assertEquals(DaemonError.Http(500), run { c.get("/e500") })
    }

    @Test fun parseErrorOnNonJsonAndNonObject() {
        daemon.json("/text", body = "hello")
        daemon.json("/array", body = "[1,2]")
        val c = client()
        assertEquals(DaemonError.Parse, run { c.get("/text") })
        assertEquals(DaemonError.Parse, run { c.get("/array") })
    }

    @Test fun noConnectionWhenNothingListens() {
        val freePort = ServerSocket(0).use { it.localPort }
        val c = client(DaemonEndpoints(apiPort = freePort, connectTimeoutMs = 500))
        assertEquals(DaemonError.NoConnection, run { c.status() })
    }

    @Test fun invalidPathDoesNotThrow() {
        assertEquals(DaemonError.NoConnection, run { client().get("/api/a b") })
        assertEquals(DaemonError.NoConnection, run { client().get("api/status") })
    }

    @Test fun timeoutWhenServerStalls() {
        daemon.on("/slow") { ex ->
            Thread.sleep(1_500)
            runCatching { ex.sendResponseHeaders(200, 2); ex.responseBody.write("{}".toByteArray()) }
        }
        val c = client(daemon.endpoints(readTimeoutMs = 200))
        assertEquals(DaemonError.Timeout, run { c.get("/slow") })
    }

    @Test fun connectionDropMidBodyIsNoConnection() {
        daemon.on("/drop") { ex ->
            ex.sendResponseHeaders(200, 100)
            ex.responseBody.write("{\"a\":".toByteArray())
            ex.responseBody.flush()
            ex.close()
        }
        assertEquals(DaemonError.NoConnection, run { client().get("/drop") })
    }

    @Test fun deeplyNestedResponseIsParseErrorNotCrash() {
        daemon.json("/deep", body = "[".repeat(200_000))
        assertEquals(DaemonError.Parse, run { client().get("/deep") })
        daemon.json("/deepobj", body = """{"a":${"[".repeat(200_000)}""")
        assertEquals(DaemonError.Parse, run { client().get("/deepobj") })
    }

    // --- редиректы ---

    @Test fun redirectIsNotFollowed() {
        daemon.on("/redir") { ex ->
            ex.responseHeaders.add("Location", "http://${DaemonEndpoints.HOST}:${daemon.port}/target")
            ex.sendResponseHeaders(302, -1)
        }
        daemon.json("/target", body = "{}")
        assertEquals(DaemonError.Http(302), run { client().get("/redir") })
        assertEquals(0, daemon.hitCount("/target"))
    }

    // --- лимит ответа ---

    @Test fun responseOverLimitIsTooLarge() {
        val big = """{"x":"${"a".repeat(2_000)}"}"""
        daemon.json("/big", body = big)
        val c = client(daemon.endpoints(maxResponseBytes = 1_000))
        assertEquals(DaemonError.TooLarge, run { c.get("/big") })
    }

    @Test fun chunkedResponseOverLimitIsAborted() {
        daemon.on("/chunked") { ex ->
            ex.sendResponseHeaders(200, 0) // неизвестная длина: chunked, Content-Length нет
            repeat(20) { ex.responseBody.write(ByteArray(100) { 'a'.code.toByte() }) }
        }
        val c = client(daemon.endpoints(maxResponseBytes = 1_000))
        assertEquals(DaemonError.TooLarge, run { c.get("/chunked") })
    }

    @Test fun perMethodLimitCanBeRaised() {
        daemon.json("/big", body = """{"x":"${"a".repeat(2_000)}"}""")
        val c = client(daemon.endpoints(maxResponseBytes = 1_000))
        assertTrue(run { c.get("/big", maxBytes = 10_000) } is DaemonResult.Ok)
    }

    @Test fun defaultLimitIsOneMegabyte() {
        assertEquals(1 shl 20, DaemonEndpoints().maxResponseBytes)
        daemon.json("/over", body = """{"x":"${"a".repeat((1 shl 20) + 10)}"}""")
        assertEquals(DaemonError.TooLarge, run { client(daemon.endpoints()).get("/over") })
    }

    @Test fun totalTimeoutStopsDrippingServer() {
        daemon.on("/drip") { ex ->
            ex.sendResponseHeaders(200, 0)
            runCatching {
                repeat(40) { ex.responseBody.write('a'.code); ex.responseBody.flush(); Thread.sleep(50) }
            }
        }
        val c = client(daemon.endpoints(readTimeoutMs = 1_000, totalTimeoutMs = 300))
        assertEquals(DaemonError.Timeout, run { c.get("/drip") })
    }

    // --- лог ---

    @Test fun logsContainOnlyMethodPathCodeAndDuration() {
        daemon.json("/api/secret", body = """{"password":"hunter2-response-body"}""")
        daemon.json("/api/fail", 401, """{"error":{"code":"unauthorized","message":"hunter2-error-body"}}""")
        val c = client(auth = { "Bearer SUPERTOKEN" })
        run { c.post("/api/secret?token=QUERYTOKEN", JSONObject().put("pw", "hunter2-request-body")) }
        run { c.get("/api/fail") }
        run { c.get("/api/missing-path-bad space") }
        val all = logger.lines.joinToString("\n")
        for (forbidden in listOf("hunter2", "SUPERTOKEN", "QUERYTOKEN", "Bearer")) {
            assertFalse("лог содержит $forbidden: $all", all.contains(forbidden))
        }
        assertTrue(all, all.contains("POST /api/secret -> 200"))
        assertTrue(all, all.contains("GET /api/fail -> 401"))
        assertTrue(all, Regex("in \\d+ ms").containsMatchIn(all))
    }
}
