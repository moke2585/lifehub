package com.lifehub.app.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Anthropic Messages 协议版本头。 */
internal const val ANTHROPIC_VERSION = "2023-06-01"

/**
 * 三种协议共用的脱敏文案。
 *
 * 绝不包含 API Key、请求正文或服务端原始响应，避免把密钥与用户数据带进对话或日志。
 */
internal object AiLlmErrors {
    const val DISABLED = "AI 助手未开启"
    const val UNCONFIGURED = "尚未配置模型"
    const val MISSING_KEY = "尚未配置 API Key"
    const val INVALID_ENDPOINT = "Endpoint 配置无效"
    const val UNREACHABLE = "无法连接模型服务"
    const val EMPTY_RESPONSE = "模型响应为空"
    const val MALFORMED_RESPONSE = "模型响应格式不正确"
    const val NO_CONTENT = "模型没有返回内容"
    const val MODEL_ERROR = "模型返回错误"
    const val UNSUPPORTED_PROTOCOL = "不支持的消息协议"

    fun httpMessage(status: Int): String = when (status) {
        401, 403 -> "模型鉴权失败，请检查 API Key"
        402 -> "模型账户余额不足，请充值后重试"
        404 -> "模型接口不存在，请检查 Endpoint"
        408, 504 -> "模型请求超时"
        429 -> "模型请求过于频繁，请稍后再试"
        in 500..599 -> "模型服务暂时不可用"
        else -> "模型请求失败（HTTP $status）"
    }
}

/** 工具 schema 解析失败时退化为空对象 schema，避免把非法 JSON 发给模型服务。 */
internal fun parseSchemaOrEmptyObject(raw: String): JsonElement =
    runCatching { Json.parseToJsonElement(raw) }
        .getOrElse { buildJsonObject { put("type", "object") } }

/** 工具参数解析失败时退化为空对象。 */
internal fun parseArgumentsOrEmptyObject(raw: String): JsonElement =
    runCatching { Json.parseToJsonElement(raw) }
        .getOrElse { buildJsonObject { } }

/** 只接受 JSON 字符串原始值；对象与数组返回 null。 */
internal fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull
