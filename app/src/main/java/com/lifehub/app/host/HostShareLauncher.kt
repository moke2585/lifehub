package com.lifehub.app.host

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.net.toUri
import com.lifehub.pluginapi.HostShareFileRequest
import com.lifehub.pluginapi.HostShareFileResult
import com.lifehub.pluginapi.PluginHostProtocol
import java.io.File
import java.io.IOException
import kotlinx.serialization.decodeFromString

/**
 * 宿主代插件调起系统分享面板。
 *
 * 插件进程没有可见 Activity，Android 10+ 的后台启动限制会拦截它的 `startActivity`；
 * 宿主把插件只读 URI 指向的文件复制到自己的 cache，再用宿主 FileProvider 启动分享。
 */
internal object HostShareLauncher {

    private const val SHARE_DIR = "share"
    private const val DEFAULT_FILE_NAME = "share.bin"
    private const val MAX_DISPLAY_NAME_LENGTH = 96
    private val ILLEGAL_NAME_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val MIME_TYPE_PATTERN = Regex("^[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+$")

    fun share(context: Context, callerPackage: String, payload: String?): HostShareFileResult {
        val request = runCatching {
            PluginHostProtocol.json.decodeFromString<HostShareFileRequest>(payload ?: "")
        }.getOrNull() ?: throw HostApiException("分享请求格式不正确")

        val uri = request.uri.trim().toUri()
        if (uri.scheme != "content") throw HostApiException("分享文件 URI 不合法")
        // 只代分享调用方插件自己的文件，避免宿主被当作任意 provider 的代理。
        if (callerPackage.isBlank() || uri.authority != "$callerPackage.fileprovider") {
            throw HostApiException("只能分享插件自身的文件")
        }
        val appContext = context.applicationContext
        val fileName = safeFileName(request.fileName ?: uri.lastPathSegment.orEmpty())
        val target = File(File(appContext.cacheDir, SHARE_DIR).apply { mkdirs() }, fileName)
        copyWithLimit(appContext, uri, target)
        val sharedUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.hostfiles",
            target,
        )
        val title = request.title.trim().take(PluginHostProtocol.MAX_TITLE_LENGTH)
            .ifBlank { "分享文件" }
        val chooser = buildChooserIntent(
            sharedUri = sharedUri,
            mimeType = safeMimeType(request.mimeType),
            title = title,
            text = request.text,
            fileName = fileName,
        )
        try {
            appContext.startActivity(chooser)
        } catch (error: Exception) {
            throw HostApiException("无法打开系统分享面板：${error.message ?: "未知错误"}")
        }
        return HostShareFileResult(shared = true)
    }

    internal fun buildChooserIntent(
        sharedUri: Uri,
        mimeType: String,
        title: String,
        text: String,
        fileName: String,
    ): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, sharedUri)
            if (text.isNotBlank()) putExtra(Intent.EXTRA_TEXT, text)
            clipData = ClipData.newRawUri(fileName, sharedUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** 保留中文等可显示字符，只替换路径分隔符与非法字符。 */
    internal fun safeFileName(raw: String): String {
        val cleaned = raw.trim()
            .replace(ILLEGAL_NAME_CHARS, "_")
            .trimStart('.')
            .take(MAX_DISPLAY_NAME_LENGTH)
        return cleaned.ifBlank { DEFAULT_FILE_NAME }
    }

    internal fun safeMimeType(raw: String): String {
        val mime = raw.trim()
        return if (MIME_TYPE_PATTERN.matches(mime)) mime else "application/octet-stream"
    }

    private fun copyWithLimit(context: Context, uri: Uri, target: File) {
        val input = try {
            context.contentResolver.openInputStream(uri)
        } catch (error: Exception) {
            throw HostApiException("无法读取分享文件：${error.message ?: "未知错误"}")
        } ?: throw HostApiException("无法读取分享文件")
        val limit = PluginHostProtocol.MAX_SHARE_FILE_BYTES.toLong()
        try {
            input.use { source ->
                target.outputStream().use { sink ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > limit) {
                            throw HostApiException("分享文件超过 ${PluginHostProtocol.MAX_SHARE_FILE_BYTES} 字节上限")
                        }
                        sink.write(buffer, 0, read)
                    }
                }
            }
        } catch (error: HostApiException) {
            target.delete()
            throw error
        } catch (error: IOException) {
            target.delete()
            throw HostApiException("读取分享文件失败：${error.message ?: "未知错误"}")
        }
    }
}
