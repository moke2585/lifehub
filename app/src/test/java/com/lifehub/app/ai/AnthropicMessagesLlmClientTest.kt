package com.lifehub.app.ai

import com.lifehub.aiharness.LlmImage
import com.lifehub.aiharness.LlmMessage
import com.lifehub.aiharness.LlmRequest
import com.lifehub.aiharness.LlmResponse
import com.lifehub.aiharness.LlmTool
import com.lifehub.aiharness.LlmToolCall
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnthropicMessagesLlmClientTest {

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

    private fun client(
        transport: LlmHttpTransport,
        apiKey: String? = "sk-ant-secret",
        config: AiSettings = settings,
    ) = AnthropicMessagesLlmClient(
        settingsProvider = { config },
        apiKeyProvider = { apiKey },
        transport = transport,
        allowInsecure = false,
        timeoutMs = 1_234,
    )

    private fun request(
        messages: List<LlmMessage> = listOf(LlmMessage.User("你好")),
        tools: List<LlmTool> = emptyList(),
    ) = LlmRequest(systemPrompt = "system", messages = messages, tools = tools)

    @Test
    fun buildsMessagesRequest() = runBlocking {
        val capture = Capture()
        val result = client(transport = { url, headers, body, _ ->
            capture.url = url
            capture.headers = headers
            capture.body = String(body, Charsets.UTF_8)
            LlmHttpResponse(200, """{"content":[{"type":"text","text":"在的"}]}""")
        }).complete(
            request(
                tools = listOf(
                    LlmTool(
                        name = "com_test__search",
                        description = "搜索",
                        inputSchemaJson = """{"type":"object","properties":{"q":{"type":"string"}}}""",
                    ),
                ),
            ),
        )

        assertEquals("在的", (result as LlmResponse.Assistant).text)
        assertEquals("https://api.anthropic.com/v1/messages", capture.url)
        assertEquals("sk-ant-secret", capture.headers["x-api-key"])
        assertEquals(ANTHROPIC_VERSION, capture.headers["anthropic-version"])

        val json = Json.parseToJsonElement(capture.body).jsonObject
        assertEquals("claude-test", json["model"]!!.jsonPrimitive.content)
        assertEquals("system", json["system"]!!.jsonPrimitive.content)
        val first = json["messages"]!!.jsonArray.single().jsonObject
        assertEquals("user", first["role"]!!.jsonPrimitive.content)
        val block = first["content"]!!.jsonArray.single().jsonObject
        assertEquals("text", block["type"]!!.jsonPrimitive.content)
        assertEquals("你好", block["text"]!!.jsonPrimitive.content)
        val tool = json["tools"]!!.jsonArray.single().jsonObject
        assertEquals("com_test__search", tool["name"]!!.jsonPrimitive.content)
        assertTrue(tool.containsKey("input_schema"))
    }

    @Test
    fun serializesUserImagesAsBase64ImageBlocks() = runBlocking {
        val capture = Capture()
        client(transport = { _, _, body, _ ->
            capture.body = String(body, Charsets.UTF_8)
            LlmHttpResponse(200, """{"content":[{"type":"text","text":"看到了"}]}""")
        }).complete(
            request(
                messages = listOf(
                    LlmMessage.User("看图", listOf(LlmImage("image/webp", "QUJD"))),
                    LlmMessage.Assistant("上一轮"),
                    LlmMessage.User("", listOf(LlmImage("image/webp", "QUJD"))),
                ),
            ),
        )

        val messages = Json.parseToJsonElement(capture.body).jsonObject["messages"]!!.jsonArray
        val blocks = messages[0].jsonObject["content"]!!.jsonArray
        assertEquals(2, blocks.size)
        val imageBlock = blocks[0].jsonObject
        assertEquals("image", imageBlock["type"]!!.jsonPrimitive.content)
        val source = imageBlock["source"]!!.jsonObject
        assertEquals("base64", source["type"]!!.jsonPrimitive.content)
        assertEquals("image/webp", source["media_type"]!!.jsonPrimitive.content)
        assertEquals("QUJD", source["data"]!!.jsonPrimitive.content)
        assertEquals("text", blocks[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("看图", blocks[1].jsonObject["text"]!!.jsonPrimitive.content)
        // 仅图片消息只包含 image 块。
        val imageOnly = messages[2].jsonObject["content"]!!.jsonArray
        assertEquals(1, imageOnly.size)
        assertEquals("image", imageOnly.single().jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun parsesToolUseBlocks() = runBlocking {
        val result = client(transport = { _, _, _, _ ->
            LlmHttpResponse(
                200,
                """
                {"content":[
                  {"type":"text","text":"我来查"},
                  {"type":"tool_use","id":"toolu_1","name":"com_test__search","input":{"q":"报销"}}
                ]}
                """.trimIndent(),
            )
        }).complete(request()) as LlmResponse.Assistant

        assertEquals("我来查", result.text)
        assertEquals(
            listOf(LlmToolCall("toolu_1", "com_test__search", """{"q":"报销"}""")),
            result.toolCalls,
        )
    }

    @Test
    fun mergesConsecutiveUserMessages() = runBlocking {
        val capture = Capture()
        client(transport = { _, _, body, _ ->
            capture.body = String(body, Charsets.UTF_8)
            LlmHttpResponse(200, """{"content":[{"type":"text","text":"好"}]}""")
        }).complete(
            request(
                messages = listOf(
                    LlmMessage.User("查一下"),
                    LlmMessage.Tool(
                        toolCallId = "toolu_1",
                        toolName = "com_test__search",
                        content = """{"ok":true,"summary":"找到 1 条"}""",
                    ),
                ),
            ),
        )

        val messages = Json.parseToJsonElement(capture.body).jsonObject["messages"]!!.jsonArray
        assertEquals(1, messages.size)
        val blocks = messages.single().jsonObject["content"]!!.jsonArray
        assertEquals(2, blocks.size)
        assertEquals(
            "tool_result",
            blocks[1].jsonObject["type"]!!.jsonPrimitive.content,
        )
        assertEquals("toolu_1", blocks[1].jsonObject["tool_use_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun sanitizesAuthFailureWithoutLeakingKey() = runBlocking {
        val result = client(transport = { _, _, _, _ ->
            LlmHttpResponse(401, """{"error":{"message":"invalid x-api-key sk-ant-secret"}}""")
        }).complete(request()) as LlmResponse.Failure

        assertTrue(result.message.contains("鉴权失败"))
        assertFalse(result.message.contains("sk-ant-secret"))
    }

    @Test
    fun refusesWhenDisabledOrMissingKey() = runBlocking {
        val disabled = client(
            transport = { _, _, _, _ -> LlmHttpResponse(200, "{}") },
            config = settings.copy(enabled = false),
        )
        assertEquals(
            AiLlmErrors.DISABLED,
            (disabled.complete(request()) as LlmResponse.Failure).message,
        )

        val noKey = client(
            transport = { _, _, _, _ -> LlmHttpResponse(200, "{}") },
            apiKey = null,
        )
        assertEquals(
            AiLlmErrors.MISSING_KEY,
            (noKey.complete(request()) as LlmResponse.Failure).message,
        )
    }

    @Test
    fun rejectsInvalidEndpointWithoutSendingRequest() = runBlocking {
        val capture = Capture()
        val result = client(
            transport = { _, _, _, _ ->
                capture.calls++
                LlmHttpResponse(200, "{}")
            },
            config = settings.copy(baseUrl = "http://api.anthropic.com/v1"),
        ).complete(request()) as LlmResponse.Failure

        assertEquals(AiLlmErrors.INVALID_ENDPOINT, result.message)
        assertEquals(0, capture.calls)
    }

    @Test
    fun reportsModelErrorAndMalformedBody() = runBlocking {
        val error = client(transport = { _, _, _, _ ->
            LlmHttpResponse(200, """{"type":"error","error":{"message":"overloaded"}}""")
        }).complete(request()) as LlmResponse.Failure
        assertEquals(AiLlmErrors.MODEL_ERROR, error.message)

        val malformed = client(transport = { _, _, _, _ -> LlmHttpResponse(200, "not-json") })
            .complete(request()) as LlmResponse.Failure
        assertEquals(AiLlmErrors.MALFORMED_RESPONSE, malformed.message)
    }
}
