package com.lifehub.app.plugins.testing

import com.lifehub.pluginapi.HostInfo
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginDataValidator
import com.lifehub.pluginapi.PluginManifest
import com.lifehub.pluginapi.PluginManifestParser
import com.lifehub.pluginapi.PluginManifestValidator
import com.lifehub.pluginapi.PluginNode
import com.lifehub.pluginapi.PluginPageDataContext
import com.lifehub.pluginapi.PluginPageDataHandler
import com.lifehub.pluginapi.PluginPageDataRequest
import com.lifehub.pluginapi.PluginPageDocument
import com.lifehub.pluginapi.PluginPageParser
import com.lifehub.pluginapi.PluginPageValidator
import com.lifehub.pluginapi.PluginStorage
import com.lifehub.pluginapi.collectActionRefs
import com.lifehub.pluginapi.dataSourceIds
import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 契约体检单条发现。
 */
data class ContractAuditIssue(
    val category: String,
    val target: String,
    val message: String,
) {
    override fun toString(): String = "[$category] $target: $message"
}

/**
 * 无头插件契约体检报告：无需打包安装 APK，在 JVM 单测中提前捕获
 * manifest、schema、资源缺失、未注册数据源/动作、以及宿主运行期限额越界等问题。
 */
data class PluginContractAuditReport(
    val pluginId: String,
    val auditedPages: List<String>,
    val auditedSources: List<String>,
    val issues: List<ContractAuditIssue>,
    val sourceSnapshots: Map<String, PluginDataResult> = emptyMap(),
) {
    val passed: Boolean get() = issues.isEmpty()

    /** 若存在任何问题，抛出汇总错误消息（适合在 JUnit 测试中直接调用）。 */
    fun assertPassed() {
        if (issues.isNotEmpty()) {
            val detail = issues.joinToString(separator = "\n") { "  - $it" }
            throw AssertionError(
                "插件「$pluginId」契约体检未通过（共 ${issues.size} 项问题）：\n$detail",
            )
        }
    }

    /** 将试跑得到的真实数据源快照导出为 JSON 文件，供电脑端 WebStage 本地预览/自动巡检直接加载。 */
    fun exportFixtures(outputDir: File): Map<String, File> {
        outputDir.mkdirs()
        val json = Json {
            prettyPrint = true
            encodeDefaults = true
        }
        return sourceSnapshots.mapValues { (sourceId, snapshot) ->
            val file = File(outputDir, "${sourceId.replace(Regex("[^a-zA-Z0-9_.-]"), "_")}.json")
            file.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
            file
        }
    }
}

/**
 * 通用无头插件契约体检器（宿主同源规则）。
 */
object PluginContractAuditor {

