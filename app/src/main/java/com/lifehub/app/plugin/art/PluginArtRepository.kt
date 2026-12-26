package com.lifehub.app.plugin.art

import android.util.LruCache
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import com.lifehub.pluginapi.PluginArt
import com.lifehub.pluginapi.PluginArtLimits
import com.lifehub.pluginapi.PluginPathRules
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Compose 侧的美术资源仓库；默认 null，此时所有插件图标/背景回退到内置美术。
 *
 * 由 LifeHubApplication 创建并在 Activity 根部通过 CompositionLocalProvider 提供。
 */
val LocalPluginArtRepository = staticCompositionLocalOf<PluginArtRepository?> { null }

/**
 * 插件美术资源加载与缓存。
 *
 * - 缓存键包含 pluginId、版本、资产路径与用途（图标/背景），升级或换图自动失效；
 * - 按解码后像素字节数做 16 MiB LRU，避免大图常驻内存；
 * - 相同键的并发加载合并为一次读取与解码；
 * - 资产缺失、超限、解码失败一律返回 null，绝不抛给 UI。
 */
class PluginArtRepository(
    private val readAsset: (pluginId: String, path: String, limit: Int) -> ByteArray?,
    private val decoder: PluginArtDecoding = PluginArtDecoder(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    maxCacheBytes: Int = DEFAULT_MAX_CACHE_BYTES,
    private val log: (String) -> Unit = {},
) {

    private data class ArtKey(
        val pluginId: String,
        val version: String,
        val path: String,
        val kind: PluginArtLimits.Kind,
    )

    private val cache = object : LruCache<ArtKey, ImageBitmap>(maxCacheBytes.coerceAtLeast(1)) {
        override fun sizeOf(key: ArtKey, value: ImageBitmap): Int =
            estimateBytes(value)
    }

    private val inFlight = ConcurrentHashMap<ArtKey, CompletableDeferred<ImageBitmap?>>()

    suspend fun loadIcon(
        pluginId: String,
        version: String,
        art: PluginArt?,
    ): ImageBitmap? {
        val path = art?.iconAsset?.takeIf { it.isNotBlank() } ?: return null
        return load(ArtKey(pluginId, version, path, PluginArtLimits.Kind.ICON))
    }

    /**
     * 加载顶部背景图；当前模式缺失或加载失败时尝试另一模式，两者都不可用返回 null。
     */
    suspend fun loadHeader(
        pluginId: String,
        version: String,
        art: PluginArt?,
        dark: Boolean,
    ): ImageBitmap? {
        if (art == null) return null
        val primary = if (dark) art.headerBgDark else art.headerBgLight
        val secondary = if (dark) art.headerBgLight else art.headerBgDark
        val primaryPath = primary?.takeIf { it.isNotBlank() }
        if (primaryPath != null) {
            load(ArtKey(pluginId, version, primaryPath, PluginArtLimits.Kind.HEADER))
                ?.let { return it }
        }
        val secondaryPath = secondary?.takeIf { it.isNotBlank() }
        if (secondaryPath != null && secondaryPath != primaryPath) {
            return load(ArtKey(pluginId, version, secondaryPath, PluginArtLimits.Kind.HEADER))
        }
        return null
    }

    /**
     * 加载 motionBoard 元素图片（PNG/WebP，复用图标解码上限与安全路径校验）。
     *
     * 加载中、路径非法、缺失或解码失败时返回 null，由渲染器静默回退文字/Emoji。
     */
    suspend fun loadMotionAsset(
        pluginId: String,
        version: String,
        path: String?,
    ): ImageBitmap? {
        val assetPath = path?.takeIf { it.isNotBlank() } ?: return null
        if (!PluginPathRules.isSafeAssetPath(assetPath) ||
            !PluginArtLimits.hasAllowedExtension(assetPath)
        ) {
            return null
        }
        return load(ArtKey(pluginId, version, assetPath, PluginArtLimits.Kind.ICON))
    }

    /**
     * 加载 motionBoard 舞台底图（PNG/WebP，允许最大 1440×1440）。
     * 加载中、路径非法、缺失或解码失败时返回 null，由舞台自动回退默认空网格。
     */
    suspend fun loadMotionBackground(
        pluginId: String,
        version: String,
        path: String?,
    ): ImageBitmap? {
        val assetPath = path?.takeIf { it.isNotBlank() } ?: return null
        if (!PluginPathRules.isSafeAssetPath(assetPath) ||
            !PluginArtLimits.hasAllowedExtension(assetPath)
        ) {
            return null
        }
        return load(ArtKey(pluginId, version, assetPath, PluginArtLimits.Kind.BOARD))
    }

    /**
     * 为离线沙箱 webStage 读取当前插件包内的受限静态资源（HTML/CSS/JS/图片/SVG/JSON/音频）。
     * 严格校验相对路径安全性并限制单文件最大 4 MiB，绝不允许跨插件或目录穿越访问。
     */
    fun readWebAssetSync(pluginId: String, path: String): ByteArray? {
        if (pluginId.isBlank()) return null
        val clean = path.trimStart('/')
        if (clean.isEmpty() || !PluginPathRules.isSafeAssetPath(clean)) return null
        val ext = clean.substringAfterLast('.', "").lowercase()
        if (ext !in ALLOWED_WEB_ASSET_EXTENSIONS) return null
        return runCatching { readAsset(pluginId, clean, MAX_WEB_ASSET_BYTES) }.getOrNull()
    }

    /** 清理某个插件的全部缓存；插件刷新、升级、卸载或数据清除后调用。 */
    fun invalidate(pluginId: String) {
        cache.snapshot().keys.forEach { key ->
            if (key.pluginId == pluginId) cache.remove(key)
        }
        inFlight.entries.forEach { (key, gate) ->
            if (key.pluginId == pluginId && inFlight.remove(key, gate)) {
                gate.complete(null)
            }
        }
    }

    /** 清空全部缓存（例如 APK 插件列表整体刷新后）。 */
    fun clear() {
        cache.evictAll()
        val pending = inFlight.values.toList()
        inFlight.clear()
        pending.forEach { it.complete(null) }
    }

    /**
     * 按当前已安装插件及版本清理过期缓存：插件已移除或版本变化时丢弃对应条目。
     * 注册表重载后调用，既释放内存又不会让未变化插件的图标在回到前台时重新解码。
     */
    fun prune(installedVersions: Map<String, String>) {
        fun isStale(key: ArtKey): Boolean = installedVersions[key.pluginId] != key.version
        cache.snapshot().keys.forEach { key ->
            if (isStale(key)) cache.remove(key)
        }
        inFlight.entries.forEach { (key, gate) ->
            if (isStale(key) && inFlight.remove(key, gate)) {
                gate.complete(null)
            }
        }
    }

    private suspend fun load(key: ArtKey): ImageBitmap? {
        // 防线：即使 manifest 被绕过校验，也绝不让穿越路径或非图片后缀进入包源。
        if (!PluginPathRules.isSafeAssetPath(key.path) ||
            !PluginArtLimits.hasAllowedExtension(key.path)
        ) {
            return null
        }
        cache.get(key)?.let { return it }

        while (true) {
            inFlight[key]?.let { existing ->
                return existing.await()
            }
            val gate = CompletableDeferred<ImageBitmap?>()
            if (inFlight.putIfAbsent(key, gate) != null) continue

            var result: ImageBitmap? = null
            try {
                // 抢到 gate 后再次检查缓存，避免与刚结束的加载重复读取。
                cache.get(key)?.let { cached ->
                    result = cached
                    gate.complete(cached)
                    return cached
                }
                val decoded = withContext(ioDispatcher) { decodeFromSource(key) }
                result = decoded
                // 加载期间被 invalidate/clear 时 gate 已被移除，此时不写回缓存。
                if (decoded != null && inFlight[key] === gate) {
                    cache.put(key, decoded)
                }
                gate.complete(decoded)
                return decoded
            } catch (error: CancellationException) {
                // 调用方取消时释放等待者，让它们各自重试而不是永久挂起。
                inFlight.remove(key, gate)
                gate.complete(null)
                throw error
            } catch (error: Throwable) {
                gate.complete(null)
                return null
            } finally {
                inFlight.remove(key, gate)
                if (!gate.isCompleted) gate.complete(result)
            }
        }
    }

    private fun decodeFromSource(key: ArtKey): ImageBitmap? {
        val bytes = runCatching {
            readAsset(key.pluginId, key.path, PluginArtLimits.MAX_ASSET_BYTES)
        }.onFailure { error ->
            log(
                "plugin_art_read_failed plugin=${key.pluginId} path=${key.path} " +
                    "error=${error.message}",
            )
        }.getOrNull()
        if (bytes == null) {
            log("plugin_art_missing plugin=${key.pluginId} path=${key.path}")
            return null
        }
        if (bytes.isEmpty() || bytes.size > PluginArtLimits.MAX_ASSET_BYTES) {
            log(
                "plugin_art_size_invalid plugin=${key.pluginId} path=${key.path} " +
                    "bytes=${bytes.size}",
            )
            return null
        }
        val bitmap = runCatching { decoder.decode(bytes, key.kind, key.path) }.getOrNull()
        if (bitmap == null) {
            log("plugin_art_decode_failed plugin=${key.pluginId} path=${key.path}")
            return null
        }
        return bitmap
    }

    private fun estimateBytes(bitmap: ImageBitmap): Int {
        // 解码统一使用 ARGB_8888，每像素 4 字节。
        val bytes = bitmap.width.toLong() * bitmap.height.toLong() * 4L
        return bytes.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }

    companion object {
        /** 美术位图缓存上限：16 MiB（约 5 张 1280×640 背景或 16 张 512×512 图标）。 */
        const val DEFAULT_MAX_CACHE_BYTES: Int = 16 * 1024 * 1024

        /** webStage 单文件读取上限 4 MiB。 */
        const val MAX_WEB_ASSET_BYTES: Int = 4 * 1024 * 1024

        private val ALLOWED_WEB_ASSET_EXTENSIONS: Set<String> = setOf(
            "html", "css", "js", "json", "svg", "png", "webp", "jpg", "jpeg", "woff2", "wav", "ogg", "mp3",
        )
    }
}
