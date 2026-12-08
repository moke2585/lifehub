package com.lifehub.app.ai

import com.lifehub.aiharness.PluginToolDescriptor
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.pluginapi.PluginAiTool
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginManifest
import com.lifehub.pluginapi.PluginPage
import com.lifehub.pluginapi.PluginStatus

internal const val TEST_AI_PLUGIN_ID = "com.test.plugin"

internal const val VALID_INPUT_SCHEMA =
    """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}"""

internal const val VALID_AI_TOOLS_FILE =
    """{"version":1,"tools":[{"name":"search_memos","inputSchema":$VALID_INPUT_SCHEMA}]}"""

internal fun aiManifest(
    tools: List<PluginAiTool> = listOf(
        PluginAiTool("search_memos", "搜索备忘", "read_only"),
    ),
    version: String = "1.0.0",
    file: String? = "ai_tools.json",
): PluginManifest = PluginManifest(
    pluginId = TEST_AI_PLUGIN_ID,
    name = "测试插件",
    version = version,
    publisher = "测试",
    minHostVersion = 1,
    pluginSdkVersion = 1,
    entryPage = "home",
    pages = listOf(PluginPage("home", "首页", "pages/home.json")),
    aiTools = tools,
    aiToolsFile = file,
)

internal fun aiDescriptor(
    status: PluginStatus = PluginStatus.ENABLED,
    manifest: PluginManifest? = aiManifest(),
    pluginId: String = TEST_AI_PLUGIN_ID,
): PluginDescriptor = PluginDescriptor(
    pluginId = pluginId,
    displayName = "测试插件",
    manifest = manifest,
    status = status,
)

internal fun aiTool(
    name: String = "search_memos",
    risk: PluginToolRisk = PluginToolRisk.READ_ONLY,
    modelName: String = "com_test_plugin__$name",
    schema: String = VALID_INPUT_SCHEMA,
): PluginToolDescriptor = PluginToolDescriptor(
    pluginId = TEST_AI_PLUGIN_ID,
    toolName = name,
    modelName = modelName,
    description = "测试工具",
    riskLevel = risk,
    inputSchemaJson = schema,
)

internal class FakeAiToolGrants(
    var pluginEnabled: Boolean = false,
    val toolGrants: MutableSet<String> = mutableSetOf(),
) : AiToolGrantStore {

    override fun isPluginEnabled(pluginId: String): Boolean = pluginEnabled

    override fun grantedToolNames(pluginId: String): Set<String> = toolGrants.toSet()

    override fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        pluginEnabled = enabled
    }

    override fun setToolGranted(pluginId: String, toolName: String, granted: Boolean) {
        if (granted) {
            toolGrants += toolName
        } else {
            toolGrants -= toolName
        }
    }

    override fun revokeAll(pluginId: String) {
        pluginEnabled = false
        toolGrants.clear()
    }
}
