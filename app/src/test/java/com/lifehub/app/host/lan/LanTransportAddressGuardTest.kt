package com.lifehub.app.host.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanTransportAddressGuardTest {

    @Test
    fun allowsPrivateIpv4Targets() {
        listOf("192.168.43.1", "10.0.0.5", "172.16.10.2", "172.31.0.9").forEach { host ->
            val result = LanTransportAddressGuard.validateClientTarget(host, 45678)
            assertTrue("$host should be allowed", result.isSuccess)
            assertEquals(host, result.getOrThrow().hostAddress)
        }
    }

    @Test
    fun rejectsPublicAndSpecialIpv4Targets() {
        listOf(
            "8.8.8.8",
            "1.1.1.1",
            "0.0.0.0",
            "255.255.255.255",
            "224.0.0.1",
            "169.254.1.1",
            "172.32.0.1",
            "100.64.0.1",
        ).forEach { host ->
            assertTrue(
                "$host should be rejected",
                LanTransportAddressGuard.validateClientTarget(host, 45678).isFailure,
            )
        }
    }

    @Test
    fun rejectsNonIpv4AndMalformedHosts() {
        listOf("::1", "999.1.1.1", "192.168.1", "not a host", "http://192.168.1.2", "").forEach { host ->
            assertTrue(
                "$host should be rejected",
                LanTransportAddressGuard.validateClientTarget(host, 45678).isFailure,
            )
        }
    }

    @Test
    fun rejectsLoopbackByDefaultAndAllowsOnlyWithTestSeam() {
        assertTrue(LanTransportAddressGuard.validateClientTarget("127.0.0.1", 45678).isFailure)
        val allowed = LanTransportAddressGuard.validateClientTarget(
            "127.0.0.1",
            45678,
            allowLoopback = true,
        )
        assertTrue(allowed.isSuccess)
        assertEquals("127.0.0.1", allowed.getOrThrow().hostAddress)
    }

    @Test
    fun validatesPortRanges() {
        assertTrue(LanTransportAddressGuard.validateServerPort(0).isSuccess)
        assertTrue(LanTransportAddressGuard.validateServerPort(1024).isSuccess)
        assertTrue(LanTransportAddressGuard.validateServerPort(65535).isSuccess)
        assertTrue(LanTransportAddressGuard.validateServerPort(80).isFailure)
        assertTrue(LanTransportAddressGuard.validateServerPort(1023).isFailure)
        assertTrue(LanTransportAddressGuard.validateServerPort(65536).isFailure)
        assertTrue(LanTransportAddressGuard.validateServerPort(-1).isFailure)

        assertTrue(LanTransportAddressGuard.validateClientTarget("192.168.1.2", 1023).isFailure)
        assertTrue(LanTransportAddressGuard.validateClientTarget("192.168.1.2", 80).isFailure)
        assertTrue(LanTransportAddressGuard.validateClientTarget("192.168.1.2", 65536).isFailure)
        assertTrue(LanTransportAddressGuard.validateClientTarget("192.168.1.2", 0).isFailure)
    }

    @Test
    fun privateRangeHelperMatchesRfc1918() {
        val allowed = listOf("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.0.1")
        val denied = listOf("172.15.255.255", "172.32.0.1", "192.169.0.1", "11.0.0.1")
        allowed.forEach { host ->
            assertTrue(LanTransportAddressGuard.isPrivateIpv4(
                LanTransportAddressGuard.parseIpv4Literal(host)!!,
            ))
        }
        denied.forEach { host ->
            assertFalse(LanTransportAddressGuard.isPrivateIpv4(
                LanTransportAddressGuard.parseIpv4Literal(host)!!,
            ))
        }
    }
}
