package com.lifehub.app.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiModelCatalogTest {

    private class Capture {
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        var calls: Int = 0
    }

    private fun profile(
        baseUrl: String = "https://api.example.com/v1",
        wireFormat: AiWireFormat = AiWireFormat.OPENAI_CHAT,
    ) = AiProviderProfile(
        id = "p_test",
        name = "测试",
        baseUrl = baseUrl,
        model = "model",
        wireFormat = wireFormat,
    )

    private fun catalog(transport: AiModelListTransport) = AiModelCatalog(
        transport = transport,
        allowInsecure = false,
        timeoutMs = 1_000,
    )

    private fun debugCatalog(transport: AiModelListTransport) = AiModelCatalog(
        transport = transport,
        allowInsecure = true,
        timeoutMs = 1_000,
    )

    @Test
    fun parsesOpenAiModelList() = runBlocking {
        val capture = Capture()
        val result = catalog { url, headers, _ ->
            capture.url = url
            capture.headers = headers
            capture.calls++
            LlmHttpResponse(200, """{"data":[{"id":"b"},{"id":"a"},{"id":"a"}]}""")
        }.fetch(profile(), "sk-secret")

        assertEquals(listOf("a", "b"), result.getOrThrow())
        assertEquals("https://api.example.com/v1/models", capture.url)
        assertEquals("Bearer sk-secret", capture.headers["Authorization"])
    }

    @Test
    fun parsesGeminiModelNames() = runBlocking {
        val capture = Capture()
        val result = catalog { url, headers, _ ->
            capture.url = url
            capture.headers = headers
            LlmHttpResponse(
                200,
                """{"models":[{"name":"models/gemini-2.0-flash"},{"name":"models/gemini-2.5-flash"}]}""",
            )
        }.fetch(
            profile(
                baseUrl = "https://generativelanguage.googleapis.com/v1beta",
                wireFormat = AiWireFormat.GEMINI,
            ),
            "gemini-key",
        )

        assertEquals(listOf("gemini-2.0-flash", "gemini-2.5-flash"), result.getOrThrow())
        assertEquals("gemini-key", capture.headers["x-goog-api-key"])
        assertFalse(capture.url!!.contains("gemini-key"))
    }

    @Test
    fun sendsAnthropicHeaders() = runBlocking {
        val capture = Capture()
        catalog { _, headers, _ ->
            capture.headers = headers
            LlmHttpResponse(200, """{"data":[{"id":"claude-3-5-haiku-latest"}]}""")
        }.fetch(
            profile(
                baseUrl = "https://api.anthropic.com/v1",
                wireFormat = AiWireFormat.ANTHROPIC_MESSAGES,
            ),
            "sk-ant",
        )

        assertEquals("sk-ant", capture.headers["x-api-key"])
        assertEquals(ANTHROPIC_VERSION, capture.headers["anthropic-version"])
    }

    @Test
    fun requiresKeyForRemoteHost() = runBlocking {
        val capture = Capture()
        val result = catalog { _, _, _ ->
            capture.calls++
            LlmHttpResponse(200, """{"data":[{"id":"m"}]}""")
        }.fetch(profile(), null)

        assertEquals(AiLlmErrors.MISSING_KEY, result.exceptionOrNull()?.message)
        assertEquals(0, capture.calls)
    }

    @Test
    fun allowsLocalHostWithoutKey() = runBlocking {
        val capture = Capture()
        val result = debugCatalog { url, headers, _ ->
            capture.url = url
            capture.headers = headers
            LlmHttpResponse(200, """{"data":[{"id":"qwen2.5:7b"}]}""")
        }.fetch(
            profile(baseUrl = "http://127.0.0.1:11434/v1"),
            null,
        )

        assertEquals(listOf("qwen2.5:7b"), result.getOrThrow())
        assertFalse(capture.headers.containsKey("Authorization"))
    }

    @Test
    fun sanitizesHttpFailureWithoutLeakingKey() = runBlocking {
        val result = catalog { _, _, _ ->
            LlmHttpResponse(401, """{"error":{"message":"invalid key sk-secret"}}""")
        }.fetch(profile(), "sk-secret")

        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue(message.contains("鉴权失败"))
        assertFalse(message.contains("sk-secret"))
    }

    @Test
    fun reportsEmptyModelList() = runBlocking {
        val result = catalog { _, _, _ -> LlmHttpResponse(200, """{"data":[]}""") }
            .fetch(profile(), "sk-secret")

        assertEquals("服务商未返回模型列表", result.exceptionOrNull()?.message)
    }

    @Test
    fun rejectsInvalidEndpointWithoutRequest() = runBlocking {
        val capture = Capture()
        val result = catalog { _, _, _ ->
            capture.calls++
            LlmHttpResponse(200, "{}")
        }.fetch(profile(baseUrl = "http://api.example.com/v1"), "sk-secret")

        assertEquals(AiLlmErrors.INVALID_ENDPOINT, result.exceptionOrNull()?.message)
        assertEquals(0, capture.calls)
    }

    @Test
    fun reportsTransportFailure() = runBlocking {
        val result = catalog { _, _, _ -> error("boom sk-secret") }
            .fetch(profile(), "sk-secret")

        assertEquals(AiLlmErrors.UNREACHABLE, result.exceptionOrNull()?.message)
    }
}
