package com.openstation.launcher.daemon

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkAddressTest {
    @Test fun usableAddresses() {
        for (ip in listOf("192.168.1.10", "10.0.0.1", "172.16.5.4", "1.2.3.4", "223.255.255.255")) {
            assertTrue(ip, LocalNetworkAddress.isUsableIpv4(ip))
        }
    }

    @Test fun unusableAddresses() {
        for (ip in listOf("", DaemonEndpoints.HOST, "169.254.1.1", "0.1.2.3", "224.0.0.1", "256.1.1.1", "1.2.3", "1.2.3.4.5", "a.b.c.d", "1..2.3", "1.2.3.-4", "0001.2.3.4")) {
            assertFalse(ip, LocalNetworkAddress.isUsableIpv4(ip))
        }
    }
}
