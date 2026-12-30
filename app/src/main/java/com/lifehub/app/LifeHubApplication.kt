package com.lifehub.app

import android.app.Application
import com.lifehub.aiharness.AiConversationEngine
import com.lifehub.aiharness.LlmClient
import com.lifehub.aiharness.PluginToolExecutor
import com.lifehub.app.ai.AiAuditStore
import com.lifehub.app.ai.AiConfirmationStore
import com.lifehub.app.ai.AiConversationStore
import com.lifehub.app.ai.AiModelCatalog
import com.lifehub.app.ai.AiSecretStore
import com.lifehub.app.ai.AiSettingsStore
import com.lifehub.app.ai.AiToolAuthorizer
import com.lifehub.app.ai.AiToolCatalog
import com.lifehub.app.ai.AiToolGrantStore
import com.lifehub.app.ai.AiToolRefreshBus
import com.lifehub.app.ai.AiWireFormat
import com.lifehub.app.ai.AnthropicMessagesLlmClient
import com.lifehub.app.ai.GeminiLlmClient
import com.lifehub.app.ai.KeystoreAiSecretStore
import com.lifehub.app.ai.OpenAiCompatibleLlmClient
import com.lifehub.app.ai.PluginToolExecutorImpl
import com.lifehub.app.ai.RoutingLlmClient
import com.lifehub.app.ai.SharedPreferencesAiConfirmationStore
import com.lifehub.app.ai.SharedPreferencesAiConversationStore
import com.lifehub.app.ai.SharedPreferencesAiToolGrantStore
import com.lifehub.app.ai.SharedPreferencesAiPreferences
import com.lifehub.app.backup.PluginBackupManager
import com.lifehub.app.backup.ExternalPluginBackup
import com.lifehub.app.capability.PluginCapabilityBroker
import com.lifehub.app.capability.PluginCapabilityGrantStore
import com.lifehub.app.capability.SharedPreferencesCapabilityGrantStore
import com.lifehub.app.core.AppLog
import com.lifehub.app.host.focus.HostFocusGuard
import com.lifehub.app.host.lan.AndroidLanForegroundController
import com.lifehub.app.host.overlay.HostOverlayManager
import com.lifehub.app.host.lan.LanPluginEventInvoker
import com.lifehub.app.host.lan.LanSessionManager
import com.lifehub.app.host.schedule.PluginScheduleManager
import com.lifehub.app.data.PluginStorageFactory
import com.lifehub.app.data.SqlitePluginStorageFactory
import com.lifehub.app.market.download.ArtifactDownloader
import com.lifehub.app.market.index.BundledPluginIndex
import com.lifehub.app.market.index.HttpIndexClient
import com.lifehub.app.market.index.PluginIndexCache
import com.lifehub.app.market.index.PluginIndexRepository
import com.lifehub.app.market.index.PluginReleaseLookup
import com.lifehub.app.market.install.MarketplaceInstaller
import com.lifehub.app.plugin.AssetPluginPackageSource
import com.lifehub.app.plugin.CompositePluginPackageSource
import com.lifehub.app.plugin.PluginActionDispatcher
import com.lifehub.app.plugin.PluginDataDispatcher
import com.lifehub.app.plugin.PluginHealthMonitor
import com.lifehub.app.plugin.PluginPackageSource
import com.lifehub.app.plugin.PluginRegistry
import com.lifehub.app.plugin.PluginRegistryState
import com.lifehub.app.plugin.PluginTabPreferenceStore
import com.lifehub.app.plugin.SharedPreferencesPluginHealthStore
import com.lifehub.app.plugin.SharedPreferencesPluginStateStore
import com.lifehub.app.plugin.SharedPreferencesPluginTabPreferenceStore
import com.lifehub.app.plugin.ZipPluginPackageSource
import com.lifehub.app.plugin.apk.ApkPluginPackageSource
import com.lifehub.app.plugin.art.PluginArtRepository
import com.lifehub.app.plugin.apk.LedgerApkMigration
import com.lifehub.app.plugin.apk.SharedPreferencesMigrationStateStore
import com.lifehub.app.plugin.apk.TravelApkMigration
import com.lifehub.app.plugin.apk.TravelLegacyMigration
import com.lifehub.app.plugin.zip.PluginZipImporter
import com.lifehub.app.plugin.zip.SharedPreferencesPluginSignerStore
import com.lifehub.app.plugins.FirstPartyPluginHandlers
import com.lifehub.app.update.AppUpdateManager
import com.lifehub.pluginapi.HostInfo
import com.lifehub.pluginapi.PluginApiVersion
import com.lifehub.pluginapi.PluginLifecycleEvent
import com.lifehub.pluginapi.PluginLifecycleHandler
import com.lifehub.pluginapi.PluginPathRules
import com.lifehub.pluginapi.PluginSource
import com.lifehub.pluginapi.PluginStatus
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.lifehub.app.backup.AutoBackupManager

