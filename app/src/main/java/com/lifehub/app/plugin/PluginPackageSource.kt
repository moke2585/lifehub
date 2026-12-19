package com.lifehub.app.plugin

import android.content.res.AssetManager
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginPathRules
import java.io.ByteArrayOutputStream
import java.io.InputStream

enum class PluginPackageTrust {
    /** 包内容随已签名的 APK 一起分发，由 APK v2+ 签名提供完整性与来源保证。 */
    APK_SIGNED,

    /** 外部导入的 `.lhplugin`：导入时已校验包签名并固定签名者。 */
    ZIP_SIGNED,

    /** 已安装的独立插件 APK：由 Android 包管理器和 APK 签名保证完整性。 */
    APK_PLUGIN_SIGNED,

    /** 未经过宿主信任校验的来源；注册表拒绝加载。 */
    UNTRUSTED,
}

/**
 * 插件包内容来源。一个来源可以同时承载多个插件；信任等级按插件返回，
 * 便于内置包与外部 ZIP 组合。
 */
interface PluginPackageSource {
    fun pluginIds(): List<String>

    fun open(pluginId: String, relativePath: String): InputStream?

    /**
     * 有界读取插件包内的二进制静态资产（如美术资源）。
     *
     * 默认实现校验路径安全后通过 [open] 读取，超过 [limit] 或读取失败返回 null。
     * APK 插件来源需要覆写为只读已签名 APK 静态资产，避免启动插件进程。
     */
    fun readAsset(pluginId: String, relativePath: String, limit: Int): ByteArray? {
        if (limit <= 0) return null
        if (!PluginPathRules.isSafeRelativePath(pluginId) ||
            !PluginPathRules.isSafeRelativePath(relativePath)
        ) {
            return null
        }
        return runCatching {
            open(pluginId, relativePath)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                var exceeded = false
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > limit) {
                        exceeded = true
                        break
                    }
                    output.write(buffer, 0, read)
                }
                if (exceeded) null else output.toByteArray()
            }
        }.getOrNull()
    }

    fun trustFor(pluginId: String): PluginPackageTrust

    /**
     * 已知但当前不可用的插件占位（例如已卸载的 APK 插件）。
     * 注册表会把这些条目合并到列表中，显示“未安装”而不是直接消失。
     */
    fun placeholders(): List<PluginDescriptor> = emptyList()

    /**
     * 删除外部包源中的插件文件。内置插件与 APK 插件由系统管理，返回 false。
     */
    fun remove(pluginId: String): Boolean = false
}

class AssetPluginPackageSource(
    private val assets: AssetManager,
) : PluginPackageSource {

    override fun pluginIds(): List<String> =
        assets.list(PLUGIN_ROOT).orEmpty().toList()

    override fun open(pluginId: String, relativePath: String): InputStream? {
        if (!PluginPathRules.isSafeRelativePath(pluginId) ||
            !PluginPathRules.isSafeRelativePath(relativePath)
        ) {
            return null
        }
        return runCatching { assets.open("$PLUGIN_ROOT/$pluginId/$relativePath") }.getOrNull()
    }

    override fun trustFor(pluginId: String): PluginPackageTrust =
        PluginPackageTrust.APK_SIGNED

    private companion object {
        const val PLUGIN_ROOT = "plugins"
    }
}

sealed interface PluginTrustDecision {
    data object Trusted : PluginTrustDecision

    data class Denied(val reason: String) : PluginTrustDecision
}

/**
 * 插件包来源信任策略：内置 APK 与已验签的 `.lhplugin` 可信，未知来源拒绝。
 */
class PluginTrustPolicy(
    private val allowedTrust: Set<PluginPackageTrust> = setOf(
        PluginPackageTrust.APK_SIGNED,
        PluginPackageTrust.ZIP_SIGNED,
        PluginPackageTrust.APK_PLUGIN_SIGNED,
    ),
) {
    fun verify(trust: PluginPackageTrust): PluginTrustDecision =
        if (trust in allowedTrust) {
            PluginTrustDecision.Trusted
        } else {
            PluginTrustDecision.Denied("插件包来源未通过签名信任校验：$trust")
        }
}
