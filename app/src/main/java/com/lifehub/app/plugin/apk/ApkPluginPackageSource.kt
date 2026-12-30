package com.lifehub.app.plugin.apk

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.res.AssetManager
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import com.lifehub.pluginapi.PluginActionRequest
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginAiToolCallRequest
import com.lifehub.pluginapi.PluginAiToolCallResponse
import com.lifehub.pluginapi.PluginAiToolErrorCodes
import com.lifehub.pluginapi.PluginAiToolErrorPayload
import com.lifehub.pluginapi.PluginApkProtocol
import com.lifehub.pluginapi.PluginApkTransfer
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginDataSnapshot
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginLanEventRequest
import com.lifehub.pluginapi.PluginLanEventResponse
import com.lifehub.pluginapi.PluginManifestParser
import com.lifehub.pluginapi.PluginPageDataRequest
import com.lifehub.pluginapi.PluginPathRules
import com.lifehub.pluginapi.PluginSchedule
import com.lifehub.pluginapi.PluginScheduledTaskRequest
import com.lifehub.pluginapi.PluginScheduledTaskResult
import com.lifehub.pluginapi.PluginSchemaLimits
import com.lifehub.app.plugin.PluginPackageSource
import com.lifehub.app.plugin.PluginPackageTrust
import com.lifehub.app.plugin.zip.PluginSignerStore
import java.io.InputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import androidx.core.net.toUri

data class ApkPluginHandle(
    val pluginId: String,
    val packageName: String,
    val authority: String,
    val versionCode: Long,
    val signerFingerprint: String,
    /** 系统首次安装时间，用于识别卸载重装后需要重新迁移数据。 */
    val firstInstallTime: Long,
    /**
     * APK 内静态资产根目录；为 null 表示没有静态元数据的旧插件，
     * manifest 与页面仍通过 provider 读取。
     */
    val assetsRoot: String? = null,
)

/** 「已安装但受限」的具体原因，用于给出可操作的状态说明。 */
enum class ApkRestrictionReason {
    /** 系统限制了插件进程启动（例如 vivo 关闭关联启动）。 */
    START_BLOCKED,

    /** 静态元数据缺失字段、协议不兼容或与 manifest 不一致。 */
    METADATA_INVALID,

    /** 静态元数据存在，但 APK 内的 manifest 或页面资产无法读取。 */
    ASSETS_UNREADABLE,
}

/**
 * 已安装、能被包管理器发现，但当前不可用的插件。
 *
 * 部分厂商 ROM（如 vivo）默认关闭插件的「关联启动」权限，宿主调用
 * provider 时系统不会拉起插件进程，表现为 `Unknown authority`。
 */
data class ApkLaunchBlock(
    val packageName: String,
    val label: String,
    val authority: String,
    val reason: ApkRestrictionReason = ApkRestrictionReason.START_BLOCKED,
)

/**
 * 发现并访问已安装的 APK 插件。
 *
 * 新插件在 APK 的 `<application>` 中声明静态元数据，宿主只读包信息与
 * 已签名 APK 的 assets 完成发现和页面加载，不启动插件进程；action、data、
 * 备份等操作才按需连接 ContentProvider。
 *
 * 没有静态元数据的旧插件继续走 provider 发现作为兼容回退。
 */
