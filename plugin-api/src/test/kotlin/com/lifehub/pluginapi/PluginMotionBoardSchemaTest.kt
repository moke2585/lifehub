package com.lifehub.pluginapi

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginMotionBoardSchemaTest {

    @Test
    fun parsesAndValidatesMotionBoardV2() {
        val json = pageJson(
            schemaVersion = 2,
            nodes = """
                [
                  {
                    "type": "motionBoard",
                    "sourceId": "game_board",
                    "layout": "GRID",
                    "rows": 4,
                    "cols": 4,
                    "aspectRatio": 1.0,
                    "gapDp": 8,
                    "swipeUpAction": {"type": "host", "actionId": "com.example.up"},
                    "swipeDownAction": {"type": "host", "actionId": "com.example.down"},
                    "swipeLeftAction": {"type": "host", "actionId": "com.example.left"},
                    "swipeRightAction": {"type": "host", "actionId": "com.example.right"},
                    "itemAction": {"type": "host", "actionId": "com.example.item"},
                    "cellAction": {"type": "host", "actionId": "com.example.cell"}
                  }
                ]
            """.trimIndent(),
        )

        val document = PluginPageParser.parse(json).getOrThrow()
        val issues = validate(document)

        assertTrue(issues.toString(), issues.isEmpty())
        val node = document.nodes.single() as PluginNode.MotionBoard
        assertEquals("game_board", node.sourceId)
        assertEquals(PluginMotionLayout.GRID, node.layout)
        assertEquals(4, node.rows)
        assertEquals(4, node.cols)
        assertEquals(8, node.gapDp)
        assertTrue(node.showEmptyCells)
        assertEquals(listOf("game_board"), document.dataSourceIds())
        assertEquals(
            setOf(
                "host:com.example.up",
                "host:com.example.down",
                "host:com.example.left",
                "host:com.example.right",
                "host:com.example.item",
                "host:com.example.cell",
            ),
            document.collectActionRefs(),
        )
        assertTrue("motionBoard" in PluginNodeTypes.V2_ONLY)
        assertFalse("motionBoard" in PluginNodeTypes.V1)
    }

    @Test
    fun normalizedLayoutDefaultsAndLimits() {
        val json = pageJson(
            schemaVersion = 2,
            nodes = """[{"type":"motionBoard","sourceId":"board","layout":"NORMALIZED"}]""",
        )

        val document = PluginPageParser.parse(json).getOrThrow()

        assertTrue(validate(document).isEmpty())
        val node = document.nodes.single() as PluginNode.MotionBoard
        assertEquals(PluginMotionLayout.NORMALIZED, node.layout)
        assertEquals(4, node.rows)
        assertEquals(4, node.cols)
        assertEquals(null, node.aspectRatio)
        assertEquals(8, node.gapDp)
        assertTrue(node.showEmptyCells)
        assertEquals(null, node.swipeUpAction)
        assertEquals(null, node.itemAction)
        assertEquals(null, node.cellAction)
    }

    @Test
    fun rejectsMotionBoardInV1Document() {
        val document = PluginPageParser.parse(
            pageJson(
                schemaVersion = 1,
                nodes = """[{"type":"motionBoard","sourceId":"board"}]""",
            ),
        ).getOrThrow()

        val issues = validate(document)

        assertTrue(
            issues.toString(),
            issues.any {
                it.code == PluginIssueCode.INVALID_SCHEMA && it.message.contains("motionBoard")
            },
        )
    }

    @Test
    fun rejectsInvalidSourceAndGeometry() {
        val cases = listOf(
            """{"type":"motionBoard","sourceId":"Bad Source"}""",
            """{"type":"motionBoard","sourceId":"board","rows":0}""",
            """{"type":"motionBoard","sourceId":"board","cols":13}""",
            """{"type":"motionBoard","sourceId":"board","gapDp":25}""",
            """{"type":"motionBoard","sourceId":"board","aspectRatio":0.2}""",
            """{"type":"motionBoard","sourceId":"board","aspectRatio":3.0}""",
        )
        cases.forEach { node ->
            val document = PluginPageParser.parse(
                pageJson(schemaVersion = 2, nodes = "[$node]"),
            ).getOrThrow()
            assertTrue("应拒绝：$node", validate(document).isNotEmpty())
        }
    }

    @Test
    fun rejectsInvalidMotionBoardActions() {
        val document = PluginPageParser.parse(
            pageJson(
                schemaVersion = 2,
                nodes = """
                    [{
                      "type":"motionBoard","sourceId":"board",
                      "swipeUpAction":{"type":"host","actionId":"Bad Action"},
                      "itemAction":{"type":"navigate","pageId":"missing"}
                    }]
                """.trimIndent(),
            ),
        ).getOrThrow()

        val codes = validate(document).map { it.code }

        assertTrue(codes.contains(PluginIssueCode.INVALID_ACTION))
        assertTrue(codes.contains(PluginIssueCode.UNKNOWN_NAVIGATION_TARGET))
    }

    @Test
    fun motionBoardDataRoundTripsThroughProtocolJson() {
        val data = PluginDataResult(
            motionBoard = PluginMotionBoardData(
                layout = PluginMotionLayout.NORMALIZED,
                rows = 6,
                cols = 6,
                subtitle = "图钉舞台",
                revision = 7,
                defaultMotion = PluginMotionStyle.ARC,
                defaultDurationMs = 220,
                items = listOf(
                    PluginMotionItem(
                        id = "pin-1",
                        x = 0.25f,
                        y = 0.75f,
                        widthFraction = 0.2f,
                        heightFraction = 0.3f,
                        shape = PluginMotionShape.CIRCLE,
                        motion = PluginMotionStyle.SPRING,
                        label = "A",
                        artAsset = "art/pin-1.png",
                        tone = PluginMotionTone.TERTIARY,
                        level = 3,
                        zIndex = 2,
                        spawned = true,
                        merged = true,
                    ),
                ),
            ),
        )

        val json = PluginApkProtocol.json.encodeToString(data)
        val decoded = PluginApkProtocol.json.decodeFromString<PluginDataResult>(json)

        assertEquals(data, decoded)
        assertEquals(PluginDataLimits.MAX_MOTION_BOARD_SIDE, 12)
        assertEquals(PluginDataLimits.MAX_MOTION_ITEMS, 144)
        assertEquals(PluginDataLimits.MIN_MOTION_DURATION_MS, 80)
        assertEquals(PluginDataLimits.MAX_MOTION_DURATION_MS, 600)
    }

    private fun validate(document: PluginPageDocument): List<PluginIssue> =
        PluginPageValidator.validate(
            document = document,
            expectedPageId = "home",
            availablePageIds = setOf("home"),
        )

    private fun pageJson(schemaVersion: Int, nodes: String): String = """
        {
          "schemaVersion": $schemaVersion,
          "pageId": "home",
          "title": "动效舞台",
          "nodes": $nodes
        }
    """.trimIndent()
}
