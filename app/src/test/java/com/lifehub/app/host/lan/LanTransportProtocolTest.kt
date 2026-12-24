package com.lifehub.app.host.lan

import com.lifehub.pluginapi.PluginHostProtocol
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanTransportProtocolTest {

    @Test
    fun exchangesTextFramesPingPongAndReconnectsOnLoopback() {
        val transport = LanWebSocketTransport(
            pingIntervalMs = 80,
            idleTimeoutMs = 1_200,
            connectTimeoutMs = 1_000,
        )
        val accepted = LinkedBlockingQueue<Pair<Map<String, String>, LanConnection>>()
        val errors = CopyOnWriteArrayList<String>()
        val host = transport.startHost(
            port = 0,
            roomName = "测试房间",
            maxPeers = 2,
            onClient = { headers, connection -> accepted.offer(headers to connection) },
            onError = { errors += it },
        )
        val client = transport.connectClient(
            host = "127.0.0.1",
            port = host.port,
            playerToken = "tok-a",
            allowLoopback = true,
        ).getOrThrow()
        val (headers, hostConnection) = accepted.poll(3, TimeUnit.SECONDS)
            ?: error("房主未接受客户端连接")
        try {
            assertEquals("tok-a", headers["x-lifehub-player-token"])
            val hostMessages = LinkedBlockingQueue<String>()
            val clientMessages = LinkedBlockingQueue<String>()
            val hostClosed = CountDownLatch(1)
            hostConnection.startReading(
                onMessage = { hostMessages.offer(it) },
                onClosed = { hostClosed.countDown() },
            )
            client.startReading(
                onMessage = { clientMessages.offer(it) },
                onClosed = {},
            )

            assertTrue(client.sendText("hello"))
            assertEquals("hello", hostMessages.poll(3, TimeUnit.SECONDS))
            assertTrue(hostConnection.sendText("{\"view\":\"B\"}"))
            assertEquals("{\"view\":\"B\"}", clientMessages.poll(3, TimeUnit.SECONDS))

            // 64 KiB 超限：发送端直接拒绝，连接仍保持可用。
            assertFalse(client.sendText("x".repeat(PluginHostProtocol.MAX_LAN_MESSAGE_BYTES + 1)))
            assertTrue(client.sendText("still-alive"))
            assertEquals("still-alive", hostMessages.poll(3, TimeUnit.SECONDS))

            // ping/pong 与 80ms 心跳：连接保持存活，后续文本帧仍可收发。
            val websocketClient = client as WebSocketLanConnection
            assertTrue(websocketClient.sendPingForTest())
            Thread.sleep(260)
            assertTrue(client.sendText("after-ping"))
            assertEquals("after-ping", hostMessages.poll(3, TimeUnit.SECONDS))

            client.close()
            assertTrue(hostClosed.await(3, TimeUnit.SECONDS))

            val reconnected = transport.connectClient(
                host = "127.0.0.1",
                port = host.port,
                playerToken = "tok-a",
                allowLoopback = true,
            ).getOrThrow()
            val (_, hostConnection2) = accepted.poll(3, TimeUnit.SECONDS)
                ?: error("重连后房主未接受连接")
            val hostMessages2 = LinkedBlockingQueue<String>()
            hostConnection2.startReading(
                onMessage = { hostMessages2.offer(it) },
                onClosed = {},
            )
            try {
                assertTrue(reconnected.sendText("reconnected"))
                assertEquals("reconnected", hostMessages2.poll(3, TimeUnit.SECONDS))
            } finally {
                reconnected.close()
                hostConnection2.close()
            }
        } finally {
            client.close()
            hostConnection.close()
            host.close()
        }
        assertTrue("不应出现服务错误：$errors", errors.isEmpty())
    }

    @Test
    fun rejectsConnectionBeyondMaxPeers() {
        val transport = LanWebSocketTransport(
            pingIntervalMs = 100,
            idleTimeoutMs = 1_000,
            connectTimeoutMs = 1_000,
        )
        val accepted = LinkedBlockingQueue<LanConnection>()
        val host = transport.startHost(
            port = 0,
            roomName = "",
            maxPeers = 1,
            onClient = { _, connection -> accepted.offer(connection) },
            onError = {},
        )
        val first = transport.connectClient(
            host = "127.0.0.1",
            port = host.port,
            playerToken = "tok-a",
            allowLoopback = true,
        ).getOrThrow()
        val firstHostSide = accepted.poll(3, TimeUnit.SECONDS) ?: error("首个连接未被接受")
        try {
            val second = transport.connectClient(
                host = "127.0.0.1",
                port = host.port,
                playerToken = "tok-b",
                allowLoopback = true,
            )
            assertTrue(second.isFailure)
        } finally {
            first.close()
            firstHostSide.close()
            host.close()
        }
    }
}
