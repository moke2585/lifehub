package com.lifehub.app.host.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanNetworkAddressResolverTest {

    @Test
    fun filtersLoopbackCellularVpnAndPublicAddresses() {
        val candidates = listOf(
            LanNetworkCandidate("lo", "127.0.0.1"),
            LanNetworkCandidate("rmnet0", "10.20.30.40"),
            LanNetworkCandidate("ccmni1", "10.1.2.3"),
            LanNetworkCandidate("tun0", "10.8.0.2"),
            LanNetworkCandidate("tap0", "192.168.100.2"),
            LanNetworkCandidate("ppp0", "10.9.9.9"),
            LanNetworkCandidate("dummy0", "10.3.3.3"),
            LanNetworkCandidate("eth0", "8.8.8.8"),
            LanNetworkCandidate("wlan0", "192.168.1.23"),
        )

        assertEquals(
            listOf("192.168.1.23"),
            LanNetworkAddressResolver.selectLanIpv4Addresses(candidates),
        )
    }

    @Test
    fun prefersHotspotInterfaceAndRange() {
        val candidates = listOf(
            LanNetworkCandidate("rndis0", "10.42.0.1"),
            LanNetworkCandidate("wlan0", "192.168.1.5"),
            LanNetworkCandidate("swlan0", "192.168.50.1"),
            LanNetworkCandidate("ap0", "192.168.43.1"),
            LanNetworkCandidate("eth0", "172.16.8.9"),
        )

        val selected = LanNetworkAddressResolver.selectLanIpv4Addresses(candidates)

        assertEquals("192.168.43.1", selected.first())
        assertEquals(listOf("192.168.43.1", "192.168.50.1", "192.168.1.5", "172.16.8.9", "10.42.0.1"), selected)
    }

    @Test
    fun deduplicatesAddressesAndFallsBackTo192168RangePriority() {
        val candidates = listOf(
            LanNetworkCandidate("eth0", "192.168.43.1"),
            LanNetworkCandidate("eth0", "192.168.43.1"),
            LanNetworkCandidate("eth1", "192.168.1.9"),
            LanNetworkCandidate("eth2", "10.1.1.2"),
        )

        assertEquals(
            listOf("192.168.43.1", "192.168.1.9", "10.1.1.2"),
            LanNetworkAddressResolver.selectLanIpv4Addresses(candidates),
        )
    }

    @Test
    fun recognizesPrivateRangesAndRejectsInvalidIpv4() {
        assertTrue(LanNetworkAddressResolver.isPrivateIpv4("10.0.0.1"))
        assertTrue(LanNetworkAddressResolver.isPrivateIpv4("172.16.0.1"))
        assertTrue(LanNetworkAddressResolver.isPrivateIpv4("172.31.255.254"))
        assertTrue(LanNetworkAddressResolver.isPrivateIpv4("192.168.43.1"))
        assertFalse(LanNetworkAddressResolver.isPrivateIpv4("172.15.0.1"))
        assertFalse(LanNetworkAddressResolver.isPrivateIpv4("172.32.0.1"))
        assertFalse(LanNetworkAddressResolver.isPrivateIpv4("8.8.8.8"))
        assertFalse(LanNetworkAddressResolver.isPrivateIpv4("127.0.0.1"))
        assertFalse(LanNetworkAddressResolver.isPrivateIpv4("192.168.1"))
        assertFalse(LanNetworkAddressResolver.isPrivateIpv4("192.168.1.256"))
        assertFalse(LanNetworkAddressResolver.isPrivateIpv4("192.168.1.a"))
        assertTrue(LanNetworkAddressResolver.isBlockedInterfaceName("rmnet_data0"))
        assertTrue(LanNetworkAddressResolver.isBlockedInterfaceName("tun0"))
        assertFalse(LanNetworkAddressResolver.isBlockedInterfaceName("ap0"))
    }
}
