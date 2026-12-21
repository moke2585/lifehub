package com.lifehub.aiharness

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 图片消息：透传给模型、快照往返、仅图片发送、非法输入拒绝与编辑重发保留图片。 */
class AiConversationEngineImageTest {

    private class EmptyExecutor : PluginToolExecutor {
        override suspend fun catalog(): List<PluginToolDescriptor> = emptyList()

        override suspend fun authorizedTools(): List<PluginToolDescriptor> = emptyList()

        override suspend fun execute(request: PluginToolRequest): PluginToolResult =
            PluginToolResult.Failure(PluginToolErrorCode.TOOL_NOT_FOUND, "none")
    }

    private class CapturingLlm(
        private val responses: MutableList<String>,
    ) : LlmClient {
        val requests = mutableListOf<LlmRequest>()

        override suspend fun complete(request: LlmRequest): LlmResponse {
            requests += request
            return LlmResponse.Assistant(responses.removeAt(0))
        }
    }

    private val image = LlmImage(mimeType = "image/jpeg", base64 = "QUJD")

    private fun engine(llm: LlmClient): AiConversationEngine =
        AiConversationEngine(executor = EmptyExecutor(), llm = llm)

    private fun completed(result: AiTurnResult): String {
        assertTrue("期望 Completed，实际 $result", result is AiTurnResult.Completed)
        return (result as AiTurnResult.Completed).assistantText
    }

    @Test
    fun sendWithImagesPassesThemToModelAndSurvivesSnapshot() = runBlocking {
        val llm = CapturingLlm(mutableListOf("看到了"))
        val engine = engine(llm)

        val result = engine.send("看看这张图", images = listOf(image))
        assertEquals("看到了", completed(result))
        assertEquals(
            listOf(LlmMessage.User("看看这张图", listOf(image))),
            llm.requests.single().messages,
        )
        assertEquals(
            AiChatMessage.User("看看这张图", listOf(image)),
            engine.messages.first(),
        )

        val snapshot = engine.exportSnapshot()
        val restored = engine(llm)
        assertTrue(restored.restoreSnapshot(snapshot))
        assertEquals(snapshot, restored.exportSnapshot())
        assertEquals(
            AiChatMessage.User("看看这张图", listOf(image)),
            restored.messages.first(),
        )
    }

    @Test
    fun imageOnlyMessageIsAllowed() = runBlocking {
        val llm = CapturingLlm(mutableListOf("一张白底图"))
        val engine = engine(llm)

        val result = engine.send("", images = listOf(image))

        assertEquals("一张白底图", completed(result))
        assertEquals(listOf(LlmMessage.User("", listOf(image))), llm.requests.single().messages)
        assertEquals(AiChatMessage.User("", listOf(image)), engine.messages.first())
    }

    @Test
    fun rejectsInvalidImagesBeforeCallingModel() = runBlocking {
        val tooMany = CapturingLlm(mutableListOf("不应调用"))
        val tooManyResult = engine(tooMany).send(
            "看图",
            images = List(LlmImage.MAX_IMAGES_PER_MESSAGE + 1) { image },
        )
        assertTrue(tooManyResult is AiTurnResult.Failed)
        assertTrue(tooManyResult.toString().contains("最多附带"))
        assertTrue(tooMany.requests.isEmpty())

        val badMime = CapturingLlm(mutableListOf("不应调用"))
        val badMimeResult = engine(badMime).send(
            "看图",
            images = listOf(LlmImage("text/plain", "QUJD")),
        )
        assertTrue(badMimeResult is AiTurnResult.Failed)
        assertTrue(badMime.requests.isEmpty())

        val blankImage = CapturingLlm(mutableListOf("不应调用"))
        val blankResult = engine(blankImage).send(
            "",
            images = listOf(LlmImage("image/png", "")),
        )
        assertTrue(blankResult is AiTurnResult.Failed)
        assertTrue(blankImage.requests.isEmpty())
    }

    @Test
    fun editRegenerateKeepsOriginalImages() = runBlocking {
        val llm = CapturingLlm(mutableListOf("回答一", "回答二"))
        val engine = engine(llm)

        engine.send("原问题", images = listOf(image))
        val result = engine.regenerate("改过的问题")

        assertEquals("回答二", completed(result))
        assertEquals(
            listOf(LlmMessage.User("改过的问题", listOf(image))),
            llm.requests.last().messages,
        )
        assertEquals(
            AiChatMessage.User("改过的问题", listOf(image)),
            engine.messages.first(),
        )
    }
}
