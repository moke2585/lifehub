package com.lifehub.app.ai

import com.lifehub.aiharness.LlmClient
import com.lifehub.aiharness.LlmMessage
import com.lifehub.aiharness.LlmRequest
import com.lifehub.aiharness.LlmResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingLlmClientTest {

    private class RecordingClient(private val response: LlmResponse) : LlmClient {
        var calls: Int = 0

        override suspend fun complete(request: LlmRequest): LlmResponse {
            calls++
            return response
        }
    }

    private class StreamingClient(
        private val streamResponse: LlmResponse,
        private val completeResponse: LlmResponse,
        private val deltas: List<String> = emptyList(),
    ) : LlmClient {
        var streamCalls: Int = 0
        var completeCalls: Int = 0

        override suspend fun complete(request: LlmRequest): LlmResponse {
            completeCalls++
            return completeResponse
        }

        override suspend fun stream(
            request: LlmRequest,
            onTextDelta: (String) -> Unit,
            stopped: () -> Boolean,
        ): LlmResponse {
            streamCalls++
            deltas.forEach { onTextDelta(it) }
            return streamResponse
        }
    }

    private val request = LlmRequest(
        systemPrompt = "system",
        messages = listOf(LlmMessage.User("你好")),
        tools = emptyList(),
    )

    private fun settings(wireFormat: AiWireFormat) = AiSettings(
        enabled = true,
        profileId = "p_test",
        baseUrl = "https://api.example.com/v1",
        model = "model",
        wireFormat = wireFormat,
    )

    @Test
    fun routesToActiveProtocol() = runBlocking {
        val openAi = RecordingClient(LlmResponse.Assistant("openai"))
        val anthropic = RecordingClient(LlmResponse.Assistant("anthropic"))
        val gemini = RecordingClient(LlmResponse.Assistant("gemini"))
        val current = settings(AiWireFormat.GEMINI)
        val client = RoutingLlmClient(
            settingsProvider = { current },
            clients = mapOf(
                AiWireFormat.OPENAI_CHAT to openAi,
                AiWireFormat.ANTHROPIC_MESSAGES to anthropic,
                AiWireFormat.GEMINI to gemini,
            ),
        )

        val result = client.complete(request) as LlmResponse.Assistant

        assertEquals("gemini", result.text)
        assertEquals(0, openAi.calls)
        assertEquals(0, anthropic.calls)
        assertEquals(1, gemini.calls)
    }

    @Test
    fun refusesWhenDisabledOrUnconfigured() = runBlocking {
        val delegate = RecordingClient(LlmResponse.Assistant("ok"))
        val disabled = RoutingLlmClient(
            settingsProvider = { settings(AiWireFormat.OPENAI_CHAT).copy(enabled = false) },
            clients = mapOf(AiWireFormat.OPENAI_CHAT to delegate),
        )
        val unconfigured = RoutingLlmClient(
            settingsProvider = { settings(AiWireFormat.OPENAI_CHAT).copy(baseUrl = "") },
            clients = mapOf(AiWireFormat.OPENAI_CHAT to delegate),
        )

        assertEquals(
            AiLlmErrors.DISABLED,
            (disabled.complete(request) as LlmResponse.Failure).message,
        )
        assertEquals(
            AiLlmErrors.UNCONFIGURED,
            (unconfigured.complete(request) as LlmResponse.Failure).message,
        )
        assertEquals(0, delegate.calls)
    }

    @Test
    fun reportsUnsupportedProtocol() = runBlocking {
        val client = RoutingLlmClient(
            settingsProvider = { settings(AiWireFormat.ANTHROPIC_MESSAGES) },
            clients = mapOf(AiWireFormat.OPENAI_CHAT to RecordingClient(LlmResponse.Assistant("ok"))),
        )

        assertEquals(
            AiLlmErrors.UNSUPPORTED_PROTOCOL,
            (client.complete(request) as LlmResponse.Failure).message,
        )
    }

    @Test
    fun streamsThroughActiveProtocol() = runBlocking {
        val openAi = StreamingClient(LlmResponse.Assistant("openai"), LlmResponse.Assistant("unused"))
        val gemini = StreamingClient(
            streamResponse = LlmResponse.Assistant("gemini"),
            completeResponse = LlmResponse.Assistant("unused"),
            deltas = listOf("ge", "mini"),
        )
        val client = RoutingLlmClient(
            settingsProvider = { settings(AiWireFormat.GEMINI) },
            clients = mapOf(
                AiWireFormat.OPENAI_CHAT to openAi,
                AiWireFormat.GEMINI to gemini,
            ),
        )

        val deltas = mutableListOf<String>()
        val result = client.stream(request, { deltas += it }, stopped = { false })

        assertEquals("gemini", (result as LlmResponse.Assistant).text)
        assertEquals(listOf("ge", "mini"), deltas)
        assertEquals(0, openAi.streamCalls)
        assertEquals(1, gemini.streamCalls)
        assertEquals(0, gemini.completeCalls)
    }

    @Test
    fun fallsBackToCompleteWhenStreamFailsBeforeAnyDelta() = runBlocking {
        val delegate = StreamingClient(
            streamResponse = LlmResponse.Failure(AiLlmErrors.UNREACHABLE),
            completeResponse = LlmResponse.Assistant("非流式结果"),
        )
        val client = RoutingLlmClient(
            settingsProvider = { settings(AiWireFormat.OPENAI_CHAT) },
            clients = mapOf(AiWireFormat.OPENAI_CHAT to delegate),
        )

        val deltas = mutableListOf<String>()
        val result = client.stream(request, { deltas += it }, stopped = { false })

        assertEquals("非流式结果", (result as LlmResponse.Assistant).text)
        assertTrue(deltas.isEmpty())
        assertEquals(1, delegate.streamCalls)
        assertEquals(1, delegate.completeCalls)
    }

    @Test
    fun doesNotFallBackAfterEmittingText() = runBlocking {
        val delegate = StreamingClient(
            streamResponse = LlmResponse.Failure(AiLlmErrors.UNREACHABLE),
            completeResponse = LlmResponse.Assistant("不该被调用"),
            deltas = listOf("部分"),
        )
        val client = RoutingLlmClient(
            settingsProvider = { settings(AiWireFormat.OPENAI_CHAT) },
            clients = mapOf(AiWireFormat.OPENAI_CHAT to delegate),
        )

        val deltas = mutableListOf<String>()
        val result = client.stream(request, { deltas += it }, stopped = { false })

        assertTrue(result is LlmResponse.Failure)
        assertEquals(listOf("部分"), deltas)
        assertEquals(0, delegate.completeCalls)
    }

    @Test
    fun doesNotFallBackWhenStoppedOrConfigurationError() = runBlocking {
        val stoppedDelegate = StreamingClient(
            streamResponse = LlmResponse.Failure(AiLlmErrors.UNREACHABLE),
            completeResponse = LlmResponse.Assistant("不该被调用"),
        )
        val stoppedClient = RoutingLlmClient(
            settingsProvider = { settings(AiWireFormat.OPENAI_CHAT) },
            clients = mapOf(AiWireFormat.OPENAI_CHAT to stoppedDelegate),
        )
        assertTrue(stoppedClient.stream(request, {}, stopped = { true }) is LlmResponse.Failure)
        assertEquals(0, stoppedDelegate.completeCalls)

        val configDelegate = StreamingClient(
            streamResponse = LlmResponse.Failure(AiLlmErrors.MISSING_KEY),
            completeResponse = LlmResponse.Assistant("不该被调用"),
        )
        val configClient = RoutingLlmClient(
            settingsProvider = { settings(AiWireFormat.OPENAI_CHAT) },
            clients = mapOf(AiWireFormat.OPENAI_CHAT to configDelegate),
        )
        val result = configClient.stream(request, {}, stopped = { false })
        assertEquals(AiLlmErrors.MISSING_KEY, (result as LlmResponse.Failure).message)
        assertEquals(0, configDelegate.completeCalls)
    }

    @Test
    fun refusesStreamWhenDisabledOrUnsupported() = runBlocking {
        val delegate = StreamingClient(LlmResponse.Assistant("ok"), LlmResponse.Assistant("ok"))
        val disabled = RoutingLlmClient(
            settingsProvider = { settings(AiWireFormat.OPENAI_CHAT).copy(enabled = false) },
            clients = mapOf(AiWireFormat.OPENAI_CHAT to delegate),
        )
        val unsupported = RoutingLlmClient(
            settingsProvider = { settings(AiWireFormat.ANTHROPIC_MESSAGES) },
            clients = mapOf(AiWireFormat.OPENAI_CHAT to delegate),
        )

        assertEquals(
            AiLlmErrors.DISABLED,
            (disabled.stream(request, {}, stopped = { false }) as LlmResponse.Failure).message,
        )
        assertEquals(
            AiLlmErrors.UNSUPPORTED_PROTOCOL,
            (unsupported.stream(request, {}, stopped = { false }) as LlmResponse.Failure).message,
        )
        assertEquals(0, delegate.streamCalls)
    }
}
