package com.openstation.launcher.daemon

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StationStateSourceTest {
    private lateinit var daemon: FakeDaemon
    private val statusCalls = AtomicInteger()
    @Volatile private var mode = "ok"
    @Volatile private var assistantState = "idle"

    @Before fun setUp() {
        daemon = FakeDaemon()
        daemon.on("/api/status") { ex ->
            statusCalls.incrementAndGet()
            ex.requestBody.readBytes()
            if (mode == "ok") {
                val body = """{"firmwareVersion":"1.0","assistant":{"state":"$assistantState"},"audio":{"volumePercent":40},"config":{"audio":{"micMuted":true}}}""".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.write(body)
            } else {
                ex.sendResponseHeaders(500, -1)
            }
        }
    }

    @After fun tearDown() { daemon.close() }

    // Опрос идёт через настоящий DaemonClient с реальным сервером на IO; виртуальное время только у delay между опросами.
    private fun TestScope.source(): StationStateSource {
        val client = DaemonClient(daemon.endpoints(), AuthHeaderProvider.None, kotlinx.coroutines.Dispatchers.Unconfined, RecordingLogger())
        return StationStateSource(client, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
    }

    @Test fun startsConnectingThenConnected() = runTest {
        val s = source()
        assertEquals(StationState.Connecting, s.state.value)
        s.start(); runCurrent()
        val st = s.state.value as StationState.Connected
        assertEquals("1.0", st.status.firmwareVersion)
        assertEquals(40, st.status.volumePercent)
        assertTrue(st.status.micMuted)
        s.stop()
    }

    @Test fun lossOfConnectionGivesDisconnectedAndRetriesEveryFiveSeconds() = runTest {
        val s = source()
        mode = "fail"
        s.start(); runCurrent()
        assertEquals(StationState.Disconnected(DaemonError.Http(500)), s.state.value)
        assertEquals(1, statusCalls.get())
        advanceTimeBy(4_999); runCurrent()
        assertEquals(1, statusCalls.get())
        advanceTimeBy(1); runCurrent()
        assertEquals(2, statusCalls.get())
        mode = "ok"
        advanceTimeBy(5_000); runCurrent()
        assertTrue(s.state.value is StationState.Connected)
        s.stop()
    }

    @Test fun connectedFromLostAndBackToDisconnected() = runTest {
        val s = source()
        s.start(); runCurrent()
        assertTrue(s.state.value is StationState.Connected)
        mode = "fail"
        advanceTimeBy(5_000); runCurrent()
        assertTrue(s.state.value is StationState.Disconnected)
        s.stop()
    }

    @Test fun pollIntervalIsFiveSecondsIdleAndTwoSecondsWhenAssistantActive() = runTest {
        val s = source()
        s.start(); runCurrent()
        assertEquals(1, statusCalls.get())
        advanceTimeBy(5_000); runCurrent()
        assertEquals(2, statusCalls.get())
        assistantState = "listening"
        advanceTimeBy(5_000); runCurrent() // опрос видит активного ассистента
        assertEquals(3, statusCalls.get())
        advanceTimeBy(2_000); runCurrent()
        assertEquals(4, statusCalls.get())
        s.stop()
    }

    @Test fun startTwiceKeepsSingleLoopAndStopStopsPolling() = runTest {
        val s = source()
        s.start(); s.start(); runCurrent()
        assertEquals(1, statusCalls.get())
        s.stop()
        advanceTimeBy(20_000); runCurrent()
        assertEquals(1, statusCalls.get())
    }
}