class ApkPluginPackageSource(
    private val context: Context,
    private val log: (String) -> Unit = {},
    /** 已固定的插件签名者指纹；第三方插件必须在这里有记录才会被信任。 */
    private val signerStore: PluginSignerStore? = null,
    /** 官方签名者指纹集合；与宿主同一套签名的插件不需要在这里登记。 */
    private val officialSignerFingerprints: Set<String> = emptySet(),
) : PluginPackageSource {

    private val resolver = context.contentResolver
    private val packageManager = context.packageManager

    /** 宿主自身签名；第一方插件与宿主共用同一套签名。 */
    private val hostSignerFingerprint: String? by lazy {
        ApkPackageInspector.signerFingerprint(packageManager, context.packageName)
    }

    private fun isTrustedSigner(pluginId: String, fingerprint: String): Boolean =
        ApkSignerTrust.isTrusted(
            pluginId = pluginId,
            signerFingerprint = fingerprint,
            hostFingerprint = hostSignerFingerprint,
            officialFingerprints = officialSignerFingerprints,
            pinnedFingerprint = signerStore?.fingerprint(pluginId),
        )

    /** 旧插件没有静态元数据，连接 provider 前只能按宿主 / 官方签名判断来源。 */
    private fun isTrustedLegacySigner(fingerprint: String): Boolean {
        if (fingerprint.isBlank()) return false
        if (fingerprint in officialSignerFingerprints) return true
        return hostSignerFingerprint != null && fingerprint == hostSignerFingerprint
    }

    @Volatile
    private var handles: Map<String, ApkPluginHandle>? = null

    private val assetManagers = mutableMapOf<String, AssetManager>()
    private val blockLock = Any()

    private val _launchBlocks = MutableStateFlow<List<ApkLaunchBlock>>(emptyList())

    /** 已安装但受限的插件列表，用于在界面上说明原因并提供重试路径。 */
    val launchBlocks: StateFlow<List<ApkLaunchBlock>> = _launchBlocks.asStateFlow()

    override fun pluginIds(): List<String> = discover().keys.sorted()

    override fun trustFor(pluginId: String): PluginPackageTrust =
        if (discover().containsKey(pluginId)) {
            PluginPackageTrust.APK_PLUGIN_SIGNED
        } else {
            PluginPackageTrust.UNTRUSTED
        }

    override fun placeholders(): List<PluginDescriptor> = emptyList()

    override fun open(pluginId: String, relativePath: String): InputStream? {
        if (!PluginPathRules.isSafeRelativePath(relativePath)) return null
        val handle = discover()[pluginId] ?: return null
        val assetsRoot = handle.assetsRoot
        if (assetsRoot != null) {
            val bytes = readAssetBytes(
                packageName = handle.packageName,
                path = "$assetsRoot/$relativePath",
                limit = PluginSchemaLimits.MAX_PAGE_BYTES,
            )
            if (bytes == null) {
                markRestricted(handle, ApkRestrictionReason.ASSETS_UNREADABLE)
                return null
            }
            return bytes.inputStream()
        }
        val method = when (relativePath) {
            MANIFEST_FILE -> PluginApkProtocol.METHOD_MANIFEST
            SIGNATURE_FILE -> return null
            else -> PluginApkProtocol.METHOD_PAGE
        }
        val argument = if (method == PluginApkProtocol.METHOD_PAGE) relativePath else null
        val json = call(handle, method, argument)?.json() ?: return null
        return json.toByteArray(Charsets.UTF_8).inputStream()
    }

    @Volatile
    private var lastPackageSnapshot: Set<String>? = null

    fun refresh() {
        handles = null
        lastPackageSnapshot = null
        synchronized(assetManagers) { assetManagers.clear() }
    }

    /**
     * 轻量检查已安装插件 APK 集合（包名 + 更新时间）是否变化。
     * 仅在真正安装/卸载/更新插件时才清理缓存并返回 true，避免每次 onResume 全量重扫验签。
     */
    fun refreshIfPackagesChanged(): Boolean {
        val current = queryInstalledPackageSnapshot()
        val previous = lastPackageSnapshot
        if (handles != null && previous != null && previous == current) {
            return false
        }
        lastPackageSnapshot = current
        if (handles == null) {
            // 首次尚未发现时交给常规启动流程，避免冷启动双倍扫描。
            return previous != null
        }
        handles = null
        synchronized(assetManagers) { assetManagers.clear() }
        return true
    }

    private fun queryInstalledPackageSnapshot(): Set<String> {
        val intent = Intent(PluginApkProtocol.ACTION_DISCOVER)
        val providers = runCatching {
            packageManager.queryIntentContentProviders(intent, 0)
        }.getOrDefault(emptyList())
        return providers.mapNotNull { resolve ->
            val pkg = resolve.providerInfo?.packageName ?: return@mapNotNull null
            if (pkg == context.packageName) return@mapNotNull null
            val updated = runCatching {
                packageManager.getPackageInfo(pkg, 0).lastUpdateTime
            }.getOrDefault(0L)
            "$pkg@$updated"
        }.toSet()
    }

    /**
     * 只读 APK 静态资产，用于 AI 工具 schema 等不启动插件进程的读取。
     * 没有静态元数据的旧插件返回 null，不回退到 provider。
     */
    override fun readAsset(pluginId: String, relativePath: String, limit: Int): ByteArray? {
        if (limit <= 0) return null
        if (!PluginPathRules.isSafeRelativePath(relativePath)) return null
        val handle = discover()[pluginId] ?: return null
        val assetsRoot = handle.assetsRoot ?: return null
        return readAssetBytes(handle.packageName, "$assetsRoot/$relativePath", limit)
    }

    /** 拉起系统卸载界面；APK 插件只能由系统包管理器删除。 */
    fun requestUninstall(pluginId: String): Boolean {
        val handle = discover()[pluginId] ?: return false
        val intent = Intent(Intent.ACTION_DELETE, "package:${handle.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun installedHandle(pluginId: String): ApkPluginHandle? = discover()[pluginId]

    /**
     * 按调用方包名反查插件 ID，只使用已缓存的发现结果。
     *
     * 宿主服务 provider 在插件进程的 Binder 调用中执行，不能再次回调插件 provider
     * （可能造成跨进程互等），因此这里不触发重新发现。
     */
    fun cachedPluginIdForPackage(packageName: String): String? =
        handles?.entries?.firstOrNull { it.value.packageName == packageName }?.key

    /**
     * 冷启动兜底：按包名只读确认调用方确实是可信的 APK 插件。
     *
     * 宿主被系统回收后由插件的 Binder 调用拉起时发现缓存还是空的；这里只读包信息、
     * 静态元数据、APK 内 manifest 与签名，不回调插件 provider（避免跨进程互等）。
     * 没有静态元数据的旧插件无法在不连接 provider 的前提下确认身份，返回 null。
     */
    fun resolvePluginIdForCaller(packageName: String): String? {
        cachedPluginIdForPackage(packageName)?.let { return it }
        if (packageName == context.packageName) return null
        val info = runCatching {
            packageManager.getPackageInfo(packageName, PackageManager.GET_META_DATA)
        }.getOrNull() ?: return null
        val metadata = staticMetadata(info.applicationInfo) as? StaticMetadata.Present
            ?: return null
        // 先验签名再读 APK 资产：签名不可信的包不需要碰它的内容。
        val signer = ApkPackageInspector.signerFingerprint(packageManager, packageName)
            ?: return null
        if (!isTrustedSigner(metadata.pluginId, signer)) {
            log("apk_plugin_signer_untrusted package=$packageName plugin=${metadata.pluginId}")
            return null
        }
        val manifestJson = readAssetText(
            packageName = packageName,
            path = "${metadata.assetsRoot}/$MANIFEST_FILE",
            limit = PluginSchemaLimits.MAX_PAGE_BYTES,
        ) ?: return null
        val manifest = PluginManifestParser.parse(manifestJson).getOrNull() ?: return null
        if (manifest.pluginId != metadata.pluginId) return null
        return manifest.pluginId
    }

    fun dispatchAction(request: PluginActionRequest): PluginActionResult {
        val handle = discover()[request.pluginId]
            ?: return PluginActionResult.Failure("插件 APK 未安装：${request.pluginId}")
        val payload = PluginApkProtocol.json.encodeToString(request)
        if (payload.toByteArray(Charsets.UTF_8).size > PluginApkProtocol.MAX_PAYLOAD_BYTES) {
            return PluginActionResult.Failure("插件请求超过 Binder 负载上限")
        }
        val bundle = call(handle, PluginApkProtocol.METHOD_ACTION, payload)
            ?: return PluginActionResult.Failure(UNREACHABLE_MESSAGE)
        val json = bundle.json()
            ?: return PluginActionResult.Failure(
                bundle.getString(PluginApkProtocol.KEY_ERROR)
                    ?: "插件 APK 没有响应：${request.actionId}",
            )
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
        val bundle = call(handle, PluginApkProtocol.METHOD_DATA, payload)
            ?: return PluginDataResult(
                emptyTitle = "无法加载",
                emptyMessage = UNREACHABLE_MESSAGE,
                isError = true,
            )
        val json = bundle.json()
            ?: return PluginDataResult(
                emptyTitle = "无法加载",
                emptyMessage = bundle.getString(PluginApkProtocol.KEY_ERROR)
                    ?: "插件 APK 没有响应：${request.sourceId}",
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

    fun callAiTool(request: PluginAiToolCallRequest): PluginAiToolCallResponse? {
        val handle = discover()[request.pluginId] ?: return null
        val payload = PluginApkProtocol.json.encodeToString(request)
        if (payload.toByteArray(Charsets.UTF_8).size > PluginApkProtocol.MAX_PAYLOAD_BYTES) {
            return null
        }
        val bundle = call(handle, PluginApkProtocol.METHOD_AI_TOOL, payload) ?: return null
        val json = bundle.getString(PluginApkProtocol.KEY_JSON)
        val ok = bundle.getBoolean(PluginApkProtocol.KEY_OK, true)
        if (!ok || json == null) {
            return PluginAiToolCallResponse(
                ok = false,
                error = PluginAiToolErrorPayload(
                    code = PluginAiToolErrorCodes.INTERNAL_ERROR,
                    message = bundle.getString(PluginApkProtocol.KEY_ERROR)
                        ?: "插件 AI 工具没有响应",
                ),
            )
        }
        return runCatching {
            PluginApkProtocol.json.decodeFromString<PluginAiToolCallResponse>(json)
        }.getOrNull()
    }

    /** 查询插件声明的定时任务；插件未实现 `schedule` 或返回无效结果时返回 null。 */
    fun querySchedule(pluginId: String): PluginSchedule? {
        val handle = discover()[pluginId] ?: return null
        val bundle = call(handle, PluginApkProtocol.METHOD_SCHEDULE, null) ?: return null
        val json = bundle.json() ?: return null
        return runCatching {
            PluginApkProtocol.json.decodeFromString<PluginSchedule>(json)
        }.getOrNull()
    }

    /** 到点回调插件；插件未实现 `scheduledTask` 或返回无效结果时返回 null。 */
    fun runScheduledTask(pluginId: String, firedAt: Long): PluginScheduledTaskResult? {
        val handle = discover()[pluginId] ?: return null
        val payload = PluginApkProtocol.json.encodeToString(PluginScheduledTaskRequest(firedAt))
        val bundle = call(handle, PluginApkProtocol.METHOD_SCHEDULED_TASK, payload) ?: return null
        val json = bundle.json() ?: return null
        return runCatching {
            PluginApkProtocol.json.decodeFromString<PluginScheduledTaskResult>(json)
        }.getOrNull()
    }

    /**
     * 局域网联机事件：插件未实现 `lanEvent`、调用异常或返回无效 JSON 时返回 null 并记日志，
     * 与 [runScheduledTask] 保持相同的容错语义，不因此将插件标记为限制状态。
     */
    fun callLanEvent(pluginId: String, request: PluginLanEventRequest): PluginLanEventResponse? {
        val handle = discover()[pluginId] ?: return null
        val payload = PluginApkProtocol.json.encodeToString(request)
        if (payload.toByteArray(Charsets.UTF_8).size > PluginApkProtocol.MAX_PAYLOAD_BYTES) {
            log("apk_plugin_lan_event_too_large plugin=$pluginId")
            return null
        }
        val bundle = call(handle, PluginApkProtocol.METHOD_LAN_EVENT, payload) ?: return null
        val json = bundle.json() ?: return null
        return runCatching {
            PluginApkProtocol.json.decodeFromString<PluginLanEventResponse>(json)
        }.onFailure { error ->
            log("apk_plugin_lan_event_invalid plugin=$pluginId error=${error.message}")
        }.getOrNull()
    }

    fun exportBackup(pluginId: String): String? {
        val handle = discover()[pluginId] ?: return null
        val bundle = call(handle, PluginApkProtocol.METHOD_EXPORT_BACKUP, null) ?: return null
        val json = bundle.json()
        if (json == null) {
            // 把插件侧的明确错误（如超过 Binder 负载上限）传给备份界面，
            // 避免用户只看到“无法导出”而不知道具体原因。
            val message = bundle.getString(PluginApkProtocol.KEY_ERROR)
            if (!message.isNullOrBlank()) throw IllegalStateException(message)
            return null
        }
        return json
    }

    fun importBackup(pluginId: String, payload: String): Result<Unit> {
        val handle = discover()[pluginId]
            ?: return Result.failure(IllegalStateException("插件 APK 未安装：$pluginId"))
        if (payload.toByteArray(Charsets.UTF_8).size > PluginApkProtocol.MAX_PAYLOAD_BYTES) {
            return Result.failure(IllegalStateException("备份数据超过 Binder 负载上限"))
        }
        val bundle = call(handle, PluginApkProtocol.METHOD_IMPORT_BACKUP, payload)
            ?: return Result.failure(IllegalStateException(UNREACHABLE_MESSAGE))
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
            val restricted = mutableListOf<ApkLaunchBlock>()
            val previousBlocks = synchronized(blockLock) { _launchBlocks.value }
            val intent = Intent(PluginApkProtocol.ACTION_DISCOVER)
            val providers = runCatching {
                packageManager.queryIntentContentProviders(intent, PackageManager.GET_META_DATA)
            }.getOrElse { error ->
                log("apk_plugin_query_failed error=${error.message}")
                emptyList()
            }
            providers.forEach { resolve ->
                val providerInfo = resolve.providerInfo ?: return@forEach
                if (providerInfo.packageName == context.packageName) return@forEach
                if (!providerInfo.exported) return@forEach
                val authority = providerInfo.authority ?: return@forEach
                when (val metadata = staticMetadata(providerInfo.applicationInfo)) {
                    null -> discoverLegacy(providerInfo, authority, discovered, restricted)

                    is StaticMetadata.Invalid -> {
                        restricted += restrictedBlock(
                            providerInfo,
                            authority,
                            ApkRestrictionReason.METADATA_INVALID,
                        )
                        log(
                            "apk_plugin_metadata_invalid package=${providerInfo.packageName} " +
                                "reason=${metadata.detail}",
                        )
                    }

                    is StaticMetadata.Present -> discoverStatic(
                        providerInfo,
                        authority,
                        metadata,
                        discovered,
                        restricted,
                    )
                }
            }
            // 静态发现不会连接 provider，因此重新发现时要保留并复核此前记录的
            // 启动限制：探测成功视为已恢复，失败则继续展示「已安装但受限」。
            val discoveredPackages = discovered.values.map { it.packageName }.toSet()
            previousBlocks.forEach { block ->
                if (block.reason == ApkRestrictionReason.START_BLOCKED &&
                    block.packageName in discoveredPackages &&
                    restricted.none { it.packageName == block.packageName }
                ) {
                    if (canReachProvider(block.authority)) {
                        log("apk_plugin_start_recovered package=${block.packageName}")
                    } else {
                        restricted += block
                        log("apk_plugin_still_blocked package=${block.packageName}")
                    }
                }
            }
            // 空的发现结果不缓存：插件进程可能刚被系统冻结，下一次调用重试。
            handles = discovered.takeIf { it.isNotEmpty() }
            synchronized(blockLock) {
                _launchBlocks.value = restricted.distinctBy { it.packageName }
            }
            return discovered
        }
    }

    private fun canReachProvider(authority: String): Boolean = runCatching {
        resolver.acquireContentProviderClient("content://$authority".toUri())?.use { true }
            ?: false
    }.getOrDefault(false)

    /** 新插件：只读包信息与已签名 APK 的 assets，不连接 provider。 */
    private fun discoverStatic(
        providerInfo: ProviderInfo,
        authority: String,
        metadata: StaticMetadata.Present,
        discovered: MutableMap<String, ApkPluginHandle>,
        restricted: MutableList<ApkLaunchBlock>,
    ) {
        val packageName = providerInfo.packageName
        if (discovered.containsKey(metadata.pluginId)) {
            log("apk_plugin_duplicate pluginId=${metadata.pluginId}")
            return
        }
        // 先验签名再读 APK 资产：签名不可信的包不需要碰它的内容。
        val signer = ApkPackageInspector.signerFingerprint(packageManager, packageName)
            ?: return
        if (!isTrustedSigner(metadata.pluginId, signer)) {
            log("apk_plugin_signer_untrusted package=$packageName plugin=${metadata.pluginId}")
            return
        }
        val manifestJson = readAssetText(
            packageName = packageName,
            path = "${metadata.assetsRoot}/$MANIFEST_FILE",
            limit = PluginSchemaLimits.MAX_PAGE_BYTES,
        )
        if (manifestJson == null) {
            restricted += restrictedBlock(
                providerInfo,
                authority,
                ApkRestrictionReason.ASSETS_UNREADABLE,
            )
            log(
                "apk_plugin_assets_unreadable package=$packageName " +
                    "root=${metadata.assetsRoot}",
            )
            return
        }
        val manifest = PluginManifestParser.parse(manifestJson).getOrNull()
        if (manifest == null || manifest.pluginId != metadata.pluginId) {
            restricted += restrictedBlock(
                providerInfo,
                authority,
                ApkRestrictionReason.METADATA_INVALID,
            )
            log(
                "apk_plugin_metadata_mismatch package=$packageName " +
                    "expected=${metadata.pluginId} actual=${manifest?.pluginId}",
            )
            return
        }
        if (!isTrustedSigner(manifest.pluginId, signer)) {
            log("apk_plugin_signer_untrusted package=$packageName plugin=${manifest.pluginId}")
            return
        }
        discovered[manifest.pluginId] = ApkPluginHandle(
            pluginId = manifest.pluginId,
            packageName = packageName,
            authority = authority,
            versionCode = packageVersionCode(packageName),
            signerFingerprint = signer,
            firstInstallTime = packageFirstInstallTime(packageName),
            assetsRoot = metadata.assetsRoot,
        )
    }

    /** 旧插件兼容回退：没有静态元数据时仍通过 provider 发现。 */
    private fun discoverLegacy(
        providerInfo: ProviderInfo,
        authority: String,
        discovered: MutableMap<String, ApkPluginHandle>,
        restricted: MutableList<ApkLaunchBlock>,
    ) {
        // 先验签再连接 provider：未知第三方旧插件不会拉起它的进程。
        val signer = ApkPackageInspector.signerFingerprint(
            packageManager,
            providerInfo.packageName,
        ) ?: return
        if (!isTrustedLegacySigner(signer)) {
            log("apk_plugin_signer_untrusted package=${providerInfo.packageName}")
            return
        }
        val acquired = runCatching {
            resolver.acquireContentProviderClient("content://$authority".toUri())
                ?.use { true } ?: false
        }
        if (acquired.getOrNull() != true) {
            // 可被发现却拿不到 provider：通常是系统关闭了该插件的关联启动权限。
            restricted += restrictedBlock(
                providerInfo,
                authority,
                ApkRestrictionReason.START_BLOCKED,
            )
            log(
                "apk_plugin_start_blocked package=${providerInfo.packageName} " +
                    "error=${acquired.exceptionOrNull()?.message}",
            )
            return
        }

        val versionBundle = callRaw(authority, PluginApkProtocol.METHOD_VERSION, null)
            ?: run {
                restricted += restrictedBlock(
                    providerInfo,
                    authority,
                    ApkRestrictionReason.START_BLOCKED,
                )
                return
            }
        val version = versionBundle.getInt(PluginApkProtocol.KEY_VERSION, 0)
        if (!PluginApkProtocol.isCompatible(version)) {
            restricted += restrictedBlock(
                providerInfo,
                authority,
                ApkRestrictionReason.METADATA_INVALID,
            )
            log(
                "apk_plugin_version_unsupported package=${providerInfo.packageName} " +
                    "version=$version",
            )
            return
        }

        val manifestJson = callRaw(authority, PluginApkProtocol.METHOD_MANIFEST, null)
            ?.json()
            ?: run {
                restricted += restrictedBlock(
                    providerInfo,
                    authority,
                    ApkRestrictionReason.METADATA_INVALID,
                )
                return
            }
        val manifest = PluginManifestParser.parse(manifestJson).getOrNull()
            ?: run {
                restricted += restrictedBlock(
                    providerInfo,
                    authority,
                    ApkRestrictionReason.METADATA_INVALID,
                )
                return
            }
        if (discovered.containsKey(manifest.pluginId)) {
            log("apk_plugin_duplicate pluginId=${manifest.pluginId}")
            return
        }

        if (!isTrustedSigner(manifest.pluginId, signer)) {
            log(
                "apk_plugin_signer_untrusted package=${providerInfo.packageName} " +
                    "plugin=${manifest.pluginId}",
            )
            return
        }
        discovered[manifest.pluginId] = ApkPluginHandle(
            pluginId = manifest.pluginId,
            packageName = providerInfo.packageName,
            authority = authority,
            versionCode = packageVersionCode(providerInfo.packageName),
            signerFingerprint = signer,
            firstInstallTime = packageFirstInstallTime(providerInfo.packageName),
        )
    }

    private sealed interface StaticMetadata {
        data class Present(
            val pluginId: String,
            val protocolVersion: Int,
            val assetsRoot: String,
        ) : StaticMetadata

        data class Invalid(val detail: String) : StaticMetadata
    }

    private fun staticMetadata(info: ApplicationInfo?): StaticMetadata? {
        val metaData = info?.metaData ?: return null
        val pluginId = metaData.stringValue(PluginApkProtocol.META_PLUGIN_ID)
        val protocolRaw = metaData.stringValue(PluginApkProtocol.META_PROTOCOL_VERSION)
        val assetsRoot = metaData.stringValue(PluginApkProtocol.META_ASSETS_ROOT)
        // 三个字段都没声明视为旧插件，走 provider 回退。
        if (pluginId == null && protocolRaw == null && assetsRoot == null) return null
        if (pluginId == null || protocolRaw == null || assetsRoot == null) {
            return StaticMetadata.Invalid("静态元数据字段不完整")
        }
        val protocolVersion = protocolRaw.toIntOrNull()
            ?: return StaticMetadata.Invalid("协议版本不是整数：$protocolRaw")
        if (!PluginApkProtocol.isCompatible(protocolVersion)) {
            return StaticMetadata.Invalid("协议版本不兼容：$protocolVersion")
        }
        if (!PluginPathRules.isSafeRelativePath(pluginId)) {
            return StaticMetadata.Invalid("插件 ID 路径不安全：$pluginId")
        }
        if (!PluginPathRules.isSafeRelativePath(assetsRoot)) {
            return StaticMetadata.Invalid("资产路径不安全：$assetsRoot")
        }
        return StaticMetadata.Present(pluginId, protocolVersion, assetsRoot)
    }

    @Suppress("DEPRECATION")
    private fun Bundle.stringValue(key: String): String? = when (val value = get(key)) {
        is String -> value.trim().takeIf { it.isNotEmpty() }
        is Int -> value.toString()
        is Long -> value.toString()
        else -> null
    }

    private fun restrictedBlock(
        providerInfo: ProviderInfo,
        authority: String,
        reason: ApkRestrictionReason,
    ): ApkLaunchBlock = ApkLaunchBlock(
        packageName = providerInfo.packageName,
        label = applicationLabel(providerInfo),
        authority = authority,
        reason = reason,
    )

    /**
     * 记录一个「已安装但受限」状态。provider 调用失败时触发，界面据此
     * 展示提示；插件条目仍保留在列表中，不会被当作未安装。
     */
    private fun markRestricted(handle: ApkPluginHandle, reason: ApkRestrictionReason) {
        val label = applicationLabel(handle.packageName)
        synchronized(blockLock) {
            val current = _launchBlocks.value
            if (current.any { it.packageName == handle.packageName && it.reason == reason }) return
            _launchBlocks.value = current.filterNot { it.packageName == handle.packageName } +
                ApkLaunchBlock(
                    packageName = handle.packageName,
                    label = label,
                    authority = handle.authority,
                    reason = reason,
                )
        }
    }

    /** provider 恢复可用后移除启动限制标记，其余原因保留到下一次发现。 */
    private fun clearStartBlocked(handle: ApkPluginHandle) {
        synchronized(blockLock) {
            val current = _launchBlocks.value
            val remaining = current.filterNot {
                it.packageName == handle.packageName &&
                    it.reason == ApkRestrictionReason.START_BLOCKED
            }
            if (remaining.size != current.size) {
                _launchBlocks.value = remaining
            }
        }
    }

    private fun readAssetText(packageName: String, path: String, limit: Int): String? =
        readAssetBytes(packageName, path, limit)?.toString(Charsets.UTF_8)

    /** 有界读取 APK 资产，避免损坏或恶意的插件包耗尽宿主内存。 */
    private fun readAssetBytes(packageName: String, path: String, limit: Int): ByteArray? {
        val assets = assetManager(packageName) ?: return null
        return runCatching {
            assets.open(path).use { input ->
                val buffer = ByteArray(limit + 1)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read < 0) break
                    total += read
                }
                if (total > limit) null else buffer.copyOf(total)
            }
        }.onFailure { error ->
            log(
                "apk_plugin_asset_failed package=$packageName path=$path " +
                    "error=${error.message}",
            )
        }.getOrNull()
    }

    private fun assetManager(packageName: String): AssetManager? =
        synchronized(assetManagers) {
            assetManagers[packageName] ?: runCatching {
                packageManager.getResourcesForApplication(packageName).assets
            }.onFailure { error ->
                log("apk_plugin_assets_failed package=$packageName error=${error.message}")
            }.getOrNull()?.also { assetManagers[packageName] = it }
        }

    private fun call(
        handle: ApkPluginHandle,
        method: String,
        argument: String?,
    ): Bundle? {
        val bundle = callRaw(handle.authority, method, argument)
        if (bundle == null) {
            markRestricted(handle, ApkRestrictionReason.START_BLOCKED)
            return null
        }
        clearStartBlocked(handle)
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
            resolver.call("content://$authority".toUri(), method, argument, null)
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

    private fun applicationLabel(info: ProviderInfo): String =
        runCatching { packageManager.getApplicationLabel(info.applicationInfo).toString() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: info.packageName

    private fun applicationLabel(packageName: String): String =
        runCatching { packageManager.getApplicationInfo(packageName, 0) }
            .mapCatching { packageManager.getApplicationLabel(it).toString() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: packageName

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
        const val UNREACHABLE_MESSAGE =
            "插件已安装但无法连接，请在系统设置中允许关联启动后重试"
    }
}
