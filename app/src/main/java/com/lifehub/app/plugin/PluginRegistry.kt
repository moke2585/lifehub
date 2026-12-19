package com.lifehub.app.plugin

import com.lifehub.pluginapi.HostInfo
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginIssue
import com.lifehub.pluginapi.PluginIssueCode
import com.lifehub.pluginapi.PluginLifecycleEvent
import com.lifehub.pluginapi.PluginLifecycleHandler
import com.lifehub.pluginapi.PluginManifestParser
import com.lifehub.pluginapi.PluginManifestValidator
import com.lifehub.pluginapi.PluginPageContract
import com.lifehub.pluginapi.PluginPageDocument
import com.lifehub.pluginapi.PluginPageParser
import com.lifehub.pluginapi.PluginPageValidator
import com.lifehub.pluginapi.PluginSchemaLimits
import com.lifehub.pluginapi.PluginSource
import com.lifehub.pluginapi.PluginStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface PluginRegistryState {
    data object Loading : PluginRegistryState

    data class Ready(val plugins: List<PluginDescriptor>) : PluginRegistryState

    data class Failed(val message: String) : PluginRegistryState
}

sealed interface PluginActionResult {
    data class Success(val descriptor: PluginDescriptor) : PluginActionResult

    data class Failure(val message: String) : PluginActionResult
}

/**
 * 本地插件注册表：发现 APK 内置插件、校验清单、合并持久化状态并派发生命周期事件。
 *
 * 状态切换是幂等的：重复启用/禁用不会重复写盘或重复派发事件。
 */
