package com.lifehub.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEndpointRulesTest {

    @Test
    fun appendsChatCompletionsToBaseUrl() {
        val url = AiEndpointRules.resolveChatCompletionsUrl(
            "https://api.example.com/v1",
            allowInsecure = false,
        ).getOrThrow()

        assertEquals("https://api.example.com/v1/chat/completions", url)
    }

    @Test
    fun keepsExplicitChatCompletionsPath() {
        val url = AiEndpointRules.resolveChatCompletionsUrl(
            "https://api.example.com/v1/chat/completions/",
            allowInsecure = false,
        ).getOrThrow()

        assertEquals("https://api.example.com/v1/chat/completions", url)
    }

    @Test
    fun rejectsPlainHttpByDefault() {
        val error = AiEndpointRules.validate(
            "http://api.example.com/v1",
            allowInsecure = false,
        )

        assertNotNull(error)
        assertTrue(error!!.contains("HTTPS"))
    }

    @Test
    fun allowsLoopbackHttpOnlyInDebug() {
        assertNull(
            AiEndpointRules.validate("http://127.0.0.1:8080/v1", allowInsecure = true),
        )
        assertNotNull(
            AiEndpointRules.validate("http://api.example.com/v1", allowInsecure = true),
        )
    }

    @Test
    fun rejectsCredentialsInUrl() {
        assertNotNull(
            AiEndpointRules.validate(
                "https://user:pass@api.example.com/v1",
                allowInsecure = false,
            ),
        )
    }

    @Test
    fun rejectsBlankOrInvalidUrl() {
        assertNotNull(AiEndpointRules.validate("", allowInsecure = false))
        assertNotNull(AiEndpointRules.validate("ftp://api.example.com", allowInsecure = false))
    }

    @Test
    fun appendsMessagesSuffixForAnthropic() {
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            AiEndpointRules.resolveAnthropicMessagesUrl(
                "https://api.anthropic.com/v1",
                allowInsecure = false,
            ).getOrThrow(),
        )
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            AiEndpointRules.resolveAnthropicMessagesUrl(
                "https://api.anthropic.com/v1/messages/",
                allowInsecure = false,
            ).getOrThrow(),
        )
    }

    @Test
    fun buildsGeminiGenerateContentUrl() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent",
            AiEndpointRules.resolveGeminiGenerateContentUrl(
                "https://generativelanguage.googleapis.com/v1beta",
                "gemini-2.0-flash",
                allowInsecure = false,
            ).getOrThrow(),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent",
            AiEndpointRules.resolveGeminiGenerateContentUrl(
                "https://generativelanguage.googleapis.com/v1beta",
                "models/gemini-2.0-flash",
                allowInsecure = false,
            ).getOrThrow(),
        )
    }

    @Test
    fun rejectsGeminiModelNameWithPathCharacters() {
        assertNotNull(
            AiEndpointRules.resolveGeminiGenerateContentUrl(
                "https://generativelanguage.googleapis.com/v1beta",
                "../secret",
                allowInsecure = false,
            ).exceptionOrNull(),
        )
        assertNotNull(
            AiEndpointRules.resolveGeminiGenerateContentUrl(
                "https://generativelanguage.googleapis.com/v1beta",
                "gemini/2.0-flash",
                allowInsecure = false,
            ).exceptionOrNull(),
        )
    }

    @Test
    fun appendsModelsSuffix() {
        assertEquals(
            "https://api.example.com/v1/models",
            AiEndpointRules.resolveModelsUrl(
                "https://api.example.com/v1",
                allowInsecure = false,
            ).getOrThrow(),
        )
        assertEquals(
            "https://api.example.com/v1/models",
            AiEndpointRules.resolveModelsUrl(
                "https://api.example.com/v1/models/",
                allowInsecure = false,
            ).getOrThrow(),
        )
    }

    @Test
    fun detectsLocalHosts() {
        assertTrue(AiEndpointRules.isLocalHost("http://127.0.0.1:11434/v1"))
        assertTrue(AiEndpointRules.isLocalHost("http://localhost:8080/v1"))
        assertFalse(AiEndpointRules.isLocalHost("https://api.example.com/v1"))
        assertFalse(AiEndpointRules.isLocalHost("not-a-url"))
    }
}
