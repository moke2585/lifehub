package com.lifehub.app.host.lan

import com.lifehub.pluginapi.HostLanJoinRequest
import com.lifehub.pluginapi.HostLanSendRequest
import com.lifehub.pluginapi.HostLanStartRequest
import com.lifehub.pluginapi.PluginHostProtocol
import com.lifehub.pluginapi.PluginLanEventRequest
import com.lifehub.pluginapi.PluginLanEventResponse
import com.lifehub.pluginapi.PluginLanEventTypes
import com.lifehub.pluginapi.PluginLanOutbound
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanSessionManagerTest {

    @Test
    fun startHostStopLifecycleAndValidation() {
        val env = TestEnv()
        try {
            val started = env.manager.startHost(
                PLUGIN_A,
                HostLanStartRequest(port = 0, roomName = "推理房间"),
            ).getOrThrow()
            assertTrue(started.active)
            assertEquals("host", started.role)
            assertEquals(TestEnv.HOST_PORT, started.port)
            assertTrue(started.connectedPeers.isEmpty())
            assertNull(started.lastError)
            assertEquals(1, env.foreground.starts)
            assertEquals("推理房间", env.transport.lastRoomName)

            // 全局只允许一个 Host 会话。
            assertTrue(env.manager.startHost(PLUGIN_B, HostLanStartRequest()).isFailure)
            // 端口 / 房间名与超限消息校验。
            assertTrue(env.manager.startHost(PLUGIN_A, HostLanStartRequest(port = 80)).isFailure)
            assertTrue(
                env.manager.startHost(
                    PLUGIN_A,
                    HostLanStartRequest(roomName = "房".repeat(PluginHostProtocol.MAX_LAN_ROOM_NAME_LENGTH + 1)),
                ).isFailure,
            )
            assertTrue(
                env.manager.send(
                    PLUGIN_A,
                    HostLanSendRequest(payloadJson = "x".repeat(PluginHostProtocol.MAX_LAN_MESSAGE_BYTES + 1)),
                ).isFailure,
            )

            val stopped = env.manager.hostStop(PLUGIN_A)
            assertFalse(stopped.active)
            assertEquals("", stopped.role)
            assertEquals(1, env.transport.hostCloseCount)
            assertEquals(1, env.foreground.stops)
            awaitUntil { env.events.any { it.eventType == PluginLanEventTypes.SERVER_STOPPED } }
        } finally {
            env.scope.cancel()
        }
    }

    @Test
    fun peerEventsAreSerializedOutboundRoutedAndRefreshPublished() {
        val env = TestEnv()
        try {
            env.manager.startHost(PLUGIN_A, HostLanStartRequest()).getOrThrow()
            val peerA = FakeLanConnection()
            val peerB = FakeLanConnection()
            val onClient = env.transport.hostOnClient
                ?: error("未记录 onClient 回调")
            onClient(mapOf("x-lifehub-player-token" to "tok-a"), peerA)
            onClient(mapOf("x-lifehub-player-token" to "tok-b"), peerB)
            awaitUntil {
                env.events.count { it.eventType == PluginLanEventTypes.PEER_CONNECTED } == 2
            }
            assertEquals(
                setOf("tok-a", "tok-b"),
                env.manager.status(PLUGIN_A).connectedPeers.toSet(),
            )

            val active = AtomicInteger(0)
            val maxActive = AtomicInteger(0)
            val delivered = CountDownLatch(2)
            env.responder = { _, request ->
                if (request.eventType == PluginLanEventTypes.PEER_MESSAGE) {
                    val current = active.incrementAndGet()
                    maxActive.updateAndGet { maxOf(it, current) }
                    Thread.sleep(60)
                    active.decrementAndGet()
                    delivered.countDown()
                    PluginLanEventResponse(
                        outbound = listOf(
                            PluginLanOutbound(
                                peerId = "tok-b",
                                payloadJson = "view-for-${request.peerId}",
                            ),
                        ),
                        refreshSourceIds = listOf("room"),
                    )
                } else {
                    PluginLanEventResponse()
                }
            }

            // 两个连接并发到达，事件必须严格串行投递（maxActive 始终为 1）。
            val threadA = Thread { peerA.receiveMessage("move-a") }
            val threadB = Thread { peerB.receiveMessage("move-b") }
            threadA.start()
            threadB.start()
            threadA.join(2_000)
            threadB.join(2_000)
            assertTrue(delivered.await(3, TimeUnit.SECONDS))
            assertEquals(1, maxActive.get())

            awaitUntil { peerB.sent.containsAll(listOf("view-for-tok-a", "view-for-tok-b")) }
            assertTrue(peerA.sent.isEmpty())
            assertEquals(
                listOf("tok-a", "tok-b"),
                env.events
                    .filter { it.eventType == PluginLanEventTypes.PEER_MESSAGE }
                    .sortedBy { it.payloadJson }
                    .map { it.peerId },
            )
            assertTrue(
                env.refreshes.any { it.first == PLUGIN_A && it.second == listOf("room") },
            )
            // 定向推送：只路由给指定 peerId。
            assertTrue(
                env.manager.send(
                    PLUGIN_A,
                    HostLanSendRequest(peerId = "tok-a", payloadJson = "only-a"),
                ).getOrThrow().accepted,
            )
            awaitUntil { peerA.sent.contains("only-a") }
            assertFalse(peerB.sent.contains("only-a"))
        } finally {
            env.scope.cancel()
        }
    }

    @Test
    fun clientJoinSendReceiveAndDisconnectLifecycle() {
        val env = TestEnv()
        try {
            val hostConnection = FakeLanConnection()
            var captured: Triple<String, Int, String?>? = null
            env.transport.connectHandler = { host, port, token, _ ->
                captured = Triple(host, port, token)
                Result.success(hostConnection)
            }
            val pending = env.manager.join(
                PLUGIN_A,
                HostLanJoinRequest(host = "192.168.43.1", port = 45678, playerToken = "tok-a"),
            ).getOrThrow()
            assertFalse(pending.active)
            assertEquals("client", pending.role)
            assertEquals(45678, pending.port)
            assertEquals(listOf("192.168.43.1"), pending.addresses)

            awaitUntil { env.manager.status(PLUGIN_A).active }
            assertEquals(Triple("192.168.43.1", 45678, "tok-a"), captured)
            awaitUntil { hostConnection.readerReady }
            val status = env.manager.status(PLUGIN_A)
            assertEquals("client", status.role)
            assertEquals(listOf("host"), status.connectedPeers)
            assertTrue(status.addresses.contains("192.168.43.1"))
            assertEquals(1, env.foreground.starts)
            awaitUntil {
                env.events.any {
                    it.eventType == PluginLanEventTypes.CLIENT_CONNECTED && it.role == "client"
                }
            }

            env.responder = { _, request ->
                if (request.eventType == PluginLanEventTypes.PEER_MESSAGE) {
                    PluginLanEventResponse(
                        outbound = listOf(PluginLanOutbound(peerId = null, payloadJson = "action-ack")),
                        refreshSourceIds = listOf("room"),
                    )
                } else {
                    PluginLanEventResponse()
                }
            }
            hostConnection.receiveMessage("{\"view\":\"A\"}")
            awaitUntil {
                env.events.any {
                    it.eventType == PluginLanEventTypes.PEER_MESSAGE &&
                        it.role == "client" &&
                        it.peerId == "host" &&
                        it.payloadJson == "{\"view\":\"A\"}"
                }
            }
            awaitUntil { hostConnection.sent.contains("action-ack") }

            val sent = env.manager.send(
                PLUGIN_A,
                HostLanSendRequest(peerId = "ignored", payloadJson = "{\"action\":\"ask\"}"),
            ).getOrThrow()
            assertTrue(sent.accepted)
            awaitUntil { hostConnection.sent.contains("{\"action\":\"ask\"}") }

            hostConnection.remoteDisconnect()
            awaitUntil { !env.manager.status(PLUGIN_A).active }
            awaitUntil {
                env.events.any {
                    it.eventType == PluginLanEventTypes.CLIENT_DISCONNECTED && it.role == "client"
                }
            }
            assertEquals(1, env.foreground.stops)
        } finally {
            env.scope.cancel()
        }
    }

    @Test
    fun stopPluginClosesHostPeersAndReleasesForegroundWithoutCallbacks() {
        val env = TestEnv()
        try {
            env.manager.startHost(PLUGIN_A, HostLanStartRequest()).getOrThrow()
            val peer = FakeLanConnection()
            env.transport.hostOnClient?.invoke(
                mapOf("x-lifehub-player-token" to "tok-a"),
                peer,
            )
            awaitUntil { peer.readerReady }
            awaitUntil { env.events.any { it.eventType == PluginLanEventTypes.PEER_CONNECTED } }

            env.manager.stopPlugin(PLUGIN_A)

            assertTrue(peer.closed)
            assertEquals(1, env.transport.hostCloseCount)
            assertEquals(1, env.foreground.stops)
            assertFalse(env.manager.status(PLUGIN_A).active)
            Thread.sleep(100)
            assertFalse(env.events.any { it.eventType == PluginLanEventTypes.SERVER_STOPPED })

            // 其他插件会话保留，不在白名单内的会话立即关闭。
            env.manager.startHost(PLUGIN_A, HostLanStartRequest()).getOrThrow()
            env.transport.connectHandler = { _, _, _, _ -> Result.success(FakeLanConnection()) }
            env.manager.join(
                PLUGIN_B,
                HostLanJoinRequest(host = "192.168.43.1", port = 45678),
            ).getOrThrow()
            awaitUntil { env.manager.status(PLUGIN_B).active }
            env.manager.stopPluginsNotIn(setOf(PLUGIN_A))
            assertTrue(env.manager.status(PLUGIN_A).active)
            assertFalse(env.manager.status(PLUGIN_B).active)
            env.manager.stopAll(notifyPlugins = false)
            assertFalse(env.manager.status(PLUGIN_A).active)
        } finally {
            env.scope.cancel()
        }
    }

    @Test
    fun foregroundStartFailureIsReportedInStatusWithoutDroppingSession() {
        val env = TestEnv()
        try {
            env.foreground.startResult = Result.failure(IllegalStateException("后台启动受限"))
            val status = env.manager.startHost(PLUGIN_A, HostLanStartRequest()).getOrThrow()

            assertTrue(status.active)
            assertTrue(status.lastError.orEmpty().contains("前台保活启动失败"))
            assertTrue(env.manager.status(PLUGIN_A).lastError.orEmpty().contains("后台启动受限"))
        } finally {
            env.scope.cancel()
        }
    }

    private class TestEnv {
        val transport = FakeLanTransport()
        val foreground = FakeLanForegroundController()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val events = CopyOnWriteArrayList<PluginLanEventRequest>()
        val refreshes = CopyOnWriteArrayList<Pair<String, List<String>>>()
        var responder: (String, PluginLanEventRequest) -> PluginLanEventResponse? =
            { _, _ -> PluginLanEventResponse() }
        val manager = LanSessionManager(
            eventInvoker = LanPluginEventInvoker { pluginId, request ->
                events += request
                responder(pluginId, request)
            },
            refreshPublisher = { pluginId, sourceIds -> refreshes += pluginId to sourceIds },
            foregroundController = foreground,
            transport = transport,
            scope = scope,
            allowLoopbackForTests = true,
        )

        companion object {
            const val HOST_PORT = 46_000
        }
    }

    private class FakeLanTransport : LanTransport {
        var nextHostPort = TestEnv.HOST_PORT
        var lastRoomName: String = ""
        var hostOnClient: ((Map<String, String>, LanConnection) -> Unit)? = null
        var hostCloseCount = 0
        var connectHandler: (String, Int, String?, Boolean) -> Result<LanConnection> =
            { _, _, _, _ -> Result.failure(IllegalStateException("未配置连接")) }

        override fun startHost(
            port: Int,
            roomName: String,
            maxPeers: Int,
            onClient: (handshakeHeaders: Map<String, String>, connection: LanConnection) -> Unit,
            onError: (String) -> Unit,
        ): LanHostTransport {
            lastRoomName = roomName
            hostOnClient = onClient
            val boundPort = if (port == 0) nextHostPort else port
            return object : LanHostTransport {
                override val port: Int = boundPort

                override fun close() {
                    hostCloseCount += 1
                }
            }
        }

        override fun connectClient(
            host: String,
            port: Int,
            playerToken: String?,
            allowLoopback: Boolean,
        ): Result<LanConnection> = connectHandler(host, port, playerToken, allowLoopback)
    }

    private class FakeLanForegroundController : LanForegroundController {
        var starts = 0
        var stops = 0
        var startResult: Result<Unit> = Result.success(Unit)

        override fun start(): Result<Unit> {
            starts += 1
            return startResult
        }

        override fun stop() {
            stops += 1
        }
    }

    private class FakeLanConnection : LanConnection {
        override val handshakeHeaders: Map<String, String> = emptyMap()
        val sent = CopyOnWriteArrayList<String>()
        @Volatile
        var closed = false

        private var messageHandler: ((String) -> Unit)? = null
        private var closedHandler: ((Throwable?) -> Unit)? = null

        val readerReady: Boolean
            get() = messageHandler != null

        override fun sendText(payloadJson: String): Boolean {
            if (closed) return false
            sent += payloadJson
            return true
        }

        override fun startReading(
            onMessage: (String) -> Unit,
            onClosed: (Throwable?) -> Unit,
        ) {
            messageHandler = onMessage
            closedHandler = onClosed
        }

        override fun close() {
            if (!closed) {
                closed = true
                closedHandler?.invoke(null)
            }
        }

        fun receiveMessage(text: String) {
            messageHandler?.invoke(text)
        }

        fun remoteDisconnect(error: Throwable? = null) {
            if (!closed) {
                closed = true
                closedHandler?.invoke(error)
            }
        }
    }

    private fun awaitUntil(timeoutMs: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue("等待条件超时", condition())
    }

    private companion object {
        const val PLUGIN_A = "com.lifehub.plugin.duel"
        const val PLUGIN_B = "com.lifehub.plugin.other"
    }
}
