package com.lifehub.app.plugin.apk

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import com.lifehub.pluginapi.PluginActionRequest
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginApkProtocol
import com.lifehub.pluginapi.PluginApkTransfer
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginDataSnapshot
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginIssue
import com.lifehub.pluginapi.PluginIssueCode
import com.lifehub.pluginapi.PluginManifestParser
import com.lifehub.pluginapi.PluginPageDataRequest
import com.lifehub.pluginapi.PluginPathRules
import com.lifehub.pluginapi.PluginSource
import com.lifehub.pluginapi.PluginStatus
import com.lifehub.app.plugin.PluginPackageSource
import com.lifehub.app.plugin.PluginPackageTrust
import java.io.InputStream
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

data class ApkPluginHandle(
    val pluginId: String,
    val packageName: String,
    val authority: String,
    val versionCode: Long,
    val signerFingerprint: String,
    /** 系统首次安装时间，用于识别卸载重装后需要重新迁移数据。 */
    val firstInstallTime: Long,
)

/**
 * 通过自定义 intent + ContentProvider 发现已安装的 APK 插件。
 *
 * 页面仍由宿主渲染；action/data/备份通过 Binder 调用插件 provider，
 * provider 内部使用自己的 SQLite 数据库。
 */
class ApkPluginPackageSource(
    private val context: Context,
    /** 宿主已知但未内置的 APK 插件；未安装时也显示入口，引导去市场。 */
    private val knownPlugins: Map<String, String> = emptyMap(),
    private val log: (String) -> Unit = {},
) : PluginPackageSource {

    private val resolver = context.contentResolver
    private val packageManager = context.packageManager
    private val seenPreferences = context.getSharedPreferences(
        SEEN_PREFERENCES,
        Context.MODE_PRIVATE,
    )

    @Volatile
    private var handles: Map<String, ApkPluginHandle>? = null

    override fun pluginIds(): List<String> = discover().keys.sorted()

    override fun trustFor(pluginId: String): PluginPackageTrust =
        if (discover().containsKey(pluginId)) {
            PluginPackageTrust.APK_PLUGIN_SIGNED
        } else {
            PluginPackageTrust.UNTRUSTED
        }

    override fun placeholders(): List<PluginDescriptor> {
        val installed = discover().keys
        val placeholders = seenPreferences.all.mapNotNull { (key, value) ->
            if (!key.startsWith(SEEN_NAME_PREFIX)) return@mapNotNull null
            val pluginId = key.removePrefix(SEEN_NAME_PREFIX)
            if (pluginId in installed) return@mapNotNull null
            placeholder(pluginId, value as? String ?: pluginId)
        }.toMutableList()
        val knownIds = placeholders.mapTo(mutableSetOf()) { it.pluginId }
        knownPlugins.forEach { (pluginId, displayName) ->
            if (pluginId in installed || pluginId in knownIds) return@forEach
            placeholders += placeholder(pluginId, displayName)
        }
        return placeholders
    }

    private fun placeholder(pluginId: String, displayName: String): PluginDescriptor =
        PluginDescriptor(
            pluginId = pluginId,
            displayName = displayName,
            manifest = null,
            status = PluginStatus.NOT_INSTALLED,
            source = PluginSource.EXTERNAL_APK,
            issues = listOf(
                PluginIssue(
                    code = PluginIssueCode.MANIFEST_UNREADABLE,
                    message = "插件 APK 未安装，请前往插件市场安装：$displayName",
                ),
            ),
        )

    override fun open(pluginId: String, relativePath: String): InputStream? {
        if (!PluginPathRules.isSafeRelativePath(relativePath)) return null
        val handle = discover()[pluginId] ?: return null
        val method = when (relativePath) {
            MANIFEST_FILE -> PluginApkProtocol.METHOD_MANIFEST
            SIGNATURE_FILE -> return null
            else -> PluginApkProtocol.METHOD_PAGE
        }
        val argument = if (method == PluginApkProtocol.METHOD_PAGE) relativePath else null
        val json = call(handle, method, argument)?.json() ?: return null
        return json.toByteArray(Charsets.UTF_8).inputStream()
    }

    fun refresh() {
        handles = null
    }

    fun installedHandle(pluginId: String): ApkPluginHandle? = discover()[pluginId]

    fun dispatchAction(request: PluginActionRequest): PluginActionResult {
        val handle = discover()[request.pluginId]
            ?: return PluginActionResult.Failure("插件 APK 未安装：${request.pluginId}")
        val payload = PluginApkProtocol.json.encodeToString(request)
        if (payload.toByteArray(Charsets.UTF_8).size > PluginApkProtocol.MAX_PAYLOAD_BYTES) {
            return PluginActionResult.Failure("插件请求超过 Binder 负载上限")
        }
        val json = call(handle, PluginApkProtocol.METHOD_ACTION, payload)?.json()
            ?: return PluginActionResult.Failure("插件 APK 没有响应：${request.actionId}")
        return runCatching {
            PluginApkProtocol.json.decodeFromString<PluginActionResult>(json)
        }.getOrElse { error ->
            PluginActionResult.Failure("插件 APK 返回了无效结果：${error.message ?: "未知错误"}")
        }
    }

    fun dispatchData(request: PluginPageDataRequest): PluginDataResult {
        val handle = discover()[request.pluginId]
            ?: return PluginDataResult(
                emptyTitle = "无法加载",
                emptyMessage = "插件 APK 未安装：${request.pluginId}",
                isError = true,
            )
        val payload = PluginApkProtocol.json.encodeToString(request)
        if (payload.toByteArray(Charsets.UTF_8).size > PluginApkProtocol.MAX_PAYLOAD_BYTES) {
            return PluginDataResult(
                emptyTitle = "无法加载",
                emptyMessage = "插件请求超过 Binder 负载上限",
                isError = true,
            )
        }
        val json = call(handle, PluginApkProtocol.METHOD_DATA, payload)?.json()
            ?: return PluginDataResult(
                emptyTitle = "无法加载",
                emptyMessage = "插件 APK 没有响应：${request.sourceId}",
                isError = true,
            )
        return runCatching {
            PluginApkProtocol.json.decodeFromString<PluginDataResult>(json)
        }.getOrElse { error ->
            PluginDataResult(
                emptyTitle = "无法加载",
                emptyMessage = "插件 APK 返回了无效数据：${error.message ?: "未知错误"}",
                isError = true,
            )
        }
    }

    fun exportBackup(pluginId: String): String? {
        val handle = discover()[pluginId] ?: return null
        return call(handle, PluginApkProtocol.METHOD_EXPORT_BACKUP, null)?.json()
    }

    fun importBackup(pluginId: String, payload: String): Result<Unit> {
        val handle = discover()[pluginId]
            ?: return Result.failure(IllegalStateException("插件 APK 未安装：$pluginId"))
        if (payload.toByteArray(Charsets.UTF_8).size > PluginApkProtocol.MAX_PAYLOAD_BYTES) {
            return Result.failure(IllegalStateException("备份数据超过 Binder 负载上限"))
        }
        val bundle = call(handle, PluginApkProtocol.METHOD_IMPORT_BACKUP, payload)
            ?: return Result.failure(IllegalStateException("插件 APK 没有响应"))
        if (!bundle.getBoolean(PluginApkProtocol.KEY_OK, false)) {
            return Result.failure(
                IllegalStateException(
                    bundle.getString(PluginApkProtocol.KEY_ERROR) ?: "插件 APK 导入失败",
                ),
            )
        }
        return Result.success(Unit)
    }

    fun backupRecordCount(pluginId: String): Int? {
        val payload = exportBackup(pluginId) ?: return null
        return runCatching {
            PluginApkProtocol.json.decodeFromString<PluginDataSnapshot>(payload).recordCount
        }.getOrNull()
    }

    private fun discover(): Map<String, ApkPluginHandle> {
        handles?.let { return it }
        synchronized(this) {
            handles?.let { return it }
            val discovered = linkedMapOf<String, ApkPluginHandle>()
            val intent = Intent(PluginApkProtocol.ACTION_DISCOVER)
            val providers = runCatching {
                packageManager.queryIntentContentProviders(intent, 0)
            }.getOrElse { error ->
                log("apk_plugin_query_failed error=${error.message}")
                emptyList()
            }
            providers.forEach { resolve ->
                val providerInfo = resolve.providerInfo ?: return@forEach
                if (providerInfo.packageName == context.packageName) return@forEach
                if (!providerInfo.exported) return@forEach
                val authority = providerInfo.authority ?: return@forEach

                val versionBundle = callRaw(authority, PluginApkProtocol.METHOD_VERSION, null)
                    ?: return@forEach
                val version = versionBundle.getInt(PluginApkProtocol.KEY_VERSION, 0)
                if (!PluginApkProtocol.isCompatible(version)) {
                    log("apk_plugin_version_unsupported package=${providerInfo.packageName} version=$version")
                    return@forEach
                }

                val manifestJson = callRaw(authority, PluginApkProtocol.METHOD_MANIFEST, null)
                    ?.json()
                    ?: return@forEach
                val manifest = PluginManifestParser.parse(manifestJson).getOrNull() ?: return@forEach
                if (discovered.containsKey(manifest.pluginId)) {
                    log("apk_plugin_duplicate pluginId=${manifest.pluginId}")
                    return@forEach
                }

                val signer = ApkPackageInspector.signerFingerprint(
                    packageManager,
                    providerInfo.packageName,
                ) ?: return@forEach
                discovered[manifest.pluginId] = ApkPluginHandle(
                    pluginId = manifest.pluginId,
                    packageName = providerInfo.packageName,
                    authority = authority,
                    versionCode = packageVersionCode(providerInfo.packageName),
                    signerFingerprint = signer,
                    firstInstallTime = packageFirstInstallTime(providerInfo.packageName),
                )
                seenPreferences.edit()
                    .putString("$SEEN_NAME_PREFIX${manifest.pluginId}", manifest.name)
                    .apply()
            }
            // 空的发现结果不缓存：插件进程可能刚被系统冻结，下一次调用重试。
            handles = discovered.takeIf { it.isNotEmpty() }
            return discovered
        }
    }

    private fun call(
        handle: ApkPluginHandle,
        method: String,
        argument: String?,
    ): Bundle? {
        val bundle = callRaw(handle.authority, method, argument) ?: return null
        val transferId = bundle.getString(PluginApkProtocol.KEY_TRANSFER) ?: return bundle
        return receiveTransfer(handle, transferId, bundle)
    }

    /** 插件返回大响应时按块拉取并校验，最终还原为普通 `json` Bundle。 */
    private fun receiveTransfer(
        handle: ApkPluginHandle,
        transferId: String,
        meta: Bundle,
    ): Bundle {
        fun discard() {
            callRaw(handle.authority, PluginApkProtocol.METHOD_CHUNK_DONE, transferId)
        }

        val chunks = meta.getInt(PluginApkProtocol.KEY_CHUNKS, 0)
        val totalBytes = meta.getInt(PluginApkProtocol.KEY_TOTAL_BYTES, 0)
        val sha256 = meta.getString(PluginApkProtocol.KEY_SHA256).orEmpty()
        val maxChunks = PluginApkProtocol.MAX_TRANSFER_BYTES / PluginApkProtocol.CHUNK_BYTES
        if (chunks <= 0 || chunks > maxChunks || totalBytes <= 0 ||
            totalBytes > PluginApkProtocol.MAX_TRANSFER_BYTES || sha256.isBlank()
        ) {
            discard()
            return errorBundle("插件分片响应元数据不合法")
        }

        val started = System.nanoTime()
        val parts = ArrayList<ByteArray>(chunks)
        for (index in 0 until chunks) {
            val chunk = callRaw(
                handle.authority,
                PluginApkProtocol.METHOD_CHUNK,
                "$transferId:$index",
            )
            if (chunk == null || !chunk.getBoolean(PluginApkProtocol.KEY_OK, false)) {
                discard()
                return errorBundle(
                    chunk?.getString(PluginApkProtocol.KEY_ERROR) ?: "插件分片读取失败：$index",
                )
            }
            val data = chunk.getString(PluginApkProtocol.KEY_CHUNK_DATA)
            if (data.isNullOrEmpty()) {
                discard()
                return errorBundle("插件分片为空：$index")
            }
            val bytes = runCatching { Base64.decode(data, Base64.NO_WRAP) }.getOrNull()
            if (bytes == null) {
                discard()
                return errorBundle("插件分片解码失败：$index")
            }
            parts += bytes
        }
        discard()

        return runCatching {
            val bytes = PluginApkTransfer.assemble(totalBytes, sha256, parts)
            val durationMs = (System.nanoTime() - started) / 1_000_000
            log(
                "apk_plugin_transfer authority=${handle.authority} chunks=$chunks " +
                    "bytes=$totalBytes durationMs=$durationMs",
            )
            Bundle().apply {
                putBoolean(PluginApkProtocol.KEY_OK, true)
                putString(PluginApkProtocol.KEY_JSON, String(bytes, Charsets.UTF_8))
            }
        }.getOrElse { error ->
            errorBundle("插件分片校验失败：${error.message ?: "未知错误"}")
        }
    }

    private fun errorBundle(message: String): Bundle = Bundle().apply {
        putBoolean(PluginApkProtocol.KEY_OK, false)
        putString(PluginApkProtocol.KEY_ERROR, message)
    }

    private fun callRaw(authority: String, method: String, argument: String?): Bundle? {
        val started = System.nanoTime()
        val result = runCatching {
            resolver.call(Uri.parse("content://$authority"), method, argument, null)
        }.onFailure { error ->
            log("apk_plugin_call_failed authority=$authority method=$method error=${error.message}")
        }.getOrNull()
        val durationMs = (System.nanoTime() - started) / 1_000_000
        if (method != PluginApkProtocol.METHOD_CHUNK) {
            log(
                "apk_plugin_call authority=$authority method=$method " +
                    "requestChars=${argument?.length ?: 0} " +
                    "responseChars=${result?.getString(PluginApkProtocol.KEY_JSON)?.length ?: 0} " +
                    "durationMs=$durationMs",
            )
        }
        return result
    }

    private fun Bundle.json(): String? {
        if (!getBoolean(PluginApkProtocol.KEY_OK, true)) {
            log("apk_plugin_error error=${getString(PluginApkProtocol.KEY_ERROR)}")
            return null
        }
        return getString(PluginApkProtocol.KEY_JSON)
    }

    private fun packageVersionCode(packageName: String): Long {
        val info = runCatching {
            packageManager.getPackageInfo(packageName, 0)
        }.getOrNull() ?: return 0L
        return ApkPackageInspector.versionCode(info)
    }

    private fun packageFirstInstallTime(packageName: String): Long =
        runCatching {
            packageManager.getPackageInfo(packageName, 0).firstInstallTime
        }.getOrDefault(0L)

    private companion object {
        const val MANIFEST_FILE = "manifest.json"
        const val SIGNATURE_FILE = "manifest.sig"
        const val SEEN_PREFERENCES = "apk_plugin_seen"
        const val SEEN_NAME_PREFIX = "name_"
    }
}
