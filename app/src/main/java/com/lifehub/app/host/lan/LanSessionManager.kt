package com.lifehub.app.host.lan

import com.lifehub.pluginapi.HostLanJoinRequest
import com.lifehub.pluginapi.HostLanSendRequest
import com.lifehub.pluginapi.HostLanSendResult
import com.lifehub.pluginapi.HostLanStartRequest
import com.lifehub.pluginapi.HostLanStatusResult
import com.lifehub.pluginapi.PluginHostProtocol
import com.lifehub.pluginapi.PluginLanEventRequest
import com.lifehub.pluginapi.PluginLanEventResponse
import com.lifehub.pluginapi.PluginLanEventTypes
import com.lifehub.pluginapi.PluginLanPeerIds
import com.lifehub.pluginapi.PluginLanRoles
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** 宿主向插件投递联机事件的回调；测试可替换为内存实现。 */
internal fun interface LanPluginEventInvoker {
    fun invoke(pluginId: String, request: PluginLanEventRequest): PluginLanEventResponse?
}

/** 前台服务保活控制器；抽离 Android 依赖便于单元测试。 */
internal interface LanForegroundController {
    fun start(): Result<Unit>

    fun stop()
}

internal object NoOpLanForegroundController : LanForegroundController {
    override fun start(): Result<Unit> = Result.success(Unit)

    override fun stop() = Unit
}

/**
 * 单进程局域网会话生命周期管理。
 *
 * - 同一 pluginId 同时最多一个会话（Host 或 Client），全局最多一个 Host 会话；
 * - 网络 I/O 线程只把事件放入按插件串行的 Channel，由协程（Dispatchers.IO）
 *   回调插件 provider，确保插件侧状态机迁移严格串行，且不在 Binder 线程回调插件；
 * - 插件返回的 outbound 消息异步发送，refreshSourceIds 发布到页面刷新总线。
 */
