package com.xjtu.toolbox.ui.l10n

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.xjtu.toolbox.l10n.L10nTbdMarkers
import com.xjtu.toolbox.l10n.TbdRange
import io.github.dzhz.ui.controls.DecoratedText
import io.github.dzhz.ui.controls.TextDecorator

/**
 * 待定译文（TBD）纯视觉装饰器，通过 `LocalTextDecorator` 挂载到 `XJTUToolBoxTheme`。
 *
 * - 无不可见区间标记（[L10nTbdMarkers.START] / [L10nTbdMarkers.END]）的普通文本直接返回 `null`，
 *   零额外分配，走组件库原始绘制路径。
 * - 命中标记时剥离控制字符，在每个待定术语区间末尾追加不拆行的上标 `?` 徽标，
 *   并在术语文字基线下方绘制点状下划线；颜色自动继承当前文字前景色，明暗主题与玻璃背景均适用。
 */
@Immutable
object TbdTextDecorator : TextDecorator {
    /** Word Joiner + `?`，防止 `?` 在自动换行时单独折到下一行行首。 */
    internal const val BADGE_TEXT: String = "\u2060?"

    private val BadgeSpanStyle = SpanStyle(
        fontSize = 0.68.em,
        baselineShift = BaselineShift(0.35f),
        fontWeight = FontWeight.Medium,
    )

    override fun decorate(text: String): DecoratedText? {
        if (!L10nTbdMarkers.containsTbdMarkers(text)) return null
        val underlineRanges = mutableListOf<TbdRange>()
        val badgeRanges = mutableListOf<TbdRange>()
        val decorated = buildAnnotatedString {
            var openStart = -1
            for (c in text) {
                when (c) {
                    L10nTbdMarkers.START -> if (openStart < 0) openStart = length
                    L10nTbdMarkers.END -> {
                        if (openStart >= 0) {
                            val termEnd = length
                            if (termEnd > openStart) {
                                underlineRanges.add(TbdRange(openStart, termEnd))
                                val badgeStart = length
                                append(BADGE_TEXT)
                                badgeRanges.add(TbdRange(badgeStart, length))
                            }
                            openStart = -1
                        }
                    }
                    else -> append(c)
                }
            }
            for (badge in badgeRanges) {
                addStyle(BadgeSpanStyle, badge.start, badge.end)
            }
        }
        return DecoratedText(
            text = decorated,
            drawOverlay = underlineRanges.takeIf { it.isNotEmpty() }?.let { ranges ->
                { layout, color -> drawTbdUnderlines(layout, color, ranges) }
            },
        )
    }

    override fun decorate(text: AnnotatedString): DecoratedText? {
        val raw = text.text
        if (!L10nTbdMarkers.containsTbdMarkers(raw)) return null
        val oldToNew = IntArray(raw.length + 1)
        val underlineRanges = mutableListOf<TbdRange>()
        val badgeRanges = mutableListOf<TbdRange>()

        val decorated = buildAnnotatedString {
            var openStart = -1
            for (i in raw.indices) {
                oldToNew[i] = length
                when (val c = raw[i]) {
                    L10nTbdMarkers.START -> if (openStart < 0) openStart = length
                    L10nTbdMarkers.END -> {
                        if (openStart >= 0) {
                            val termEnd = length
                            if (termEnd > openStart) {
                                underlineRanges.add(TbdRange(openStart, termEnd))
                                val badgeStart = length
                                append(BADGE_TEXT)
                                badgeRanges.add(TbdRange(badgeStart, length))
                            }
                            openStart = -1
                        }
                    }
                    else -> append(c)
                }
            }
            oldToNew[raw.length] = length

            // 重映射原 AnnotatedString 的样式、InlineTextContent 字符串注解与链接，保留原有富文本语义
            for (span in text.spanStyles) {
                val start = oldToNew[span.start]
                val end = oldToNew[span.end]
                if (start < end) addStyle(span.item, start, end)
            }
            for (para in text.paragraphStyles) {
                val start = oldToNew[para.start]
                val end = oldToNew[para.end]
                if (start < end) addStyle(para.item, start, end)
            }
            for (ann in text.getStringAnnotations(0, raw.length)) {
                val start = oldToNew[ann.start]
                val end = oldToNew[ann.end]
                if (start < end) addStringAnnotation(ann.tag, ann.item, start, end)
            }
            for (tts in text.getTtsAnnotations(0, raw.length)) {
                val start = oldToNew[tts.start]
                val end = oldToNew[tts.end]
                if (start < end) addTtsAnnotation(tts.item, start, end)
            }
            for (link in text.getLinkAnnotations(0, raw.length)) {
                val start = oldToNew[link.start]
                val end = oldToNew[link.end]
                if (start < end) {
                    when (val item = link.item) {
                        is LinkAnnotation.Url -> addLink(item, start, end)
                        is LinkAnnotation.Clickable -> addLink(item, start, end)
                    }
                }
            }
            // 上标样式最后叠加，确保不被原 span 的字号/基线覆盖
            for (badge in badgeRanges) {
                addStyle(BadgeSpanStyle, badge.start, badge.end)
            }
        }
        return DecoratedText(
            text = decorated,
            drawOverlay = underlineRanges.takeIf { it.isNotEmpty() }?.let { ranges ->
                { layout, color -> drawTbdUnderlines(layout, color, ranges) }
            },
        )
    }

    private fun DrawScope.drawTbdUnderlines(
        layout: TextLayoutResult,
        color: Color,
        ranges: List<TbdRange>,
    ) {
        val textLength = layout.layoutInput.text.length
        if (textLength == 0 || layout.lineCount == 0) return

        val strokeWidth = 1.dp.toPx()
        val baselineOffset = 2.dp.toPx()
        val dashEffect = PathEffect.dashPathEffect(
            intervals = floatArrayOf(1.5.dp.toPx(), 2.dp.toPx()),
            phase = 0f,
        )
        val underlineColor = color.copy(alpha = color.alpha * 0.55f)

        for (range in ranges) {
            val start = range.start.coerceIn(0, textLength)
            val end = range.end.coerceIn(start, textLength)
            if (start >= end) continue

            val firstLine = layout.getLineForOffset(start)
            val lastLine = minOf(layout.getLineForOffset(end - 1), layout.lineCount - 1)
            for (line in firstLine..lastLine) {
                val lineStart = layout.getLineStart(line)
                val lineVisibleEnd = layout.getLineEnd(line, visibleEnd = true)
                val segStart = maxOf(start, lineStart)
                val segEnd = minOf(end, lineVisibleEnd)
                if (segStart >= segEnd) continue

                val startBox = layout.getBoundingBox(segStart)
                val endBox = layout.getBoundingBox(segEnd - 1)
                val xStart = minOf(startBox.left, endBox.left)
                val xEnd = maxOf(startBox.right, endBox.right)
                if (xEnd <= xStart) continue

                val y = (layout.getLineBaseline(line) + baselineOffset)
                    .coerceAtMost(layout.getLineBottom(line) - strokeWidth / 2f)
                drawLine(
                    color = underlineColor,
                    start = Offset(xStart, y),
                    end = Offset(xEnd, y),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                    pathEffect = dashEffect,
                )
            }
        }
    }
}
