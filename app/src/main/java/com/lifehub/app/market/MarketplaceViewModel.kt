package com.lifehub.app.market

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lifehub.app.LifeHubApplication
import com.lifehub.app.market.index.PluginIndexSnapshot
import com.lifehub.app.market.install.ApkInstallEvent
import com.lifehub.app.market.install.ApkInstallStatusBus
import com.lifehub.app.market.install.VerifiedApk
import com.lifehub.app.plugin.PluginRegistryState
import com.lifehub.app.plugin.runtime.index.IndexedPlugin
import com.lifehub.app.plugin.runtime.index.PluginIndex
import com.lifehub.app.plugin.runtime.version.PluginVersion
import com.lifehub.app.plugin.zip.PluginImportPreview
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginSource
import com.lifehub.pluginapi.PluginStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MarketplaceViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as LifeHubApplication
    private val registry = app.pluginRegistry
    private val repository = app.pluginIndexRepository
    private val installer = app.marketplaceInstaller

    private val _state = MutableStateFlow(MarketplaceState())
    val state: StateFlow<MarketplaceState> = _state.asStateFlow()

    private var latestIndex: PluginIndex? = null
    private var awaitingInstall = false
    private var pendingPermissionApk: VerifiedApk? = null

    private val releaseLookup = app.pluginReleaseLookup

    /** pluginId → 插件仓库最新 Release 版本，用于提示先于索引同步的更新。 */
    private var releaseVersions: Map<String, String> = emptyMap()
    private var lastRefreshAttempt = 0L
    private var checkingReleases = false

    init {
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) { repository.loadCached() }
            apply(snapshot)
            refresh()
        }
        viewModelScope.launch {
            registry.state.collect { rebuildEntries() }
        }
        viewModelScope.launch {
            ApkInstallStatusBus.events.collect { event ->
                if (event == null) return@collect
                when (event) {
                    is ApkInstallEvent.Success -> {
                        awaitingInstall = false
                        pendingPermissionApk = null
                        viewModelScope.launch {
                            withContext(Dispatchers.IO) {
                                app.apkPluginSource.refresh()
                                app.ledgerApkMigration.migrateIfNeeded()
                                app.travelApkMigration.migrateIfNeeded()
                            }
                            registry.reload()
                            rebuildEntries()
                            _state.update {
                                it.copy(operation = MarketOperation.Done("插件已安装"))
                            }
                        }
                    }

                    is ApkInstallEvent.Failure -> {
                        awaitingInstall = false
                        _state.update {
                            it.copy(operation = MarketOperation.Failed(event.message))
                        }
                    }
                }
                ApkInstallStatusBus.consume()
            }
        }
    }

    fun refresh() {
        if (_state.value.refreshing) return
        lastRefreshAttempt = System.currentTimeMillis()
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) { repository.refresh() }
            apply(snapshot, refreshing = false)
            refreshReleaseVersions(force = true)
        }
    }

    /** 从系统安装器或权限设置返回时调用。 */
    fun onResume() {
        app.apkPluginSource.refresh()
        rebuildEntries()
        // 索引最多每 5 分钟自动拉取一次，避免每次返回都请求网络。
        if (!_state.value.refreshing &&
            System.currentTimeMillis() - lastRefreshAttempt > INDEX_REFRESH_INTERVAL_MS
        ) {
            refresh()
        }
        val pending = pendingPermissionApk
        if (pending != null && installer.canRequestPackageInstalls()) {
            _state.update { it.copy(operation = MarketOperation.ApkConfirm(pending)) }
            return
        }
        if (!awaitingInstall) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                app.apkPluginSource.refresh()
                app.ledgerApkMigration.migrateIfNeeded()
                app.travelApkMigration.migrateIfNeeded()
            }
            registry.reload()
            rebuildEntries()
            awaitingInstall = false
            if (_state.value.operation is MarketOperation.Working) {
                _state.update { it.copy(operation = MarketOperation.Done("插件已安装")) }
            }
        }
    }

    fun retryPendingApk() {
        val pending = pendingPermissionApk ?: return
        if (installer.canRequestPackageInstalls()) {
            _state.update { it.copy(operation = MarketOperation.ApkConfirm(pending)) }
        }
    }

    fun install(entry: MarketEntry) {
        if (!entry.canInstall) return
        if (_state.value.operation is MarketOperation.Working) return
        if (registry.plugin(entry.plugin.pluginId)?.source == PluginSource.BUILT_IN &&
            !entry.plugin.isApk
        ) {
            _state.update {
                it.copy(operation = MarketOperation.Failed("与内置插件 ID 冲突，不能从市场安装"))
            }
            return
        }
        val pluginId = entry.plugin.pluginId
        _state.update {
            it.copy(operation = MarketOperation.Working(pluginId, MarketPhase.DOWNLOADING))
        }
        viewModelScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                if (entry.plugin.isApk) {
                    installer.prepareApk(entry.plugin).map { Prepared.Apk(it) }
                } else {
                    installer.inspectZip(entry.plugin).map { Prepared.Zip(it) }
                }
            }
            prepared.fold(
                onSuccess = { value ->
                    when (value) {
                        is Prepared.Zip -> _state.update {
                            it.copy(operation = MarketOperation.ZipPreview(value.preview))
                        }

                        is Prepared.Apk -> if (installer.canRequestPackageInstalls()) {
                            _state.update {
                                it.copy(operation = MarketOperation.ApkConfirm(value.verified))
                            }
                        } else {
                            pendingPermissionApk = value.verified
                            _state.update {
                                it.copy(
                                    operation = MarketOperation.NeedsInstallPermission(value.verified),
                                )
                            }
                        }
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            operation = MarketOperation.Failed(
                                error.message ?: "安装准备失败",
                            ),
                        )
                    }
                },
            )
        }
    }

    fun confirmZipPreview() {
        val preview = (_state.value.operation as? MarketOperation.ZipPreview)?.preview ?: return
        _state.update {
            it.copy(operation = MarketOperation.Working(preview.pluginId, MarketPhase.INSTALLING))
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { installer.commitZip(preview) }
            result.fold(
                onSuccess = { installed ->
                    app.pluginArtRepository.invalidate(installed.pluginId)
                    registry.reload()
                    if (registry.plugin(installed.pluginId)?.status == PluginStatus.UNINSTALLED) {
                        registry.reinstall(installed.pluginId)
                    }
                    rebuildEntries()
                    _state.update {
                        it.copy(
                            operation = MarketOperation.Done(
                                "已安装 ${installed.displayName} ${installed.version}",
                            ),
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(operation = MarketOperation.Failed(error.message ?: "安装失败"))
                    }
                },
            )
        }
    }

    fun cancelZipPreview() {
        val preview = (_state.value.operation as? MarketOperation.ZipPreview)?.preview ?: return
        installer.discardZip(preview)
        _state.update { it.copy(operation = MarketOperation.Idle) }
    }

    fun confirmApk() {
        val verified = (_state.value.operation as? MarketOperation.ApkConfirm)?.verified ?: return
        _state.update {
            it.copy(
                operation = MarketOperation.Working(
                    verified.entry.pluginId,
                    MarketPhase.INSTALLING,
                ),
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { installer.installApk(verified) }
            if (result.isSuccess) {
                awaitingInstall = true
                pendingPermissionApk = null
            } else {
                _state.update {
                    it.copy(
                        operation = MarketOperation.Failed(
                            result.exceptionOrNull()?.message ?: "无法启动系统安装器",
                        ),
                    )
                }
            }
        }
    }

    fun dismissOperation() {
        when (val operation = _state.value.operation) {
            is MarketOperation.ZipPreview -> installer.discardZip(operation.preview)
            is MarketOperation.ApkConfirm -> pendingPermissionApk = null
            is MarketOperation.NeedsInstallPermission -> pendingPermissionApk = null
            else -> Unit
        }
        _state.update { it.copy(operation = MarketOperation.Idle) }
    }

    private fun apply(snapshot: PluginIndexSnapshot, refreshing: Boolean = false) {
        latestIndex = snapshot.index
        _state.update {
            it.copy(
                entries = buildEntries(snapshot.index),
                source = snapshot.source,
                fetchedAt = snapshot.fetchedAt,
                offline = snapshot.offline,
                error = snapshot.error,
                loading = false,
                refreshing = refreshing,
            )
        }
        refreshReleaseVersions(force = false)
    }

    /** 查询已索引 APK 插件仓库的最新 Release；结果只影响“待索引更新”提示。 */
    private fun refreshReleaseVersions(force: Boolean) {
        val index = latestIndex ?: return
        if (checkingReleases) return
        val apkPlugins = index.plugins.filter { it.isApk && it.repo.isNotBlank() }
        if (apkPlugins.isEmpty()) return
        checkingReleases = true
        viewModelScope.launch {
            val versions = withContext(Dispatchers.IO) {
                apkPlugins.mapNotNull { plugin ->
                    releaseLookup.latestVersion(plugin.repo, force)?.let { plugin.pluginId to it }
                }.toMap()
            }
            checkingReleases = false
            if (versions != releaseVersions) {
                releaseVersions = versions
                rebuildEntries()
            }
        }
    }

    private fun rebuildEntries() {
        val index = latestIndex ?: return
        _state.update { it.copy(entries = buildEntries(index)) }
    }

    private fun buildEntries(index: PluginIndex): List<MarketEntry> {
        val descriptors = (registry.state.value as? PluginRegistryState.Ready)
            ?.plugins
            .orEmpty()
        val indexedIds = index.plugins.mapTo(mutableSetOf()) { it.pluginId }
        val indexedEntries = index.plugins.map { plugin ->
            val descriptor = descriptors.firstOrNull { it.pluginId == plugin.pluginId }
            if (descriptor?.source == PluginSource.BUILT_IN && !plugin.isApk) {
                MarketEntry(
                    plugin = plugin,
                    status = MarketStatus.CONFLICT,
                    installedVersion = descriptor.manifest?.version,
                    note = "与内置插件 ID 冲突",
                )
            } else if (plugin.isApk) {
                apkEntry(plugin, descriptor)
            } else {
                zipEntry(plugin, descriptor)
            }
        }
        // 离线安装或本地调试的插件不在网络索引中，仍应在市场可见。
        val localEntries = descriptors
            .filter { descriptor ->
                descriptor.pluginId !in indexedIds &&
                    descriptor.source != PluginSource.BUILT_IN &&
                    descriptor.manifest != null
            }
            .sortedBy { it.pluginId }
            .map { descriptor -> localEntry(descriptor) }
        return indexedEntries + localEntries
    }

    private fun localEntry(descriptor: PluginDescriptor): MarketEntry {
        val manifest = requireNotNull(descriptor.manifest)
        return MarketEntry(
            plugin = IndexedPlugin(
                pluginId = descriptor.pluginId,
                name = descriptor.displayName,
                version = manifest.version,
                artifactType = if (descriptor.source == PluginSource.EXTERNAL_APK) {
                    "apk"
                } else {
                    "lhplugin"
                },
                url = "",
                sha256 = "",
                signerSha256 = "",
                minHostVersion = manifest.minHostVersion,
                pluginSdkVersion = manifest.pluginSdkVersion,
                capabilities = manifest.capabilities.map { it.id },
                repo = "",
            ),
            status = MarketStatus.UP_TO_DATE,
            installedVersion = manifest.version,
        )
    }

    private fun apkEntry(plugin: IndexedPlugin, descriptor: PluginDescriptor?): MarketEntry {
        if (descriptor?.source == PluginSource.EXTERNAL_ZIP) {
            return MarketEntry(
                plugin = plugin,
                status = MarketStatus.CONFLICT,
                installedVersion = descriptor.manifest?.version,
                note = "已安装同 ID 的声明式插件",
            )
        }
        val handle = app.apkPluginSource.installedHandle(plugin.pluginId)
        val installedVersion = descriptor?.manifest?.version
        val awaitingVersion = awaitingIndexVersion(plugin, installedVersion)
        if (handle == null) {
            return MarketEntry(
                plugin = plugin,
                status = if (awaitingVersion != null) {
                    MarketStatus.AWAITING_INDEX
                } else {
                    MarketStatus.NOT_INSTALLED
                },
                installedVersion = null,
                note = awaitingVersion?.let { "GitHub 已发布 $it，等待索引同步" }
                    ?: if (descriptor?.source == PluginSource.BUILT_IN) {
                        "安装后替代内置版本"
                    } else {
                        null
                    },
            )
        }
        val indexVersionCode = plugin.versionCode
        val status = when {
            handle.signerFingerprint != plugin.signerSha256 -> MarketStatus.SIGNER_MISMATCH
            awaitingVersion != null -> MarketStatus.AWAITING_INDEX
            indexVersionCode != null && indexVersionCode > handle.versionCode ->
                MarketStatus.UPDATE_AVAILABLE

            indexVersionCode != null && indexVersionCode < handle.versionCode ->
                MarketStatus.INDEX_OLDER

            else -> MarketStatus.UP_TO_DATE
        }
        return MarketEntry(
            plugin = plugin,
            status = status,
            installedVersion = installedVersion,
            note = when (status) {
                MarketStatus.SIGNER_MISMATCH -> "签名者与已安装版本不一致"
                MarketStatus.AWAITING_INDEX -> "GitHub 已发布 $awaitingVersion，等待索引同步"
                else -> null
            },
        )
    }

    /** GitHub 版本高于索引且高于已安装版本时，返回该版本号。 */
    private fun awaitingIndexVersion(
        plugin: IndexedPlugin,
        installedVersion: String?,
    ): String? {
        val latest = releaseVersions[plugin.pluginId] ?: return null
        if (!PluginVersion.isNewer(latest, plugin.version)) return null
        if (installedVersion != null && !PluginVersion.isNewer(latest, installedVersion)) {
            return null
        }
        return latest
    }

    private fun zipEntry(plugin: IndexedPlugin, descriptor: PluginDescriptor?): MarketEntry {
        val installedManifest = descriptor?.manifest
        if (descriptor?.source == PluginSource.EXTERNAL_APK) {
            return MarketEntry(
                plugin = plugin,
                status = MarketStatus.CONFLICT,
                installedVersion = installedManifest?.version,
                note = if (installedManifest != null) {
                    "已安装同 ID 的 APK 插件"
                } else {
                    "存在同 ID 的 APK 插件占位"
                },
            )
        }
        val installedVersion = descriptor?.manifest?.version
            ?: return MarketEntry(plugin, MarketStatus.NOT_INSTALLED)
        val pinned = app.pluginSignerStore.fingerprint(plugin.pluginId)
        if (pinned != null && pinned != plugin.signerSha256) {
            return MarketEntry(
                plugin = plugin,
                status = MarketStatus.SIGNER_MISMATCH,
                installedVersion = installedVersion,
                note = "签名者与已安装版本不一致",
            )
        }
        val status = when {
            PluginVersion.compare(plugin.version, installedVersion) > 0 ->
                MarketStatus.UPDATE_AVAILABLE

            PluginVersion.compare(plugin.version, installedVersion) < 0 ->
                MarketStatus.INDEX_OLDER

            else -> MarketStatus.UP_TO_DATE
        }
        return MarketEntry(plugin, status, installedVersion)
    }

    private sealed interface Prepared {
        data class Apk(val verified: VerifiedApk) : Prepared

        data class Zip(val preview: PluginImportPreview) : Prepared
    }

    private companion object {
        const val INDEX_REFRESH_INTERVAL_MS = 5L * 60 * 1000
    }
}