internal class LanSessionManager(
    private val eventInvoker: LanPluginEventInvoker,
    private val refreshPublisher: (String, List<String>) -> Unit,
    private val foregroundController: LanForegroundController = NoOpLanForegroundController,
    private val transport: LanTransport = LanWebSocketTransport(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val allowLoopbackForTests: Boolean = false,
) {

    private sealed interface Session {
        val pluginId: String
        val role: String
    }

    private class HostSession(
        override val pluginId: String,
        val roomName: String,
        val hostTransport: LanHostTransport,
        val addresses: List<String>,
        val port: Int,
        override val role: String = PluginLanRoles.HOST,
        @Volatile var lastError: String? = null,
    ) : Session {
        val clients: MutableMap<String, LanConnection> = linkedMapOf()
    }

    private class ClientSession(
        override val pluginId: String,
        val host: String,
        val port: Int,
        override val role: String = PluginLanRoles.CLIENT,
        @Volatile var connection: LanConnection? = null,
        @Volatile var connecting: Boolean = true,
        @Volatile var lastError: String? = null,
    ) : Session

    private val lock = Any()
    private val sessions = mutableMapOf<String, Session>()
    private val lastErrors = mutableMapOf<String, String>()
    private val peerSequence = AtomicInteger(0)

    @Volatile
    private var foregroundStarted = false

    private val queueLock = Any()
    private val queues = mutableMapOf<String, Channel<PluginLanEventRequest>>()
    private val queueJobs = mutableMapOf<String, Job>()

    /** 启动房主服务；本地绑定完成后立即返回状态，accept 与事件回调均异步执行。 */
    fun startHost(pluginId: String, request: HostLanStartRequest): Result<HostLanStatusResult> {
        val roomName = request.roomName.trim()
        if (roomName.length > PluginHostProtocol.MAX_LAN_ROOM_NAME_LENGTH) {
            return Result.failure(
                IllegalArgumentException("房间名称最多 ${PluginHostProtocol.MAX_LAN_ROOM_NAME_LENGTH} 字"),
            )
        }
        val port = LanTransportAddressGuard.validateServerPort(request.port)
            .getOrElse { return Result.failure(it) }
        synchronized(lock) {
            if (sessions.values.any { it is HostSession && it.pluginId != pluginId }) {
                return Result.failure(IllegalStateException("已有其他插件正在创建联机房间"))
            }
        }
        stopSessionInternal(pluginId, notifyPlugin = true)
        val hostTransport = runCatching {
            transport.startHost(
                port = port,
                roomName = roomName,
                maxPeers = PluginHostProtocol.MAX_LAN_PEERS,
                onClient = { headers, connection ->
                    handleIncomingClient(pluginId, headers, connection)
                },
                onError = { message -> handleHostServerError(pluginId, message) },
            )
        }.getOrElse { error ->
            return Result.failure(
                IllegalStateException("联机服务启动失败：${error.message ?: "未知错误"}"),
            )
        }
        val addresses = runCatching { LanNetworkAddressResolver.privateIpv4Addresses() }
            .getOrDefault(emptyList())
        val session = HostSession(
            pluginId = pluginId,
            roomName = roomName,
            hostTransport = hostTransport,
            addresses = addresses,
            port = hostTransport.port,
        )
        synchronized(lock) {
            lastErrors.remove(pluginId)
            sessions[pluginId] = session
        }
        val foreground = startForegroundIfNeeded()
        session.lastError = foreground.exceptionOrNull()?.let {
            "前台保活启动失败：${it.message ?: it.javaClass.simpleName}"
        }
        log("lan_host_started plugin=$pluginId port=${hostTransport.port} addresses=${addresses.size}")
        return Result.success(status(pluginId))
    }

    /** 客户端加入房间：同步返回连接中状态，握手与插件事件全部异步执行。 */
    fun join(pluginId: String, request: HostLanJoinRequest): Result<HostLanStatusResult> {
        val host = request.host.trim()
        if (host.isEmpty()) {
            return Result.failure(IllegalArgumentException("房主地址不能为空"))
        }
        if (host.length > MAX_HOST_LENGTH) {
            return Result.failure(IllegalArgumentException("房主地址过长"))
        }
        if (request.port !in LanTransportAddressGuard.MIN_PORT..LanTransportAddressGuard.MAX_PORT) {
            return Result.failure(
                IllegalArgumentException(
                    "端口需在 ${LanTransportAddressGuard.MIN_PORT} 到 " +
                        "${LanTransportAddressGuard.MAX_PORT} 之间",
                ),
            )
        }
        val token = request.playerToken?.trim()?.takeIf { it.isNotEmpty() }
        if (token != null && !PLAYER_TOKEN_REGEX.matches(token)) {
            return Result.failure(
                IllegalArgumentException("playerToken 需为 1 到 64 位字母、数字或 _-. 字符"),
            )
        }
        stopSessionInternal(pluginId, notifyPlugin = true)
        val session = ClientSession(pluginId = pluginId, host = host, port = request.port)
        synchronized(lock) {
            lastErrors.remove(pluginId)
            sessions[pluginId] = session
        }
        scope.launch {
            connectClientSession(pluginId, session, token)
        }
        log("lan_client_joining plugin=$pluginId")
        return Result.success(
            HostLanStatusResult(
                active = false,
                role = PluginLanRoles.CLIENT,
                addresses = listOf(host),
                port = request.port,
                connectedPeers = emptyList(),
                lastError = null,
            ),
        )
    }

    private suspend fun connectClientSession(
        pluginId: String,
        session: ClientSession,
        token: String?,
    ) {
        val result = runCatching {
            transport.connectClient(
                host = session.host,
                port = session.port,
                playerToken = token,
                allowLoopback = allowLoopbackForTests,
            )
        }.getOrElse { Result.failure(it) }
        val connection = result.getOrNull()
        if (connection == null) {
            val message = result.exceptionOrNull()?.message ?: "无法连接房主"
            val current = synchronized(lock) {
                if (sessions[pluginId] === session) {
                    sessions.remove(pluginId)
                    lastErrors[pluginId] = message
                    true
                } else {
                    false
                }
            }
            if (current) {
                log("lan_client_connect_failed plugin=$pluginId error=$message")
                stopForegroundIfIdle()
                enqueueEvent(
                    pluginId,
                    lanEvent(PluginLanEventTypes.CLIENT_DISCONNECTED, PluginLanRoles.CLIENT, PluginLanPeerIds.HOST),
                )
            }
            return
        }
        val accepted = synchronized(lock) {
            if (sessions[pluginId] !== session) {
                false
            } else {
                session.connection = connection
                session.connecting = false
                true
            }
        }
        if (!accepted) {
            runCatching { connection.close() }
            return
        }
        val foreground = startForegroundIfNeeded()
        foreground.exceptionOrNull()?.let {
            session.lastError = "前台保活启动失败：${it.message ?: it.javaClass.simpleName}"
        }
        enqueueEvent(
            pluginId,
            lanEvent(PluginLanEventTypes.CLIENT_CONNECTED, PluginLanRoles.CLIENT, PluginLanPeerIds.HOST),
        )
        connection.startReading(
            onMessage = { text ->
                enqueueEvent(
                    pluginId,
                    lanEvent(PluginLanEventTypes.PEER_MESSAGE, PluginLanRoles.CLIENT, PluginLanPeerIds.HOST, text),
                )
            },
            onClosed = { error -> handleClientClosed(pluginId, session, error) },
        )
        log("lan_client_connected plugin=$pluginId")
    }

    /** 统一发送：仅校验负载并提交异步写；房主按 peerId 定向/广播，客户端发往房主。 */
    fun send(pluginId: String, request: HostLanSendRequest): Result<HostLanSendResult> {
        val payload = request.payloadJson
        if (payload.toByteArray(Charsets.UTF_8).size > PluginHostProtocol.MAX_LAN_MESSAGE_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "消息超过 ${PluginHostProtocol.MAX_LAN_MESSAGE_BYTES} 字节上限",
                ),
            )
        }
        val targets = synchronized(lock) {
            when (val session = sessions[pluginId]) {
                is HostSession -> {
                    val peer = request.peerId?.trim().orEmpty()
                    if (peer.isEmpty()) {
                        session.clients.values.toList()
                    } else {
                        session.clients[peer]?.let { listOf(it) } ?: emptyList()
                    }
                }

                is ClientSession -> {
                    if (!session.connecting && session.connection != null) {
                        listOf(session.connection!!)
                    } else {
                        emptyList()
                    }
                }

                null -> emptyList()
            }
        }
        if (targets.isEmpty()) {
            return Result.success(HostLanSendResult(accepted = false))
        }
        scope.launch {
            targets.forEach { connection ->
                runCatching { connection.sendText(payload) }
                    .onFailure { error ->
                        log("lan_send_failed plugin=$pluginId error=${error.message}")
                    }
            }
        }
        return Result.success(HostLanSendResult(accepted = true))
    }

    fun status(pluginId: String): HostLanStatusResult = synchronized(lock) {
        when (val session = sessions[pluginId]) {
            is HostSession -> HostLanStatusResult(
                active = true,
                role = PluginLanRoles.HOST,
                addresses = session.addresses,
                port = session.port,
                connectedPeers = session.clients.keys.toList(),
                lastError = session.lastError,
            )

            is ClientSession -> {
                val connected = session.connection != null && !session.connecting
                HostLanStatusResult(
                    active = connected,
                    role = PluginLanRoles.CLIENT,
                    addresses = listOf(session.host),
                    port = session.port,
                    connectedPeers = if (connected) listOf(PluginLanPeerIds.HOST) else emptyList(),
                    lastError = session.lastError,
                )
            }

            null -> HostLanStatusResult(
                active = false,
                role = "",
                addresses = emptyList(),
                port = 0,
                connectedPeers = emptyList(),
                lastError = lastErrors[pluginId],
            )
        }
    }

    fun hostStop(pluginId: String): HostLanStatusResult =
        stopSessionInternal(pluginId, notifyPlugin = true)

    fun clientLeave(pluginId: String): HostLanStatusResult =
        stopSessionInternal(pluginId, notifyPlugin = true)

    /** 插件被停用/隔离/卸载时调用：关闭会话但不回调已失效插件。 */
    fun stopPlugin(pluginId: String) {
        stopSessionInternal(pluginId, notifyPlugin = false)
    }

    fun stopPluginsNotIn(enabledPluginIds: Set<String>) {
        val pluginIds = synchronized(lock) {
            sessions.keys.filter { it !in enabledPluginIds }
        }
        pluginIds.forEach { stopSessionInternal(it, notifyPlugin = false) }
    }

    fun stopAll(notifyPlugins: Boolean = true) {
        val pluginIds = synchronized(lock) { sessions.keys.toList() }
        pluginIds.forEach { stopSessionInternal(it, notifyPlugin = notifyPlugins) }
        stopForegroundIfIdle()
    }

    private fun stopSessionInternal(pluginId: String, notifyPlugin: Boolean): HostLanStatusResult {
        val removed = synchronized(lock) { sessions.remove(pluginId) }
        if (removed != null) {
            when (removed) {
                is HostSession -> {
                    runCatching { removed.hostTransport.close() }
                    val clients = synchronized(lock) {
                        removed.clients.values.toList().also { removed.clients.clear() }
                    }
                    clients.forEach { runCatching { it.close() } }
                    if (notifyPlugin) {
                        enqueueEvent(
                            pluginId,
                            lanEvent(PluginLanEventTypes.SERVER_STOPPED, PluginLanRoles.HOST, ""),
                        )
                    }
                }

                is ClientSession -> {
                    runCatching { removed.connection?.close() }
                    if (notifyPlugin) {
                        enqueueEvent(
                            pluginId,
                            lanEvent(
                                PluginLanEventTypes.CLIENT_DISCONNECTED,
                                PluginLanRoles.CLIENT,
                                PluginLanPeerIds.HOST,
                            ),
                        )
                    }
                }
            }
            stopForegroundIfIdle()
            log("lan_session_stopped plugin=$pluginId role=${removed.role}")
        }
        return status(pluginId)
    }

    private fun handleIncomingClient(
        pluginId: String,
        headers: Map<String, String>,
        connection: LanConnection,
    ) {
        val token = headers[HEADER_PLAYER_TOKEN]
            ?.trim()
            ?.takeIf { it.isNotEmpty() && PLAYER_TOKEN_REGEX.matches(it) }
        val peerId = token ?: "peer-${peerSequence.incrementAndGet()}"
        var replaced: LanConnection? = null
        val accepted = synchronized(lock) {
            val session = sessions[pluginId] as? HostSession ?: return@synchronized false
            if (session.clients.size >= PluginHostProtocol.MAX_LAN_PEERS && peerId !in session.clients) {
                return@synchronized false
            }
            replaced = session.clients.put(peerId, connection)
            true
        }
        if (!accepted) {
            runCatching { connection.close() }
            return
        }
        runCatching { replaced?.close() }
        enqueueEvent(pluginId, lanEvent(PluginLanEventTypes.PEER_CONNECTED, PluginLanRoles.HOST, peerId))
        connection.startReading(
            onMessage = { text ->
                enqueueEvent(
                    pluginId,
                    lanEvent(PluginLanEventTypes.PEER_MESSAGE, PluginLanRoles.HOST, peerId, text),
                )
            },
            onClosed = { error -> handlePeerClosed(pluginId, peerId, connection, error) },
        )
        log("lan_peer_connected plugin=$pluginId")
    }

    private fun handlePeerClosed(
        pluginId: String,
        peerId: String,
        connection: LanConnection,
        error: Throwable?,
    ) {
        val removed = synchronized(lock) {
            val session = sessions[pluginId] as? HostSession ?: return@synchronized false
            if (session.clients[peerId] === connection) {
                session.clients.remove(peerId)
                true
            } else {
                false
            }
        }
        if (removed) {
            log("lan_peer_disconnected plugin=$pluginId error=${error?.message ?: "-"}")
            enqueueEvent(
                pluginId,
                lanEvent(PluginLanEventTypes.PEER_DISCONNECTED, PluginLanRoles.HOST, peerId),
            )
        }
    }

    private fun handleClientClosed(
        pluginId: String,
        session: ClientSession,
        error: Throwable?,
    ) {
        val removed = synchronized(lock) {
            if (sessions[pluginId] === session) {
                sessions.remove(pluginId)
                true
            } else {
                false
            }
        }
        if (!removed) return
        stopForegroundIfIdle()
        log("lan_client_disconnected plugin=$pluginId error=${error?.message ?: "-"}")
        enqueueEvent(
            pluginId,
            lanEvent(
                PluginLanEventTypes.CLIENT_DISCONNECTED,
                PluginLanRoles.CLIENT,
                PluginLanPeerIds.HOST,
            ),
        )
    }

    private fun handleHostServerError(pluginId: String, message: String) {
        val session = synchronized(lock) {
            val active = sessions[pluginId] as? HostSession ?: return
            sessions.remove(pluginId)
            lastErrors[pluginId] = message
            active
        }
        runCatching { session.hostTransport.close() }
        val clients = synchronized(lock) {
            session.clients.values.toList().also { session.clients.clear() }
        }
        clients.forEach { runCatching { it.close() } }
        stopForegroundIfIdle()
        log("lan_host_server_error plugin=$pluginId error=$message")
        enqueueEvent(pluginId, lanEvent(PluginLanEventTypes.SERVER_STOPPED, PluginLanRoles.HOST, ""))
    }

    private fun enqueueEvent(pluginId: String, event: PluginLanEventRequest) {
        val channel = synchronized(queueLock) {
            queues[pluginId] ?: Channel<PluginLanEventRequest>(capacity = EVENT_QUEUE_CAPACITY).also {
                queues[pluginId] = it
                queueJobs[pluginId] = scope.launch { consumeEvents(pluginId, it) }
            }
        }
        if (channel.trySend(event).isFailure) {
            log("lan_event_queue_full plugin=$pluginId type=${event.eventType}")
        }
    }

    private suspend fun consumeEvents(pluginId: String, channel: Channel<PluginLanEventRequest>) {
        for (event in channel) {
            deliverEvent(pluginId, event)
        }
    }

    private fun deliverEvent(pluginId: String, event: PluginLanEventRequest) {
        val response = runCatching { eventInvoker.invoke(pluginId, event) }
            .onFailure { error ->
                log("lan_event_failed plugin=$pluginId type=${event.eventType} error=${error.message}")
            }
            .getOrNull() ?: return
        val sends = buildList {
            response.outbound.forEach { outbound ->
                val payload = outbound.payloadJson
                if (payload.toByteArray(Charsets.UTF_8).size > PluginHostProtocol.MAX_LAN_MESSAGE_BYTES) {
                    log("lan_outbound_dropped plugin=$pluginId reason=too_large")
                    return@forEach
                }
                val targets = synchronized(lock) {
                    when (val session = sessions[pluginId]) {
                        is HostSession -> {
                            val peer = outbound.peerId?.trim().orEmpty()
                            if (peer.isEmpty()) {
                                session.clients.values.toList()
                            } else {
                                session.clients[peer]?.let { listOf(it) } ?: emptyList()
                            }
                        }

                        is ClientSession -> {
                            if (!session.connecting && session.connection != null) {
                                listOf(session.connection!!)
                            } else {
                                emptyList()
                            }
                        }

                        null -> emptyList()
                    }
                }
                if (targets.isEmpty()) {
                    log("lan_outbound_unrouted plugin=$pluginId peer=${outbound.peerId ?: "*"}")
                } else {
                    targets.forEach { target -> add(target to payload) }
                }
            }
        }
        if (sends.isNotEmpty()) {
            scope.launch {
                sends.forEach { (connection, payload) ->
                    runCatching { connection.sendText(payload) }
                        .onFailure { error ->
                            log("lan_outbound_failed plugin=$pluginId error=${error.message}")
                        }
                }
            }
        }
        if (response.refreshSourceIds.isNotEmpty()) {
            runCatching { refreshPublisher(pluginId, response.refreshSourceIds) }
                .onFailure { error ->
                    log("lan_refresh_publish_failed plugin=$pluginId error=${error.message}")
                }
        }
    }

    private fun startForegroundIfNeeded(): Result<Unit> {
        val alreadyStarted = synchronized(lock) { foregroundStarted }
        if (alreadyStarted) return Result.success(Unit)
        val result = runCatching { foregroundController.start() }
            .getOrElse { error -> return Result.failure(error) }
        if (result.isSuccess) {
            synchronized(lock) { foregroundStarted = true }
        }
        return result
    }

    private fun stopForegroundIfIdle() {
        val shouldStop = synchronized(lock) {
            val hasActive = sessions.values.any { session ->
                when (session) {
                    is HostSession -> true
                    is ClientSession -> session.connection != null && !session.connecting
                }
            }
            if (!hasActive && foregroundStarted) {
                foregroundStarted = false
                true
            } else {
                false
            }
        }
        if (shouldStop) {
            runCatching { foregroundController.stop() }
                .onFailure { error -> log("lan_foreground_stop_failed error=${error.message}") }
        }
    }

    private fun lanEvent(
        eventType: String,
        role: String,
        peerId: String,
        payloadJson: String = "",
    ): PluginLanEventRequest = PluginLanEventRequest(
        eventType = eventType,
        role = role,
        peerId = peerId,
        payloadJson = payloadJson,
        timestampMillis = clock(),
    )

    private companion object {
        const val MAX_HOST_LENGTH = 255
        const val EVENT_QUEUE_CAPACITY = 64
        const val HEADER_PLAYER_TOKEN = "x-lifehub-player-token"
        val PLAYER_TOKEN_REGEX = Regex("^[A-Za-z0-9_.-]{1,64}$")
    }
}
