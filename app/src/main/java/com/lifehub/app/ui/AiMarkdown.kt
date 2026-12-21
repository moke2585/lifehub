package com.lifehub.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.lifehub.app.R
import kotlinx.coroutines.delay

/**
 * 轻量 Markdown 渲染：只覆盖模型回复里常见的语法，不解析 HTML、不执行任何脚本。
 *
 * 支持：标题（#~####）、粗体、斜体、行内代码、围栏代码块、无序/有序列表、引用（多行合并）、
 * 表格（GFM）、分隔线、链接（Markdown 链接与裸 http/https 链接可点击）。
 */

/** 解析后的块级结构，便于按语义排版。 */
internal sealed interface AiMarkdownBlock {
    data class Paragraph(val text: AnnotatedString) : AiMarkdownBlock

    data class Heading(val level: Int, val text: AnnotatedString) : AiMarkdownBlock

    data class ListItem(
        val ordered: Boolean,
        val marker: String,
        val text: AnnotatedString,
    ) : AiMarkdownBlock

    data class Quote(val text: AnnotatedString) : AiMarkdownBlock

    data class Table(
        val header: List<AnnotatedString>,
        val rows: List<List<AnnotatedString>>,
    ) : AiMarkdownBlock

    data class Code(val language: String?, val code: String) : AiMarkdownBlock

    data object Divider : AiMarkdownBlock
}

private val INLINE_PATTERN = Regex(
    """\*\*(.+?)\*\*|\*(.+?)\*|`([^`]+)`|\[([^\]]+)]\((https?://[^)\s]+)\)|(https?://[^\s<>()]+)""",
)

/** 裸链接末尾常见的标点：不并入链接地址，仍按普通文字显示。 */
private const val LINK_TRAILING_PUNCTUATION = ".,;:!?，。；：！？、）】》\"'"

private val HEADING_PATTERN = Regex("""^(#{1,4})\s+(.*)$""")
private val BULLET_PATTERN = Regex("""^\s*[-*+]\s+(.*)$""")
private val ORDERED_PATTERN = Regex("""^\s*(\d+)[.)]\s+(.*)$""")
private val QUOTE_PATTERN = Regex("""^\s*>\s?(.*)$""")
private val DIVIDER_PATTERN = Regex("""^\s*(-{3,}|\*{3,}|_{3,})\s*$""")
private val FENCE_PATTERN = Regex("""^\s*(```|~~~)\s*([\w+-]*)\s*$""")
private val TABLE_SEPARATOR_CELL = Regex("""^:?-{3,}:?$""")

/** 把 `| a | b |` 形式的表格行拆成单元格；单列或没有竖线时不视为表格。 */
private fun parseTableRow(line: String): List<String>? {
    val trimmed = line.trim()
    if (!trimmed.contains('|')) return null
    val inner = trimmed.removePrefix("|").removeSuffix("|")
    val cells = inner.split('|').map { it.trim() }
    if (cells.size < 2) return null
    if (cells.all { it.isEmpty() }) return null
    return cells
}

private fun isTableSeparator(line: String): Boolean {
    val cells = parseTableRow(line) ?: return false
    return cells.all { TABLE_SEPARATOR_CELL.matches(it) }
}

private fun normalizeTableRow(row: List<String>, columns: Int): List<String> =
    if (row.size >= columns) row.take(columns) else row + List(columns - row.size) { "" }

