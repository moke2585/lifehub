package com.lifehub.app.render

import com.lifehub.pluginapi.PluginDataResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 数据源回填输入值的合并语义：谁优先、谁被忽略。 */
class PluginFieldValueBackfillTest {

    private val declaredFieldIds = setOf("remindEnabled", "remindTime", "remindMode", "remindTopN")
    private val chipOptions = mapOf("remindMode" to setOf("urgent_only", "top_n"))
    private val initialValues = mapOf(
        "remindEnabled" to "false",
        "remindMode" to "urgent_only",
        "remindTopN" to "3",
    )

    @Test
    fun writesDeclaredUntouchedFields() {
        val merged = merge(
            fieldValues = mapOf(
                "remindEnabled" to "true",
                "remindTime" to "09:00",
                "remindMode" to "top_n",
                "remindTopN" to "2",
            ),
        )

        assertEquals(
            mapOf(
                "remindEnabled" to "true",
                "remindTime" to "09:00",
                "remindMode" to "top_n",
                "remindTopN" to "2",
            ),
            merged,
        )
    }

    @Test
    fun skipsUndeclaredIds() {
        val merged = merge(fieldValues = mapOf("unknown" to "1", "remindEnabled" to "true"))

        assertEquals(mapOf("remindEnabled" to "true"), merged)
    }

    @Test
    fun navigationParamsWin() {
        val merged = merge(
            fieldValues = mapOf("remindMode" to "top_n", "remindTopN" to "2"),
            initialParams = mapOf("remindMode" to "urgent_only"),
        )

        assertEquals(mapOf("remindTopN" to "2"), merged)
    }

    @Test
    fun keepsUserEditedValues() {
        val merged = merge(
            fieldValues = mapOf("remindEnabled" to "true", "remindTopN" to "2"),
            currentValues = initialValues + mapOf("remindEnabled" to "true"),
        )

        // 用户已经把开关打开，回填的同名值不再写入；没碰过的输入照常回填。
        assertEquals(mapOf("remindTopN" to "2"), merged)
    }

    @Test
    fun skipsValuesOutsideOptions() {
        val merged = merge(fieldValues = mapOf("remindMode" to "unknown", "remindTopN" to "2"))

        assertEquals(mapOf("remindTopN" to "2"), merged)
    }

    @Test
    fun skipsErrorResults() {
        val merged = merge(
            results = listOf(
                PluginDataResult(isError = true, fieldValues = mapOf("remindEnabled" to "true")),
                PluginDataResult(fieldValues = mapOf("remindTopN" to "2")),
            ),
        )

        assertEquals(mapOf("remindTopN" to "2"), merged)
    }

    @Test
    fun lastSourceWinsOnConflict() {
        val merged = merge(
            results = listOf(
                PluginDataResult(fieldValues = mapOf("remindTopN" to "2")),
                PluginDataResult(fieldValues = mapOf("remindTopN" to "4")),
            ),
        )

        assertEquals(mapOf("remindTopN" to "4"), merged)
    }

    @Test
    fun returnsNothingWithoutFieldValues() {
        assertTrue(merge(results = listOf(PluginDataResult())).isEmpty())
    }

    private fun merge(
        fieldValues: Map<String, String> = emptyMap(),
        results: List<PluginDataResult> = listOf(PluginDataResult(fieldValues = fieldValues)),
        initialParams: Map<String, String> = emptyMap(),
        currentValues: Map<String, String> = initialValues,
    ): Map<String, String> = mergeFieldValues(
        results = results,
        declaredFieldIds = declaredFieldIds,
        initialParams = initialParams,
        initialValues = initialValues,
        currentValues = currentValues,
        chipOptions = chipOptions,
    )
}
