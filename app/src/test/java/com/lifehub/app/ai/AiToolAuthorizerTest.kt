package com.lifehub.app.ai

import com.lifehub.aiharness.PluginToolErrorCode
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.pluginapi.PluginAiTool
import com.lifehub.pluginapi.PluginStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiToolAuthorizerTest {

    private fun authorizer(
        descriptor: com.lifehub.pluginapi.PluginDescriptor? = aiDescriptor(),
        grants: FakeAiToolGrants = FakeAiToolGrants(),
        quarantined: Boolean = false,
    ): AiToolAuthorizer = AiToolAuthorizer(
        descriptorProvider = { descriptor },
        grants = grants,
        quarantinedProvider = { quarantined },
    )

    private fun denied(decision: AiToolDecision): AiToolDecision.Denied {
        assertTrue("期望拒绝，实际 $decision", decision is AiToolDecision.Denied)
        return decision as AiToolDecision.Denied
    }

    @Test
    fun deniesMissingPlugin() {
        val decision = authorizer(descriptor = null).authorize(aiTool(), confirmed = false)

        assertEquals(PluginToolErrorCode.PLUGIN_NOT_FOUND, denied(decision).code)
    }

    @Test
    fun deniesDisabledPlugin() {
        val decision = authorizer(
            descriptor = aiDescriptor(status = PluginStatus.DISABLED),
        ).authorize(aiTool(), confirmed = false)

        assertEquals(PluginToolErrorCode.PLUGIN_DISABLED, denied(decision).code)
    }

    @Test
    fun deniesQuarantinedPlugin() {
        val decision = authorizer(quarantined = true).authorize(aiTool(), confirmed = false)

        assertEquals(PluginToolErrorCode.PLUGIN_QUARANTINED, denied(decision).code)
    }

    @Test
    fun deniesWhenPluginSwitchIsOff() {
        val decision = authorizer().authorize(aiTool(), confirmed = false)

        assertEquals(PluginToolErrorCode.TOOL_NOT_AUTHORIZED, denied(decision).code)
    }

    @Test
    fun allowsReadOnlyToolWithPluginSwitch() {
        val grants = FakeAiToolGrants(pluginEnabled = true)
        val authorizer = authorizer(grants = grants)
        val tool = aiTool()

        assertTrue(authorizer.isGranted(tool))
        assertTrue(authorizer.authorize(tool, confirmed = false) is AiToolDecision.Granted)
    }

    @Test
    fun writeToolNeedsToolGrant() {
        val descriptor = aiDescriptor(
            manifest = aiManifest(
                tools = listOf(PluginAiTool("add_memo", "新增备忘", "mutate")),
            ),
        )
        val grants = FakeAiToolGrants(pluginEnabled = true)
        val authorizer = authorizer(descriptor = descriptor, grants = grants)
        val tool = aiTool("add_memo", PluginToolRisk.MUTATE)

        val decision = authorizer.authorize(tool, confirmed = true)

        assertEquals(PluginToolErrorCode.TOOL_NOT_AUTHORIZED, denied(decision).code)
    }

    @Test
    fun writeToolNeedsConfirmationEvenWhenGranted() {
        val descriptor = aiDescriptor(
            manifest = aiManifest(
                tools = listOf(PluginAiTool("add_memo", "新增备忘", "mutate")),
            ),
        )
        val grants = FakeAiToolGrants(pluginEnabled = true).apply {
            setToolGranted(TEST_AI_PLUGIN_ID, "add_memo", true)
        }
        val authorizer = authorizer(descriptor = descriptor, grants = grants)
        val tool = aiTool("add_memo", PluginToolRisk.MUTATE)

        assertTrue(authorizer.isGranted(tool))
        val decision = authorizer.authorize(tool, confirmed = false)
        assertEquals(PluginToolErrorCode.CONFIRMATION_REQUIRED, denied(decision).code)
    }

    @Test
    fun writeToolWithGrantAndConfirmationIsAllowed() {
        val descriptor = aiDescriptor(
            manifest = aiManifest(
                tools = listOf(PluginAiTool("add_memo", "新增备忘", "mutate")),
            ),
        )
        val grants = FakeAiToolGrants(pluginEnabled = true).apply {
            setToolGranted(TEST_AI_PLUGIN_ID, "add_memo", true)
        }
        val authorizer = authorizer(descriptor = descriptor, grants = grants)

        val decision = authorizer.authorize(
            aiTool("add_memo", PluginToolRisk.MUTATE),
            confirmed = true,
        )

        assertTrue(decision is AiToolDecision.Granted)
    }

    @Test
    fun deniesRiskLevelMismatch() {
        val grants = FakeAiToolGrants(pluginEnabled = true)
        val decision = authorizer(grants = grants).authorize(
            aiTool("search_memos", PluginToolRisk.MUTATE),
            confirmed = true,
        )

        assertEquals(PluginToolErrorCode.TOOL_NOT_AUTHORIZED, denied(decision).code)
    }

    @Test
    fun deniesUndeclaredTool() {
        val grants = FakeAiToolGrants(pluginEnabled = true)
        val decision = authorizer(grants = grants).authorize(
            aiTool("delete_all", PluginToolRisk.READ_ONLY),
            confirmed = false,
        )

        assertEquals(PluginToolErrorCode.TOOL_NOT_FOUND, denied(decision).code)
    }
}