/** 把整段文本解析成块；流式未闭合的标记会原样保留，收齐后自然变成样式。 */
internal fun parseAiMarkdown(
    text: String,
    codeBackground: Color = Color(0x1A000000),
    linkColor: Color = Color(0xFF1F5C43),
): List<AiMarkdownBlock> {
    val blocks = mutableListOf<AiMarkdownBlock>()
    val paragraph = mutableListOf<String>()
    var fence: String? = null
    var codeLanguage: String? = null
    val code = StringBuilder()

    fun flushParagraph() {
        if (paragraph.isEmpty()) return
        blocks += AiMarkdownBlock.Paragraph(
            inline(paragraph.joinToString("\n"), codeBackground, linkColor),
        )
        paragraph.clear()
    }

    val lines = text.lines()
    var lineIndex = 0
    while (lineIndex < lines.size) {
        val line = lines[lineIndex]
        val marker = FENCE_PATTERN.find(line)
        if (marker != null) {
            if (fence == null) {
                flushParagraph()
                fence = marker.groupValues[1]
                codeLanguage = marker.groupValues[2].takeIf { it.isNotBlank() }
                code.clear()
            } else {
                blocks += AiMarkdownBlock.Code(codeLanguage, code.toString().trimEnd())
                fence = null
                codeLanguage = null
            }
            lineIndex++
            continue
        }
        if (fence != null) {
            code.append(line).append('\n')
            lineIndex++
            continue
        }

        // 表格：表头行 + 分隔行（| --- | --- |），随后是连续的数据行。
        val tableHeader = parseTableRow(line)
        if (tableHeader != null && !isTableSeparator(line) &&
            lineIndex + 1 < lines.size && isTableSeparator(lines[lineIndex + 1])
        ) {
            flushParagraph()
            val rows = mutableListOf<List<String>>()
            var cursor = lineIndex + 2
            while (cursor < lines.size) {
                val row = parseTableRow(lines[cursor]) ?: break
                rows += normalizeTableRow(row, tableHeader.size)
                cursor++
            }
            blocks += AiMarkdownBlock.Table(
                header = tableHeader.map { inline(it, codeBackground, linkColor) },
                rows = rows.map { row -> row.map { inline(it, codeBackground, linkColor) } },
            )
            lineIndex = cursor
            continue
        }

        when {
            line.isBlank() -> flushParagraph()

            QUOTE_PATTERN.matches(line) -> {
                flushParagraph()
                // 连续的多行引用合并成一个块。
                val quoteLines = mutableListOf<String>()
                var cursor = lineIndex
                while (cursor < lines.size) {
                    val quoteMatch = QUOTE_PATTERN.find(lines[cursor]) ?: break
                    quoteLines += quoteMatch.groupValues[1]
                    cursor++
                }
                while (quoteLines.isNotEmpty() && quoteLines.last().isBlank()) {
                    quoteLines.removeAt(quoteLines.size - 1)
                }
                blocks += AiMarkdownBlock.Quote(
                    inline(quoteLines.joinToString("\n"), codeBackground, linkColor),
                )
                lineIndex = cursor
                continue
            }

            DIVIDER_PATTERN.matches(line) -> {
                flushParagraph()
                blocks += AiMarkdownBlock.Divider
            }

            HEADING_PATTERN.matches(line) -> {
                flushParagraph()
                val match = HEADING_PATTERN.find(line)!!
                blocks += AiMarkdownBlock.Heading(
                    level = match.groupValues[1].length,
                    text = inline(match.groupValues[2], codeBackground, linkColor),
                )
            }

            BULLET_PATTERN.matches(line) -> {
                flushParagraph()
                blocks += AiMarkdownBlock.ListItem(
                    ordered = false,
                    marker = "•",
                    text = inline(
                        BULLET_PATTERN.find(line)!!.groupValues[1],
                        codeBackground,
                        linkColor,
                    ),
                )
            }

            ORDERED_PATTERN.matches(line) -> {
                flushParagraph()
                val match = ORDERED_PATTERN.find(line)!!
                blocks += AiMarkdownBlock.ListItem(
                    ordered = true,
                    marker = "${match.groupValues[1]}.",
                    text = inline(match.groupValues[2], codeBackground, linkColor),
                )
            }

            else -> paragraph += line
        }
        lineIndex++
    }
    if (fence != null && code.isNotEmpty()) {
        blocks += AiMarkdownBlock.Code(codeLanguage, code.toString().trimEnd())
    }
    flushParagraph()
    return blocks
}

/** 行内解析：粗体、斜体、行内代码与链接。 */
private fun inline(
    text: String,
    codeBackground: Color,
    linkColor: Color,
): AnnotatedString {
    if (text.isEmpty()) return AnnotatedString("")
    return buildAnnotatedString {
        var index = 0
        INLINE_PATTERN.findAll(text).forEach { match ->
            if (match.range.first > index) append(text.substring(index, match.range.first))
            val groups = match.groupValues
            when {
                groups[1].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    append(groups[1])
                }

                groups[2].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(groups[2])
                }

                groups[3].isNotEmpty() -> withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = codeBackground,
                    ),
                ) {
                    append(groups[3])
                }

                groups[4].isNotEmpty() -> withLink(LinkAnnotation.Url(groups[5])) {
                    withStyle(
                        SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline,
                        ),
                    ) {
                        append(groups[4])
                    }
                }

                else -> {
                    // 裸链接：末尾标点留给普通文字。
                    val raw = groups[6]
                    var end = raw.length
                    while (end > 0 && raw[end - 1] in LINK_TRAILING_PUNCTUATION) end--
                    val url = raw.substring(0, end)
                    val tail = raw.substring(end)
                    if (url.isEmpty()) {
                        append(raw)
                    } else {
                        withLink(LinkAnnotation.Url(url)) {
                            withStyle(
                                SpanStyle(
                                    color = linkColor,
                                    textDecoration = TextDecoration.Underline,
                                ),
                            ) {
                                append(url)
                            }
                        }
                        if (tail.isNotEmpty()) append(tail)
                    }
                }
            }
            index = match.range.last + 1
        }
        if (index < text.length) append(text.substring(index))
    }
}

/**
 * 渲染模型回复。
 *
 * [caretAlpha] 非空时在末尾追加呼吸光标，用于流式生成中的草稿。
 */
