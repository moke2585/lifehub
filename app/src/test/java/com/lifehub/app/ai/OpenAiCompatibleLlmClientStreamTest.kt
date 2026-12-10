package com.lifehub.app.ai

import com.lifehub.aiharness.LlmMessage
import com.lifehub.aiharness.LlmRequest
import com.lifehub.aiharness.LlmResponse
import com.lifehub.aiharness.LlmToolCall
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OpenAI 兼容流式：增量拼接、工具分片累积、非 SSE 回退与脱敏。 */
class OpenAiCompatibleLlmClientStreamTest {

    private class Capture {
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        var body: String = ""
        var calls: Int = 0
    }

    private val settings = AiSettings(
        enabled = true,
        baseUrl = "https://api.example.com/v1",
        model = "model-x",
        wireFormat = AiWireFormat.OPENAI_CHAT,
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
        apiKey: String? = "sk-secret",
        config: AiSettings = settings,
        failWith: Exception? = null,
        throwAfterLines: Boolean = false,
    ) = OpenAiCompatibleLlmClient(
        settingsProvider = { config },
        apiKeyProvider = { apiKey },
        streamTransport = { url, headers, body, _, stop, onLine ->
            capture.calls++
            capture.url = url
            capture.headers = headers
            capture.body = String(body, Charsets.UTF_8)
            when {
                failWith != null -> throw failWith
                status !in 200..299 -> LlmHttpResponse(status, """{"error":{"message":"bad"}}""")
                else -> {
                    lines.forEach { line -> if (!stop()) onLine(line) }
                    if (throwAfterLines) throw IOException("connection reset")
                    LlmHttpResponse(status, null)
                }
            }
        },
        allowInsecure = false,
    )

    @Test
    fun streamsTextDeltasAndSendsStreamFlag() = runBlocking {
        val capture = Capture()
        val deltas = mutableListOf<String>()
        val result = client(
            lines = listOf(
                ": keep-alive",
                "data: {\"choices\":[{\"delta\":{\"content\":\"你\"}}]}",
                "data:{\"choices\":[{\"delta\":{\"content\":\"好\"}}]}",
                "event: message",
                "data: [DONE]",
            ),
            capture = capture,
        ).stream(request, { deltas += it })

        assertEquals(listOf("你", "好"), deltas)
        assertEquals("你好", (result as LlmResponse.Assistant).text)
        assertEquals("https://api.example.com/v1/chat/completions", capture.url)
        assertEquals("Bearer sk-secret", capture.headers["Authorization"])
        assertEquals("text/event-stream", capture.headers["Accept"])
        assertTrue(capture.body.contains("\"stream\":true"))
    }

    @Test
    fun accumulatesToolCallFragments() = runBlocking {
        val deltas = mutableListOf<String>()
        val result = client(
            lines = listOf(
                "data: {\"choices\":[{\"delta\":{\"content\":\"我来查\"," +
                    "\"tool_calls\":[{\"index\":0,\"id\":\"call_1\"," +
                    "\"function\":{\"name\":\"com_test__search\",\"arguments\":\"{\\\"q\\\":\"}}]}}]}",
                "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0," +
                    "\"function\":{\"arguments\":\"\\\"报销\\\"}\"}}]}}]}",
                "data: [DONE]",
            ),
        ).stream(request, { deltas += it }) as LlmResponse.Assistant

        assertEquals(listOf("我来查"), deltas)
        assertEquals("我来查", result.text)
        assertEquals(
            listOf(LlmToolCall("call_1", "com_test__search", """{"q":"报销"}""")),
            result.toolCalls,
        )
    }

    @Test
    fun parsesWholeBodyWhenProviderIgnoresStream() = runBlocking {
        val deltas = mutableListOf<String>()
        val result = client(
            lines = listOf("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"整段\"}}]}"),
        ).stream(request, { deltas += it })

        assertTrue(deltas.isEmpty())
        assertEquals("整段", (result as LlmResponse.Assistant).text)
    }

    @Test
    fun stopsEarlyWhenStopped() = runBlocking {
        val deltas = mutableListOf<String>()
        val result = client(
            lines = listOf(
                "data: {\"choices\":[{\"delta\":{\"content\":\"前半\"}}]}",
                "data: {\"choices\":[{\"delta\":{\"content\":\"后半\"}}]}",
            ),
        ).stream(request, { deltas += it }, stopped = { deltas.isNotEmpty() })

        assertEquals(listOf("前半"), deltas)
        assertEquals("前半", (result as LlmResponse.Assistant).text)
    }

    @Test
    fun sanitizesAuthFailureWithoutLeakingKey() = runBlocking {
        val result = client(lines = emptyList(), status = 401).stream(request, {})

        val message = (result as LlmResponse.Failure).message
        assertTrue(message.contains("鉴权失败"))
        assertFalse(message.contains("sk-secret"))
    }

    @Test
    fun reportsUnreachableWhenTransportThrows() = runBlocking {
        val result = client(lines = emptyList(), failWith = IOException("boom")).stream(request, {})

        assertEquals(AiLlmErrors.UNREACHABLE, (result as LlmResponse.Failure).message)
    }

    @Test
    fun keepsContentWhenConnectionDropsAfterFinishMarker() = runBlocking {
        val result = client(
            lines = listOf(
                "data: {\"choices\":[{\"delta\":{\"content\":\"完整回答\"},\"finish_reason\":\"stop\"}]}",
                "data: [DONE]",
            ),
            throwAfterLines = true,
        ).stream(request, {})

        assertEquals("完整回答", (result as LlmResponse.Assistant).text)
    }

    @Test
    fun reportsUnreachableWhenConnectionDropsMidStream() = runBlocking {
        val result = client(
            lines = listOf("data: {\"choices\":[{\"delta\":{\"content\":\"半句\"}}]}"),
            throwAfterLines = true,
        ).stream(request, {})

        assertEquals(AiLlmErrors.UNREACHABLE, (result as LlmResponse.Failure).message)
    }

    @Test
    fun reportsMalformedChunkAndEmptyStream() = runBlocking {
        val malformed = client(
            lines = listOf(
                "data: {\"choices\":[{\"delta\":{\"content\":\"部分\"}}]}",
                "data: not-json",
            ),
        ).stream(request, {})
        assertEquals(AiLlmErrors.MALFORMED_RESPONSE, (malformed as LlmResponse.Failure).message)

        val empty = client(lines = listOf("data: [DONE]")).stream(request, {})
        assertEquals(AiLlmErrors.NO_CONTENT, (empty as LlmResponse.Failure).message)
    }

    @Test
    fun refusesWhenDisabledOrMissingKey() = runBlocking {
        val capture = Capture()
        val disabled = client(lines = emptyList(), capture = capture, config = settings.copy(enabled = false))
            .stream(request, {})
        assertEquals(AiLlmErrors.DISABLED, (disabled as LlmResponse.Failure).message)

        val noKey = client(lines = emptyList(), capture = capture, apiKey = null).stream(request, {})
        assertEquals(AiLlmErrors.MISSING_KEY, (noKey as LlmResponse.Failure).message)
        assertEquals(0, capture.calls)
    }
}
