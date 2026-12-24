package com.lifehub.app.host.lan

import java.net.Inet4Address
import java.net.NetworkInterface

/** 一个可选的局域网 IPv4 地址及其所在网卡名称。 */
internal data class LanNetworkCandidate(
    val interfaceName: String,
    val ipv4: String,
)

/**
 * 热点 / 局域网 IPv4 地址探测。
 *
 * 手机开热点时 WifiManager.connectionInfo 往往返回 0.0.0.0，因此直接遍历
 * [NetworkInterface]，过滤蜂窝、VPN 与虚拟网卡，只保留 RFC1918 私网 IPv4，
 * 并按 Android 热点常见网卡名与网段优先排序。
 */
internal object LanNetworkAddressResolver {

    private val BLOCKED_INTERFACE_PREFIXES = listOf(
        "lo",
        "rmnet",
        "ccmni",
        "tun",
        "tap",
        "ppp",
        "dummy",
        "v4-",
        "sit",
        "ip6tnl",
        "ifb",
    )

    /** 读取当前设备的候选局域网地址，最佳地址排在第一位。 */
    fun privateIpv4Addresses(): List<String> = selectLanIpv4Addresses(collectCandidates())

    internal fun collectCandidates(): List<LanNetworkCandidate> {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
            ?: return emptyList()
        val result = mutableListOf<LanNetworkCandidate>()
        while (interfaces.hasMoreElements()) {
            val networkInterface = runCatching { interfaces.nextElement() }.getOrNull() ?: continue
            val name = networkInterface.name.orEmpty()
            val usable = runCatching {
                networkInterface.isUp &&
                    !networkInterface.isLoopback &&
                    !networkInterface.isVirtual
            }.getOrDefault(false)
            if (!usable || isBlockedInterfaceName(name)) continue
            val addresses = runCatching { networkInterface.inetAddresses }.getOrNull() ?: continue
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address !is Inet4Address) continue
                val ipv4 = address.hostAddress ?: continue
                if (!isPrivateIpv4(ipv4)) continue
                result += LanNetworkCandidate(name, ipv4)
            }
        }
        return result
    }

    /** 纯函数：过滤非法候选并按热点优先顺序返回去重后的私网 IPv4。 */
    internal fun selectLanIpv4Addresses(candidates: List<LanNetworkCandidate>): List<String> =
        candidates.asSequence()
            .filter { !isBlockedInterfaceName(it.interfaceName) }
            .filter { isPrivateIpv4(it.ipv4) }
            .sortedWith(
                compareBy<LanNetworkCandidate> { priority(it) }
                    .thenBy { it.interfaceName }
                    .thenBy { it.ipv4 },
            )
            .map { it.ipv4 }
            .distinct()
            .toList()

    internal fun isBlockedInterfaceName(name: String): Boolean {
        val lower = name.trim().lowercase()
        if (lower.isEmpty()) return false
        return BLOCKED_INTERFACE_PREFIXES.any { lower.startsWith(it) }
    }

    internal fun isPrivateIpv4(raw: String): Boolean {
        val octets = parseIpv4(raw) ?: return false
        val first = octets[0]
        val second = octets[1]
        return first == 10 ||
            (first == 192 && second == 168) ||
            (first == 172 && second in 16..31)
    }

    /** 严格解析点分十进制 IPv4；不触发 DNS 查询。 */
    internal fun parseIpv4(raw: String): IntArray? {
        val parts = raw.trim().split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (index in parts.indices) {
            val part = parts[index]
            if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[index] = value
        }
        return octets
    }

    private fun priority(candidate: LanNetworkCandidate): Int {
        val name = candidate.interfaceName.lowercase()
        return when {
            name.startsWith("ap") -> 0
            name.startsWith("swlan") -> 1
            name.startsWith("wlan") -> 2
            candidate.ipv4.startsWith("192.168.43.") -> 3
            candidate.ipv4.startsWith("192.168.") -> 4
            else -> 5
        }
    }
}