class PluginRegistry(
    private val packages: PluginPackageSource,
    private val stateStore: PluginStateStore,
    private val hostInfo: HostInfo,
    private val lifecycleHandler: PluginLifecycleHandler = PluginLifecycleHandler { _, _ -> },
    private val trustPolicy: PluginTrustPolicy = PluginTrustPolicy(),
    private val quarantinedProvider: (String) -> Boolean = { false },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val log: (String) -> Unit = {},
    /** 重新发现插件完成后的回调（如清理已卸载/升级插件的资源缓存）。 */
    private val onReload: () -> Unit = {},
) {
    private val _state = MutableStateFlow<PluginRegistryState>(PluginRegistryState.Loading)
    val state: StateFlow<PluginRegistryState> = _state.asStateFlow()

    @Volatile
    private var loaded = false

    private val loadMutex = Mutex()

    suspend fun load() {
        if (loaded) return
        loadMutex.withLock {
            if (loaded) return

            runCatching { withContext(ioDispatcher) { discoverPlugins() } }
                .onSuccess { plugins ->
                    loaded = true
                    _state.value = PluginRegistryState.Ready(plugins)
                }
                .onFailure { error ->
                    // 超时或外部取消不应把注册表标记为失败，保留 Loading 供后续重试。
                    if (error is CancellationException) throw error
                    _state.value = PluginRegistryState.Failed(
                        "插件列表加载失败：${error.message ?: "未知错误"}",
                    )
                }
        }
    }

    /**
     * 等待注册表就绪；尚未加载时主动触发一次加载。
     *
     * @return 在 [timeoutMs] 内进入 [PluginRegistryState.Ready] 返回 true，否则返回 false。
     */
    suspend fun awaitReady(timeoutMs: Long = DEFAULT_READY_TIMEOUT_MS): Boolean {
        if (_state.value is PluginRegistryState.Ready) return true
        return withTimeoutOrNull(timeoutMs) {
            load()
            _state.first { it !is PluginRegistryState.Loading }
            _state.value is PluginRegistryState.Ready
        } ?: false
    }

    /** 导入、卸载或升级外部插件后重新发现插件。 */
    suspend fun reload() {
        loaded = false
        load()
        runCatching { onReload() }
    }

    @Synchronized
    fun setEnabled(pluginId: String, enabled: Boolean): PluginActionResult {
        val ready = _state.value as? PluginRegistryState.Ready
            ?: return PluginActionResult.Failure("插件列表尚未加载完成")
        val current = ready.plugins.firstOrNull { it.pluginId == pluginId }
            ?: return PluginActionResult.Failure("插件不存在：$pluginId")

        if (!current.canToggle) {
            return PluginActionResult.Failure("插件当前状态不可切换：${current.status}")
        }

        val target = if (enabled) PluginStatus.ENABLED else PluginStatus.DISABLED
        if (current.status == target) return PluginActionResult.Success(current)

        stateStore.write(pluginId, target)
        val updated = current.copy(status = target)
        _state.value = ready.copy(
            plugins = ready.plugins.map { if (it.pluginId == pluginId) updated else it },
        )
        dispatch(pluginId, if (enabled) PluginLifecycleEvent.ENABLE else PluginLifecycleEvent.DISABLE)
        return PluginActionResult.Success(updated)
    }

    fun plugin(pluginId: String): PluginDescriptor? =
        (_state.value as? PluginRegistryState.Ready)
            ?.plugins
            ?.firstOrNull { it.pluginId == pluginId }

    /**
     * 卸载只移除入口并保留数据；重新安装恢复默认的 INSTALLED 状态，数据仍可读。
     */
    @Synchronized
    fun uninstall(pluginId: String): PluginActionResult {
        val ready = _state.value as? PluginRegistryState.Ready
            ?: return PluginActionResult.Failure("插件列表尚未加载完成")
        val current = ready.plugins.firstOrNull { it.pluginId == pluginId }
            ?: return PluginActionResult.Failure("插件不存在：$pluginId")
        if (current.status == PluginStatus.UNINSTALLED) {
            return PluginActionResult.Success(current)
        }
        if (current.status == PluginStatus.INCOMPATIBLE || current.status == PluginStatus.ERROR) {
            return PluginActionResult.Failure("插件当前状态不可卸载：${current.status}")
        }

        // .lhplugin 由宿主管理文件，卸载时物理删除，避免市场继续显示已安装。
        if (current.source == PluginSource.EXTERNAL_ZIP) {
            if (!packages.remove(pluginId)) {
                return PluginActionResult.Failure("无法删除插件文件：$pluginId")
            }
            stateStore.clear(pluginId)
            _state.value = ready.copy(
                plugins = ready.plugins.filterNot { it.pluginId == pluginId },
            )
            dispatch(pluginId, PluginLifecycleEvent.UNINSTALL)
            return PluginActionResult.Success(current.copy(status = PluginStatus.UNINSTALLED))
        }

        stateStore.write(pluginId, PluginStatus.UNINSTALLED)
        val updated = current.copy(status = PluginStatus.UNINSTALLED)
        _state.value = ready.copy(
            plugins = ready.plugins.map { if (it.pluginId == pluginId) updated else it },
        )
        dispatch(pluginId, PluginLifecycleEvent.UNINSTALL)
        return PluginActionResult.Success(updated)
    }

    @Synchronized
    fun reinstall(pluginId: String): PluginActionResult {
        val ready = _state.value as? PluginRegistryState.Ready
            ?: return PluginActionResult.Failure("插件列表尚未加载完成")
        val current = ready.plugins.firstOrNull { it.pluginId == pluginId }
            ?: return PluginActionResult.Failure("插件不存在：$pluginId")
        if (current.status != PluginStatus.UNINSTALLED) {
            return PluginActionResult.Failure("插件未处于卸载状态：$pluginId")
        }

        stateStore.clear(pluginId)
        val updated = current.copy(status = PluginStatus.INSTALLED)
        _state.value = ready.copy(
            plugins = ready.plugins.map { if (it.pluginId == pluginId) updated else it },
        )
        dispatch(pluginId, PluginLifecycleEvent.INSTALL)
        return PluginActionResult.Success(updated)
    }

    private fun discoverPlugins(): List<PluginDescriptor> {
        val folderIds = packages.pluginIds().sorted()
        val denied = mutableListOf<String>()
        val trusted = folderIds.filter { folderId ->
            when (val decision = trustPolicy.verify(packages.trustFor(folderId))) {
                PluginTrustDecision.Trusted -> true

                is PluginTrustDecision.Denied -> {
                    denied += folderId
                    log("plugin_package_denied pluginId=$folderId reason=${decision.reason}")
                    false
                }
            }
        }
        if (folderIds.isNotEmpty() && trusted.isEmpty()) {
            error("没有可信的插件包来源：${denied.joinToString()}")
        }

        val seenIds = mutableSetOf<String>()
        val descriptors = trusted
            .mapNotNull { folderId ->
                loadPlugin(
                    folderId = folderId,
                    seenIds = seenIds,
                    source = sourceOf(packages.trustFor(folderId)),
                )
            }
            .toMutableList()
        val discoveredIds = descriptors.map { it.pluginId }.toSet()
        packages.placeholders().forEach { placeholder ->
            if (placeholder.pluginId !in discoveredIds) {
                descriptors += placeholder
            }
        }
        return descriptors
            .sortedBy { it.pluginId }
            .distinctBy { it.pluginId }
    }

    private fun sourceOf(trust: PluginPackageTrust): PluginSource = when (trust) {
        PluginPackageTrust.ZIP_SIGNED -> PluginSource.EXTERNAL_ZIP
        PluginPackageTrust.APK_PLUGIN_SIGNED -> PluginSource.EXTERNAL_APK
        else -> PluginSource.BUILT_IN
    }

    private fun loadPlugin(
        folderId: String,
        seenIds: MutableSet<String>,
        source: PluginSource,
    ): PluginDescriptor? {
        val manifestText = packages.open(folderId, MANIFEST_FILE)
            ?.bufferedReader(Charsets.UTF_8)
            ?.use { it.readText() }
            ?: return errorDescriptor(folderId, "缺少 $MANIFEST_FILE", source)

        val manifest = PluginManifestParser.parse(manifestText).getOrElse { error ->
            return errorDescriptor(
                folderId,
                "manifest 无法解析：${error.message ?: "未知错误"}",
                source,
            )
        }

        if (!seenIds.add(manifest.pluginId)) {
            log("duplicate_plugin_id pluginId=${manifest.pluginId} folder=$folderId")
            return null
        }

        val issues = mutableListOf<PluginIssue>()
        issues += PluginManifestValidator.validate(manifest, hostInfo)

        if (manifest.pluginId != folderId) {
            issues += PluginIssue(
                PluginIssueCode.PLUGIN_ID_MISMATCH,
                "插件目录名 $folderId 与 pluginId ${manifest.pluginId} 不一致",
            )
        }

        val pageIds = manifest.pages.map { it.id }.toSet()
        val pageDocuments = mutableMapOf<String, PluginPageDocument>()
        manifest.pages.forEach { page ->
            // 双轨发布：优先使用有效的 v2 页面；v2 缺失或校验失败时回退到 file。
            val v2 = page.fileV2?.let { loadPage(folderId, it, page.id, pageIds) }
            val v1 = loadPage(folderId, page.file, page.id, pageIds)
            val v2Document = v2?.document
            val v1Document = v1.document
            val document = when {
                v2Document != null -> {
                    if (page.fileV2 != null) {
                        if (v1Document == null) {
                            log(
                                "plugin_page_v1_invalid pluginId=${manifest.pluginId} " +
                                    "page=${page.id}",
                            )
                        } else if (
                            PluginPageContract.of(v1Document) !=
                            PluginPageContract.of(v2Document)
                        ) {
                            log(
                                "plugin_page_contract_mismatch pluginId=${manifest.pluginId} " +
                                    "page=${page.id}",
                            )
                        }
                    }
                    v2Document
                }

                else -> {
                    if (v2 != null) {
                        log(
                            "plugin_page_v2_fallback pluginId=${manifest.pluginId} " +
                                "page=${page.id}",
                        )
                    }
                    v1Document
                }
            }
            if (document != null) {
                pageDocuments[page.id] = document
                val unknown = PluginPageValidator.unknownNodeTypes(document)
                if (unknown.isNotEmpty()) {
                    log(
                        "plugin_page_unknown_nodes pluginId=${manifest.pluginId} " +
                            "page=${page.id} types=${unknown.joinToString(",")}",
                    )
                }
            } else {
                // v2 失败且 v1 也不可用时，把两条轨道的错误都保留下来。
                issues += (v2?.issues ?: emptyList()) + v1.issues
            }
        }

        val status = if (issues.isNotEmpty()) {
            PluginStatus.INCOMPATIBLE
        } else {
            when (stateStore.read(manifest.pluginId)) {
                // 已被隔离的插件不恢复启用，避免崩溃循环。
                PluginStatus.ENABLED -> if (quarantinedProvider(manifest.pluginId)) {
                    PluginStatus.DISABLED
                } else {
                    PluginStatus.ENABLED
                }

                PluginStatus.DISABLED -> PluginStatus.DISABLED
                PluginStatus.UNINSTALLED -> PluginStatus.UNINSTALLED
                else -> PluginStatus.INSTALLED
            }
        }

        return PluginDescriptor(
            pluginId = manifest.pluginId,
            displayName = manifest.name,
            manifest = manifest,
            status = status,
            source = source,
            issues = issues,
            pages = pageDocuments,
        )
    }

    private fun errorDescriptor(
        folderId: String,
        message: String,
        source: PluginSource,
    ): PluginDescriptor =
        PluginDescriptor(
            pluginId = folderId,
            displayName = folderId,
            manifest = null,
            status = PluginStatus.ERROR,
            source = source,
            issues = listOf(PluginIssue(PluginIssueCode.MANIFEST_UNREADABLE, message)),
        )

    private fun dispatch(pluginId: String, event: PluginLifecycleEvent) {
        runCatching { lifecycleHandler.onEvent(pluginId, event) }
            .onFailure { error ->
                log(
                    "lifecycle_failed pluginId=$pluginId event=${event.name} " +
                        "error=${error.javaClass.simpleName}",
                )
            }
    }

    private data class LoadedPage(
        val document: PluginPageDocument?,
        val issues: List<PluginIssue>,
    )

    private fun loadPage(
        folderId: String,
        pageFile: String,
        pageId: String,
        pageIds: Set<String>,
    ): LoadedPage = when (val read = readPageText(folderId, pageFile)) {
        PageRead.Missing -> LoadedPage(
            document = null,
            issues = listOf(
                PluginIssue(
                    PluginIssueCode.MISSING_PAGE_FILE,
                    "页面文件不存在：$pageFile",
                ),
            ),
        )

        is PageRead.Failure -> LoadedPage(
            document = null,
            issues = listOf(
                PluginIssue(
                    PluginIssueCode.INVALID_SCHEMA,
                    "页面 $pageId：${read.message}",
                ),
            ),
        )

        is PageRead.Success -> {
            val parsed = PluginPageParser.parse(read.text)
            val document = parsed.getOrNull()
            if (document == null) {
                LoadedPage(
                    document = null,
                    issues = listOf(
                        PluginIssue(
                            PluginIssueCode.INVALID_SCHEMA,
                            "页面 $pageId JSON 无法解析：" +
                                (parsed.exceptionOrNull()?.message ?: "未知错误"),
                        ),
                    ),
                )
            } else {
                val pageIssues = PluginPageValidator.validate(document, pageId, pageIds)
                LoadedPage(
                    document = document.takeIf { pageIssues.isEmpty() },
                    issues = pageIssues,
                )
            }
        }
    }

    private fun readPageText(folderId: String, file: String): PageRead {
        val stream = packages.open(folderId, file) ?: return PageRead.Missing
        return try {
            stream.use { input ->
                // InputStream.readNBytes 需要 API 33，这里手写有界读取以兼容 minSdk 26。
                val limit = PluginSchemaLimits.MAX_PAGE_BYTES
                val buffer = ByteArray(limit + 1)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read < 0) break
                    total += read
                }
                if (total > limit) {
                    PageRead.Failure("页面文件超过 ${limit / 1024} KB 上限")
                } else {
                    PageRead.Success(String(buffer, 0, total, Charsets.UTF_8))
                }
            }
        } catch (error: Exception) {
            PageRead.Failure("读取页面失败：${error.message ?: "未知错误"}")
        }
    }

    private sealed interface PageRead {
        data class Success(val text: String) : PageRead

        data object Missing : PageRead

        data class Failure(val message: String) : PageRead
    }

    private companion object {
        const val MANIFEST_FILE = "manifest.json"
        const val DEFAULT_READY_TIMEOUT_MS = 3_000L
    }
}
