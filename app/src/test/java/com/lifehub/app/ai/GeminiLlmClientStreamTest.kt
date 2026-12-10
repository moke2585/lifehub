package com.lifehub.app.ai

import com.lifehub.aiharness.LlmMessage
import com.lifehub.aiharness.LlmRequest
import com.lifehub.aiharness.LlmResponse
import com.lifehub.aiharness.LlmToolCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gemini streamGenerateContent 流式：分片文本、functionCall 收集与模型名校验。 */
class GeminiLlmClientStreamTest {

    private class Capture {
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        var body: String = ""
        var calls: Int = 0
    }

    private val settings = AiSettings(
        enabled = true,
        baseUrl = "https://generativelanguage.googleapis.com/v1beta",
        model = "gemini-2.0-flash",
        wireFormat = AiWireFormat.GEMINI,
    )

    private val request = LlmRequest(
        systemPrompt = "system",
        messages = listOf(LlmMessage.User("你好")),
        tools = emptyList(),
    )

    private fun client(
        lines: List<String>,
        capture: Capture = Capture(),
        status: Int = 200,
        apiKey: String? = "goog-secret",
        config: AiSettings = settings,
        throwAfterLines: Boolean = false,
    ) = GeminiLlmClient(
        settingsProvider = { config },
        apiKeyProvider = { apiKey },
        streamTransport = { url, headers, body, _, stop, onLine ->
            capture.calls++
            capture.url = url
            capture.headers = headers
            capture.body = String(body, Charsets.UTF_8)
            when {
                status !in 200..299 -> LlmHttpResponse(status, """{"error":{"message":"bad"}}""")
                else -> {
                    lines.forEach { line -> if (!stop()) onLine(line) }
                    if (throwAfterLines) throw java.io.IOException("connection reset")
                    LlmHttpResponse(status, null)
                }
            }
        },
        allowInsecure = false,
    )

    @Test
    fun streamsTextAndFunctionCalls() = runBlocking {
        val capture = Capture()
        val deltas = mutableListOf<String>()
        val result = client(
            lines = listOf(
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"你\"}]}}]}",
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"好\"}," +
                    "{\"functionCall\":{\"name\":\"com_test__search\",\"args\":{\"q\":\"报销\"}}}]}}]}",
            ),
            capture = capture,
        ).stream(request, { deltas += it }) as LlmResponse.Assistant

        assertEquals(listOf("你", "好"), deltas)
        assertEquals("你好", result.text)
        assertEquals(
            listOf(LlmToolCall("gemini_call_1", "com_test__search", """{"q":"报销"}""")),
            result.toolCalls,
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:streamGenerateContent?alt=sse",
            capture.url,
        )
        assertEquals("goog-secret", capture.headers["x-goog-api-key"])
        assertEquals("text/event-stream", capture.headers["Accept"])
        assertTrue(capture.body.contains("systemInstruction"))
    }

    @Test
    fun parsesWholeBodyWhenProviderIgnoresStream() = runBlocking {
        val deltas = mutableListOf<String>()
        val result = client(
            lines = listOf("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"整段\"}]}}]}"),
        ).stream(request, { deltas += it })

        assertTrue(deltas.isEmpty())
        assertEquals("整段", (result as LlmResponse.Assistant).text)
    }

    @Test
    fun rejectsModelWithPathCharactersWithoutSendingRequest() = runBlocking {
        val capture = Capture()
        val result = client(
            lines = emptyList(),
            capture = capture,
            config = settings.copy(model = "gemini/../evil"),
        ).stream(request, {})

        assertEquals(AiLlmErrors.INVALID_ENDPOINT, (result as LlmResponse.Failure).message)
        assertEquals(0, capture.calls)
    }

    @Test
    fun stopsEarlyWhenStopped() = runBlocking {
        val deltas = mutableListOf<String>()
        val result = client(
            lines = listOf(
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"前半\"}]}}]}",
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"后半\"}]}}]}",
            ),
        ).stream(request, { deltas += it }, stopped = { deltas.isNotEmpty() })

        assertEquals(listOf("前半"), deltas)
        assertEquals("前半", (result as LlmResponse.Assistant).text)
    }

    @Test
    fun keepsContentWhenConnectionDropsAfterFinishReason() = runBlocking {
        val result = client(
            lines = listOf(
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"完整回答\"}]}," +
                    "\"finishReason\":\"STOP\"}]}",
            ),
            throwAfterLines = true,
        ).stream(request, {})

        assertEquals("完整回答", (result as LlmResponse.Assistant).text)
    }

    @Test
    fun reportsUnreachableWhenConnectionDropsMidStream() = runBlocking {
        val result = client(
            lines = listOf("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"半句\"}]}}]}"),
            throwAfterLines = true,
        ).stream(request, {})

        assertEquals(AiLlmErrors.UNREACHABLE, (result as LlmResponse.Failure).message)
    }

    @Test
    fun sanitizesAuthFailureWithoutLeakingKey() = runBlocking {
        val result = client(lines = emptyList(), status = 401).stream(request, {})

        val message = (result as LlmResponse.Failure).message
        assertTrue(message.contains("鉴权失败"))
        assertFalse(message.contains("goog-secret"))
    }
}
