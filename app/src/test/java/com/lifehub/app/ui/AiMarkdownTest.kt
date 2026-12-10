package com.lifehub.app.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 轻量 Markdown 解析：块级结构、行内样式与安全边界。 */
class AiMarkdownTest {

    @Test
    fun parsesHeadingsAndParagraphs() {
        val blocks = parseAiMarkdown("# 标题\n\n正文第一行\n正文第二行")

        assertEquals(2, blocks.size)
        val heading = blocks[0] as AiMarkdownBlock.Heading
        assertEquals(1, heading.level)
        assertEquals("标题", heading.text.text)
        val paragraph = blocks[1] as AiMarkdownBlock.Paragraph
        assertEquals("正文第一行\n正文第二行", paragraph.text.text)
    }

    @Test
    fun appliesInlineStyles() {
        val paragraph = parseAiMarkdown("**粗** *斜* `码` [链接](https://example.com)")
            .single() as AiMarkdownBlock.Paragraph

        assertEquals("粗 斜 码 链接", paragraph.text.text)
        assertTrue(paragraph.text.spanStyles.any { it.item.fontWeight == FontWeight.SemiBold })
        assertTrue(paragraph.text.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
        assertTrue(paragraph.text.spanStyles.any { it.item.fontFamily == FontFamily.Monospace })
        assertTrue(
            paragraph.text.getLinkAnnotations(0, paragraph.text.length).isNotEmpty(),
        )
    }

    @Test
    fun parsesListsQuotesAndDivider() {
        val blocks = parseAiMarkdown("- 第一项\n- 第二项\n\n1. 有序\n\n> 引用\n\n---")

        val items = blocks.filterIsInstance<AiMarkdownBlock.ListItem>()
        assertEquals(listOf("•", "•", "1."), items.map { it.marker })
        assertEquals(listOf("第一项", "第二项", "有序"), items.map { it.text.text })
        assertEquals(
            "引用",
            blocks.filterIsInstance<AiMarkdownBlock.Quote>().single().text.text,
        )
        assertEquals(1, blocks.filterIsInstance<AiMarkdownBlock.Divider>().size)
    }

    @Test
    fun parsesFencedCodeBlock() {
        val code = parseAiMarkdown("```kotlin\nval a = 1\n```").single() as AiMarkdownBlock.Code

        assertEquals("kotlin", code.language)
        assertEquals("val a = 1", code.code)
    }

    @Test
    fun keepsUnclosedMarkersWhileStreaming() {
        val paragraph = parseAiMarkdown("**未闭合").single() as AiMarkdownBlock.Paragraph

        assertEquals("**未闭合", paragraph.text.text)
        assertTrue(paragraph.text.spanStyles.isEmpty())
    }

    @Test
    fun ignoresUnsafeLinkSchemes() {
        val paragraph = parseAiMarkdown("[点我](javascript:alert(1))")
            .single() as AiMarkdownBlock.Paragraph

        assertEquals("[点我](javascript:alert(1))", paragraph.text.text)
        assertTrue(
            paragraph.text.getLinkAnnotations(0, paragraph.text.length).isEmpty(),
        )
    }

    @Test
    fun joinsConsecutiveLinesIntoOneParagraph() {
        val blocks = parseAiMarkdown("第一行\n第二行\n\n第三行")

        assertEquals(2, blocks.size)
        assertEquals("第一行\n第二行", (blocks[0] as AiMarkdownBlock.Paragraph).text.text)
        assertEquals("第三行", (blocks[1] as AiMarkdownBlock.Paragraph).text.text)
    }
}