    /**
     * 完整体检一个插件资产目录 + 可选数据源/动作处理器。
     *
     * @param assetsRoot 插件资产根目录（内含 manifest.json、pages 与 web 子目录等）。
     * @param dataHandlers 已注册的数据源映射（key = sourceId），传入后会校验引用并试跑宿主同源限额检查。
     * @param actionIds 已注册的 Host actionId 集合，非空时会检查页面是否存在引用了未注册动作的按钮/节点。
     * @param sourceParams 每个数据源试跑时的默认参数，缺省为空 map。
     * @param storageFactory 试跑数据源时的内存存储工厂，默认每个数据源使用新的 [FakePluginStorage]。
     * @param sharedStorage 若提供共享存储实例，则所有数据源共用它（便于先灌种子数据再整体体检）。
     */
    fun audit(
        assetsRoot: File,
        dataHandlers: Map<String, PluginPageDataHandler> = emptyMap(),
        actionIds: Set<String> = emptySet(),
        sourceParams: Map<String, Map<String, String>> = emptyMap(),
        sharedStorage: PluginStorage? = null,
        storageFactory: () -> PluginStorage = { FakePluginStorage() },
        hostInfo: HostInfo = HostInfo(versionCode = 999, versionName = "dev"),
    ): PluginContractAuditReport {
        val issues = mutableListOf<ContractAuditIssue>()
        val auditedPages = mutableListOf<String>()
        val auditedSources = mutableListOf<String>()
        val snapshots = linkedMapOf<String, PluginDataResult>()

        val manifestFile = File(assetsRoot, "manifest.json")
        if (!manifestFile.isFile) {
            issues += ContractAuditIssue("manifest", "manifest.json", "缺少 manifest.json 文件")
            return PluginContractAuditReport(
                pluginId = assetsRoot.name,
                auditedPages = auditedPages,
                auditedSources = auditedSources,
                issues = issues,
            )
        }

        val manifest: PluginManifest = PluginManifestParser.parse(
            manifestFile.readText(Charsets.UTF_8),
        ).getOrElse { err ->
            issues += ContractAuditIssue("manifest", "manifest.json", "解析失败：${err.message}")
            return PluginContractAuditReport(
                pluginId = assetsRoot.name,
                auditedPages = auditedPages,
                auditedSources = auditedSources,
                issues = issues,
            )
        }

        PluginManifestValidator.validate(manifest, hostInfo).forEach { issue ->
            issues += ContractAuditIssue("manifest", manifest.pluginId, "${issue.code}: ${issue.message}")
        }

        manifest.art?.assetPaths()?.forEach { path ->
            checkAssetExists(assetsRoot, "manifest.art", path, issues)
        }

        val availablePageIds = manifest.pages.map { it.id }.toSet()
        val referencedSources = linkedSetOf<String>()
        val referencedHostActions = linkedSetOf<String>()
        val pageBySource = linkedMapOf<String, String>()

        manifest.pages.forEach { pageEntry ->
            val pageFile = File(assetsRoot, pageEntry.file)
            if (!pageFile.isFile) {
                issues += ContractAuditIssue("page", pageEntry.id, "页面文件不存在：${pageEntry.file}")
                return@forEach
            }
            val doc: PluginPageDocument = PluginPageParser.parse(
                pageFile.readText(Charsets.UTF_8),
            ).getOrElse { err ->
                issues += ContractAuditIssue("page", pageEntry.file, "解析失败：${err.message}")
                return@forEach
            }
            auditedPages += doc.pageId

            PluginPageValidator.validate(doc, pageEntry.id, availablePageIds).forEach { issue ->
                issues += ContractAuditIssue("schema", pageEntry.file, "${issue.code}: ${issue.message}")
            }

            doc.backgroundAsset?.let { asset ->
                checkAssetExists(assetsRoot, pageEntry.file, asset, issues)
            }
            collectStaticAssetPaths(doc.nodes).forEach { asset ->
                checkAssetExists(assetsRoot, pageEntry.file, asset, issues)
            }

            doc.dataSourceIds().forEach { srcId ->
                referencedSources += srcId
                pageBySource.putIfAbsent(srcId, doc.pageId)
            }
            doc.collectActionRefs().forEach { ref ->
                if (ref.startsWith("host:")) {
                    referencedHostActions += ref.removePrefix("host:")
                }
            }
        }

        if (dataHandlers.isNotEmpty()) {
            referencedSources.filterNot { it in dataHandlers }.forEach { missing ->
                issues += ContractAuditIssue("binding", missing, "页面引用了未注册的数据源：$missing")
            }
        }
        if (actionIds.isNotEmpty()) {
            referencedHostActions.filterNot { it in actionIds }.forEach { missing ->
                issues += ContractAuditIssue("binding", missing, "页面引用了未注册的动作：$missing")
            }
        }

        val assetReader: (String) -> String? = { relPath ->
            val target = File(assetsRoot, relPath)
            if (target.isFile) target.readText(Charsets.UTF_8) else null
        }

        dataHandlers.forEach { (sourceId, handler) ->
            auditedSources += sourceId
            val storage = sharedStorage ?: storageFactory()
            val request = PluginPageDataRequest(
                pluginId = manifest.pluginId,
                pageId = pageBySource[sourceId] ?: manifest.entryPage,
                sourceId = sourceId,
                params = sourceParams[sourceId].orEmpty(),
            )
            val rawResult = runCatching {
                handler.load(
                    PluginPageDataContext(
                        request = request,
                        storage = storage,
                        assetReader = assetReader,
                    ),
                )
            }.getOrElse { err ->
                issues += ContractAuditIssue(
                    "data-runtime",
                    sourceId,
                    "试跑抛出异常：${err.javaClass.simpleName}: ${err.message}",
                )
                return@forEach
            }

            val validated = runCatching {
                PluginDataValidator.validate(rawResult)
            }.getOrElse { err ->
                issues += ContractAuditIssue(
                    "data-limit",
                    sourceId,
                    "违反宿主运行期协议限额：${err.message}",
                )
                return@forEach
            }

            if (validated.isError) {
                issues += ContractAuditIssue(
                    "data-error",
                    sourceId,
                    "数据源返回错误态：${validated.emptyTitle} / ${validated.emptyMessage}",
                )
            }
            checkDynamicResultAssets(assetsRoot, sourceId, validated, issues)
            snapshots[sourceId] = validated
        }

        return PluginContractAuditReport(
            pluginId = manifest.pluginId,
            auditedPages = auditedPages,
            auditedSources = auditedSources,
            issues = issues,
            sourceSnapshots = snapshots,
        )
    }

