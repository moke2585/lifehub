package com.lifehub.app.host.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 插件私有用户媒体仓库（按 pluginId 严格隔离）。
 *
 * 用于保存用户通过系统文件选择器主动导入的音频等本地素材，供 WebStage 通过
 * `https://plugin.lifehub.local/_user/<fileName>` 安全离线读取，以及原生后台音频服务播放。
 */
object PluginUserMediaStore {

    private const val ROOT_DIR = "plugin_user_media"
    private const val INDEX_FILE = "index.json"
    private const val MAX_FILE_BYTES = 40L * 1024L * 1024L
    private const val MAX_ITEMS_PER_PLUGIN = 64

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    @Serializable
    data class MediaItem(
        val id: String,
        val name: String,
        val fileName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val addedAt: Long,
    )

    private val lock = Any()

    fun list(context: Context, pluginId: String): List<MediaItem> = synchronized(lock) {
        val dir = pluginDir(context, pluginId)
        val items = readIndexLocked(dir).filter { File(dir, it.fileName).isFile }
        items
    }

    fun listJson(context: Context, pluginId: String): String =
        runCatching { json.encodeToString(list(context, pluginId)) }.getOrDefault("[]")

    fun resolveFile(context: Context, pluginId: String, fileName: String): File? {
        if (!isSafeFileName(fileName)) return null
        val dir = pluginDir(context, pluginId)
        val file = File(dir, fileName)
        return if (file.isFile && file.parentFile?.canonicalPath == dir.canonicalPath) file else null
    }

    fun resolveById(context: Context, pluginId: String, id: String): File? = synchronized(lock) {
        val dir = pluginDir(context, pluginId)
        val item = readIndexLocked(dir).firstOrNull { it.id == id } ?: return null
        resolveFile(context, pluginId, item.fileName)
    }

