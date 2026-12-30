package com.lifehub.app.ai

import com.lifehub.aiharness.LlmClient
import com.lifehub.aiharness.LlmRequest
import com.lifehub.aiharness.LlmResponse

/**
 * 按当前生效档案的协议选择 LLM 客户端。
 *
 * 总开关与配置检查只做一次；具体协议的错误文案仍由各自客户端脱敏后返回。
 */
class RoutingLlmClient(
    private val settingsProvider: () -> AiSettings,
    private val clients: Map<AiWireFormat, LlmClient>,
) : LlmClient {

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val settings = settingsProvider()
        if (!settings.enabled) return LlmResponse.Failure(AiLlmErrors.DISABLED)
        if (!settings.isConfigured) return LlmResponse.Failure(AiLlmErrors.UNCONFIGURED)
        val client = clients[settings.wireFormat]
            ?: return LlmResponse.Failure(AiLlmErrors.UNSUPPORTED_PROTOCOL)
        return client.complete(request)
    }

    /**
     * 流式生成；只在尚未输出任何内容就失败时回退到非流式重试一次。
     *
     * 服务商可能不支持 stream（4xx、200 非 SSE 或连接异常），此时回退可保住可用性；
     * 已经输出部分文本后不再回退，避免同一段内容重复出现。
     */
    override suspend fun stream(
        request: LlmRequest,
        onTextDelta: (String) -> Unit,
        stopped: () -> Boolean,
    ): LlmResponse {
        val settings = settingsProvider()
        if (!settings.enabled) return LlmResponse.Failure(AiLlmErrors.DISABLED)
        if (!settings.isConfigured) return LlmResponse.Failure(AiLlmErrors.UNCONFIGURED)
        val client = clients[settings.wireFormat]
            ?: return LlmResponse.Failure(AiLlmErrors.UNSUPPORTED_PROTOCOL)

        var emitted = false
        val streamed = client.stream(
            request = request,
            onTextDelta = { delta ->
                emitted = true
                onTextDelta(delta)
            },
            stopped = stopped,
        )
        val failure = streamed as? LlmResponse.Failure ?: return streamed
        if (emitted || stopped() || failure.message in NO_FALLBACK_ERRORS) return streamed
        return client.complete(request)
    }

    private companion object {
        /** 配置错误与鉴权/余额/限流错误不再盲目回退非流式，避免加倍请求。 */
        val NO_FALLBACK_ERRORS = setOf(
            AiLlmErrors.DISABLED,
            AiLlmErrors.UNCONFIGURED,
            AiLlmErrors.MISSING_KEY,
            AiLlmErrors.INVALID_ENDPOINT,
            AiLlmErrors.UNSUPPORTED_PROTOCOL,
            AiLlmErrors.httpMessage(401),
            AiLlmErrors.httpMessage(402),
            AiLlmErrors.httpMessage(403),
            AiLlmErrors.httpMessage(429),
        )
    }
}
