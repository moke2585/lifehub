package com.lifehub.app.ai

import android.content.SharedPreferences
import androidx.core.content.edit
import com.lifehub.aiharness.AiChatMessage
import com.lifehub.aiharness.AiConversationSnapshot
import com.lifehub.aiharness.LlmImage
import com.lifehub.aiharness.LlmMessage
import com.lifehub.aiharness.LlmToolCall
import com.lifehub.aiharness.PluginToolErrorCode
import com.lifehub.aiharness.PluginToolRisk
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 持久化的图片附件：Base64 原始字节（不含 data URL 前缀）。 */
@Serializable
data class StoredLlmImage(
    val mimeType: String,
    val base64: String,
)

/** 持久化的界面消息（不含待确认卡片；工具结果的 dataJson 在落盘前丢弃以控制体积）。 */
@Serializable
data class StoredAiChatMessage(
    val kind: String,
    val text: String = "",
    val toolCallId: String = "",
    val pluginId: String = "",
    val toolName: String = "",
    val riskLevel: String = "",
    val summary: String = "",
    val truncated: Boolean = false,
    val errorCode: String? = null,
    val durationMs: Long = 0,
    val images: List<StoredLlmImage> = emptyList(),
)

@Serializable
data class StoredAiToolCall(
    val id: String,
    val modelName: String,
    val argumentsJson: String,
)

@Serializable
data class StoredLlmMessage(
    val role: String,
    val text: String = "",
    val toolCalls: List<StoredAiToolCall> = emptyList(),
    val toolCallId: String = "",
    val toolName: String = "",
    val images: List<StoredLlmImage> = emptyList(),
)

@Serializable
data class StoredAiConversation(
    val version: Int = 1,
    val messages: List<StoredAiChatMessage> = emptyList(),
    val llmMessages: List<StoredLlmMessage> = emptyList(),
)

interface AiConversationStore {
    fun read(): AiConversationSnapshot?
    fun write(snapshot: AiConversationSnapshot)
    fun clear()
}

/**
 * 用 SharedPreferences 保存最近一次会话：界面消息与发给模型的上下文各存一份。
 *
 * 进程被杀或重启后可以恢复历史并继续对话；对话包含敏感内容，只存放在应用私有存储中。
 * 待确认卡片仍由 [AiConfirmationStore] 单独持久化，不写入会话快照。
 */
