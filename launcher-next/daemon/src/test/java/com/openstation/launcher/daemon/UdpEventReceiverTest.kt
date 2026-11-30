package com.openstation.launcher.daemon

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class UdpEventReceiverTest {
    @Test fun receivesParsedEventsAndStopsOnCancel() = runBlocking {
        val receiver = UdpEventReceiver(DaemonEndpoints(udpCommandPort = 0), UdpCommandParser(RecordingLogger()), Dispatchers.IO)
        val job = launch(Dispatchers.Default) { receiver.run() }
        withTimeout(5_000) { while (receiver.boundPort < 0) kotlinx.coroutines.delay(10) }
        val first = async(Dispatchers.Default) { receiver.events.first() }
        kotlinx.coroutines.delay(100)
        DatagramSocket().use { s ->
            val junk = "garbage".toByteArray()
            s.send(DatagramPacket(junk, junk.size, InetAddress.getLoopbackAddress(), receiver.boundPort))
            val ok = """{"cmd":"go_home"}""".toByteArray()
            s.send(DatagramPacket(ok, ok.size, InetAddress.getLoopbackAddress(), receiver.boundPort))
        }
        assertEquals(UdpEvent.GoHome, withTimeout(5_000) { first.await() })
        withTimeout(5_000) { job.cancelAndJoin() }
        assertEquals(-1, receiver.boundPort)
    }
}