class LifeHubApplication : Application() {

    private val hostInfo: HostInfo
        get() = HostInfo(
            versionCode = BuildConfig.VERSION_CODE,
            versionName = BuildConfig.VERSION_NAME,
            pluginApiMajor = PluginApiVersion.MAJOR,
        )

    private val builtInPluginSource: AssetPluginPackageSource by lazy {
        AssetPluginPackageSource(assets)
    }

    private val externalPluginSource: ZipPluginPackageSource by lazy {
        ZipPluginPackageSource(pluginsDir)
    }

    val apkPluginSource: ApkPluginPackageSource by lazy {
        ApkPluginPackageSource(
            context = this,
            log = { message -> AppLog.event(AppLog.Category.PLUGIN, message) },
            signerStore = pluginSignerStore,
        )
    }

    /** 宿主自动更新检查（GitHub Release）。 */
    val appUpdateManager: AppUpdateManager by lazy { AppUpdateManager(this) }

    /** 插件仓库最新 Release 查询，用于市场提示先于签名索引的更新。 */
    val pluginReleaseLookup: PluginReleaseLookup by lazy { PluginReleaseLookup() }

    private val migrationStateStore: SharedPreferencesMigrationStateStore by lazy {
        SharedPreferencesMigrationStateStore(
            getSharedPreferences(MIGRATION_PREFERENCES, MODE_PRIVATE),
        )
    }

    val ledgerApkMigration: LedgerApkMigration by lazy {
        LedgerApkMigration(
            state = migrationStateStore,
            storageFactory = pluginStorageFactory,
            installedFirstInstallTime = {
                apkPluginSource.installedHandle(LedgerApkMigration.PLUGIN_ID)?.firstInstallTime
            },
            exportPayload = { apkPluginSource.exportBackup(LedgerApkMigration.PLUGIN_ID) },
            importPayload = { payload ->
                apkPluginSource.importBackup(LedgerApkMigration.PLUGIN_ID, payload)
            },
            log = { message -> AppLog.event(AppLog.Category.PLUGIN, message) },
        )
    }

    val travelApkMigration: TravelApkMigration by lazy {
        TravelApkMigration(
            state = migrationStateStore,
            storageFactory = pluginStorageFactory,
            installedFirstInstallTime = {
                apkPluginSource.installedHandle(TravelApkMigration.PLUGIN_ID)?.firstInstallTime
            },
            exportPayload = { apkPluginSource.exportBackup(TravelApkMigration.PLUGIN_ID) },
            importPayload = { payload ->
                apkPluginSource.importBackup(TravelApkMigration.PLUGIN_ID, payload)
            },
            log = { message -> AppLog.event(AppLog.Category.PLUGIN, message) },
        )
    }

    val pluginPackages: PluginPackageSource by lazy {
        CompositePluginPackageSource(
            listOf(builtInPluginSource, externalPluginSource, apkPluginSource),
        )
    }

    private val bundledPluginIndex: BundledPluginIndex by lazy {
        BundledPluginIndex(assets)
    }

    val pluginIndexRepository: PluginIndexRepository by lazy {
        PluginIndexRepository(
            client = HttpIndexClient(),
            cache = PluginIndexCache(File(filesDir, MARKET_INDEX_DIR)),
            bundledRegistry = bundledPluginIndex::registryBytes,
            publicKey = bundledPluginIndex::publicKey,
            indexUrl = BuildConfig.PLUGIN_INDEX_URL,
            signatureUrl = BuildConfig.PLUGIN_INDEX_SIGNATURE_URL,
        )
    }

