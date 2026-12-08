package com.lifehub.app.ai

import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.pluginapi.PluginStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiToolCatalogTest {

    private fun catalog(
        descriptorProvider: () -> List<com.lifehub.pluginapi.PluginDescriptor> = {
            listOf(aiDescriptor())
        },
        openAsset: (String, String, Int) -> String? = { _, path, _ ->
            if (path == "ai_tools.json") VALID_AI_TOOLS_FILE else null
        },
        quarantined: Boolean = false,
    ): AiToolCatalog = AiToolCatalog(
        descriptorProvider = descriptorProvider,
        quarantinedProvider = { quarantined },
        openAsset = openAsset,
        ioDispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun loadsValidToolIndexAndSchema() = runBlocking {
        val tools = catalog().catalog()

        val tool = tools.single()
        assertEquals("search_memos", tool.toolName)
        assertEquals("com_test_plugin__search_memos", tool.modelName)
        assertEquals(PluginToolRisk.READ_ONLY, tool.riskLevel)
        assertTrue(tool.inputSchemaJson.contains("\"query\""))
    }

    @Test
    fun skipsDisabledAndQuarantinedPlugins() = runBlocking {
        var opened = 0
        val open = { _: String, _: String, _: Int ->
            opened++
            VALID_AI_TOOLS_FILE
        }
        val disabled = catalog(
            descriptorProvider = { listOf(aiDescriptor(status = PluginStatus.DISABLED)) },
            openAsset = open,
        )
        val quarantined = catalog(
            openAsset = open,
            quarantined = true,
        )

        assertTrue(disabled.catalog().isEmpty())
        assertTrue(quarantined.catalog().isEmpty())
        assertEquals(0, opened)
    }

    @Test
    fun skipsInvalidOrMismatchedFile() = runBlocking {
        val mismatch = catalog(
            openAsset = { _, _, _ -> """{"version":1,"tools":[]}""" },
        )
        val invalidSchema = catalog(
            openAsset = { _, _, _ ->
                """{"version":1,"tools":[{"name":"search_memos","inputSchema":"bad"}]}"""
            },
        )

        assertTrue(mismatch.catalog().isEmpty())
        assertTrue(invalidSchema.catalog().isEmpty())
    }

    @Test
    fun cachesUntilPluginVersionChanges() = runBlocking {
        var opens = 0
        var descriptor = aiDescriptor()
        val catalog = catalog(
            descriptorProvider = { listOf(descriptor) },
            openAsset = { _, _, _ ->
                opens++
                VALID_AI_TOOLS_FILE
            },
        )

        catalog.catalog()
        catalog.catalog()
        assertEquals(1, opens)

        descriptor = aiDescriptor(manifest = aiManifest(version = "1.0.1"))
        catalog.catalog()
        assertEquals(2, opens)
    }

    @Test
    fun skipsModelNamesOverLimit() = runBlocking {
        val longId = "com." + "a".repeat(60)
        val manifest = aiManifest().copy(pluginId = longId)
        val descriptor = aiDescriptor(manifest = manifest, pluginId = longId)

        val tools = catalog(
            descriptorProvider = { listOf(descriptor) },
        ).catalog()

        assertTrue(tools.isEmpty())
    }
}
