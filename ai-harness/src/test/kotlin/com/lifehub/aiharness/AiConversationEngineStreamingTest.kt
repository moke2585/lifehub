package com.lifehub.aiharness

import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 流式生成：草稿增量、失败收尾、停止生成与多轮草稿隔离。 */
class AiConversationEngineStreamingTest {

    private class FakeExecutor(
        var tools: List<PluginToolDescriptor>,
    ) : PluginToolExecutor {
        val executions = mutableListOf<PluginToolRequest>()

        override suspend fun catalog(): List<PluginToolDescriptor> = tools

        override suspend fun authorizedTools(): List<PluginToolDescriptor> = tools

        override suspend fun execute(request: PluginToolRequest): PluginToolResult {
            executions += request
            return PluginToolResult.Success(
                summary = "ok",
                dataJson = null,
                truncated = false,
            )
        }
    }

    private class Step(
        val deltas: List<String> = emptyList(),
        val response: LlmResponse = LlmResponse.Assistant(""),
        /** 增量输出完成后执行，用于在测试里模拟「生成中用户点了停止」。 */
        val afterDeltas: () -> Unit = {},
    )

    private class StreamingLlm(
        private val steps: MutableList<Step>,
    ) : LlmClient {
        val requests = mutableListOf<LlmRequest>()
        var completeCalls: Int = 0
            private set

        override suspend fun complete(request: LlmRequest): LlmResponse {
            completeCalls++
            requests += request
            return steps.removeAt(0).response
        }

        override suspend fun stream(
            request: LlmRequest,
            onTextDelta: (String) -> Unit,
            stopped: () -> Boolean,
        ): LlmResponse {
            requests += request
            val step = steps.removeAt(0)
            step.deltas.forEach { delta ->
                if (stopped()) return step.response
                onTextDelta(delta)
            }
            step.afterDeltas()
            return step.response
        }
    }

    private class PlainLlm(private val response: LlmResponse) : LlmClient {
        var calls: Int = 0
            private set

        override suspend fun complete(request: LlmRequest): LlmResponse {
            calls++
            return response
        }
    }

    private fun descriptor(
        toolName: String = "search_memos",
        risk: PluginToolRisk = PluginToolRisk.READ_ONLY,
        modelName: String = "com_test_plugin__$toolName",
    ): PluginToolDescriptor = PluginToolDescriptor(
        pluginId = "com.test.plugin",
        toolName = toolName,
        modelName = modelName,
        description = "测试工具",
        riskLevel = risk,
        inputSchemaJson = """{"type":"object"}""",
    )

    private fun call(
        descriptor: PluginToolDescriptor,
        id: String = "call_1",
        arguments: String = """{"query":"报销"}""",
    ): LlmToolCall = LlmToolCall(
        id = id,
        modelName = descriptor.modelName,
        argumentsJson = arguments,
    )

    private fun engine(
        executor: PluginToolExecutor,
        llm: LlmClient,
    ): AiConversationEngine = AiConversationEngine(
        executor = executor,
        llm = llm,
        idGenerator = { UUID.randomUUID().toString() },
    )

    private fun completed(result: AiTurnResult): String {
        assertTrue("期望 Completed，实际 $result", result is AiTurnResult.Completed)
        return (result as AiTurnResult.Completed).assistantText
    }

    private fun assistantTexts(messages: List<AiChatMessage>): List<String> =
        messages.filterIsInstance<AiChatMessage.Assistant>().map { it.text }

    @Test
    fun streamsDeltasIntoDraftThenKeepsSingleAssistant() = runBlocking {
        val llm = StreamingLlm(
            mutableListOf(
                Step(
                    deltas = listOf("本月", "支出", " ¥100"),
                    response = LlmResponse.Assistant("本月支出 ¥100"),
                ),
            ),
        )
        val engine = engine(FakeExecutor(emptyList()), llm)
        val snapshots = mutableListOf<List<AiChatMessage>>()

        val result = engine.send("本月支出多少", onUpdate = { snapshots += engine.messages })

        assertEquals("本月支出 ¥100", completed(result))
        // 首个快照只含用户消息：发送后立即上屏，不等首个增量。
        assertEquals(listOf(AiChatMessage.User("本月支出多少")), snapshots.first())
        assertEquals(
            listOf("", "本月", "本月支出", "本月支出 ¥100"),
            snapshots.map { assistantTexts(it).lastOrNull().orEmpty() },
        )
        assertEquals(listOf("本月支出 ¥100"), assistantTexts(engine.messages))
    }

    @Test
    fun clientWithoutStreamStillWorksThroughDefaultImplementation() = runBlocking {
        val llm = PlainLlm(LlmResponse.Assistant("已完成"))
        val engine = engine(FakeExecutor(emptyList()), llm)
        val snapshots = mutableListOf<List<AiChatMessage>>()

        val result = engine.send("你好", onUpdate = { snapshots += engine.messages })

        assertEquals("已完成", completed(result))
        assertEquals(1, llm.calls)
        assertEquals(listOf("", "已完成"), snapshots.map { assistantTexts(it).lastOrNull().orEmpty() })
        assertEquals(listOf("已完成"), assistantTexts(engine.messages))
    }

