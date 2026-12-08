package com.lifehub.app.ai

import com.lifehub.aiharness.PluginToolDescriptor
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.pluginapi.PluginAiToolLimits
import com.lifehub.pluginapi.PluginAiToolManifestValidator
import com.lifehub.pluginapi.PluginAiToolsFileParser
import com.lifehub.pluginapi.PluginAiToolsFileValidator
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * 静态 AI 工具目录。
 *
 * 只读取 manifest 索引与 `ai_tools.json`，不启动插件进程；APK 插件由
 * ApkPluginPackageSource 直接读已签名 APK 的 assets。目录按插件版本缓存，
 * 插件升级后自动失效。解析或集合不一致时只跳过该插件的 AI 能力。
 */
class AiToolCatalog(
    private val descriptorProvider: () -> List<PluginDescriptor>,
    private val quarantinedProvider: (String) -> Boolean = { false },
    private val openAsset: (pluginId: String, path: String, limit: Int) -> String?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val log: (String) -> Unit = {},
) {

    private data class CacheKey(
        val pluginId: String,
        val version: String,
        val file: String,
    )

    private data class CacheEntry(
        val key: CacheKey,
        val tools: List<PluginToolDescriptor>,
    )

    private val cache = mutableMapOf<String, CacheEntry>()

    suspend fun catalog(): List<PluginToolDescriptor> = withContext(ioDispatcher) {
        descriptorProvider()
            .asSequence()
            .filter { it.status == PluginStatus.ENABLED }
            .filterNot { quarantinedProvider(it.pluginId) }
            .flatMap { load(it).asSequence() }
            .toList()
    }

    @Synchronized
    fun invalidate(pluginId: String) {
        cache.remove(pluginId)
    }

    @Synchronized
    fun invalidateAll() {
        cache.clear()
    }

    @Synchronized
    private fun load(descriptor: PluginDescriptor): List<PluginToolDescriptor> {
        val manifest = descriptor.manifest ?: return emptyList()
        if (manifest.aiTools.isEmpty()) return emptyList()
        val file = manifest.aiToolsFile ?: return emptyList()

        val key = CacheKey(
            pluginId = descriptor.pluginId,
            version = manifest.version,
            file = file,
        )
        cache[descriptor.pluginId]?.let { cached ->
            if (cached.key == key) return cached.tools
        }

        val indexValidation = PluginAiToolManifestValidator.validate(manifest)
        if (!indexValidation.isValid) {
            log(
                "ai_tools_index_invalid plugin=${descriptor.pluginId} " +
                    "issues=${indexValidation.issues.size}",
            )
            return emptyList()
        }

        val raw = openAsset(descriptor.pluginId, file, PluginAiToolLimits.MAX_FILE_BYTES)
            ?: return emptyList()
        val fileValidation = PluginAiToolsFileValidator.validate(manifest, raw)
        if (!fileValidation.isValid) {
            log(
                "ai_tools_file_invalid plugin=${descriptor.pluginId} " +
                    "issues=${fileValidation.issues.size}",
            )
            return emptyList()
        }
        val document = PluginAiToolsFileParser.parse(raw).getOrNull() ?: return emptyList()
        val definitions = document.tools.associateBy { it.name }

        val tools = manifest.aiTools.mapNotNull { declared ->
            val definition = definitions[declared.name] ?: return@mapNotNull null
            val risk = PluginToolRisk.fromManifest(declared.riskLevel) ?: return@mapNotNull null
            val schema = definition.inputSchema as? JsonObject ?: return@mapNotNull null
            val modelName = modelName(descriptor.pluginId, declared.name)
            if (!MODEL_NAME_PATTERN.matches(modelName)) {
                log(
                    "ai_tools_model_name_invalid plugin=${descriptor.pluginId} " +
                        "tool=${declared.name}",
                )
                return@mapNotNull null
            }
            PluginToolDescriptor(
                pluginId = descriptor.pluginId,
                toolName = declared.name,
                modelName = modelName,
                description = declared.description,
                riskLevel = risk,
                inputSchemaJson = schema.toString(),
            )
        }
        cache[descriptor.pluginId] = CacheEntry(key, tools)
        return tools
    }

    private fun modelName(pluginId: String, toolName: String): String {
        val slug = pluginId.replace('.', '_').replace('-', '_')
        return "${slug}__$toolName"
    }

    private companion object {
        val MODEL_NAME_PATTERN = Regex("^[a-zA-Z0-9_-]{1,64}$")
    }
}
