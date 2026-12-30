package com.lifehub.app.render

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.lifehub.app.BuildConfig
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 仅在 `BuildConfig.DEBUG` 下生效的 WebStage 真机秒级热重载控制器。
 *
 * 安全红线：
 * 1. Release 构建下所有接口固定为禁用状态，绝不发起任何外部请求；
 * 2. 仅允许回环地址 `http://127.0.0.1:<port>` 或 `http://localhost:<port>`（经 `adb reverse` 隧道转发），
 *    拒绝一切局域网/公网地址，守住离线沙箱底线；
 * 3. 拉取失败时自动无感回退到 APK 内置资产，不影响正常开发与使用。
 */
data class DebugWebStageReloadConfig(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    /** 目标 pluginId；为空或 "*" 表示对当前所有插件生效。 */
    val pluginId: String = "*",
) {
    fun matches(targetPluginId: String): Boolean {
        if (!BuildConfig.DEBUG || !enabled || baseUrl.isBlank()) return false
        return pluginId.isBlank() || pluginId == "*" || pluginId == targetPluginId
    }
}

object DebugWebStageHotReload {
    private const val TAG = "LifeHubWebHotReload"
    const val ACTION_DEBUG_RELOAD = "com.lifehub.app.DEBUG_WEBSTAGE_RELOAD"

    private val _config = MutableStateFlow(DebugWebStageReloadConfig())
    val config: StateFlow<DebugWebStageReloadConfig> = _config.asStateFlow()

    private val _reloadNonce = MutableStateFlow(0)
    val reloadNonce: StateFlow<Int> = _reloadNonce.asStateFlow()

    /** 仅允许回环地址 http://127.0.0.1:<port> 或 http://localhost:<port>。 */
    internal fun sanitizeLoopbackBaseUrl(raw: String?): String? {
        if (!BuildConfig.DEBUG || raw.isNullOrBlank()) return null
        return runCatching {
            val uri = URI(raw.trim().trimEnd('/'))
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val port = uri.port
            if (scheme != "http") return null
            if (host != "127.0.0.1" && host != "localhost") return null
            if (port !in 1024..65535) return null
            "http://$host:$port"
        }.getOrNull()
    }

    fun enable(rawBaseUrl: String, pluginId: String = "*"): Boolean {
        if (!BuildConfig.DEBUG) return false
        val safeUrl = sanitizeLoopbackBaseUrl(rawBaseUrl) ?: run {
            Log.w(TAG, "拒绝非回环热重载地址：$rawBaseUrl")
            return false
        }
        val cleanPlugin = pluginId.trim().ifBlank { "*" }
        _config.value = DebugWebStageReloadConfig(
            enabled = true,
            baseUrl = safeUrl,
            pluginId = cleanPlugin,
        )
        _reloadNonce.value += 1
        Log.i(TAG, "已开启真机 WebStage 热重载：url=$safeUrl, pluginId=$cleanPlugin")
        return true
    }

    fun triggerReload() {
        if (!BuildConfig.DEBUG || !_config.value.enabled) return
        _reloadNonce.value += 1
        Log.i(TAG, "触发 WebStage 热重载 #${_reloadNonce.value}")
    }

    fun disable() {
        if (!_config.value.enabled) return
        _config.value = DebugWebStageReloadConfig()
        _reloadNonce.value += 1
        Log.i(TAG, "已关闭真机 WebStage 热重载，恢复离线沙箱资产")
    }

    /**
     * 当热重载开启且命中当前插件时，从本机开发服务器同步拉取最新静态资产字节。
     * 返回 null 表示未启用或拉取失败，调用方应无感回退到 APK 内置资产。
     */
    fun fetchAssetBytesIfEnabled(pluginId: String, relPath: String): ByteArray? {
        if (!BuildConfig.DEBUG) return null
        val cfg = _config.value
        if (!cfg.matches(pluginId)) return null
        val cleanPath = relPath.trimStart('/')
        if (cleanPath.isBlank() || cleanPath.contains("..")) return null
        return runCatching {
            val conn = (URL("${cfg.baseUrl}/$cleanPath").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 800
                readTimeout = 2000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
            }
            try {
                if (conn.responseCode != 200) return@runCatching null
                conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var n: Int
                    var total = 0
                    while (input.read(buf).also { n = it } >= 0) {
                        total += n
                        if (total > 8 * 1024 * 1024) return@runCatching null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            } finally {
                conn.disconnect()
            }
        }.onFailure { err ->
            Log.w(TAG, "热重载拉取 $cleanPath 失败，回退内置资产：${err.message}")
        }.getOrNull()
    }
}

/**
 * 仅在 `app/src/debug/AndroidManifest.xml` 中注册的 ADB 广播控制器。
 *
 * 示例：
 * - 开启：`adb shell am broadcast -a com.lifehub.app.DEBUG_WEBSTAGE_RELOAD -n com.lifehub.app.debug/com.lifehub.app.render.DebugWebStageReloadReceiver --es url "http://127.0.0.1:18421" --es pluginId "com.lifehub.plugin.playfun"`
 * - 刷新：`adb shell am broadcast -a com.lifehub.app.DEBUG_WEBSTAGE_RELOAD -n com.lifehub.app.debug/com.lifehub.app.render.DebugWebStageReloadReceiver --ez trigger true`
 * - 关闭：`adb shell am broadcast -a com.lifehub.app.DEBUG_WEBSTAGE_RELOAD -n com.lifehub.app.debug/com.lifehub.app.render.DebugWebStageReloadReceiver --ez disable true`
 */
class DebugWebStageReloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (!BuildConfig.DEBUG || intent?.action != DebugWebStageHotReload.ACTION_DEBUG_RELOAD) return
        when {
            intent.getBooleanExtra("disable", false) -> DebugWebStageHotReload.disable()
            intent.getBooleanExtra("trigger", false) -> DebugWebStageHotReload.triggerReload()
            else -> {
                val url = intent.getStringExtra("url") ?: return
                val pluginId = intent.getStringExtra("pluginId") ?: "*"
                DebugWebStageHotReload.enable(url, pluginId)
            }
        }
    }
}