    @Test
    fun failureBeforeAnyDeltaAppendsOnlyError() = runBlocking {
        val llm = StreamingLlm(mutableListOf(Step(response = LlmResponse.Failure("模型请求失败"))))
        val engine = engine(FakeExecutor(emptyList()), llm)

        val result = engine.send("你好")

        assertTrue(result is AiTurnResult.Failed)
        assertTrue(assistantTexts(engine.messages).isEmpty())
        assertEquals(1, engine.messages.filterIsInstance<AiChatMessage.Error>().size)
    }

    @Test
    fun failureAfterPartialDeltaKeepsDraftThenError() = runBlocking {
        val llm = StreamingLlm(
            mutableListOf(
                Step(
                    deltas = listOf("前半段"),
                    response = LlmResponse.Failure("无法连接模型服务"),
                ),
            ),
        )
        val engine = engine(FakeExecutor(emptyList()), llm)

        val result = engine.send("你好")

        assertTrue(result is AiTurnResult.Failed)
        assertEquals(listOf("前半段"), assistantTexts(engine.messages))
        assertEquals(1, engine.messages.filterIsInstance<AiChatMessage.Error>().size)
    }

    @Test
    fun stoppedDuringStreamKeepsTextAndDropsToolCalls() = runBlocking {
        val tool = descriptor(risk = PluginToolRisk.MUTATE, toolName = "add_memo")
        val executor = FakeExecutor(listOf(tool))
        var stop = false
        val llm = StreamingLlm(
            mutableListOf(
                Step(
                    deltas = listOf("我来创建", "任务"),
                    response = LlmResponse.Assistant("我来创建任务", listOf(call(tool))),
                    afterDeltas = { stop = true },
                ),
            ),
        )
        val engine = engine(executor, llm)

        val result = engine.send("新建任务", stopped = { stop })

        assertEquals("我来创建任务", completed(result))
        assertEquals(listOf("我来创建任务"), assistantTexts(engine.messages))
        assertTrue(executor.executions.isEmpty())
        assertTrue(engine.pendingConfirmation == null)
        assertTrue(engine.messages.none { it is AiChatMessage.Error })
        assertEquals(1, llm.requests.size)
    }

    @Test
    fun stoppedBeforeRequestSkipsModel() = runBlocking {
        val llm = StreamingLlm(mutableListOf(Step(response = LlmResponse.Assistant("不该被调用"))))
        val engine = engine(FakeExecutor(emptyList()), llm)

        val result = engine.send("你好", stopped = { true })

        assertEquals("", completed(result))
        assertTrue(llm.requests.isEmpty())
        assertTrue(assistantTexts(engine.messages).isEmpty())
    }

    @Test
    fun eachRoundKeepsItsOwnDraftAndToolContext() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val llm = StreamingLlm(
            mutableListOf(
                Step(
                    deltas = listOf("先查一下"),
                    response = LlmResponse.Assistant("先查一下", listOf(call(tool))),
                ),
                Step(
                    deltas = listOf("找到 1 条"),
                    response = LlmResponse.Assistant("找到 1 条"),
                ),
            ),
        )
        val engine = engine(executor, llm)

        val result = engine.send("搜备忘")

        assertEquals("找到 1 条", completed(result))
        assertEquals(listOf("先查一下", "找到 1 条"), assistantTexts(engine.messages))
        assertTrue(engine.messages.none { it is AiChatMessage.Assistant && it.text.isBlank() })
        assertEquals(1, executor.executions.size)