class SharedPreferencesAiConversationStore(
    private val preferences: SharedPreferences,
    private val maxChars: Int = MAX_STORED_CHARS,
) : AiConversationStore {

    private val json = Json { ignoreUnknownKeys = true }

    override fun read(): AiConversationSnapshot? {
        val raw = preferences.getString(KEY_CONVERSATION, null) ?: return null
        val stored = runCatching { json.decodeFromString<StoredAiConversation>(raw) }.getOrNull()
        if (stored == null) {
            clear()
            return null
        }
        val snapshot = AiConversationSnapshot(
            messages = stored.messages.mapNotNull { it.toChatMessage() },
            llmMessages = stored.llmMessages.mapNotNull { it.toLlmMessage() },
        )
        if (snapshot.messages.isEmpty() && snapshot.llmMessages.isEmpty()) {
            clear()
            return null
        }
        return snapshot
    }

    override fun write(snapshot: AiConversationSnapshot) {
        if (snapshot.messages.isEmpty() && snapshot.llmMessages.isEmpty()) {
            clear()
            return
        }
        val messages = snapshot.messages.toStoredChatMessages()
        val llmMessages = snapshot.llmMessages.toStoredLlmMessages()
        var payload = StoredAiConversation(messages = messages, llmMessages = llmMessages)
        var encoded = json.encodeToString(payload)
        if (encoded.length > maxChars) {
            // 超大对话优先保留最近的消息与上下文，且对齐到 user 边界避免切断 tool_calls 配对导致 HTTP 400。
            val trimmedLlm = trimLlmAlignedToUser(llmMessages, MAX_LLM_WHEN_TRIMMED)
            payload = payload.copy(
                messages = messages.takeLast(MAX_MESSAGES_WHEN_TRIMMED),
                llmMessages = trimmedLlm,
            )
            encoded = json.encodeToString(payload)
        }
        if (encoded.length > maxChars) {
            // 仍超限时丢弃历史图片（保留文字），避免带图对话完全无法落盘。
            payload = payload.copy(
                messages = payload.messages.map { it.copy(images = emptyList()) },
                llmMessages = payload.llmMessages.map { it.copy(images = emptyList()) },
            )
            encoded = json.encodeToString(payload)
        }
        if (encoded.length > maxChars) {
            // 仍超限时放弃本次落盘，保留上一次快照。
            return
        }
        preferences.edit { putString(KEY_CONVERSATION, encoded) }
    }

    override fun clear() {
        preferences.edit { remove(KEY_CONVERSATION) }
    }

    private fun trimLlmAlignedToUser(
        items: List<StoredLlmMessage>,
        limit: Int,
    ): List<StoredLlmMessage> {
        if (items.size <= limit) return items
        val start = (items.size - limit).coerceAtLeast(0)
        val aligned = (start until items.size).firstOrNull { items[it].role == "user" }
            ?: return emptyList()
        return items.subList(aligned, items.size)
    }

    private fun StoredAiChatMessage.toChatMessage(): AiChatMessage? = when (kind) {
        "user" -> AiChatMessage.User(text, images.toLlmImages())

        "assistant" -> AiChatMessage.Assistant(text)

        "tool" -> {
            val risk = runCatching { PluginToolRisk.valueOf(riskLevel) }.getOrNull() ?: return null
            val error = errorCode?.let { code ->
                runCatching { PluginToolErrorCode.valueOf(code) }.getOrNull()
            }
            AiChatMessage.ToolStatus(
                toolCallId = toolCallId,
                pluginId = pluginId,
                toolName = toolName,
                riskLevel = risk,
                summary = summary,
                dataJson = null,
                truncated = truncated,
                errorCode = error,
                durationMs = durationMs,
            )
        }

        "error" -> AiChatMessage.Error(text)

        else -> null
    }

    private fun StoredLlmMessage.toLlmMessage(): LlmMessage? = when (role) {
        "user" -> LlmMessage.User(text, images.toLlmImages())

        "assistant" -> LlmMessage.Assistant(
            text = text,
            toolCalls = toolCalls.map { LlmToolCall(it.id, it.modelName, it.argumentsJson) },
        )

        "tool" -> LlmMessage.Tool(toolCallId = toolCallId, toolName = toolName, content = text)

        else -> null
    }

    private fun List<StoredLlmImage>.toLlmImages(): List<LlmImage> = mapNotNull { image ->
        if (image.mimeType.isBlank() || image.base64.isBlank()) {
            null
        } else {
            LlmImage(mimeType = image.mimeType, base64 = image.base64)
        }
    }

    private fun List<LlmImage>.toStoredImages(): List<StoredLlmImage> =
        map { StoredLlmImage(mimeType = it.mimeType, base64 = it.base64) }

    private fun List<AiChatMessage>.toStoredChatMessages(): List<StoredAiChatMessage> = mapNotNull { message ->
        when (message) {
            is AiChatMessage.User -> StoredAiChatMessage(
                kind = "user",
                text = message.text,
                images = message.images.toStoredImages(),
            )

            is AiChatMessage.Assistant -> StoredAiChatMessage(kind = "assistant", text = message.text)

            is AiChatMessage.ToolStatus -> StoredAiChatMessage(
                kind = "tool",
                toolCallId = message.toolCallId,
                pluginId = message.pluginId,
                toolName = message.toolName,
                riskLevel = message.riskLevel.name,
                summary = message.summary,
                truncated = message.truncated,
                errorCode = message.errorCode?.name,
                durationMs = message.durationMs,
            )

            is AiChatMessage.Error -> StoredAiChatMessage(kind = "error", text = message.message)

            // 待确认卡片由 AiConfirmationStore 单独持久化。
            is AiChatMessage.ConfirmationRequest -> null
        }
    }

    private fun List<LlmMessage>.toStoredLlmMessages(): List<StoredLlmMessage> = map { message ->
        when (message) {
            is LlmMessage.User -> StoredLlmMessage(
                role = "user",
                text = message.text,
                images = message.images.toStoredImages(),
            )

            is LlmMessage.Assistant -> StoredLlmMessage(
                role = "assistant",
                text = message.text,
                toolCalls = message.toolCalls.map {
                    StoredAiToolCall(it.id, it.modelName, it.argumentsJson)
                },
            )

            is LlmMessage.Tool -> StoredLlmMessage(
                role = "tool",
                text = message.content,
                toolCallId = message.toolCallId,
                toolName = message.toolName,
            )
        }
    }

    private companion object {
        const val KEY_CONVERSATION = "conversation_v1"
        const val MAX_STORED_CHARS = 4_000_000
        const val MAX_MESSAGES_WHEN_TRIMMED = 40
        const val MAX_LLM_WHEN_TRIMMED = 40
    }
}