    private val pluginStateStore: SharedPreferencesPluginStateStore by lazy {
        SharedPreferencesPluginStateStore(
            getSharedPreferences(PLUGIN_STATE_PREFERENCES, MODE_PRIVATE),
        )
    }

    val pluginRegistry: PluginRegistry by lazy {
        PluginRegistry(
            packages = pluginPackages,
            stateStore = pluginStateStore,
            hostInfo = hostInfo,
            lifecycleHandler = PluginLifecycleHandler { pluginId, event ->
                AppLog.event(AppLog.Category.PLUGIN, "lifecycle_${event.name}", pluginId)
                if (event == PluginLifecycleEvent.DISABLE ||
                    event == PluginLifecycleEvent.UNINSTALL ||
                    event == PluginLifecycleEvent.INSTALL ||
                    event == PluginLifecycleEvent.DELETE_DATA
                ) {
                    lanSessionManager.stopPlugin(pluginId)
                }
            },
            quarantinedProvider = { pluginId -> pluginHealthMonitor.isQuarantined(pluginId) },
            log = { message -> AppLog.event(AppLog.Category.PLUGIN, message) },
            onReload = {
                prunePluginArtCache()
                reconcileLanSessions()
            },
        )
    }

    private fun reconcileLanSessions() {
        val enabledApkIds = (pluginRegistry.state.value as? PluginRegistryState.Ready)
            ?.plugins
            .orEmpty()
            .filter { it.status == PluginStatus.ENABLED && it.source == PluginSource.EXTERNAL_APK }
            .map { it.pluginId }
            .toSet()
        lanSessionManager.stopPluginsNotIn(enabledApkIds)
    }

    /** 插件美术资源（图标与页面顶部背景）的读取、安全解码与缓存。 */
    val pluginArtRepository: PluginArtRepository by lazy {
        PluginArtRepository(
            readAsset = { pluginId, path, limit ->
                pluginPackages.readAsset(pluginId, path, limit)
            },
            log = { message -> AppLog.event(AppLog.Category.PLUGIN, message) },
        )
    }

    private fun prunePluginArtCache() {
        val ready = pluginRegistry.state.value as? PluginRegistryState.Ready ?: return
        val versions = ready.plugins
            .mapNotNull { descriptor ->
                descriptor.manifest?.version?.let { version -> descriptor.pluginId to version }
            }
            .toMap()
        pluginArtRepository.prune(versions)
    }

    val pluginSignerStore: SharedPreferencesPluginSignerStore by lazy {
        SharedPreferencesPluginSignerStore(
            getSharedPreferences(SIGNER_PREFERENCES, MODE_PRIVATE),
        )
    }

    val pluginZipImporter: PluginZipImporter by lazy {
        PluginZipImporter(
            pluginsDir = pluginsDir,
            importDir = File(filesDir, IMPORT_DIR),
            hostInfo = hostInfo,
            signerStore = pluginSignerStore,
            // 内置与已安装 APK 插件保留自己的 ID，ZIP 不能覆盖。
            builtInPluginIds = {
                (builtInPluginSource.pluginIds() + apkPluginSource.pluginIds()).toSet()
            },
        )
    }

    val artifactDownloader: ArtifactDownloader by lazy {
        ArtifactDownloader(File(cacheDir, MARKET_DOWNLOAD_DIR))
    }

    val marketplaceInstaller: MarketplaceInstaller by lazy {
        MarketplaceInstaller(
            context = this,
            downloader = artifactDownloader,
            zipImporter = pluginZipImporter,
            apkPluginSource = apkPluginSource,
        )
    }

    private val pluginsDir: File
        get() = File(filesDir, EXTERNAL_PLUGIN_DIR)

    val capabilityGrants: PluginCapabilityGrantStore by lazy {
        SharedPreferencesCapabilityGrantStore(
            getSharedPreferences(CAPABILITY_PREFERENCES, MODE_PRIVATE),
        )
    }

    val pluginTabPreferences: PluginTabPreferenceStore by lazy {
        SharedPreferencesPluginTabPreferenceStore(
            getSharedPreferences(TAB_PREFERENCES, MODE_PRIVATE),
        )
    }

    val pluginHealthMonitor: PluginHealthMonitor by lazy {
        PluginHealthMonitor(
            store = SharedPreferencesPluginHealthStore(
                getSharedPreferences(HEALTH_PREFERENCES, MODE_PRIVATE),
            ),
            onQuarantine = { pluginId ->
                pluginRegistry.setEnabled(pluginId, false)
                capabilityGrants.revokeAll(pluginId)
                aiToolGrants.revokeAll(pluginId)
                runCatching { lanSessionManager.stopPlugin(pluginId) }
                AppLog.event(AppLog.Category.PLUGIN, "plugin_quarantined", pluginId)
            },
        )
    }

    val pluginStorageFactory: PluginStorageFactory by lazy {
        SqlitePluginStorageFactory(
            context = this,
            migrations = mapOf(TravelApkMigration.PLUGIN_ID to TravelLegacyMigration),
            onMigrationFailure = { pluginId, error ->
                AppLog.error(
                    category = AppLog.Category.DATA,
                    event = "data_migration_failed",
                    errorCode = pluginId,
                    throwable = error,
                )
                pluginHealthMonitor.quarantine(pluginId)
            },
        )
    }

    val capabilityBroker: PluginCapabilityBroker by lazy {
        PluginCapabilityBroker(
            descriptorProvider = { pluginId -> pluginRegistry.plugin(pluginId) },
            grants = capabilityGrants,
            quarantinedProvider = { pluginId -> pluginHealthMonitor.isQuarantined(pluginId) },
        )
    }

    /** 定时通知调度：按插件声明排闹钟，到点回调插件并由宿主统一发送通知。 */
    val pluginScheduleManager: PluginScheduleManager by lazy {
        PluginScheduleManager(
            context = this,
            apkPluginSource = apkPluginSource,
            registry = pluginRegistry,
            capabilityBroker = capabilityBroker,
            scope = migrationScope,
            log = { message -> AppLog.event(AppLog.Category.PLUGIN, message) },
        )
    }

    /** 局域网双人联机会话：受控传输、前台保活与异步事件投递。 */
    internal val lanSessionManager: LanSessionManager by lazy {
        LanSessionManager(
            eventInvoker = LanPluginEventInvoker { pluginId, request ->
                apkPluginSource.callLanEvent(pluginId, request)
            },
            refreshPublisher = aiToolRefreshBus::publish,
            foregroundController = AndroidLanForegroundController(this),
            scope = migrationScope,
            log = { message -> AppLog.event(AppLog.Category.PLUGIN, message) },
        )
    }

    val aiToolGrants: AiToolGrantStore by lazy {
        SharedPreferencesAiToolGrantStore(
            getSharedPreferences(AI_TOOL_PREFERENCES, MODE_PRIVATE),
        )
    }

    val aiToolRefreshBus: AiToolRefreshBus by lazy { AiToolRefreshBus() }

    val aiSettings: AiSettingsStore by lazy {
        AiSettingsStore(
            preferences = SharedPreferencesAiPreferences(
                getSharedPreferences(AI_SETTINGS_PREFERENCES, MODE_PRIVATE),
            ),
            allowInsecure = BuildConfig.DEBUG,
        )
    }

    /** 刷新服务商的可用模型列表。 */
    val aiModelCatalog: AiModelCatalog by lazy {
        AiModelCatalog(allowInsecure = BuildConfig.DEBUG)
    }

    val aiSecretStore: AiSecretStore by lazy {
        KeystoreAiSecretStore(getSharedPreferences(AI_SECRET_PREFERENCES, MODE_PRIVATE))
    }

    /** 进程内审计缓冲，仅保存调用元数据；设置页可查看与清空。 */
    val aiAuditStore: AiAuditStore by lazy { AiAuditStore() }

    /** 待确认写操作，进程重建后恢复确认卡片。 */
    val aiConfirmationStore: AiConfirmationStore by lazy {
        SharedPreferencesAiConfirmationStore(
            getSharedPreferences(AI_CONFIRMATION_PREFERENCES, MODE_PRIVATE),
        )
    }

