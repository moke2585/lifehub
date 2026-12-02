package com.lifehub.app.host

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.content.FileProvider
import androidx.core.os.BundleCompat
import com.lifehub.pluginapi.HostCameraCaptureRequest
import com.lifehub.pluginapi.PluginHostProtocol
import java.io.File
import kotlinx.serialization.decodeFromString

/**
 * 无界面的拍摄中转 Activity：调起系统相机，把结果通过插件的 PendingIntent 回传。
 *
 * 使用系统相机 Intent，宿主不申请 CAMERA 权限；图片保存在宿主 cache，
 * 通过 FileProvider 临时授予插件只读访问。
 */
class HostCameraActivity : ComponentActivity() {

    private var pendingIntent: PendingIntent? = null
    private var outputFile: File? = null
    private var outputUri: Uri? = null
    private var delivered = false

    private val captureLauncher = registerForActivityResult(
        CaptureWithWritePermission(),
    ) { success ->
        val file = outputFile
        deliver(success && file != null && file.length() > 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingIntent = intent.extras?.let { extras ->
            BundleCompat.getParcelable(
                extras,
                PluginHostProtocol.KEY_PENDING_INTENT,
                PendingIntent::class.java,
            )
        }
        if (pendingIntent == null) {
            finish()
            return
        }
        if (savedInstanceState != null) {
            // 相机打开期间发生配置变化：恢复已有输出文件，不重复调起相机。
            outputFile = savedInstanceState.getString(KEY_OUTPUT_FILE)?.let(::File)
            outputUri = savedInstanceState.getString(KEY_OUTPUT_URI)?.let(Uri::parse)
            return
        }

        val request = intent.getStringExtra(PluginHostProtocol.KEY_JSON)?.let { payload ->
            runCatching {
                PluginHostProtocol.json.decodeFromString<HostCameraCaptureRequest>(payload)
            }.getOrNull()
        }
        val dir = File(cacheDir, CAMERA_DIR).apply { mkdirs() }
        prune(dir)
        val name = request?.fileName
            ?.takeIf { it.isNotBlank() }
            ?.let { sanitizeFileName(it) }
            ?: "capture.jpg"
        val file = File(dir, "${System.currentTimeMillis()}-$name")
        outputFile = file
        val uri = runCatching {
            FileProvider.getUriForFile(this, "$packageName.hostfiles", file)
        }.getOrElse { error ->
            deliver(false, "无法创建拍摄文件：${error.message ?: "未知错误"}")
            return
        }
        outputUri = uri
        try {
            captureLauncher.launch(uri)
        } catch (error: Exception) {
            deliver(false, "无法启动相机应用：${error.message ?: "未知错误"}")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_OUTPUT_FILE, outputFile?.absolutePath)
        outState.putString(KEY_OUTPUT_URI, outputUri?.toString())
    }

    private fun deliver(success: Boolean, error: String? = null) {
        if (delivered) return
        delivered = true
        val pending = pendingIntent
        if (pending == null) {
            finish()
            return
        }
        val uri = outputUri
        val resultCode = if (success) Activity.RESULT_OK else Activity.RESULT_CANCELED
        val result = Intent().apply {
            putExtra(PluginHostProtocol.EXTRA_RESULT_CODE, resultCode)
            if (success && uri != null) {
                data = uri
                putExtra(PluginHostProtocol.EXTRA_IMAGE_URI, uri.toString())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (error != null) putExtra(PluginHostProtocol.EXTRA_ERROR, error)
        }
        runCatching { pending.send(this, resultCode, result) }
            .recoverCatching { pending.send(resultCode) }
        if (!success) outputFile?.delete()
        finish()
    }

    private fun prune(dir: File) {
        val cutoff = System.currentTimeMillis() - MAX_AGE_MILLIS
        dir.listFiles()?.forEach { file ->
            if (file.lastModified() < cutoff) file.delete()
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.', '_')
            .take(PluginHostProtocol.MAX_FILE_NAME_LENGTH)
        if (cleaned.isEmpty()) return "capture.jpg"
        return if (cleaned.endsWith(".jpg", ignoreCase = true) ||
            cleaned.endsWith(".jpeg", ignoreCase = true)
        ) {
            cleaned
        } else {
            "$cleaned.jpg"
        }
    }

    /** 系统相机需要显式授予输出 URI 的写权限，TakePicture 默认不带 grant flag。 */
    private class CaptureWithWritePermission : ActivityResultContract<Uri, Boolean>() {
        override fun createIntent(context: Context, input: Uri): Intent =
            Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, input)
                .addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )

        override fun parseResult(resultCode: Int, intent: Intent?): Boolean =
            resultCode == Activity.RESULT_OK
    }

    companion object {
        private const val CAMERA_DIR = "camera"
        private const val MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000
        private const val KEY_OUTPUT_FILE = "outputFile"
        private const val KEY_OUTPUT_URI = "outputUri"

        fun launch(context: Context, pendingIntent: PendingIntent, requestJson: String?) {
            val intent = Intent(context, HostCameraActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(PluginHostProtocol.KEY_PENDING_INTENT, pendingIntent)
            if (requestJson != null) {
                intent.putExtra(PluginHostProtocol.KEY_JSON, requestJson)
            }
            context.startActivity(intent)
        }
    }
}
