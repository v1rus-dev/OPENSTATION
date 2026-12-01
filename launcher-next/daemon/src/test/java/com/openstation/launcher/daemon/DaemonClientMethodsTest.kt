package com.openstation.launcher.daemon

import java.io.File
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Типизированные методы [DaemonClient]: каждый обращается к своему пути контракта, с телом и таймаутами из таблицы. */
class DaemonClientMethodsTest {
    private lateinit var daemon: FakeDaemon
    private val seen = Collections.synchronizedList(ArrayList<Triple<String, String, String>>()) // метод, путь+query, тело

    @Before fun setUp() {
        daemon = FakeDaemon()
        daemon.on("/") { ex ->
            val body = String(ex.requestBody.readBytes())
            seen.add(Triple(ex.requestMethod, ex.requestURI.toString(), body))
            val out = "{}".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.write(out)
        }
    }

    @After fun tearDown() { daemon.close() }

    private fun client() = DaemonClient(daemon.endpoints(), AuthHeaderProvider.None, Dispatchers.IO, RecordingLogger())

    /** Вызов, ожидаемые метод, путь (с query) и тело ("" — без тела). */
    private class Case(val name: String, val method: String, val uri: String, val body: String?, val call: suspend DaemonClient.() -> DaemonResult<JSONObject>)

    private val cases = listOf(
        Case("status", "GET", "/api/status", null) { status() },
        Case("capabilities", "GET", "/api/capabilities", null) { capabilities() },
        Case("plugins", "GET", "/api/plugins", null) { plugins() },
        Case("weather", "GET", "/api/weather?silent=1", null) { weather() },
        Case("otaStatus", "GET", "/api/ota/status", null) { otaStatus() },
        Case("musicProvider", "GET", "/api/music/provider", null) { musicProvider() },
        Case("miscStatus", "GET", "/api/misc/status", null) { miscStatus() },
        Case("setMusicProvider", "POST", "/api/music/provider", """{"provider":"yandex"}""") { setMusicProvider("yandex") },
        Case("musicState", "POST", "/api/music/state", """{"playing":true}""") { musicState(JSONObject().put("playing", true)) },
        Case("screenText", "POST", "/api/screen/text", """{"text":"Трек","durationMs":4800,"r":0,"g":220,"b":255}""") { screenText("Трек") },
        Case("volumeState", "POST", "/api/audio/volume_state", """{"percent":40,"max":15,"showOsd":true}""") { volumeState(40, 15, true) },
        Case("audioEq", "POST", "/api/audio/eq", """{"preset":"rock","bassBoost":20,"bands":[1,2]}""") { audioEq("rock", 20, listOf(1f, 2f)) },
        Case("audioRoute", "POST", "/api/audio/route", """{"route":"hdmi"}""") { audioRoute("hdmi") },
        Case("bluetoothDeviceEvent", "POST", "/api/bluetooth/device_event", """{"event":"connected","device":"X"}""") { bluetoothDeviceEvent("connected", "X") },
        Case("bluetoothAdapterState", "POST", "/api/bluetooth/adapter_state", """{"enabled":true,"discoverable":false}""") { bluetoothAdapterState(true, false) },
        Case("bluetoothToggle", "POST", "/api/bluetooth/toggle", "{}") { bluetoothToggle() },
        Case("remoteCec", "POST", "/api/remote/cec", """{"cmd":"standby"}""") { remoteCec("standby") },
        Case("remoteFind", "POST", "/api/remote/find", "{}") { remoteFind() },
        Case("patchConfig", "POST", "/api/config", """{"ledRing":{"mode":"idle"}}""") { patchConfig(JSONObject().put("ledRing", JSONObject().put("mode", "idle"))) },
        Case("assistantTrigger", "POST", "/api/assistant/trigger", """{"reason":"launcher"}""") { assistantTrigger("launcher") },
        Case("assistantStop", "POST", "/api/assistant/stop", "{}") { assistantStop() },
        Case("assistantAgentMode", "POST", "/api/assistant/agent_mode", """{"enabled":true}""") { assistantAgentMode(true) },
        Case("assistantTest", "POST", "/api/assistant/test", "{}") { assistantTest() },
        Case("assistantTestKey", "POST", "/api/assistant/test", """{"geminiApiKey":"k"}""") { assistantTest("k") },
        Case("wyomingTrigger", "POST", "/api/wyoming/trigger", """{"duration":6000}""") { wyomingTrigger() },
        Case("otaCheck", "POST", "/api/ota/check", "{}") { otaCheck() },
        Case("otaInstall", "POST", "/api/ota/install", """{"force":false}""") { otaInstall(false) },
        Case("setupComplete", "POST", "/api/setup/complete", "{}") { setupComplete() },
        Case("setupDismissOtaWizard", "POST", "/api/setup/dismiss_ota_wizard", "{}") { setupDismissOtaWizard() },
        Case("systemDns", "POST", "/api/system/dns", """{"mode":"hostname","host":"dns.example"}""") { systemDns("hostname", "dns.example") },
        Case("systemWifiAdb", "POST", "/api/system/wifi_adb", """{"action":"enable"}""") { systemWifiAdb("enable") },
        Case("miscFlash", "POST", "/api/misc/flash", """{"revision":"r1","confirm":true}""") { miscFlash("r1") },
        Case("miscDismiss", "POST", "/api/misc/dismiss", "{}") { miscDismiss() },
        Case("appsCache", "POST", "/api/apps/cache", """[{"package":"a.b","label":"A","leanback":true}]""") {
            appsCache(JSONArray().put(JSONObject().put("package", "a.b").put("label", "A").put("leanback", true)))
        },
        Case("appsUninstall", "POST", "/api/apps/uninstall", """{"package":"a.b"}""") { appsUninstall("a.b") },
        Case("saveAlarms", "POST", "/api/alarms", """{"alarms":[]}""") { saveAlarms(JSONArray()) },
        Case("stopAlarm", "POST", "/api/alarms/stop", "{}") { stopAlarm() },
        Case("snoozeAlarm", "POST", "/api/alarms/snooze", """{"minutes":5}""") { snoozeAlarm(5) },
        Case("createTimer", "POST", "/api/timers", """{"seconds":90,"label":""}""") { createTimer(90) },
        Case("cancelTimer", "POST", "/api/timers/cancel", """{"id":"t1"}""") { cancelTimer("t1") },
    )