@Composable
internal fun AiMarkdownText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    caretAlpha: Float? = null,
) {
    val caretColor = MaterialTheme.colorScheme.primary
    val codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest
    val linkColor = MaterialTheme.colorScheme.primary
    val blocks = remember(text, codeBackground, linkColor) {
        parseAiMarkdown(text, codeBackground, linkColor)
    }
    if (blocks.isEmpty()) return
    val lastIsText = when (blocks.last()) {
        is AiMarkdownBlock.Paragraph,
        is AiMarkdownBlock.Heading,
        is AiMarkdownBlock.ListItem,
        is AiMarkdownBlock.Quote,
        -> true

        else -> false
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        blocks.forEachIndexed { index, block ->
            val caret = if (index == blocks.lastIndex) caretAlpha else null
            when (block) {
                is AiMarkdownBlock.Paragraph -> Text(
                    text = block.text.withCaret(caret, caretColor),
                    style = style,
                    color = color,
                )

                is AiMarkdownBlock.Heading -> Text(
                    text = block.text.withCaret(caret, caretColor),
                    style = when (block.level) {
                        1 -> MaterialTheme.typography.titleMedium
                        2 -> MaterialTheme.typography.titleSmall
                        else -> MaterialTheme.typography.labelLarge
                    },
                    color = color,
                )

                is AiMarkdownBlock.ListItem -> Row(
                    modifier = Modifier.padding(start = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = block.marker,
                        style = style,
                        color = color.copy(alpha = 0.7f),
                    )
                    Text(
                        text = block.text.withCaret(caret, caretColor),
                        style = style,
                        color = color,
                        modifier = Modifier.weight(1f),
                    )
                }

                is AiMarkdownBlock.Quote -> Row(
                    modifier = Modifier
                        .padding(start = 2.dp)
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.dp))
                            .background(caretColor.copy(alpha = 0.5f)),
                    )
                    Text(
                        text = block.text.withCaret(caret, caretColor),
                        style = style,
                        color = color.copy(alpha = 0.78f),
                        modifier = Modifier.weight(1f),
                    )
                }

                is AiMarkdownBlock.Table -> {
                    val columnCount = block.header.size
                    val weights = remember(block) {
                        (0 until columnCount).map { column ->
                            val longest = (listOf(block.header) + block.rows)
                                .mapNotNull { it.getOrNull(column)?.text?.length }
                                .maxOrNull() ?: 1
                            // 给每列加一点基础宽度，窄列（如首列指标名）不至于被折成单字竖排。
                            (longest.coerceIn(4, 20) + 2).toFloat()
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.75f))
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(14.dp),
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)),
                        ) {
                            block.header.forEachIndexed { column, cell ->
                                Text(
                                    text = cell,
                                    style = style.copy(fontWeight = FontWeight.SemiBold),
                                    color = color,
                                    modifier = Modifier
                                        .weight(weights.getOrElse(column) { 1f })
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                )
                            }
                        }
                        block.rows.forEach { row ->
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )
                            Row(modifier = Modifier.fillMaxWidth()) {
                                for (column in 0 until columnCount) {
                                    Text(
                                        text = row.getOrNull(column) ?: AnnotatedString(""),
                                        style = style,
                                        color = color,
                                        modifier = Modifier
                                            .weight(weights.getOrElse(column) { 1f })
                                            .padding(horizontal = 8.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                is AiMarkdownBlock.Code -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.9f))
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(16.dp),
                        ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f))
                            .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = block.language ?: stringResource(R.string.ai_code),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        CopyIconButton(
                            text = block.code,
                            contentDescription = stringResource(R.string.ai_copy),
                        )
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    )
                    Text(
                        text = block.code,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        color = color,
                        modifier = Modifier
                            .padding(12.dp)
                            .horizontalScroll(rememberScrollState()),
                    )
                }

                AiMarkdownBlock.Divider -> HorizontalDivider(
                    modifier = Modifier.padding(vertical = 2.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
        }
        if (caretAlpha != null && !lastIsText) {
            Text(
                text = "▍",
                style = style,
                color = caretColor.copy(alpha = caretAlpha),
            )
        }
    }
}

private fun AnnotatedString.withCaret(alpha: Float?, color: Color): AnnotatedString {
    if (alpha == null) return this
    return buildAnnotatedString {
        append(this@withCaret)
        withStyle(SpanStyle(color = color.copy(alpha = alpha))) {
            append("▍")
        }
    }
}

/** 复制按钮：写入剪贴板并短暂提示，供整条回复与代码块共用。 */
@Composable
internal fun CopyIconButton(
    text: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPY_FEEDBACK_MS)
            copied = false
        }
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IconButton(
            onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("ai", text))
                copied = true
            },
            modifier = Modifier.size(30.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_copy),
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
        }
        if (copied) {
            Text(
                text = stringResource(R.string.ai_copied),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private const val COPY_FEEDBACK_MS = 1_500L
