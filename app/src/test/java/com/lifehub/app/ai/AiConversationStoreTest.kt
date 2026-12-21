package com.lifehub.app.ai

import android.app.Application
import androidx.core.content.edit
import com.lifehub.aiharness.AiChatMessage
import com.lifehub.aiharness.AiConversationSnapshot
import com.lifehub.aiharness.LlmImage
import com.lifehub.aiharness.LlmMessage
import com.lifehub.aiharness.LlmToolCall
import com.lifehub.aiharness.PluginToolRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 会话持久化：界面消息与模型上下文往返、待确认卡片不落盘、清空。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AiConversationStoreTest {

    private val app: Application = RuntimeEnvironment.getApplication()

    private fun store() = SharedPreferencesAiConversationStore(
        app.getSharedPreferences("ai_conversation_test_${System.nanoTime()}", 0),
    )

    @Test
    fun storesMessagesAndLlmContextRoundTrip() {
        val store = store()
        val snapshot = AiConversationSnapshot(
            messages = listOf(
                AiChatMessage.User("本月支出多少"),
                AiChatMessage.ToolStatus(
                    toolCallId = "c1",
                    pluginId = "com.lifehub.plugin.ledger",
                    toolName = "query_month_summary",
                    riskLevel = PluginToolRisk.READ_ONLY,
                    summary = "本月支出 ¥100",
                    dataJson = "{\"big\":\"ignored\"}",
                    truncated = false,
                    durationMs = 42,
                ),
                AiChatMessage.ConfirmationRequest(
                    confirmationId = "conf-1",
                    toolCallId = "c2",
                    pluginId = "com.lifehub.plugin.ledger",
                    toolName = "add_entry",
                    riskLevel = PluginToolRisk.MUTATE,
                    argumentsJson = "{}",
                ),
                AiChatMessage.Assistant("本月花了 ¥100"),
                AiChatMessage.Error("连接失败"),
            ),
            llmMessages = listOf(
                LlmMessage.User("本月支出多少"),
                LlmMessage.Assistant(
                    text = "",
                    toolCalls = listOf(LlmToolCall("c1", "ledger__query_month_summary", "{}")),
                ),
                LlmMessage.Tool("c1", "ledger__query_month_summary", "{\"ok\":true}"),
            ),
        )

        store.write(snapshot)
        val restored = store.read()
        assertNotNull(restored)
        val restoredMessages = restored!!.messages
        // 待确认卡片由独立存储恢复，不写入会话快照；工具结果的 dataJson 落盘时丢弃。
        assertEquals(4, restoredMessages.size)
        assertEquals(AiChatMessage.User("本月支出多少"), restoredMessages[0])
        val tool = restoredMessages[1] as AiChatMessage.ToolStatus
        assertNull(tool.dataJson)
        assertEquals("本月支出 ¥100", tool.summary)
        assertEquals(AiChatMessage.Assistant("本月花了 ¥100"), restoredMessages[2])
        assertEquals(AiChatMessage.Error("连接失败"), restoredMessages[3])
        assertEquals(snapshot.llmMessages, restored.llmMessages)

        store.clear()
        assertNull(store.read())
    }

    @Test
    fun storesUserImagesAndReadsLegacyConversationWithoutImages() {
        val store = store()
        val image = LlmImage(mimeType = "image/jpeg", base64 = "QUJD")
        val snapshot = AiConversationSnapshot(
            messages = listOf(
                AiChatMessage.User("看看这张", listOf(image)),
                AiChatMessage.Assistant("看到了"),
            ),
            llmMessages = listOf(
                LlmMessage.User("看看这张", listOf(image)),
                LlmMessage.Assistant("看到了"),
            ),
        )

        store.write(snapshot)
        val restored = store.read()
        assertNotNull(restored)
        assertEquals(snapshot, restored)

        // 旧版本落盘记录没有 images 字段，仍应正常读取为纯文本消息。
        val legacyPreferences = app.getSharedPreferences("ai_conversation_legacy_${System.nanoTime()}", 0)
        legacyPreferences.edit {
            putString(
                "conversation_v1",
                """{"version":1,"messages":[{"kind":"user","text":"旧消息"}],""" +
                    """"llmMessages":[{"role":"user","text":"旧消息"}]}""",
            )
        }
        val legacyStore = SharedPreferencesAiConversationStore(legacyPreferences)
        val legacy = legacyStore.read()
        assertNotNull(legacy)
        assertEquals(
            listOf(AiChatMessage.User("旧消息")),
            legacy!!.messages,
        )
        assertEquals(
            listOf(LlmMessage.User("旧消息")),
            legacy.llmMessages,
        )
    }
}
