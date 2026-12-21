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

/** Anthropic Messages 流式：事件流解析、tool_use 分片累积与脱敏。 */
class AnthropicMessagesLlmClientStreamTest {

    private class Capture {
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        var body: String = ""
        var calls: Int = 0
    }

    private val settings = AiSettings(
        enabled = true,
        baseUrl = "https://api.anthropic.com/v1",
        model = "claude-test",
        wireFormat = AiWireFormat.ANTHROPIC_MESSAGES,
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
        apiKey: String? = "sk-ant-secret",
        throwAfterLines: Boolean = false,
    ) = AnthropicMessagesLlmClient(
        settingsProvider = { settings },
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
    fun streamsTextAndToolUseBlocks() = runBlocking {
        val capture = Capture()
        val deltas = mutableListOf<String>()
        val result = client(
            lines = listOf(
                "event: message_start",
                "data: {\"type\":\"message_start\",\"message\":{\"id\":\"m1\"}}",
                "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"我来查\"}}",
                "data: {\"type\":\"content_block_stop\",\"index\":0}",
                "data: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":" +
                    "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"com_test__search\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":" +
                    "{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"q\\\":\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":" +
                    "{\"type\":\"input_json_delta\",\"partial_json\":\"\\\"报销\\\"}\"}}",
                "data: {\"type\":\"content_block_stop\",\"index\":1}",
                "data: {\"type\":\"message_stop\"}",
            ),
            capture = capture,
        ).stream(request, { deltas += it }) as LlmResponse.Assistant

        assertEquals(listOf("我来查"), deltas)
        assertEquals("我来查", result.text)
        assertEquals(
            listOf(LlmToolCall("toolu_1", "com_test__search", """{"q":"报销"}""")),
            result.toolCalls,
        )
        assertEquals("https://api.anthropic.com/v1/messages", capture.url)
        assertEquals("sk-ant-secret", capture.headers["x-api-key"])
        assertEquals(ANTHROPIC_VERSION, capture.headers["anthropic-version"])
        assertEquals("text/event-stream", capture.headers["Accept"])
        assertTrue(capture.body.contains("\"stream\":true"))
    }

    @Test
    fun parsesWholeBodyWhenProviderIgnoresStream() = runBlocking {
        val deltas = mutableListOf<String>()
        val result = client(
            lines = listOf("{\"content\":[{\"type\":\"text\",\"text\":\"在的\"}]}"),
        ).stream(request, { deltas += it })

        assertTrue(deltas.isEmpty())
        assertEquals("在的", (result as LlmResponse.Assistant).text)
    }

    @Test
    fun reportsModelErrorOnErrorEvent() = runBlocking {
        val result = client(
            lines = listOf("data: {\"type\":\"error\",\"error\":{\"message\":\"overloaded\"}}"),
        ).stream(request, {})

        assertEquals(AiLlmErrors.MODEL_ERROR, (result as LlmResponse.Failure).message)
    }

    @Test
    fun stopsEarlyWhenStopped() = runBlocking {
        val deltas = mutableListOf<String>()
        val result = client(
            lines = listOf(
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"前半\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"后半\"}}",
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
        assertFalse(message.contains("sk-ant-secret"))
    }

    @Test
    fun keepsContentWhenConnectionDropsAfterStopEvent() = runBlocking {
        val result = client(
            lines = listOf(
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"完整回答\"}}",
                "data: {\"type\":\"message_stop\"}",
            ),
            throwAfterLines = true,
        ).stream(request, {})

        assertEquals("完整回答", (result as LlmResponse.Assistant).text)
    }

    @Test
    fun messageDeltaWithoutStopReasonDoesNotCountAsFinished() = runBlocking {
        val result = client(
            lines = listOf(
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"半句\"}}",
                // 普通用量增量不带 stop_reason，不能当成流已结束而静默截断回答。
                "data: {\"type\":\"message_delta\",\"delta\":{\"usage\":{\"output_tokens\":2}}}",
            ),
            throwAfterLines = true,
        ).stream(request, {})

        assertEquals(AiLlmErrors.UNREACHABLE, (result as LlmResponse.Failure).message)
    }

    @Test
    fun messageDeltaWithStopReasonIsAcceptedAsFinished() = runBlocking {
        val result = client(
            lines = listOf(
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"完整\"}}",
                "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}",
            ),
            throwAfterLines = true,
        ).stream(request, {})

        assertEquals("完整", (result as LlmResponse.Assistant).text)
    }

    @Test
    fun reportsUnreachableWhenConnectionDropsMidStream() = runBlocking {
        val result = client(
            lines = listOf(
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"半句\"}}",
            ),
            throwAfterLines = true,
        ).stream(request, {})

        assertEquals(AiLlmErrors.UNREACHABLE, (result as LlmResponse.Failure).message)
    }

    @Test
    fun refusesWhenMissingKey() = runBlocking {
        val capture = Capture()
        val result = client(lines = emptyList(), capture = capture, apiKey = null).stream(request, {})

        assertEquals(AiLlmErrors.MISSING_KEY, (result as LlmResponse.Failure).message)
        assertEquals(0, capture.calls)
    }
}
