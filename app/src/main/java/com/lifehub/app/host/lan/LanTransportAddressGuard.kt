package com.lifehub.app.host.lan

import java.net.Inet4Address
import java.net.InetAddress

/**
 * 联机地址与端口校验：防止插件借宿主的网络权限访问公网。
 *
 * 客户端只允许连接 RFC1918 私网 IPv4；0.0.0.0、广播/组播、链路本地与公网地址一律拒绝。
 * 回环地址默认也拒绝，仅测试缝显式放行。
 */
internal object LanTransportAddressGuard {

    const val MIN_PORT: Int = 1024
    const val MAX_PORT: Int = 65535

    fun validateServerPort(port: Int): Result<Int> {
        if (port == 0 || port in MIN_PORT..MAX_PORT) return Result.success(port)
        return Result.failure(
            IllegalArgumentException("端口需在 $MIN_PORT 到 $MAX_PORT 之间（0 表示自动分配）"),
        )
    }

    fun validateClientTarget(
        host: String,
        port: Int,
        allowLoopback: Boolean = false,
    ): Result<Inet4Address> {
        if (port !in MIN_PORT..MAX_PORT) {
            return Result.failure(IllegalArgumentException("端口需在 $MIN_PORT 到 $MAX_PORT 之间"))
        }
        val trimmed = host.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("房主地址不能为空"))
        }
        if (trimmed.length > MAX_HOST_LENGTH ||
            trimmed.contains("://") ||
            trimmed.any { it.isWhitespace() || it == '/' || it == '\\' }
        ) {
            return Result.failure(IllegalArgumentException("房主地址格式不正确"))
        }
        val literal = parseIpv4Literal(trimmed)
        val looksNumeric = trimmed.all { it.isDigit() || it == '.' }
        val address = when {
            literal != null -> literal
            looksNumeric -> return Result.failure(
                IllegalArgumentException("房主地址需为合法 IPv4 或局域网主机名"),
            )

            else -> {
                val resolved = runCatching { InetAddress.getAllByName(trimmed).toList() }
                    .getOrElse { error ->
                        return Result.failure(
                            IllegalArgumentException("无法解析房主地址：${error.message ?: "未知错误"}"),
                        )
                    }
                if (resolved.isEmpty()) {
                    return Result.failure(IllegalArgumentException("无法解析房主地址"))
                }
                val ipv4 = resolved.firstOrNull() as? Inet4Address
                    ?: return Result.failure(IllegalArgumentException("仅支持 IPv4 局域网地址"))
                if (resolved.any { it !is Inet4Address || !isAllowedIpv4(it as Inet4Address, allowLoopback) }) {
                    return Result.failure(IllegalArgumentException("只允许连接局域网私网地址"))
                }
                ipv4
            }
        }
        if (!isAllowedIpv4(address, allowLoopback)) {
            return Result.failure(IllegalArgumentException("只允许连接局域网私网地址"))
        }
        return Result.success(address)
    }

    /** 把字符串解析为 IPv4 字面量；非法或非 IPv4 返回 null。 */
    internal fun parseIpv4Literal(raw: String): Inet4Address? {
        val octets = LanNetworkAddressResolver.parseIpv4(raw) ?: return null
        val bytes = byteArrayOf(
            octets[0].toByte(),
            octets[1].toByte(),
            octets[2].toByte(),
            octets[3].toByte(),
        )
        return InetAddress.getByAddress(bytes) as? Inet4Address
    }

    internal fun isAllowedIpv4(
        address: Inet4Address,
        allowLoopback: Boolean = false,
    ): Boolean {
        if (address.isAnyLocalAddress || address.isMulticastAddress || address.isLinkLocalAddress) {
            return false
        }
        if (address.isLoopbackAddress) return allowLoopback
        return isPrivateIpv4(address)
    }

    internal fun isPrivateIpv4(address: Inet4Address): Boolean {
        val bytes = address.address
        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        return first == 10 ||
            (first == 192 && second == 168) ||
            (first == 172 && second in 16..31)
    }

    private const val MAX_HOST_LENGTH = 255
}
