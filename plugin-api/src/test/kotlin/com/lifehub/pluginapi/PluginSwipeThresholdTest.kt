package com.lifehub.pluginapi

import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginSwipeThresholdTest {

    @Test
    fun legacySwipeActionWithoutThresholdsUsesHostDefaults() {
        val action = PluginApkProtocol.json.decodeFromString<PluginDataAction>(
            """{"label":"删除","action":{"type":"host","actionId":"delete"}}""",
        )

        assertNull(action.swipePositionalThreshold)
        assertNull(action.swipeVelocityThreshold)
        assertEquals(0.6f, PluginSwipeDefaults.POSITIONAL_THRESHOLD)
        assertEquals(500f, PluginSwipeDefaults.VELOCITY_THRESHOLD_DP)
    }

    @Test
    fun swipeActionParsesCustomThresholds() {
        val action = PluginApkProtocol.json.decodeFromString<PluginDataAction>(
            """
            {
              "label": "完成",
              "action": {"type": "host", "actionId": "complete"},
              "swipePositionalThreshold": 0.75,
              "swipeVelocityThreshold": 900
            }
            """.trimIndent(),
        )

        assertEquals(0.75f, action.swipePositionalThreshold)
        assertEquals(900f, action.swipeVelocityThreshold)
    }
}
