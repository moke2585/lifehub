package com.lifehub.aiharness

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

class AiConversationEngineTest {

    private class FakeExecutor(
        var tools: List<PluginToolDescriptor>,
        private val results: MutableMap<String, PluginToolResult> = mutableMapOf(),
    ) : PluginToolExecutor {
        val executions = mutableListOf<PluginToolRequest>()

        fun setResult(toolName: String, result: PluginToolResult) {
            results[toolName] = result
        }

        override suspend fun catalog(): List<PluginToolDescriptor> = tools

        override suspend fun authorizedTools(): List<PluginToolDescriptor> = tools

        override suspend fun execute(request: PluginToolRequest): PluginToolResult {
            executions += request
            return results[request.toolName] ?: PluginToolResult.Success(
                summary = "ok",
                dataJson = null,
                truncated = false,
            )
        }
    }

    private class FakeLlm(
        var responses: MutableList<LlmResponse>,
    ) : LlmClient {
        val requests = mutableListOf<LlmRequest>()

        override suspend fun complete(request: LlmRequest): LlmResponse {
            requests += request
            check(responses.isNotEmpty()) { "没有剩余的假模型响应" }
            return responses.removeAt(0)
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
        executor: FakeExecutor,
        llm: FakeLlm,
        audit: (AiAuditEvent) -> Unit = {},
        idGenerator: () -> String = { UUID.randomUUID().toString() },
        nowProvider: () -> ZonedDateTime = { ZonedDateTime.now() },
    ): AiConversationEngine = AiConversationEngine(
        executor = executor,
        llm = llm,
        audit = audit,
        idGenerator = idGenerator,
        nowProvider = nowProvider,
    )

    private fun completed(result: AiTurnResult): String {
        assertTrue("期望 Completed，实际 $result", result is AiTurnResult.Completed)
        return (result as AiTurnResult.Completed).assistantText
    }

    private fun confirmation(result: AiTurnResult): AiChatMessage.ConfirmationRequest {
        assertTrue("期望 ConfirmationRequired，实际 $result", result is AiTurnResult.ConfirmationRequired)
        return (result as AiTurnResult.ConfirmationRequired).confirmation
    }

    @Test
    fun readOnlyToolExecutesThenModelAnswers() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool))),
                LlmResponse.Assistant("本月支出 ¥100"),
            ),
        )
        val engine = engine(executor, llm)

        val result = engine.send("本月支出多少")

        assertEquals("本月支出 ¥100", completed(result))
        assertEquals(1, executor.executions.size)
        assertFalse(executor.executions.single().confirmed)
        assertTrue(executor.executions.single().requestId.isNotBlank())

        val toolMessage = llm.requests[1].messages.last() as LlmMessage.Tool
        assertTrue(toolMessage.content.contains("\"ok\":true"))
        assertTrue(engine.messages.any { it is AiChatMessage.ToolStatus })
    }

    @Test
    fun unknownModelToolIsRejectedWithoutExecution() = runBlocking {
        val executor = FakeExecutor(listOf(descriptor()))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant(
                    "",
                    listOf(LlmToolCall("call_1", "not_injected_tool", "{}")),
                ),
            ),
        )
        val engine = engine(executor, llm)

        val result = engine.send("试试未知工具")

        assertTrue(result is AiTurnResult.Failed)
        assertTrue(executor.executions.isEmpty())
        assertTrue(engine.messages.last() is AiChatMessage.Error)
    }

    @Test
    fun writeToolRequiresConfirmation() = runBlocking {
        val tool = descriptor(toolName = "add_memo", risk = PluginToolRisk.MUTATE)
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool))),
                LlmResponse.Assistant("已添加"),
            ),
        )
        val engine = engine(executor, llm)

        val result = engine.send("帮我记一条")

        val request = confirmation(result)
        assertEquals("add_memo", request.toolName)
        assertEquals(PluginToolRisk.MUTATE, request.riskLevel)
        assertTrue(executor.executions.isEmpty())
        assertTrue(engine.messages.last() is AiChatMessage.ConfirmationRequest)
    }

    @Test
    fun confirmedWriteExecutesAndContinues() = runBlocking {
        val tool = descriptor(toolName = "add_memo", risk = PluginToolRisk.MUTATE)
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool))),
                LlmResponse.Assistant("已添加"),
            ),
        )
        val audit = mutableListOf<AiAuditEvent>()
        val engine = engine(executor, llm, audit = { audit += it })

        val request = confirmation(engine.send("帮我记一条"))
        val result = engine.confirm(request.confirmationId)

        assertEquals("已添加", completed(result))
        assertEquals(1, executor.executions.size)
        assertTrue(executor.executions.single().confirmed)
        assertEquals("add_memo", executor.executions.single().toolName)
        val event = audit.single()
        assertTrue(event.confirmed)
        assertTrue(event.success)
    }

    @Test
    fun cancelSendsFailureToModelWithoutExecution() = runBlocking {
        val tool = descriptor(toolName = "add_memo", risk = PluginToolRisk.MUTATE)
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool))),
                LlmResponse.Assistant("好的，本次未执行"),
            ),
        )
        val engine = engine(executor, llm)

        val request = confirmation(engine.send("帮我记一条"))
        val result = engine.cancel(request.confirmationId)

        assertEquals("好的，本次未执行", completed(result))
        assertTrue(executor.executions.isEmpty())
        val toolMessage = llm.requests[1].messages.last() as LlmMessage.Tool
        assertTrue(toolMessage.content.contains("CONFIRMATION_REQUIRED"))
        val status = engine.messages.filterIsInstance<AiChatMessage.ToolStatus>().single()
        assertEquals(PluginToolErrorCode.CONFIRMATION_REQUIRED, status.errorCode)
    }

    @Test
    fun secondConfirmIsRejectedAfterExecution() = runBlocking {
        val tool = descriptor(toolName = "add_memo", risk = PluginToolRisk.MUTATE)
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool))),
                LlmResponse.Assistant("已添加"),
            ),
        )
        val engine = engine(executor, llm)

        val request = confirmation(engine.send("帮我记一条"))
        completed(engine.confirm(request.confirmationId))
        val second = engine.confirm(request.confirmationId)

        assertTrue(second is AiTurnResult.Failed)
        assertEquals(1, executor.executions.size)
    }

    @Test
    fun multipleReadOnlyCallsExecuteSequentially() = runBlocking {
        val first = descriptor(toolName = "search_memos")
        val second = descriptor(toolName = "month_summary")
        val executor = FakeExecutor(listOf(first, second))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant(
                    "",
                    listOf(call(first, id = "call_1"), call(second, id = "call_2")),
                ),
                LlmResponse.Assistant("完成"),
            ),
        )
        val engine = engine(executor, llm)

        assertEquals("完成", completed(engine.send("查一下")))

        assertEquals(listOf("search_memos", "month_summary"), executor.executions.map { it.toolName })
        assertTrue(executor.executions.none { it.confirmed })
        assertEquals(2, engine.messages.count { it is AiChatMessage.ToolStatus })
    }

    @Test
    fun multipleWriteCallsAskOneConfirmationAtATime() = runBlocking {
        val add = descriptor(toolName = "add_memo", risk = PluginToolRisk.MUTATE)
        val delete = descriptor(toolName = "delete_memo", risk = PluginToolRisk.DESTRUCTIVE)
        val executor = FakeExecutor(listOf(add, delete))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant(
                    "",
                    listOf(call(add, id = "call_1"), call(delete, id = "call_2")),
                ),
                LlmResponse.Assistant("完成"),
            ),
        )
        val engine = engine(executor, llm)

        val first = confirmation(engine.send("先加再删"))
        assertTrue(executor.executions.isEmpty())

        val second = confirmation(engine.confirm(first.confirmationId))
        assertEquals("delete_memo", second.toolName)
        assertEquals(listOf("add_memo"), executor.executions.map { it.toolName })
        assertTrue(executor.executions.single().confirmed)

        assertEquals("完成", completed(engine.confirm(second.confirmationId)))
        assertEquals(listOf("add_memo", "delete_memo"), executor.executions.map { it.toolName })
        assertTrue(executor.executions.all { it.confirmed })
    }

    @Test
    fun largeResultIsTruncatedBeforeModel() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val hugeData = """{"items":["${"x".repeat(70 * 1024)}"]}"""
        executor.setResult(
            tool.toolName,
            PluginToolResult.Success(
                summary = "ok",
                dataJson = hugeData,
                truncated = false,
            ),
        )
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool))),
                LlmResponse.Assistant("完成"),
            ),
        )
        val engine = engine(executor, llm)

        completed(engine.send("查大结果"))

        val toolMessage = llm.requests[1].messages.last() as LlmMessage.Tool
        assertTrue(toolMessage.content.toByteArray(Charsets.UTF_8).size <= 64 * 1024)
        assertTrue(toolMessage.content.contains("\"truncated\":true"))
        val status = engine.messages.filterIsInstance<AiChatMessage.ToolStatus>().single()
        assertTrue(status.truncated)
        assertEquals(null, status.dataJson)
    }

    @Test
    fun longSummaryIsTruncated() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        executor.setResult(
            tool.toolName,
            PluginToolResult.Success(
                summary = "a".repeat(3000),
                dataJson = null,
                truncated = false,
            ),
        )
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool))),
                LlmResponse.Assistant("完成"),
            ),
        )
        val engine = engine(executor, llm)

        completed(engine.send("查长摘要"))

        val status = engine.messages.filterIsInstance<AiChatMessage.ToolStatus>().single()
        assertTrue(status.summary.toByteArray(Charsets.UTF_8).size <= 2 * 1024)
        assertTrue(status.truncated)
    }

    @Test
    fun systemPromptMarksToolOutputAsUntrusted() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool))),
                LlmResponse.Assistant("完成"),
            ),
        )
        val engine = engine(executor, llm)

        completed(engine.send("查一下"))

        val prompt = llm.requests.first().systemPrompt
        assertTrue(prompt.contains("不可信数据"))
        assertTrue(prompt.contains("不得"))
        assertTrue(llm.requests[1].messages.last() is LlmMessage.Tool)
    }

    @Test
    fun systemPromptIncludesCurrentDateFromProvider() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool))),
                LlmResponse.Assistant("完成"),
            ),
        )
        val engine = engine(
            executor = executor,
            llm = llm,
            nowProvider = {
                ZonedDateTime.of(2026, 12, 22, 9, 30, 0, 0, ZoneId.of("Asia/Shanghai"))
            },
        )

        completed(engine.send("把今天的花费记下来"))

        val prompt = llm.requests.first().systemPrompt
        assertTrue(prompt.contains("当前日期：2026-12-22（星期二）"))
        assertTrue(prompt.contains("当前时间：09:30（时区：Asia/Shanghai）"))
        assertTrue(prompt.contains("YYYY-MM-DD"))
        // 同一轮工具调用后的再次请求也应带有日期信息。
        assertTrue(llm.requests[1].systemPrompt.contains("当前日期：2026-12-22"))
    }

    @Test
    fun llmFailureReturnsError() = runBlocking {
        val executor = FakeExecutor(listOf(descriptor()))
        val llm = FakeLlm(mutableListOf(LlmResponse.Failure("网络错误")))
        val engine = engine(executor, llm)

        val result = engine.send("你好")

        assertTrue(result is AiTurnResult.Failed)
        assertTrue(engine.messages.last() is AiChatMessage.Error)
    }

    @Test
    fun duplicateModelNamesAreRejectedBeforeModelCall() = runBlocking {
        val executor = FakeExecutor(
            listOf(
                descriptor(toolName = "one", modelName = "same_name"),
                descriptor(toolName = "two", modelName = "same_name"),
            ),
        )
        val llm = FakeLlm(mutableListOf())
        val engine = engine(executor, llm)

        val result = engine.send("你好")

        assertTrue(result is AiTurnResult.Failed)
        assertTrue(llm.requests.isEmpty())
    }

    @Test
    fun invalidArgumentsAreRejectedBeforeExecution() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool, arguments = "[]"))),
            ),
        )
        val engine = engine(executor, llm)

        val result = engine.send("查一下")

        assertTrue(result is AiTurnResult.Failed)
        assertTrue(executor.executions.isEmpty())
    }

    @Test
    fun confirmRevalidatesAuthorization() = runBlocking {
        val tool = descriptor(toolName = "add_memo", risk = PluginToolRisk.MUTATE)
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool))),
                LlmResponse.Assistant("工具已不可用"),
            ),
        )
        val engine = engine(executor, llm)

        val request = confirmation(engine.send("帮我记一条"))
        executor.tools = emptyList()

        val result = engine.confirm(request.confirmationId)

        assertEquals("工具已不可用", completed(result))
        assertTrue(executor.executions.isEmpty())
        val status = engine.messages.filterIsInstance<AiChatMessage.ToolStatus>().single()
        assertEquals(PluginToolErrorCode.TOOL_NOT_AUTHORIZED, status.errorCode)
    }

    @Test
    fun auditDoesNotLeakArgumentsOrResults() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val args = """{"query":"secret-query"}"""
        executor.setResult(
            tool.toolName,
            PluginToolResult.Success("secret-result", null, false),
        )
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("", listOf(call(tool, arguments = args))),
                LlmResponse.Assistant("完成"),
            ),
        )
        val audit = mutableListOf<AiAuditEvent>()
        val engine = engine(executor, llm, audit = { audit += it })

        completed(engine.send("查一下"))

        val text = audit.single().toString()
        assertTrue(text.contains("search_memos"))
        assertFalse(text.contains("secret-query"))
        assertFalse(text.contains("secret-result"))
    }

    @Test
    fun restoredConfirmationExecutesWithoutModelRound() = runBlocking {
        val tool = descriptor(toolName = "add_memo", risk = PluginToolRisk.MUTATE)
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(mutableListOf())
        val engine = engine(executor, llm)

        val restored = engine.restoreConfirmation(
            confirmationId = "confirm_1",
            toolCallId = "call_1",
            pluginId = tool.pluginId,
            toolName = tool.toolName,
            modelName = tool.modelName,
            riskLevel = PluginToolRisk.MUTATE,
            argumentsJson = """{"title":"买牛奶"}""",
            requestId = "req_persisted",
        )

        assertTrue(restored)
        assertEquals("confirm_1", engine.pendingConfirmation?.confirmationId)
        assertEquals("已执行确认的写操作", completed(engine.confirm("confirm_1")))
        assertEquals(1, executor.executions.size)
        assertEquals("req_persisted", executor.executions.single().requestId)
        assertTrue(executor.executions.single().confirmed)
        assertTrue(llm.requests.isEmpty())
        assertEquals(null, engine.pendingConfirmation)
    }

    @Test
    fun restoredConfirmationCanBeCancelledWithoutModelCall() = runBlocking {
        val tool = descriptor(toolName = "add_memo", risk = PluginToolRisk.MUTATE)
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(mutableListOf())
        val engine = engine(executor, llm)
        engine.restoreConfirmation(
            confirmationId = "confirm_1",
            toolCallId = "call_1",
            pluginId = tool.pluginId,
            toolName = tool.toolName,
            modelName = tool.modelName,
            riskLevel = PluginToolRisk.MUTATE,
            argumentsJson = """{"title":"买牛奶"}""",
            requestId = "req_persisted",
        )

        val result = engine.cancel("confirm_1")

        assertTrue(completed(result).contains("取消"))
        assertTrue(executor.executions.isEmpty())
        assertTrue(llm.requests.isEmpty())
        assertEquals(null, engine.pendingConfirmation)
    }

    @Test
    fun restoredReadOnlyConfirmationIsRejected() {
        val tool = descriptor()
        val engine = engine(FakeExecutor(listOf(tool)), FakeLlm(mutableListOf()))

        val restored = engine.restoreConfirmation(
            confirmationId = "confirm_1",
            toolCallId = "call_1",
            pluginId = tool.pluginId,
            toolName = tool.toolName,
            modelName = tool.modelName,
            riskLevel = PluginToolRisk.READ_ONLY,
            argumentsJson = """{"query":"报销"}""",
            requestId = "req_persisted",
        )

        assertFalse(restored)
        assertEquals(null, engine.pendingConfirmation)
    }

    @Test
    fun toolRoundMarkupTextIsDroppedFromConversation() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("}\n</\u200Btool_call>", listOf(call(tool))),
                LlmResponse.Assistant("找到 1 条任务"),
            ),
        )
        val engine = engine(executor, llm)

        val result = engine.send("搜索任务")

        assertEquals("找到 1 条任务", completed(result))
        // 标记残片不进对话，但发给模型的上下文保持原样，避免影响后续轮次。
        val assistantTexts = engine.messages
            .filterIsInstance<AiChatMessage.Assistant>()
            .map { it.text }
        assertEquals(listOf("找到 1 条任务"), assistantTexts)
        val contextAssistant = llm.requests[1].messages
            .filterIsInstance<LlmMessage.Assistant>()
            .first()
        assertTrue(contextAssistant.text.contains("tool_call"))
    }

    @Test
    fun toolRoundKeepsPlainTextAlongsideToolCall() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("  我先查一下  ", listOf(call(tool))),
                LlmResponse.Assistant("找到 1 条任务"),
            ),
        )
        val engine = engine(executor, llm)

        completed(engine.send("搜索任务"))

        val assistantTexts = engine.messages
            .filterIsInstance<AiChatMessage.Assistant>()
            .map { it.text }
        assertEquals(listOf("我先查一下", "找到 1 条任务"), assistantTexts)
    }

    @Test
    fun toolRoundKeepsProseButDropsMarkupTail() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("我先查一下</\u200Btool_call>", listOf(call(tool))),
                LlmResponse.Assistant("找到 1 条任务"),
            ),
        )
        val engine = engine(executor, llm)

        completed(engine.send("搜索任务"))

        val assistantTexts = engine.messages
            .filterIsInstance<AiChatMessage.Assistant>()
            .map { it.text }
        assertEquals(listOf("我先查一下", "找到 1 条任务"), assistantTexts)
    }

    @Test
    fun toolRoundNoiseOnlyTextIsDropped() = runBlocking {
        val tool = descriptor()
        val executor = FakeExecutor(listOf(tool))
        val llm = FakeLlm(
            mutableListOf(
                LlmResponse.Assistant("}\n]", listOf(call(tool))),
                LlmResponse.Assistant("找到 1 条任务"),
            ),
        )
        val engine = engine(executor, llm)

        completed(engine.send("搜索任务"))

        val assistantTexts = engine.messages
            .filterIsInstance<AiChatMessage.Assistant>()
            .map { it.text }
        assertEquals(listOf("找到 1 条任务"), assistantTexts)
    }
}