    private fun checkAssetExists(
        assetsRoot: File,
        owner: String,
        relPath: String,
        issues: MutableList<ContractAuditIssue>,
    ) {
        val file = File(assetsRoot, relPath)
        if (!file.isFile) {
            issues += ContractAuditIssue("asset", owner, "声明的静态资源文件不存在：$relPath")
        }
    }

    private fun collectStaticAssetPaths(nodes: List<PluginNode>): List<String> = buildList {
        fun visit(list: List<PluginNode>) {
            list.forEach { node ->
                when (node) {
                    is PluginNode.WebStage -> add(node.entryAsset)
                    is PluginNode.Section -> visit(node.children)
                    is PluginNode.Row -> visit(node.children)
                    is PluginNode.When -> visit(node.children)
                    is PluginNode.Pane -> {
                        visit(node.primary)
                        visit(node.secondary)
                    }
                    else -> Unit
                }
            }
        }
        visit(nodes)
    }

    private fun checkDynamicResultAssets(
        assetsRoot: File,
        sourceId: String,
        result: PluginDataResult,
        issues: MutableList<ContractAuditIssue>,
    ) {
        result.items.forEach { item ->
            item.coverAsset?.let { checkAssetExists(assetsRoot, "source:$sourceId/item:${item.id}", it, issues) }
            item.leadingArtAsset?.let { checkAssetExists(assetsRoot, "source:$sourceId/item:${item.id}", it, issues) }
        }
        result.motionBoard?.let { board ->
            board.backgroundAsset?.let { checkAssetExists(assetsRoot, "source:$sourceId/motionBoard", it, issues) }
            board.items.forEach { item ->
                item.artAsset?.let { checkAssetExists(assetsRoot, "source:$sourceId/motionItem:${item.id}", it, issues) }
            }
        }
        result.book?.let { book ->
            book.deskAsset?.let { checkAssetExists(assetsRoot, "source:$sourceId/book", it, issues) }
            book.coverAsset?.let { checkAssetExists(assetsRoot, "source:$sourceId/book", it, issues) }
            book.pages.forEach { page ->
                page.paperAsset?.let { checkAssetExists(assetsRoot, "source:$sourceId/bookPage:${page.id}", it, issues) }
                page.headerArtAsset?.let { checkAssetExists(assetsRoot, "source:$sourceId/bookPage:${page.id}", it, issues) }
                page.stickers.forEach { sticker ->
                    checkAssetExists(assetsRoot, "source:$sourceId/bookSticker:${sticker.id}", sticker.artAsset, issues)
                }
            }
        }
    }
}
