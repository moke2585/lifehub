package com.lifehub.app.plugin

import com.lifehub.pluginapi.PluginDataLimits
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginDataFieldValuesValidationTest {

    @Test
    fun rejectsTooManyOrOversizedFieldValues() {
        assertRejected((1..PluginDataLimits.MAX_FIELD_VALUES + 1).associate { "field$it" to "1" })
        assertRejected(mapOf("x".repeat(65) to "1"))
        assertRejected(mapOf("" to "1"))
        assertRejected(mapOf("field" to "x".repeat(PluginDataLimits.MAX_TEXT_LENGTH + 1)))
    }

    @Test
    fun acceptsValidFieldValues() {
        validatePluginDataFieldValues(
            mapOf(
                "remindEnabled" to "true",
                "remindTime" to "09:00",
                "autoCompleteOverdue" to "false",
            ),
        )
    }

    @Test
    fun validatesWebStagePayloadLimit() {
        validatePluginDataWebPayload(null)
        validatePluginDataWebPayload("")
        validatePluginDataWebPayload("{\"board\":\"" + "x".repeat(4096) + "\"}")
        validatePluginDataWebPayload("a".repeat(PluginDataLimits.MAX_WEB_PAYLOAD_LENGTH))
        assertTrue(
            "应拒绝超过 256KB 上限的 webPayload",
            runCatching {
                validatePluginDataWebPayload("a".repeat(PluginDataLimits.MAX_WEB_PAYLOAD_LENGTH + 1))
            }.isFailure,
        )
    }

    private fun assertRejected(fieldValues: Map<String, String>) {
        assertTrue(
            "应拒绝非法回填输入：size=${fieldValues.size}",
            runCatching { validatePluginDataFieldValues(fieldValues) }.isFailure,
        )
    }
}
