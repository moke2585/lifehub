package com.lifehub.pluginapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 冻结 v1/v2 页面契约的 golden fixture。
 *
 * 这些文件是测试资源，不随插件页面更新；解析、校验或语义契约发生破坏性变化时会失败。
 */
class PluginPageGoldenFixtureTest {

    @Test
    fun v1GoldenFixtureStillParsesAndValidates() {
        val document = load("golden-v1.json")

        assertEquals(1, document.schemaVersion)
        assertTrue(document.nodes.single() is PluginNode.RecordList)
        assertEquals(emptyList<PluginIssue>(), validate(document))
    }

    @Test
    fun v2GoldenFixtureStillParsesAndValidates() {
        val document = load("golden-v2.json")

        assertEquals(2, document.schemaVersion)
        assertTrue(document.nodes.single() is PluginNode.CardList)
        assertEquals(emptyList<PluginIssue>(), validate(document))
    }

    @Test
    fun goldenTracksShareTheSameContract() {
        val v1 = load("golden-v1.json")
        val v2 = load("golden-v2.json")

        assertEquals(PluginPageContract.of(v1), PluginPageContract.of(v2))
    }

    @Test
    fun schemaVersionConstantsStayConsistent() {
        assertEquals(setOf(1, 2), PluginSchemaLimits.SUPPORTED_SCHEMA_VERSIONS)
        assertEquals(PluginSchemaLimits.LATEST_SCHEMA_VERSION, PluginSchemaLimits.SUPPORTED_SCHEMA_VERSION)
        assertTrue(PluginSchemaLimits.LATEST_SCHEMA_VERSION in PluginSchemaLimits.SUPPORTED_SCHEMA_VERSIONS)
    }

    private fun load(file: String): PluginPageDocument {
        val text = requireNotNull(
            javaClass.classLoader?.getResource("fixtures/pages/$file"),
        ) { "缺少 golden fixture: $file" }.readText()
        return PluginPageParser.parse(text).getOrThrow()
    }

    private fun validate(document: PluginPageDocument): List<PluginIssue> =
        PluginPageValidator.validate(
            document = document,
            expectedPageId = "category-pick",
            availablePageIds = setOf("category-pick"),
        )
}