    val aiToolCatalog: AiToolCatalog by lazy {
        AiToolCatalog(
            descriptorProvider = {
                (pluginRegistry.state.value as? PluginRegistryState.Ready)?.plugins.orEmpty()
            },
            quarantinedProvider = { pluginId -> pluginHealthMonitor.isQuarantined(pluginId) },
            openAsset = { pluginId, path, limit ->
                val descriptor = pluginRegistry.plugin(pluginId)
                if (descriptor?.source == PluginSource.EXTERNAL_APK) {
                    apkPluginSource.readAsset(pluginId, path, limit)
                        ?.toString(Charsets.UTF_8)
                } else {
                    pluginPackages.open(pluginId, path)?.use { input ->
                        readBoundedText(input, limit)
                    }
                }
            },
            log = { message -> AppLog.event(AppLog.Category.PLUGIN, message) },
        )
    }

    val aiToolAuthorizer: AiToolAuthorizer by lazy {
        AiToolAuthorizer(
            descriptorProvider = { pluginId -> pluginRegistry.plugin(pluginId) },
            grants = aiToolGrants,
            quarantinedProvider = { pluginId -> pluginHealthMonitor.isQuarantined(pluginId) },
        )
    }

    val aiToolExecutor: PluginToolExecutor by lazy {
        PluginToolExecutorImpl(
            catalogProvider = aiToolCatalog::catalog,
            authorizer = aiToolAuthorizer,
            invoke = { request -> apkPluginSource.callAiTool(request) },
            onRefresh = aiToolRefreshBus::publish,
            audit = { event ->
                // 审计入库统一由 AiConversationEngine 负责（含用户拒绝事件），这里仅写诊断日志避免双记。
                AppLog.event(
                    AppLog.Category.PLUGIN,
                    "ai_tool_${if (event.success) "ok" else "fail"} " +
                        "plugin=${event.pluginId} tool=${event.toolName} " +
                        "risk=${event.riskLevel} confirmed=${event.confirmed} " +
                        "error=${event.errorCode?.name ?: "-"} " +
                        "durationMs=${event.durationMs}",
                )
            },
            log = { message -> AppLog.event(AppLog.Category.PLUGIN, message) },
        )
    }

    val aiLlmClient: LlmClient by lazy {
        val settings = aiSettings::current
        val apiKey = { aiSecretStore.apiKey(settings().profileId) }
        RoutingLlmClient(
            settingsProvider = settings,
            clients = mapOf(
                AiWireFormat.OPENAI_CHAT to OpenAiCompatibleLlmClient(
                    settingsProvider = settings,
                    apiKeyProvider = apiKey,
                    allowInsecure = BuildConfig.DEBUG,
                ),
                AiWireFormat.ANTHROPIC_MESSAGES to AnthropicMessagesLlmClient(
                    settingsProvider = settings,
                    apiKeyProvider = apiKey,
                    allowInsecure = BuildConfig.DEBUG,
                ),
                AiWireFormat.GEMINI to GeminiLlmClient(
                    settingsProvider = settings,
                    apiKeyProvider = apiKey,
                    allowInsecure = BuildConfig.DEBUG,
                ),
            ),
        )
    }

    /** 会话持久化存储：由宿主持有，确保设置页清空与聊天页恢复操作同一份存储。 */
    val aiConversationStore: AiConversationStore by lazy {
        SharedPreferencesAiConversationStore(
            getSharedPreferences(AI_CONVERSATION_PREFERENCES, MODE_PRIVATE),
        )
    }

    /** 会话状态由宿主持有，关闭聊天页后仍保留；设置页可清空。 */
    val aiConversationEngine: AiConversationEngine by lazy {
        AiConversationEngine(
            executor = aiToolExecutor,
            llm = aiLlmClient,
            audit = aiAuditStore::record,
        )
    }

    // 只读插件包内资产，用于内置地图与图片导出等静态数据；同时支持内置与外部 ZIP。
    private val pluginAssetReader: (String, String) -> String? = { pluginId, path ->
        if (!PluginPathRules.isSafeRelativePath(path)) {
            null
        } else {
            runCatching {
                pluginPackages.open(pluginId, path)
                    ?.bufferedReader()
                    ?.use { it.readText() }
            }.getOrNull()
        }
    }