    fun importFromUri(context: Context, pluginId: String, uri: Uri): Result<MediaItem> = runCatching {
        val dir = pluginDir(context, pluginId)
        synchronized(lock) {
            val count = readIndexLocked(dir).count { File(dir, it.fileName).isFile }
            if (count >= MAX_ITEMS_PER_PLUGIN) {
                error("最多可导入 $MAX_ITEMS_PER_PLUGIN 个本地媒体文件，请先清理不常用的素材")
            }
        }

        val resolver = context.contentResolver
        val mimeType = resolver.getType(uri).orEmpty().ifBlank { "application/octet-stream" }
        val isImage = mimeType.startsWith("image/", ignoreCase = true)
        val defaultName = if (isImage) "自定义图片" else "自定义音频"
        val rawName = queryDisplayName(context, uri).ifBlank { defaultName }
        val ext = guessExtension(rawName, mimeType)
        val cleanName = rawName.substringBeforeLast('.').trim().ifBlank { defaultName }.take(36)
        val id = UUID.randomUUID().toString().replace("-", "").take(12)
        val fileName = "$id.$ext"
        val tempFile = File(dir, ".$id.tmp")
        val target = File(dir, fileName)

        // 流拷贝在锁外完成，避免大文件复制阻塞 JSBridge 的 list/delete 调用；异常时自动清理半截文件。
        var copied = 0L
        var committed = false
        try {
            resolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        copied += read
                        if (copied > MAX_FILE_BYTES) {
                            error("文件过大（最大支持 40MB）")
                        }
                        output.write(buf, 0, read)
                    }
                }
            } ?: error("无法读取所选本地文件")

            if (copied <= 0L) {
                error("所选文件为空")
            }

            synchronized(lock) {
                val existing = readIndexLocked(dir).filter { File(dir, it.fileName).isFile }.toMutableList()
                if (existing.size >= MAX_ITEMS_PER_PLUGIN) {
                    error("最多可导入 $MAX_ITEMS_PER_PLUGIN 个本地媒体文件，请先清理不常用的素材")
                }
                if (!tempFile.renameTo(target)) {
                    tempFile.copyTo(target, overwrite = true)
                    tempFile.delete()
                }
                val item = MediaItem(
                    id = id,
                    name = cleanName,
                    fileName = fileName,
                    mimeType = mimeType,
                    sizeBytes = copied,
                    addedAt = System.currentTimeMillis(),
                )
                existing.add(0, item)
                writeIndexLocked(dir, existing)
                committed = true
                item
            }
        } finally {
            if (!committed) {
                runCatching { tempFile.delete() }
                runCatching { if (target.isFile) target.delete() }
            }
        }
    }

    fun clearPlugin(context: Context, pluginId: String) = synchronized(lock) {
        val dir = pluginDir(context, pluginId)
        runCatching { dir.deleteRecursively() }
    }

    fun delete(context: Context, pluginId: String, id: String): Boolean = synchronized(lock) {
        val dir = pluginDir(context, pluginId)
        val existing = readIndexLocked(dir).toMutableList()
        val idx = existing.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val removed = existing.removeAt(idx)
        runCatching { File(dir, removed.fileName).delete() }
        writeIndexLocked(dir, existing)
        true
    }

    fun rename(context: Context, pluginId: String, id: String, newName: String): Boolean = synchronized(lock) {
        val clean = newName.trim().take(36)
        if (clean.isBlank()) return false
        val dir = pluginDir(context, pluginId)
        val existing = readIndexLocked(dir).toMutableList()
        val idx = existing.indexOfFirst { it.id == id }
        if (idx < 0) return false
        existing[idx] = existing[idx].copy(name = clean)
        writeIndexLocked(dir, existing)
        true
    }

    private fun pluginDir(context: Context, pluginId: String): File {
        val safePlugin = pluginId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "default" }
        return File(File(context.filesDir, ROOT_DIR), safePlugin).apply { mkdirs() }
    }

    private fun readIndexLocked(dir: File): List<MediaItem> {
        val file = File(dir, INDEX_FILE)
        if (!file.isFile) return emptyList()
        return runCatching { json.decodeFromString<List<MediaItem>>(file.readText()) }.getOrDefault(emptyList())
    }

    private fun writeIndexLocked(dir: File, items: List<MediaItem>) {
        runCatching {
            val tmp = File(dir, "$INDEX_FILE.tmp")
            val target = File(dir, INDEX_FILE)
            tmp.writeText(json.encodeToString(items))
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("")
    }

    private fun guessExtension(displayName: String, mimeType: String): String {
        val fromName = displayName.substringAfterLast('.', "").lowercase()
        val allowed = setOf(
            "mp3", "wav", "ogg", "m4a", "aac", "flac", "opus",
            "png", "jpg", "jpeg", "webp", "gif", "heic", "avif",
        )
        if (fromName in allowed) return fromName
        return when {
            mimeType.contains("png", ignoreCase = true) -> "png"
            mimeType.contains("webp", ignoreCase = true) -> "webp"
            mimeType.contains("jpeg", ignoreCase = true) || mimeType.contains("jpg", ignoreCase = true) -> "jpg"
            mimeType.contains("gif", ignoreCase = true) -> "gif"
            mimeType.contains("heic", ignoreCase = true) || mimeType.contains("heif", ignoreCase = true) -> "heic"
            mimeType.contains("avif", ignoreCase = true) -> "avif"
            mimeType.contains("wav", ignoreCase = true) -> "wav"
            mimeType.contains("ogg", ignoreCase = true) -> "ogg"
            mimeType.contains("mp4", ignoreCase = true) || mimeType.contains("m4a", ignoreCase = true) -> "m4a"
            mimeType.contains("aac", ignoreCase = true) -> "aac"
            mimeType.contains("flac", ignoreCase = true) -> "flac"
            mimeType.startsWith("image/", ignoreCase = true) -> "jpg"
            else -> "mp3"
        }
    }

    private fun isSafeFileName(name: String): Boolean =
        name.isNotBlank() &&
            !name.contains('/') &&
            !name.contains('\\') &&
            !name.contains("..") &&
            name != INDEX_FILE
}