    @Test fun everyMethodHitsItsPathWithExpectedBody() {
        val c = client()
        for (case in cases) {
            seen.clear()
            val r = runBlocking { case.call(c) }
            assertTrue("${case.name}: $r", r is DaemonResult.Ok)
            assertEquals(case.name, 1, seen.size)
            val (method, uri, body) = seen[0]
            assertEquals(case.name, case.method, method)
            assertEquals(case.name, case.uri, uri)
            if (case.body != null) {
                // Структурное сравнение: порядок ключей org.json не гарантирован.
                if (case.body.startsWith("[")) assertTrue("${case.name}: $body", sameJson(JSONArray(case.body), JSONArray(body)))
                else assertTrue("${case.name}: $body", sameJson(JSONObject(case.body), JSONObject(body)))
            }
        }
    }

    @Test fun everyContractPathHasMethodOrIsExcluded() {
        val file = contractFile()
        assumeTrue("daemon-contract.md не найден", file != null)
        val inContract = Regex("""^\| (GET|POST) \| `(/[^`]*)` \|""", RegexOption.MULTILINE)
            .findAll(file!!.readText()).map { "${it.groupValues[1]} ${it.groupValues[2]}" }.toSet()
        assertTrue("в контракте нет путей — формат таблицы изменился", inContract.size > 30)
        val covered = cases.map { "${it.method} ${it.uri.substringBefore('?')}" }.toSet()
        assertEquals("без метода: ${inContract - covered - DaemonClient.EXCLUDED_PATHS}", emptySet<String>(), inContract - covered - DaemonClient.EXCLUDED_PATHS)
        assertEquals("методы вне контракта: ${covered - inContract}", emptySet<String>(), covered - inContract)
        assertTrue("исключения вне контракта", inContract.containsAll(DaemonClient.EXCLUDED_PATHS))
    }

    @Test fun longCallsKeepTheirContractReadTimeout() {
        // Ответ дольше умолчания теста (readTimeoutMs = 2000 → 800 для status), но короче таймаута `assistantTest` (13 с).
        daemon.on("/api/assistant/test") { ex ->
            ex.requestBody.readBytes()
            Thread.sleep(1_300)
            val out = "{}".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.write(out)
        }
        val endpoints = DaemonEndpoints(apiPort = daemon.port, readTimeoutMs = 300)
        val c = DaemonClient(endpoints, AuthHeaderProvider.None, Dispatchers.IO, RecordingLogger())
        assertTrue(runBlocking { c.assistantTest() } is DaemonResult.Ok)
        // Тот же ответ для пути с коротким таймаутом контракта (900 мс) — Timeout.
        daemon.on("/api/assistant/stop") { ex ->
            ex.requestBody.readBytes()
            Thread.sleep(1_300)
            ex.sendResponseHeaders(200, -1)
        }
        assertEquals(DaemonError.Timeout, runBlocking { c.assistantStop() })
    }

    @Test fun slowResponseStartIsNotCutByTotalBodyTimeout() {
        // Заголовки приходят позже totalTimeoutMs: срок тела считается от начала чтения тела, а не от запроса.
        daemon.on("/api/system/wifi_adb") { ex ->
            ex.requestBody.readBytes()
            Thread.sleep(700)
            val out = """{"ok":true}""".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.write(out)
        }
        val endpoints = DaemonEndpoints(apiPort = daemon.port, totalTimeoutMs = 300)
        val c = DaemonClient(endpoints, AuthHeaderProvider.None, Dispatchers.IO, RecordingLogger())
        assertTrue(runBlocking { c.systemWifiAdb("enable") } is DaemonResult.Ok)
    }

    // В android.jar у JSONObject нет similar(); сравниваем структурно сами (числа — по значению).
    private fun sameJson(a: Any?, b: Any?): Boolean = when {
        a is JSONObject && b is JSONObject -> a.keys().asSequence().toSet() == b.keys().asSequence().toSet() &&
            a.keys().asSequence().all { sameJson(a.get(it), b.get(it)) }
        a is JSONArray && b is JSONArray -> a.length() == b.length() && (0 until a.length()).all { sameJson(a.get(it), b.get(it)) }
        a is Number && b is Number -> a.toDouble() == b.toDouble()
        else -> a == b
    }

    private fun contractFile(): File? {
        var dir: File? = File(System.getProperty("user.dir") ?: return null).absoluteFile
        while (dir != null) {
            File(dir, "docs/plans/tv-launcher-rewrite/daemon-contract.md").takeIf { it.isFile }?.let { return it }
            dir = dir.parentFile
        }
        return null
    }
}
