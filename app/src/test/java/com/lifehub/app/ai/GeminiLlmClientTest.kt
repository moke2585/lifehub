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

class GeminiLlmClientTest {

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

    private fun client(
        transport: LlmHttpTransport,
        apiKey: String? = "gemini-secret",
        config: AiSettings = settings,
    ) = GeminiLlmClient(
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
    fun buildsGenerateContentRequestWithoutKeyInUrl() = runBlocking {
        val capture = Capture()
        val result = client(transport = { url, headers, body, _ ->
            capture.url = url
            capture.headers = headers
            capture.body = String(body, Charsets.UTF_8)
            LlmHttpResponse(
                200,
                """{"candidates":[{"content":{"parts":[{"text":"在的"}]}}]}""",
            )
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
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent",
            capture.url,
        )
        assertFalse(capture.url!!.contains("gemini-secret"))
        assertEquals("gemini-secret", capture.headers["x-goog-api-key"])

        val json = Json.parseToJsonElement(capture.body).jsonObject
        val systemText = json["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray
            .single().jsonObject["text"]!!.jsonPrimitive.content
        assertEquals("system", systemText)
        val content = json["contents"]!!.jsonArray.single().jsonObject
        assertEquals("user", content["role"]!!.jsonPrimitive.content)
        val declaration = json["tools"]!!.jsonArray.single().jsonObject["functionDeclarations"]!!
            .jsonArray.single().jsonObject
        assertEquals("com_test__search", declaration["name"]!!.jsonPrimitive.content)
        assertTrue(declaration.containsKey("parameters"))
    }

    @Test
    fun serializesUserImagesAsInlineDataParts() = runBlocking {
        val capture = Capture()
        client(transport = { _, _, body, _ ->
            capture.body = String(body, Charsets.UTF_8)
            LlmHttpResponse(
                200,
                """{"candidates":[{"content":{"parts":[{"text":"看到了"}]}}]}""",
            )
        }).complete(
            request(
                messages = listOf(
                    LlmMessage.User("看图", listOf(LlmImage("image/png", "QUJD"))),
                    LlmMessage.Assistant("上一轮"),
                    LlmMessage.User("", listOf(LlmImage("image/png", "QUJD"))),
                ),
            ),
        )

        val contents = Json.parseToJsonElement(capture.body).jsonObject["contents"]!!.jsonArray
        val parts = contents[0].jsonObject["parts"]!!.jsonArray
        assertEquals(2, parts.size)
        assertEquals("看图", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
        val inline = parts[1].jsonObject["inlineData"]!!.jsonObject
        assertEquals("image/png", inline["mimeType"]!!.jsonPrimitive.content)
        assertEquals("QUJD", inline["data"]!!.jsonPrimitive.content)
        // 仅图片消息只包含 inlineData 段。
        val imageOnly = contents[2].jsonObject["parts"]!!.jsonArray
        assertEquals(1, imageOnly.size)
        assertTrue(imageOnly.single().jsonObject.containsKey("inlineData"))
    }

    @Test
    fun parsesFunctionCalls() = runBlocking {
        val result = client(transport = { _, _, _, _ ->
            LlmHttpResponse(
                200,
                """
                {"candidates":[{"content":{"parts":[
                  {"text":"我来查"},
                  {"functionCall":{"name":"com_test__search","args":{"q":"报销"}}}
                ]}}]}
                """.trimIndent(),
            )
        }).complete(request()) as LlmResponse.Assistant

        assertEquals("我来查", result.text)
        assertEquals(
            listOf(LlmToolCall("gemini_call_1", "com_test__search", """{"q":"报销"}""")),
            result.toolCalls,
        )
    }

    @Test
    fun wrapsToolResultAsFunctionResponse() = runBlocking {
        val capture = Capture()
        client(transport = { _, _, body, _ ->
            capture.body = String(body, Charsets.UTF_8)
            LlmHttpResponse(
                200,
                """{"candidates":[{"content":{"parts":[{"text":"好"}]}}]}""",
            )
        }).complete(
            request(
                messages = listOf(
                    LlmMessage.Assistant(
                        text = "",
                        toolCalls = listOf(
                            LlmToolCall("gemini_call_1", "com_test__search", """{"q":"报销"}"""),
                        ),
                    ),
                    LlmMessage.Tool(
                        toolCallId = "gemini_call_1",
                        toolName = "com_test__search",
                        content = """{"ok":true,"summary":"找到 1 条"}""",
                    ),
                ),
            ),
        )

        val contents = Json.parseToJsonElement(capture.body).jsonObject["contents"]!!.jsonArray
        assertEquals(2, contents.size)
        val modelParts = contents[0].jsonObject["parts"]!!.jsonArray
        assertEquals("model", contents[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals(
            "com_test__search",
            modelParts.single().jsonObject["functionCall"]!!.jsonObject["name"]!!
                .jsonPrimitive.content,
        )
        val response = contents[1].jsonObject["parts"]!!.jsonArray
            .single().jsonObject["functionResponse"]!!.jsonObject
        assertEquals("com_test__search", response["name"]!!.jsonPrimitive.content)
        assertEquals(
            "找到 1 条",
            response["response"]!!.jsonObject["summary"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun rejectsModelNameWithPathTraversal() = runBlocking {
        val capture = Capture()
        val result = client(
            transport = { _, _, _, _ ->
                capture.calls++
                LlmHttpResponse(200, "{}")
            },
            config = settings.copy(model = "../secret"),
        ).complete(request()) as LlmResponse.Failure

        assertEquals(AiLlmErrors.INVALID_ENDPOINT, result.message)
        assertEquals(0, capture.calls)
    }

    @Test
    fun sanitizesAuthFailureWithoutLeakingKey() = runBlocking {
        val result = client(transport = { _, _, _, _ ->
            LlmHttpResponse(403, """{"error":{"message":"API key not valid gemini-secret"}}""")
        }).complete(request()) as LlmResponse.Failure

        assertTrue(result.message.contains("鉴权失败"))
        assertFalse(result.message.contains("gemini-secret"))
    }

    @Test
    fun reportsMissingContent() = runBlocking {
        val result = client(transport = { _, _, _, _ -> LlmHttpResponse(200, """{"candidates":[]}""") })
            .complete(request()) as LlmResponse.Failure

        assertEquals(AiLlmErrors.NO_CONTENT, result.message)
    }
}
