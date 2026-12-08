package com.lifehub.app.ai

import com.lifehub.aiharness.AiAuditEvent
import com.lifehub.aiharness.PluginToolErrorCode
import com.lifehub.aiharness.PluginToolRequest
import com.lifehub.aiharness.PluginToolResult
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.pluginapi.PluginAiTool
import com.lifehub.pluginapi.PluginAiToolCallRequest
import com.lifehub.pluginapi.PluginAiToolCallResponse
import com.lifehub.pluginapi.PluginAiToolErrorCodes
import com.lifehub.pluginapi.PluginAiToolErrorPayload
import com.lifehub.pluginapi.PluginAiToolResultPayload
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PluginToolExecutorImplTest {

    private fun setup(
        risk: PluginToolRisk = PluginToolRisk.READ_ONLY,
        pluginEnabled: Boolean = true,
        toolGranted: Boolean = false,
        ioDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        timeoutMillis: Long = 1_000L,
        audit: (AiAuditEvent) -> Unit = {},
        onRefresh: (String, List<String>) -> Unit = { _, _ -> },
        invoke: (PluginAiToolCallRequest) -> PluginAiToolCallResponse?,
    ): PluginToolExecutorImpl {
        val name = if (risk == PluginToolRisk.READ_ONLY) "search_memos" else "add_memo"
        val manifestRisk = when (risk) {
            PluginToolRisk.READ_ONLY -> "read_only"
            PluginToolRisk.MUTATE -> "mutate"
            PluginToolRisk.DESTRUCTIVE -> "destructive"
        }
        val descriptor = aiDescriptor(
            manifest = aiManifest(
                tools = listOf(PluginAiTool(name, "测试工具", manifestRisk)),
            ),
        )
        val grants = FakeAiToolGrants(pluginEnabled = pluginEnabled).apply {
            if (toolGranted) setToolGranted(TEST_AI_PLUGIN_ID, name, true)
        }
        val authorizer = AiToolAuthorizer(
            descriptorProvider = { descriptor },
            grants = grants,
        )
        return PluginToolExecutorImpl(
            catalogProvider = { listOf(aiTool(name, risk)) },
            authorizer = authorizer,
            invoke = invoke,
            ioDispatcher = ioDispatcher,
            readOnlyTimeoutMillis = timeoutMillis,
            writeTimeoutMillis = timeoutMillis,
            audit = audit,
            onRefresh = onRefresh,
        )
    }

    private fun request(
        tool: String = "search_memos",
        arguments: String = """{"query":"报销"}""",
        requestId: String = "req_1",
        confirmed: Boolean = false,
    ): PluginToolRequest = PluginToolRequest(
        pluginId = TEST_AI_PLUGIN_ID,
        toolName = tool,
        argumentsJson = arguments,
        requestId = requestId,
        confirmed = confirmed,
    )

    private fun success(summary: String = "ok"): PluginAiToolCallResponse =
        PluginAiToolCallResponse(
            ok = true,
            result = PluginAiToolResultPayload(summary = summary),
        )

    @Test
    fun executesReadOnlyTool() = runBlocking {
        val requests = mutableListOf<PluginAiToolCallRequest>()
        val audit = mutableListOf<AiAuditEvent>()
        val executor = setup(
            audit = { audit += it },
            invoke = { payload ->
                requests += payload
                PluginAiToolCallResponse(
                    ok = true,
                    result = PluginAiToolResultPayload(
                        summary = "找到 1 条",
                        data = buildJsonObject { put("count", 1) },
                    ),
                    refreshSourceIds = listOf("memo_entries"),
                )
            },
        )

        val result = executor.execute(request())

        assertTrue(result is PluginToolResult.Success)
        result as PluginToolResult.Success
        assertEquals("找到 1 条", result.summary)
        assertTrue(result.dataJson!!.contains("\"count\""))
        assertEquals(listOf("memo_entries"), result.refreshSourceIds)
        assertEquals(1, requests.size)
        assertEquals("req_1", requests.single().requestId)
        assertFalse(requests.single().confirmed)
        assertTrue(audit.single().success)
    }

    @Test
    fun rejectsUnauthorizedPlugin() = runBlocking {
        val executor = setup(
            pluginEnabled = false,
            invoke = { error("不应该调用 provider") },
        )

        val result = executor.execute(request())

        assertTrue(result is PluginToolResult.Failure)
        assertEquals(
            PluginToolErrorCode.TOOL_NOT_AUTHORIZED,
            (result as PluginToolResult.Failure).code,
        )
    }

    @Test
    fun writeToolRequiresConfirmation() = runBlocking {
        val executor = setup(
            risk = PluginToolRisk.MUTATE,
            toolGranted = true,
            invoke = { error("不应该调用 provider") },
        )

        val result = executor.execute(request(tool = "add_memo", confirmed = false))

        assertTrue(result is PluginToolResult.Failure)
        assertEquals(
            PluginToolErrorCode.CONFIRMATION_REQUIRED,
            (result as PluginToolResult.Failure).code,
        )
    }

    @Test
    fun confirmedWriteExecutes() = runBlocking {
        val requests = mutableListOf<PluginAiToolCallRequest>()
        val executor = setup(
            risk = PluginToolRisk.MUTATE,
            toolGranted = true,
            invoke = { payload ->
                requests += payload
                success("已添加")
            },
        )

        val result = executor.execute(request(tool = "add_memo", confirmed = true))

        assertTrue(result is PluginToolResult.Success)
        assertEquals("已添加", (result as PluginToolResult.Success).summary)
        assertTrue(requests.single().confirmed)
    }

    @Test
    fun rejectsInvalidArgumentsBeforeProvider() = runBlocking {
        val executor = setup(invoke = { error("不应该调用 provider") })

        val result = executor.execute(request(arguments = """{}"""))

        assertTrue(result is PluginToolResult.Failure)
        assertEquals(
            PluginToolErrorCode.INVALID_ARGUMENTS,
            (result as PluginToolResult.Failure).code,
        )
    }

    @Test
    fun rejectsInvalidRequestId() = runBlocking {
        val executor = setup(invoke = { error("不应该调用 provider") })

        val result = executor.execute(request(requestId = "bad id"))

        assertTrue(result is PluginToolResult.Failure)
        assertEquals(
            PluginToolErrorCode.INVALID_ARGUMENTS,
            (result as PluginToolResult.Failure).code,
        )
    }

    @Test
    fun mapsProviderErrorCode() = runBlocking {
        val executor = setup(
            invoke = {
                PluginAiToolCallResponse(
                    ok = false,
                    error = PluginAiToolErrorPayload(
                        code = PluginAiToolErrorCodes.INVALID_ARGUMENTS,
                        message = "query 不能为空",
                    ),
                )
            },
        )

        val result = executor.execute(request())

        assertTrue(result is PluginToolResult.Failure)
        assertEquals(
            PluginToolErrorCode.INVALID_ARGUMENTS,
            (result as PluginToolResult.Failure).code,
        )
    }

    @Test
    fun timesOutSlowProvider() = runBlocking {
        val executor = setup(
            ioDispatcher = Dispatchers.IO,
            timeoutMillis = 5L,
            invoke = {
                Thread.sleep(50)
                success()
            },
        )

        val result = executor.execute(request())

        assertTrue(result is PluginToolResult.Failure)
        assertEquals(
            PluginToolErrorCode.TIMEOUT,
            (result as PluginToolResult.Failure).code,
        )
    }

    @Test
    fun dropsOversizedResultData() = runBlocking {
        val executor = setup(
            invoke = {
                PluginAiToolCallResponse(
                    ok = true,
                    result = PluginAiToolResultPayload(
                        summary = "ok",
                        data = buildJsonObject {
                            put("items", "x".repeat(70 * 1024))
                        },
                    ),
                )
            },
        )

        val result = executor.execute(request())

        assertTrue(result is PluginToolResult.Success)
        result as PluginToolResult.Success
        assertEquals(null, result.dataJson)
        assertTrue(result.truncated)
    }

    @Test
    fun auditDoesNotContainArgumentsOrResults() = runBlocking {
        val audit = mutableListOf<AiAuditEvent>()
        val executor = setup(
            audit = { audit += it },
            invoke = { success("secret-result") },
        )

        executor.execute(request(arguments = """{"query":"secret-query"}"""))

        val text = audit.single().toString()
        assertTrue(text.contains("search_memos"))
        assertFalse(text.contains("secret-query"))
        assertFalse(text.contains("secret-result"))
    }

    @Test
    fun publishesRefreshAfterSuccessfulCall() = runBlocking {
        val refreshes = mutableListOf<Pair<String, List<String>>>()
        val executor = setup(
            onRefresh = { pluginId, sourceIds -> refreshes += pluginId to sourceIds },
            invoke = {
                PluginAiToolCallResponse(
                    ok = true,
                    result = PluginAiToolResultPayload(summary = "已添加"),
                    refreshSourceIds = listOf("memo_entries"),
                )
            },
        )

        val result = executor.execute(request())

        assertTrue(result is PluginToolResult.Success)
        assertEquals(listOf(TEST_AI_PLUGIN_ID to listOf("memo_entries")), refreshes)
    }

    @Test
    fun skipsRefreshWhenCallFailsOrHasNoSources() = runBlocking {
        val refreshes = mutableListOf<Pair<String, List<String>>>()
        var call = 0
        val executor = setup(
            onRefresh = { pluginId, sourceIds -> refreshes += pluginId to sourceIds },
            invoke = {
                call++
                if (call == 1) {
                    PluginAiToolCallResponse(
                        ok = false,
                        error = PluginAiToolErrorPayload(
                            code = PluginAiToolErrorCodes.INTERNAL_ERROR,
                            message = "失败",
                        ),
                        refreshSourceIds = listOf("memo_entries"),
                    )
                } else {
                    success("无刷新")
                }
            },
        )

        executor.execute(request())
        executor.execute(request(requestId = "req_2"))

        assertTrue(refreshes.isEmpty())
    }

    @Test
    fun reportsUnknownTool() = runBlocking {
        val executor = setup(invoke = { error("不应该调用 provider") })

        val result = executor.execute(request(tool = "missing_tool"))

        assertTrue(result is PluginToolResult.Failure)
        assertEquals(
            PluginToolErrorCode.TOOL_NOT_FOUND,
            (result as PluginToolResult.Failure).code,
        )
    }

    @Test
    fun serializesCallsForSamePlugin() = runBlocking {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val executor = setup(
            ioDispatcher = Dispatchers.IO,
            timeoutMillis = 5_000L,
            invoke = {
                val current = active.incrementAndGet()
                maxActive.updateAndGet { max -> maxOf(max, current) }
                Thread.sleep(150)
                active.decrementAndGet()
                success()
            },
        )

        val results = listOf(
            async { executor.execute(request(requestId = "req_a")) },
            async { executor.execute(request(requestId = "req_b")) },
        ).awaitAll()

        assertTrue(results.all { it is PluginToolResult.Success })
        assertEquals(1, maxActive.get())
    }

    @Test
    fun runsDifferentPluginsInParallel() = runBlocking {
        val pluginB = "com.test.plugin_b"
        val toolA = aiTool()
        val toolB = aiTool(
            name = "search_notes",
            modelName = "com_test_plugin_b__search_notes",
        ).copy(pluginId = pluginB)
        val authorizer = AiToolAuthorizer(
            descriptorProvider = { pluginId ->
                val tools = if (pluginId == pluginB) {
                    listOf(PluginAiTool("search_notes", "搜索笔记", "read_only"))
                } else {
                    listOf(PluginAiTool("search_memos", "搜索备忘", "read_only"))
                }
                aiDescriptor(
                    pluginId = pluginId,
                    manifest = aiManifest(tools = tools).copy(pluginId = pluginId),
                )
            },
            grants = FakeAiToolGrants(pluginEnabled = true),
        )
        val bothStarted = CountDownLatch(2)
        val executor = PluginToolExecutorImpl(
            catalogProvider = { listOf(toolA, toolB) },
            authorizer = authorizer,
            invoke = {
                bothStarted.countDown()
                bothStarted.await(2, TimeUnit.SECONDS)
                success()
            },
            ioDispatcher = Dispatchers.IO,
            readOnlyTimeoutMillis = 5_000L,
            writeTimeoutMillis = 5_000L,
        )

        val results = listOf(
            async {
                executor.execute(
                    request().copy(pluginId = TEST_AI_PLUGIN_ID, requestId = "req_a"),
                )
            },
            async {
                executor.execute(
                    request(tool = "search_notes")
                        .copy(pluginId = pluginB, requestId = "req_b"),
                )
            },
        ).awaitAll()

        assertTrue(results.all { it is PluginToolResult.Success })
        assertTrue("两个插件应并行执行", bothStarted.count == 0L)
    }
}
