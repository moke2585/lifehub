package com.lifehub.pluginapi

import kotlinx.serialization.Serializable

/** 局域网联机角色。 */
object PluginLanRoles {
    const val HOST: String = "host"
    const val CLIENT: String = "client"
}

/** 宿主投递给插件的联机事件类型。 */
object PluginLanEventTypes {
    const val PEER_CONNECTED: String = "PEER_CONNECTED"
    const val PEER_MESSAGE: String = "PEER_MESSAGE"
    const val PEER_DISCONNECTED: String = "PEER_DISCONNECTED"
    const val SERVER_STOPPED: String = "SERVER_STOPPED"
    const val CLIENT_CONNECTED: String = "CLIENT_CONNECTED"
    const val CLIENT_DISCONNECTED: String = "CLIENT_DISCONNECTED"
}

/** 客户端视角下房主的固定 peerId。 */
object PluginLanPeerIds {
    const val HOST: String = "host"
}

/** 房主启动局域网 WebSocket 服务；port 为 0 时由系统分配空闲端口。 */
@Serializable
data class HostLanStartRequest(
    val port: Int = 0,
    val roomName: String = "",
)

/** 客户端加入局域网房间；playerToken 用于插件自行实现断线重连与快照补发。 */
@Serializable
data class HostLanJoinRequest(
    val host: String,
    val port: Int,
    val playerToken: String? = null,
)

/**
 * 统一发送请求：
 * - 房主向指定 peerId 推送视图 JSON；peerId 为空时广播给所有在线客户端。
 * - 客户端向房主发送动作 JSON，peerId 被忽略。
 */
@Serializable
data class HostLanSendRequest(
    val peerId: String? = null,
    val payloadJson: String,
)

@Serializable
data class HostLanSendResult(
    val accepted: Boolean,
)

@Serializable
data class HostLanStatusResult(
    val active: Boolean,
    val role: String,
    val addresses: List<String>,
    val port: Int,
    val connectedPeers: List<String>,
    val lastError: String? = null,
)

/** 宿主投递给插件的事件；payloadJson 对插件与对端保持原样透传。 */
@Serializable
data class PluginLanEventRequest(
    val eventType: String,
    val role: String,
    val peerId: String,
    val payloadJson: String = "",
    val timestampMillis: Long,
)

@Serializable
data class PluginLanOutbound(
    val peerId: String? = null,
    val payloadJson: String,
)

/** 插件处理事件后返回的异步出站消息与页面刷新数据源。 */
@Serializable
data class PluginLanEventResponse(
    val outbound: List<PluginLanOutbound> = emptyList(),
    val refreshSourceIds: List<String> = emptyList(),
)
