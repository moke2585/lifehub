package com.lifehub.pluginapi

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginLanTest {

    @Test
    fun networkLanIsSupportedCapability() {
        assertTrue(PluginCapabilities.NETWORK_LAN in PluginCapabilities.supported)
        assertEquals("network.lan", PluginCapabilities.NETWORK_LAN)
    }

    @Test
    fun roundTripsLanModelsWithDefaults() {
        val start = HostLanStartRequest(port = 0, roomName = "推理房间")
        val startJson = PluginHostProtocol.json.encodeToString(start)
        assertEquals(start, PluginHostProtocol.json.decodeFromString<HostLanStartRequest>(startJson))

        val status = HostLanStatusResult(
            active = true,
            role = PluginLanRoles.HOST,
            addresses = listOf("192.168.43.1"),
            port = 54321,
            connectedPeers = listOf("tok-a"),
            lastError = null,
        )
        val statusJson = PluginHostProtocol.json.encodeToString(status)
        assertEquals(
            status,
            PluginHostProtocol.json.decodeFromString<HostLanStatusResult>(statusJson),
        )

        val send = HostLanSendRequest(peerId = "tok-a", payloadJson = "{\"view\":\"p\"}")
        val sendJson = PluginHostProtocol.json.encodeToString(send)
        assertEquals(send, PluginHostProtocol.json.decodeFromString<HostLanSendRequest>(sendJson))
        assertEquals(
            HostLanSendResult(true),
            PluginHostProtocol.json.decodeFromString<HostLanSendResult>(
                PluginHostProtocol.json.encodeToString(HostLanSendResult(true)),
            ),
        )
    }

    @Test
    fun ignoresUnknownFieldsForForwardCompatibility() {
        val request = PluginHostProtocol.json.decodeFromString<HostLanJoinRequest>(
            """{"host":"192.168.43.1","port":45678,"playerToken":"tok-a","futureField":1}""",
        )
        assertEquals("192.168.43.1", request.host)
        assertEquals(45678, request.port)
        assertEquals("tok-a", request.playerToken)

        val event = PluginApkProtocol.json.decodeFromString<PluginLanEventRequest>(
            """{"eventType":"PEER_MESSAGE","role":"host","peerId":"tok-a","payloadJson":"{}","timestampMillis":1,"extra":true}""",
        )
        assertEquals(PluginLanEventTypes.PEER_MESSAGE, event.eventType)
        assertEquals("tok-a", event.peerId)
        assertEquals(1L, event.timestampMillis)

        val response = PluginApkProtocol.json.decodeFromString<PluginLanEventResponse>(
            """{"outbound":[{"peerId":"tok-b","payloadJson":"view"}],"refreshSourceIds":["room"],"unknown":0}""",
        )
        assertEquals(1, response.outbound.size)
        assertEquals("tok-b", response.outbound.single().peerId)
        assertEquals(listOf("room"), response.refreshSourceIds)

        val minimalResponse = PluginApkProtocol.json.decodeFromString<PluginLanEventResponse>(
            """{"unknown":true}""",
        )
        assertTrue(minimalResponse.outbound.isEmpty())
        assertTrue(minimalResponse.refreshSourceIds.isEmpty())
    }

    @Test
    fun joinAndSendModelsAllowOptionalTokenAndPeerId() {
        val join = HostLanJoinRequest(host = "192.168.43.1", port = 45678)
        assertNull(join.playerToken)
        val send = HostLanSendRequest(payloadJson = "{}")
        assertNull(send.peerId)
    }

    @Test
    fun exposesProtocolLimits() {
        assertEquals(64 * 1024, PluginHostProtocol.MAX_LAN_MESSAGE_BYTES)
        assertEquals(4, PluginHostProtocol.MAX_LAN_PEERS)
        assertEquals(40, PluginHostProtocol.MAX_LAN_ROOM_NAME_LENGTH)
        assertEquals("lanEvent", PluginApkProtocol.METHOD_LAN_EVENT)
        assertEquals(1, PluginHostProtocol.VERSION)
    }
}
