package com.lifehub.app.plugin

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lifehub.app.LifeHubApplication
import com.lifehub.app.host.media.HostAmbientAudioManager
import com.lifehub.app.host.media.PluginUserMediaStore
import com.lifehub.app.host.overlay.HostOverlayManager
import com.lifehub.app.plugin.apk.ApkLaunchBlock
import com.lifehub.app.plugin.zip.PluginImportResult
import com.lifehub.pluginapi.PluginActionRequest
import com.lifehub.pluginapi.PluginCapability
import com.lifehub.pluginapi.PluginActionResult as ActionExecutionResult
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginPageDataRequest
import com.lifehub.pluginapi.PluginSource
import com.lifehub.pluginapi.PluginStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 已启用插件升级后新增、尚未授权的待确认能力。 */
data class CapabilityUpgrade(
    val pluginId: String,
    val displayName: String,
    val addedCapabilities: List<PluginCapability>,
)

class PluginRegistryViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as LifeHubApplication
    private val registry = app.pluginRegistry
    private val grants = app.capabilityGrants
    private val aiToolGrants = app.aiToolGrants
    private val tabPreferences = app.pluginTabPreferences
    private val health = app.pluginHealthMonitor
    private val importer = app.pluginZipImporter

    val state: StateFlow<PluginRegistryState> = registry.state
    val quarantinedIds: StateFlow<Set<String>> = health.quarantinedIds

    /** 已安装但被系统限制启动的 APK 插件。 */
    val apkLaunchBlocks: StateFlow<List<ApkLaunchBlock>> = app.apkPluginSource.launchBlocks

    private val _standaloneIds = MutableStateFlow(tabPreferences.standalonePluginIds())
    val standaloneIds: StateFlow<Set<String>> = _standaloneIds.asStateFlow()

    private val _importState = MutableStateFlow<PluginImportUiState>(PluginImportUiState.Idle)
    val importState: StateFlow<PluginImportUiState> = _importState.asStateFlow()

    /** AI 写工具成功后按插件递增，用于刷新主页 Widget 与已打开的插件页面。 */
    private val _aiRefreshTokens = MutableStateFlow<Map<String, Int>>(emptyMap())
    val aiRefreshTokens: StateFlow<Map<String, Int>> = _aiRefreshTokens.asStateFlow()

    /** 插件升级后新增但尚未授权的待确认能力；确认前这些新能力的调用会被拒绝。 */
    private val _capabilityUpgrades = MutableStateFlow<List<CapabilityUpgrade>>(emptyList())
    val capabilityUpgrades: StateFlow<List<CapabilityUpgrade>> = _capabilityUpgrades.asStateFlow()

    init {
        viewModelScope.launch {
            registry.state.collect { refreshCapabilityUpgrades(it) }
        }
        viewModelScope.launch { registry.load() }
        viewModelScope.launch {
            app.aiToolRefreshBus.events.collect { event ->
                _aiRefreshTokens.value = _aiRefreshTokens.value.toMutableMap().apply {
                    this[event.pluginId] = (this[event.pluginId] ?: 0) + 1
                }
            }
        }
    }

    /** 用户从系统权限页返回后，重新发现插件并刷新注册表。 */
    fun retryApkDiscovery() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { app.apkPluginSource.refresh() }
            registry.reload()
        }
    }

    fun inspectPluginZip(uri: Uri) {
        (_importState.value as? PluginImportUiState.Preview)?.let { importer.discard(it.preview) }
        viewModelScope.launch {
            _importState.value = PluginImportUiState.Inspecting
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { importer.inspect(it) }
                        ?: PluginImportResult.Failure("无法读取所选文件")
                }.getOrElse { error ->
                    PluginImportResult.Failure(
                        "读取插件包失败：${error.message ?: "未知错误"}",
                    )
                }
            }
            _importState.value = when (result) {
                is PluginImportResult.Ready -> PluginImportUiState.Preview(result.preview)
                is PluginImportResult.Failure -> PluginImportUiState.Failed(result.message)
                is PluginImportResult.Installed -> PluginImportUiState.Failed("插件包状态异常")
            }
        }
    }

    fun confirmPluginImport() {
        val preview = (_importState.value as? PluginImportUiState.Preview)?.preview ?: return
        viewModelScope.launch {
            _importState.value = PluginImportUiState.Importing
            when (val result = withContext(Dispatchers.IO) { importer.commit(preview) }) {
                is PluginImportResult.Installed -> {
                    app.pluginArtRepository.invalidate(result.pluginId)
                    registry.reload()
                    // 重新导入已卸载的插件等同于安装，恢复为“未启用”而不是继续留在卸载状态。
                    if (registry.plugin(result.pluginId)?.status == PluginStatus.UNINSTALLED) {
                        registry.reinstall(result.pluginId)
                    }
                    _importState.value = PluginImportUiState.Installed(
                        displayName = result.displayName,
                        version = result.version,
                    )
                }

                is PluginImportResult.Failure -> {
                    _importState.value = PluginImportUiState.Failed(result.message)
                }

                is PluginImportResult.Ready -> {
                    _importState.value = PluginImportUiState.Failed("插件包状态异常")
                }
            }
        }
    }

    fun cancelPluginImport() {
        (_importState.value as? PluginImportUiState.Preview)?.let { importer.discard(it.preview) }
        _importState.value = PluginImportUiState.Idle
    }

    fun dismissImportState() {
        when (val state = _importState.value) {
            is PluginImportUiState.Preview -> importer.discard(state.preview)
            is PluginImportUiState.Failed, is PluginImportUiState.Installed -> Unit
            else -> return
        }
        _importState.value = PluginImportUiState.Idle
    }

    /**
     * 启用前授予 manifest 声明的全部能力。调用方必须先展示能力清单并取得用户确认。
     */
    fun enablePlugin(pluginId: String) {
        val descriptor = registry.plugin(pluginId) ?: return
        health.clear(pluginId)
        val capabilityIds = descriptor.manifest
            ?.capabilities
            ?.map { it.id }
            ?.toSet()
            .orEmpty()
        grants.grant(pluginId, capabilityIds)
        val result = registry.setEnabled(pluginId, true)
        if (result is PluginActionResult.Failure) {
            grants.revokeAll(pluginId)
            aiToolGrants.revokeAll(pluginId)
        }
    }

    fun disablePlugin(pluginId: String) {
        registry.setEnabled(pluginId, false)
        grants.revokeAll(pluginId)
        aiToolGrants.revokeAll(pluginId)
    }

    /** 同意插件升级新增的能力：把 manifest 声明的全部能力写入授权并移出待确认队列。 */
    fun acceptCapabilityUpgrade(pluginId: String) {
        val descriptor = registry.plugin(pluginId) ?: return
        val capabilityIds = descriptor.manifest
            ?.capabilities
            ?.map { it.id }
            ?.toSet()
            .orEmpty()
        grants.grant(pluginId, capabilityIds)
        _capabilityUpgrades.value = _capabilityUpgrades.value.filterNot { it.pluginId == pluginId }
    }

    /** 不同意新增能力：停用插件并撤销全部授权，保持禁用。 */
    fun declineCapabilityUpgrade(pluginId: String) {
        disablePlugin(pluginId)
        _capabilityUpgrades.value = _capabilityUpgrades.value.filterNot { it.pluginId == pluginId }
    }

    /** 重新计算：已启用插件的 manifest 中，哪些能力不在已授权集合里（升级新增）。 */
    private fun refreshCapabilityUpgrades(state: PluginRegistryState) {
        val ready = state as? PluginRegistryState.Ready ?: return
        _capabilityUpgrades.value = ready.plugins.mapNotNull { descriptor ->
            if (descriptor.status != PluginStatus.ENABLED) return@mapNotNull null
            val capabilities = descriptor.manifest?.capabilities.orEmpty()
            if (capabilities.isEmpty()) return@mapNotNull null
            val granted = grants.grantedCapabilities(descriptor.pluginId)
            val added = capabilities.filter { it.id !in granted }
            if (added.isEmpty()) {
                null
            } else {
                CapabilityUpgrade(
                    pluginId = descriptor.pluginId,
                    displayName = descriptor.displayName,
                    addedCapabilities = added,
                )
            }
        }
    }

    fun uninstallPlugin(pluginId: String) {
        val descriptor = registry.plugin(pluginId) ?: return
        grants.revokeAll(pluginId)
        aiToolGrants.revokeAll(pluginId)
        health.clear(pluginId)
        app.pluginArtRepository.invalidate(pluginId)
        HostAmbientAudioManager.stopForPlugin(app, pluginId)
        HostOverlayManager.hide(pluginId)
        PluginUserMediaStore.clearPlugin(app, pluginId)
        if (descriptor.source == PluginSource.EXTERNAL_APK) {
            // APK 插件由系统包管理器卸载；卸载后市场刷新即可看到未安装。
            app.apkPluginSource.requestUninstall(pluginId)
        } else {
            registry.uninstall(pluginId)
        }
    }

    fun reinstallPlugin(pluginId: String) {
        health.clear(pluginId)
        app.pluginArtRepository.invalidate(pluginId)
        registry.reinstall(pluginId)
    }

    /**
     * 永久删除插件数据，不改变插件的安装/启用状态。由 UI 二次确认后调用。
     */
    suspend fun deletePluginData(pluginId: String): String = withContext(Dispatchers.IO) {
        val descriptor = registry.plugin(pluginId)
            ?: return@withContext "插件不存在：$pluginId"
        val dataSchemaVersion = descriptor.manifest?.dataSchemaVersion ?: 1
        runCatching {
            app.pluginStorageFactory.forPlugin(pluginId, dataSchemaVersion).clear()
            HostAmbientAudioManager.stopForPlugin(app, pluginId)
            PluginUserMediaStore.clearPlugin(app, pluginId)
        }.fold(
            onSuccess = {
                app.pluginArtRepository.invalidate(pluginId)
                "已删除插件数据"
            },
            onFailure = { error -> "删除失败：${error.message ?: "未知错误"}" },
        )
    }

    fun grantedCapabilities(pluginId: String): Set<String> =
        grants.grantedCapabilities(pluginId)

    fun setStandalone(pluginId: String, standalone: Boolean) {
        tabPreferences.setStandalone(pluginId, standalone)
        _standaloneIds.value = tabPreferences.standalonePluginIds()
    }

    suspend fun dispatchAction(request: PluginActionRequest): ActionExecutionResult =
        app.pluginActions.dispatch(request)

    suspend fun loadPluginData(
        pluginId: String,
        pageId: String,
        sourceId: String,
        params: Map<String, String>,
        offset: Int = 0,
    ): PluginDataResult = app.pluginDataDispatcher.load(
        PluginPageDataRequest(
            pluginId = pluginId,
            pageId = pageId,
            sourceId = sourceId,
            params = params,
            offset = offset,
        ),
    )
}