    val pluginActions: PluginActionDispatcher by lazy {
        PluginActionDispatcher(
            handlers = FirstPartyPluginHandlers.actionHandlers,
            capabilities = capabilityBroker,
            storages = pluginStorageFactory,
            health = pluginHealthMonitor,
            assetReader = pluginAssetReader,
            external = apkPluginSource::dispatchAction,
        )
    }

    val pluginDataDispatcher: PluginDataDispatcher by lazy {
        PluginDataDispatcher(
            handlers = FirstPartyPluginHandlers.dataHandlers,
            capabilities = capabilityBroker,
            storages = pluginStorageFactory,
            health = pluginHealthMonitor,
            assetReader = pluginAssetReader,
            external = apkPluginSource::dispatchData,
        )
    }

    val backupManager: PluginBackupManager by lazy {
        PluginBackupManager(
            pluginProvider = {
                (pluginRegistry.state.value as? PluginRegistryState.Ready)?.plugins.orEmpty()
            },
            storageProvider = { descriptor ->
                pluginStorageFactory.forPlugin(
                    descriptor.pluginId,
                    descriptor.manifest?.dataSchemaVersion ?: 1,
                )
            },
            appVersion = BuildConfig.VERSION_NAME,
            hostVersionCode = BuildConfig.VERSION_CODE,
            externalBackup = object : ExternalPluginBackup {
                override fun export(pluginId: String): String? =
                    apkPluginSource.exportBackup(pluginId)

                override fun import(pluginId: String, payload: String) {
                    apkPluginSource.importBackup(pluginId, payload).getOrThrow()
                }

                override fun recordCount(pluginId: String): Int? =
                    apkPluginSource.backupRecordCount(pluginId)
            },
        )
    }

    val autoBackupManager: AutoBackupManager by lazy {
        AutoBackupManager(this, backupManager)
    }

    private val migrationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun readBoundedText(input: InputStream, limit: Int): String? {
        val buffer = ByteArray(limit + 1)
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return if (total > limit) null else String(buffer, 0, total, Charsets.UTF_8)
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.event(AppLog.Category.STARTUP, "application_created")
        // 兜底恢复上次强制专注期间进程被杀残留的勿扰模式。
        HostFocusGuard.recoverDndIfNeeded(this)
        // 初始化宿主通用悬浮窗前后台感知。
        HostOverlayManager.init(this)
        // 尽早发现插件，避免无 UI 进程（闹钟、宿主服务）因注册表未加载而拒单。
        migrationScope.launch {
            pluginRegistry.load()
            // 插件数据就绪后检查定期自动本地备份（未到期会立即返回）。
            runCatching { autoBackupManager.backupIfDue() }
        }
        appUpdateManager.check(force = false)
        // 闹钟不跨进程保留以外的场景（首次授权、插件设置变更）在这里补一次排程。
        pluginScheduleManager.syncAllAsync()
        migrationScope.launch {
            val changed = listOf(
                ledgerApkMigration.migrateIfNeeded().getOrNull()?.changed == true,
                travelApkMigration.migrateIfNeeded().getOrNull()?.changed == true,
            ).any { it }
            if (changed) pluginRegistry.reload()
        }
    }

    private companion object {
        const val PLUGIN_STATE_PREFERENCES = "plugin_state"
        const val CAPABILITY_PREFERENCES = "plugin_capabilities"
        const val AI_TOOL_PREFERENCES = "ai_tool_grants"
        const val AI_SETTINGS_PREFERENCES = "ai_settings"
        const val AI_SECRET_PREFERENCES = "ai_secrets"
        const val AI_CONFIRMATION_PREFERENCES = "ai_confirmations"
        const val AI_CONVERSATION_PREFERENCES = "lifehub_ai_conversation"
        const val TAB_PREFERENCES = "plugin_tabs"
        const val HEALTH_PREFERENCES = "plugin_health"
        const val SIGNER_PREFERENCES = "plugin_signers"
        const val MIGRATION_PREFERENCES = "plugin_migrations"
        const val EXTERNAL_PLUGIN_DIR = "plugins"
        const val IMPORT_DIR = "plugin_import"
        const val MARKET_INDEX_DIR = "market_index"
        const val MARKET_DOWNLOAD_DIR = "market_downloads"
    }
}
