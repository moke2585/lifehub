package com.lifehub.app.plugin.apk

/**
 * 已安装 APK 插件的签名信任判定。
 *
 * 只信任三类签名者：与宿主相同的签名、官方签名集合、`PluginSignerStore` 中已为该插件
 * 固定的指纹。其余第三方 APK 不视为可信插件，不会被标记为 `APK_PLUGIN_SIGNED`，
 * 也不会被宿主的设备服务 provider 接受。
 */
internal object ApkSignerTrust {

    fun isTrusted(
        pluginId: String,
        signerFingerprint: String,
        hostFingerprint: String?,
        officialFingerprints: Set<String>,
        pinnedFingerprint: String?,
    ): Boolean {
        if (pluginId.isBlank() || signerFingerprint.isBlank()) return false
        if (signerFingerprint in officialFingerprints) return true
        // 第一方插件与宿主使用同一套签名（release 与 debug 各自一致）。
        if (hostFingerprint != null && signerFingerprint == hostFingerprint) return true
        // 市场或 ZIP 导入的第三方插件必须已固定指纹，升级时签名者不能变。
        return pinnedFingerprint != null && pinnedFingerprint == signerFingerprint
    }
}
