package com.lifehub.app.plugin

import com.lifehub.pluginapi.PluginDataItem
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginDataPresentationValidationTest {

    @Test
    fun rejectsInvalidBadgeAndProgressFields() {
        assertRejected(item(badge = "x".repeat(25)))
        assertRejected(item(progress = Float.NaN))
        assertRejected(item(progress = -0.1f))
        assertRejected(item(progress = 1.1f))
        assertRejected(item(progressLabel = "x".repeat(81)))
    }

    @Test
    fun acceptsValidPresentationFields() {
        validatePluginDataItemPresentation(
            item(
                badge = "超支",
                progress = 0.5f,
                progressLabel = "已用 ¥50.00 / ¥100.00",
            ),
        )
    }

    private fun assertRejected(item: PluginDataItem) {
        assertTrue(
            "应拒绝非法展示字段：badge=${item.badge.length} progress=${item.progress}",
            runCatching { validatePluginDataItemPresentation(item) }.isFailure,
        )
    }

    private fun item(
        badge: String = "",
        progress: Float? = null,
        progressLabel: String = "",
    ): PluginDataItem = PluginDataItem(
        id = "item",
        title = "条目",
        badge = badge,
        progress = progress,
        progressLabel = progressLabel,
    )
}