        val secondRequest = llm.requests[1]
        val assistant = secondRequest.messages.filterIsInstance<LlmMessage.Assistant>().single()
        assertEquals(listOf(call(tool)), assistant.toolCalls)
        assertTrue(secondRequest.messages.any { it is LlmMessage.Tool })
    }

    @Test
    fun toolMarkupDraftIsHiddenWhileStreaming() = runBlocking {
        val tool = descriptor(toolName = "search_memos")
        val executor = FakeExecutor(listOf(tool))
        val llm = StreamingLlm(
            mutableListOf(
                Step(
                    deltas = listOf(
                        "<tool_",
                        "call>",
                        "{\"query\":\"报销\"}",
                        "</tool_call>",
                        "先查一下",
                    ),
                    response = LlmResponse.Assistant(
                        "<tool_call>{\"query\":\"报销\"}</tool_call>先查一下",
                        listOf(call(tool)),
                    ),
                ),
                Step(
                    deltas = listOf("找到 1 条"),
                    response = LlmResponse.Assistant("找到 1 条"),
                ),
            ),
        )
        val engine = engine(executor, llm)
        val seen = mutableListOf<Pair<List<String>, Boolean>>()

        val result = engine.send("搜备忘", onUpdate = {
            seen += assistantTexts(engine.messages) to engine.streaming
        })

        assertEquals("找到 1 条", completed(result))
        // 工具标记与参数残片从未作为草稿展示，标记阶段继续显示「思考中」占位。
        assertTrue(seen.none { (texts, _) -> texts.any { it.contains("tool_call") || it.contains("{") } })
        assertTrue(seen.any { (texts, streaming) -> texts.isEmpty() && !streaming })
        assertTrue(seen.any { (texts, streaming) -> streaming && texts.lastOrNull() == "先查一下" })
        assertEquals(listOf("先查一下", "找到 1 条"), assistantTexts(engine.messages))
    }

    @Test
    fun partialToolTagTailIsHiddenUntilCompleted() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val llm = StreamingLlm(
            mutableListOf(
                Step(
                    deltas = listOf("正文", "<tool_ca"),
                    response = LlmResponse.Assistant(
                        "正文<tool_call>{\"query\":\"报销\"}</tool_call>",
                        listOf(call(tool)),
                    ),
                ),
                Step(response = LlmResponse.Assistant("完成")),
            ),
        )
        val engine = engine(executor, llm)
        val drafts = mutableListOf<String?>()

        engine.send("搜备忘", onUpdate = {
            drafts += (engine.messages.lastOrNull() as? AiChatMessage.Assistant)?.text
        })

        assertTrue(drafts.none { it != null && it.contains("<") })
        assertTrue(drafts.contains("正文"))
        assertEquals(listOf("正文", "完成"), assistantTexts(engine.messages))
    }

    @Test
    fun regeneratesLastReplyAndReplacesUserTextWhenEdited() = runBlocking {
        val executor = FakeExecutor(emptyList())
        val llm = StreamingLlm(
            mutableListOf(
                Step(response = LlmResponse.Assistant("第一次回答")),
                Step(response = LlmResponse.Assistant("编辑后的回答")),
            ),
        )
        val engine = engine(executor, llm)

        engine.send("原问题")
        val result = engine.regenerate(replacementText = "改过的问题")

        assertEquals("编辑后的回答", completed(result))
        assertEquals(
            listOf(AiChatMessage.User("改过的问题"), AiChatMessage.Assistant("编辑后的回答")),
            engine.messages,
        )
        // 发给模型的上下文也已回滚：第二次请求只包含编辑后的用户消息，不携带旧回答。
        assertEquals(
            listOf<LlmMessage>(LlmMessage.User("改过的问题")),
            llm.requests.last().messages,
        )
    }

    @Test
    fun regenerateRejectsWhenLastTurnExecutedWriteTool() = runBlocking {
        val engine = engine(FakeExecutor(emptyList()), StreamingLlm(mutableListOf()))
        val restored = engine.restoreSnapshot(
            AiConversationSnapshot(
                messages = listOf(
                    AiChatMessage.User("记一笔"),
                    AiChatMessage.ToolStatus(
                        toolCallId = "c1",
                        pluginId = "com.test.plugin",
                        toolName = "add_entry",
                        riskLevel = PluginToolRisk.MUTATE,
                        summary = "已记录",
                        dataJson = null,
                        truncated = false,
                        errorCode = null,
                        durationMs = 12,
                    ),
                    AiChatMessage.Assistant("已经记好了"),
                ),
                llmMessages = listOf(LlmMessage.User("记一笔")),
            ),
        )
        assertTrue(restored)

        val rejected = engine.regenerate()

        assertTrue(rejected is AiTurnResult.Failed)
        assertEquals("上一轮执行过写操作，不能重新生成", (rejected as AiTurnResult.Failed).message)
    }

    @Test
    fun exportsAndRestoresConversationSnapshot() = runBlocking {
        val executor = FakeExecutor(emptyList())
        val llm = StreamingLlm(mutableListOf(Step(response = LlmResponse.Assistant("你好"))))
        val engine = engine(executor, llm)
        engine.send("在吗")
        val snapshot = engine.exportSnapshot()

        val restoredEngine = engine(FakeExecutor(emptyList()), StreamingLlm(mutableListOf()))
        assertTrue(restoredEngine.restoreSnapshot(snapshot))
        assertEquals(engine.messages, restoredEngine.messages)
        // 已有会话时不会重复覆盖。
        assertFalse(restoredEngine.restoreSnapshot(snapshot))
    }

    @Test
    fun clearResetsConversationAndDraftState() = runBlocking {
        val llm = StreamingLlm(
            mutableListOf(
                Step(
                    deltas = listOf("草稿"),
                    response = LlmResponse.Failure("模型请求失败"),
                ),
            ),
        )
        val engine = engine(FakeExecutor(emptyList()), llm)

        engine.send("你好")
        engine.clear()

        assertTrue(engine.messages.isEmpty())
        assertFalse(engine.messages.any { it is AiChatMessage.Assistant })
    }
}
