package com.lifehub.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProvidersTest {

    @Test
    fun presetEndpointsResolveToChatCompletions() {
        assertEquals(
            "https://api.siliconflow.cn/v1/chat/completions",
            AiEndpointRules.resolveChatCompletionsUrl(
                AiProviders.siliconFlow.baseUrl,
                allowInsecure = false,
            ).getOrThrow(),
        )
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiEndpointRules.resolveChatCompletionsUrl(
                AiProviders.deepSeek.baseUrl,
                allowInsecure = false,
            ).getOrThrow(),
        )
    }

    @Test
    fun matchesPresetByEndpointIgnoringTrailingSlash() {
        assertEquals(
            AiProviders.SILICON_FLOW_ID,
            AiProviders.match("https://api.siliconflow.cn/v1/")?.id,
        )
        assertEquals(
            AiProviders.DEEPSEEK_ID,
            AiProviders.match("https://api.deepseek.com/v1")?.id,
        )
        assertNull(AiProviders.match("https://api.example.com/v1"))
        assertNull(AiProviders.match(""))
    }

    @Test
    fun modelIdsAreUniqueAndNonBlank() {
        AiProviders.all.forEach { provider ->
            val ids = provider.models.map { it.id }
            assertTrue(provider.displayName, ids.isNotEmpty())
            assertTrue(provider.displayName, ids.size == ids.toSet().size)
            ids.forEach { id -> assertTrue(provider.displayName, id.isNotBlank()) }
        }
    }

    @Test
    fun reasonerIsMarkedAsNotSupportingTools() {
        val reasoner = AiProviders.deepSeek.models.single { it.id == "deepseek-reasoner" }
        assertFalse(reasoner.supportsTools)

        val chat = AiProviders.deepSeek.models.single { it.id == "deepseek-chat" }
        assertTrue(chat.supportsTools)
    }

    @Test
    fun presetIdsAreUnique() {
        val ids = AiProviders.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun presetsCoverEveryWireFormat() {
        assertEquals(
            AiWireFormat.entries.toSet(),
            AiProviders.all.map { it.wireFormat }.toSet(),
        )
    }

    @Test
    fun presetProtocolsResolveToTheirEndpoints() {
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            AiEndpointRules.resolveAnthropicMessagesUrl(
                AiProviders.anthropic.baseUrl,
                allowInsecure = false,
            ).getOrThrow(),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent",
            AiEndpointRules.resolveGeminiGenerateContentUrl(
                AiProviders.gemini.baseUrl,
                AiProviders.gemini.models.first().id,
                allowInsecure = false,
            ).getOrThrow(),
        )
    }

    @Test
    fun everyPresetPassesProfileValidation() {
        AiProviders.all.forEach { preset ->
            val profile = AiProviderProfile(
                id = "p_${preset.id}",
                name = preset.displayName,
                baseUrl = preset.baseUrl,
                model = preset.models.first().id,
                wireFormat = preset.wireFormat,
                presetId = preset.id,
            )
            assertNull(preset.id, AiEndpointRules.validateProfile(profile, allowInsecure = true))
        }
    }

    @Test
    fun localPresetUsesLoopbackHost() {
        assertTrue(AiEndpointRules.isLocalHost(AiProviders.ollama.baseUrl))
    }
}
