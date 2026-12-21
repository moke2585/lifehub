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

class OpenAiCompatibleLlmClientTest {

    private class Capture {
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        var body: String = ""
        var timeoutMs: Int = 0
    }

    private val settings = AiSettings(
        enabled = true,
        baseUrl = "https://api.example.com/v1",
        model = "gpt-test",
    )

    private fun client(
        transport: LlmHttpTransport,
        apiKey: String? = "sk-secret",
        config: AiSettings = settings,
    ): OpenAiCompatibleLlmClient = OpenAiCompatibleLlmClient(
        settingsProvider = { config },
        apiKeyProvider = { apiKey },
        transport = transport,
        allowInsecure = false,
        timeoutMs = 1_234,
    )

    private fun request(tools: List<LlmTool> = emptyList()): LlmRequest = LlmRequest(
        systemPrompt = "system",
        messages = listOf(LlmMessage.User("你好")),
        tools = tools,
    )

    @Test
    fun buildsOpenAiCompatibleRequest() = runBlocking {
        val capture = Capture()
        val client = client(transport = { url, headers, body, timeoutMs ->
            capture.url = url
            capture.headers = headers
            capture.body = String(body, Charsets.UTF_8)
            capture.timeoutMs = timeoutMs
            LlmHttpResponse(200, """{"choices":[{"message":{"content":"在的"}}]}""")
        })

        val result = client.complete(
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

        assertTrue(result is LlmResponse.Assistant)
        assertEquals("在的", (result as LlmResponse.Assistant).text)
        assertEquals("https://api.example.com/v1/chat/completions", capture.url)
        assertEquals("Bearer sk-secret", capture.headers["Authorization"])
        assertEquals(1_234, capture.timeoutMs)

        val json = Json.parseToJsonElement(capture.body).jsonObject
        assertEquals("gpt-test", json["model"]!!.jsonPrimitive.content)
        val messages = json["messages"]!!.jsonArray
        assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("user", messages[1].jsonObject["role"]!!.jsonPrimitive.content)
        val tool = json["tools"]!!.jsonArray.single().jsonObject
        assertEquals("function", tool["type"]!!.jsonPrimitive.content)
        val function = tool["function"]!!.jsonObject
        assertEquals("com_test__search", function["name"]!!.jsonPrimitive.content)
        assertTrue(function.containsKey("parameters"))
    }

    @Test
    fun serializesUserImagesAsContentParts() = runBlocking {
        val capture = Capture()
        val image = LlmImage("image/jpeg", "QUJD")
        client(transport = { _, _, body, _ ->
            capture.body = String(body, Charsets.UTF_8)
            LlmHttpResponse(200, """{"choices":[{"message":{"content":"看到了"}}]}""")
        }).complete(
            LlmRequest(
                systemPrompt = "system",
                messages = listOf(
                    LlmMessage.User("这是什么", listOf(image)),
                    LlmMessage.Assistant("上一轮"),
                    LlmMessage.User("", listOf(image)),
                ),
                tools = emptyList(),
            ),
        )

        val messages = Json.parseToJsonElement(capture.body).jsonObject["messages"]!!.jsonArray
        val parts = messages[1].jsonObject["content"]!!.jsonArray
        assertEquals(2, parts.size)
        assertEquals("text", parts[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("这是什么", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
        val imagePart = parts[1].jsonObject
        assertEquals("image_url", imagePart["type"]!!.jsonPrimitive.content)
        assertEquals(
            "data:image/jpeg;base64,QUJD",
            imagePart["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content,
        )
        // 仅图片消息不输出空文本段。
        val imageOnly = messages[3].jsonObject["content"]!!.jsonArray
        assertEquals(1, imageOnly.size)
        assertEquals("image_url", imageOnly.single().jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun parsesToolCalls() = runBlocking {
        val client = client(transport = { _, _, _, _ ->
            LlmHttpResponse(
                200,
                """
                {"choices":[{"message":{"content":"","tool_calls":[
                  {"id":"call_1","type":"function","function":{"name":"com_test__search","arguments":"{\"q\":\"报销\"}"}}
                ]}}]}
                """.trimIndent(),
            )
        })

        val result = client.complete(request()) as LlmResponse.Assistant

        assertEquals(
            listOf(LlmToolCall("call_1", "com_test__search", """{"q":"报销"}""")),
            result.toolCalls,
        )
    }

    @Test
    fun mapsToolArgumentsObjectToString() = runBlocking {
        val client = client(transport = { _, _, _, _ ->
            LlmHttpResponse(
                200,
                """{"choices":[{"message":{"tool_calls":[{"id":"c1","function":{"name":"t","arguments":{"q":"x"}}}]}}]}""",
            )
        })

        val result = client.complete(request()) as LlmResponse.Assistant

        assertEquals("""{"q":"x"}""", result.toolCalls.single().argumentsJson)
    }

    @Test
    fun sanitizesAuthFailureWithoutLeakingKey() = runBlocking {
        val client = client(transport = { _, _, _, _ ->
            LlmHttpResponse(401, """{"error":{"message":"Incorrect API key sk-secret"}}""")
        })

        val result = client.complete(request()) as LlmResponse.Failure

        assertTrue(result.message.contains("鉴权失败"))
        assertFalse(result.message.contains("sk-secret"))
        assertFalse(result.message.contains("Incorrect"))
    }

    @Test
    fun reportsInsufficientBalance() = runBlocking {
        val client = client(transport = { _, _, _, _ ->
            LlmHttpResponse(402, """{"error":{"message":"Insufficient Balance"}}""")
        })

        val result = client.complete(request()) as LlmResponse.Failure

        assertTrue(result.message.contains("余额不足"))
    }

    @Test
    fun reportsTransportFailure() = runBlocking {
        val client = client(transport = { _, _, _, _ -> error("boom sk-secret") })

        val result = client.complete(request()) as LlmResponse.Failure

        assertEquals("无法连接模型服务", result.message)
    }

    @Test
    fun refusesWhenDisabledOrMissingKey() = runBlocking {
        val disabled = client(
            transport = { _, _, _, _ -> LlmHttpResponse(200, "{}") },
            config = settings.copy(enabled = false),
        )
        assertEquals(
            "AI 助手未开启",
            (disabled.complete(request()) as LlmResponse.Failure).message,
        )

        val noKey = client(
            transport = { _, _, _, _ -> LlmHttpResponse(200, "{}") },
            apiKey = null,
        )
        assertEquals(
            "尚未配置 API Key",
            (noKey.complete(request()) as LlmResponse.Failure).message,
        )
    }

    @Test
    fun rejectsInvalidEndpointWithoutSendingRequest() = runBlocking {
        var called = false
        val client = client(
            transport = { _, _, _, _ ->
                called = true
                LlmHttpResponse(200, "{}")
            },
            config = settings.copy(baseUrl = "http://api.example.com/v1"),
        )

        val result = client.complete(request()) as LlmResponse.Failure

        assertEquals("Endpoint 配置无效", result.message)
        assertFalse(called)
    }

    @Test
    fun malformedResponseIsReported() = runBlocking {
        val client = client(transport = { _, _, _, _ -> LlmHttpResponse(200, "not-json") })

        val result = client.complete(request()) as LlmResponse.Failure

        assertEquals("模型响应格式不正确", result.message)
    }
}
