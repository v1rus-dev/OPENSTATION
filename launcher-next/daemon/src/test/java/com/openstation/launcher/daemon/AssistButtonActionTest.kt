package com.openstation.launcher.daemon

import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AssistButtonActionTest {
    private lateinit var daemon: FakeDaemon
    private val bodies = Collections.synchronizedList(ArrayList<String>())

    @Before fun setUp() { daemon = FakeDaemon() }
    @After fun tearDown() { daemon.close() }

    private fun action() = AssistButtonAction(DaemonClient(daemon.endpoints(), AuthHeaderProvider.None, Dispatchers.IO, RecordingLogger()))

    private fun record(path: String, code: Int) = daemon.on(path) { ex ->
        bodies.add("$path ${String(ex.requestBody.readBytes())}")
        ex.sendResponseHeaders(code, -1)
    }

    @Test fun assistantAcceptsRequestWyomingNotCalled() {
        record("/api/assistant/trigger", 200)
        record("/api/wyoming/trigger", 200)
        assertTrue(runBlocking { action().run() })
        assertEquals(listOf("""/api/assistant/trigger {"reason":"assist_button"}"""), bodies)
    }

    @Test fun assistantErrorFallsBackToWyoming() {
        record("/api/assistant/trigger", 500)
        record("/api/wyoming/trigger", 200)
        assertFalse(runBlocking { action().run() })
        assertEquals(2, bodies.size)
        assertEquals("""/api/wyoming/trigger {"duration":6000}""", bodies[1])
    }

    @Test fun noDaemonDoesNotThrow() {
        daemon.close()
        assertFalse(runBlocking { action().run() })
        daemon = FakeDaemon() // tearDown закрывает ещё раз
    }
}
