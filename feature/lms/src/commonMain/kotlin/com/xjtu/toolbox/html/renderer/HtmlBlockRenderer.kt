package com.xjtu.toolbox.html.renderer

import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.lists.QuoteBlock
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.lists.SectionDivider
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.html.model.HtmlBlock
import com.xjtu.toolbox.html.model.HtmlStyle
import com.xjtu.toolbox.html.model.ParagraphPart

@Composable
fun HtmlBlockRenderer(
    block: HtmlBlock,
    style: HtmlStyle,
    imageLoader: HtmlImageLoader? = null,
    baseUrl: String? = null,
    modifier: Modifier = Modifier,
) {
    when (block) {
        is HtmlBlock.Heading -> {
            HeadingRenderer(block, style, modifier)
        }
        is HtmlBlock.Paragraph -> {
            ParagraphRenderer(block, style, imageLoader, baseUrl, modifier)
        }
        is HtmlBlock.CodeBlock -> {
            CodeBlockRenderer(block, style, modifier)
        }
        is HtmlBlock.BlockQuote -> {
            BlockQuoteRenderer(block, style, imageLoader, baseUrl, modifier)
        }
        is HtmlBlock.ListBlock -> {
            ListRenderer(block, style, imageLoader, baseUrl, modifier)
        }
        is HtmlBlock.HorizontalRule -> {
            SectionDivider(startInset = 0.dp, endInset = 0.dp, modifier = modifier)
        }
        is HtmlBlock.ImageBlock -> {
            HtmlImage(
                url = block.url,
                alt = block.alt,
                imageLoader = imageLoader, baseUrl = baseUrl,
                cornerRadius = style.imageCornerRadius,
                modifier = modifier,
            )
        }
    }
}

@Composable
fun ParagraphRenderer(
    paragraph: HtmlBlock.Paragraph,
    style: HtmlStyle,
    imageLoader: HtmlImageLoader?,
    baseUrl: String?,
    modifier: Modifier = Modifier,
) {
    val spacing = if (paragraph.isPureImage) 0.dp else 6.dp
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        for (part in paragraph.parts) {
            when (part) {
                is ParagraphPart.Text -> {
                    Text(
                        text = part.text,
                        style = style.bodyStyle,
                        color = style.textColor,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is ParagraphPart.Image -> {
                    HtmlImage(
                        url = part.url,
                        alt = part.alt,
                        imageLoader = imageLoader, baseUrl = baseUrl,
                        cornerRadius = style.imageCornerRadius,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeadingRenderer(
    heading: HtmlBlock.Heading,
    style: HtmlStyle,
    modifier: Modifier = Modifier,
) {
    val textStyles = DzhzTheme.type
    val headingStyle = when (heading.level) {
        1 -> textStyles.large.copy(fontWeight = FontWeight.Bold, fontSize = TextSizes.Large)
        2 -> textStyles.large.copy(fontWeight = FontWeight.Bold, fontSize = TextSizes.Title)
        3 -> textStyles.title.copy(fontWeight = FontWeight.SemiBold, fontSize = TextSizes.Title)
        4 -> textStyles.title.copy(fontWeight = FontWeight.SemiBold, fontSize = TextSizes.Body)
        else -> style.bodyStyle.copy(fontWeight = FontWeight.Bold)
    }

    Text(
        text = heading.text,
        style = headingStyle,
        color = style.textColor,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun CodeBlockRenderer(
    codeBlock: HtmlBlock.CodeBlock,
    style: HtmlStyle,
    modifier: Modifier = Modifier,
) {
    SolidCard(modifier.fillMaxWidth(), color = AppInsetColor, corner = Corners.Block, padding = PaddingValues(12.dp)) {
        Text(
            text = codeBlock.code,
            style = style.bodyStyle.copy(fontFamily = FontFamily.Monospace, fontSize = TextSizes.Note),
            color = style.codeTextColor,
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        )
    }
}

@Composable
private fun BlockQuoteRenderer(
    quote: HtmlBlock.BlockQuote,
    style: HtmlStyle,
    imageLoader: HtmlImageLoader?,
    baseUrl: String?,
    modifier: Modifier = Modifier,
) {
    QuoteBlock(modifier) {
        for (inner in quote.blocks) {
            HtmlBlockRenderer(inner, style, imageLoader, baseUrl)
        }
    }
}

@Composable
private fun ListRenderer(
    listBlock: HtmlBlock.ListBlock,
    style: HtmlStyle,
    imageLoader: HtmlImageLoader?,
    baseUrl: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listBlock.items.forEachIndexed { index, item ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val bullet = if (listBlock.ordered) "${index + 1}." else "•"
                Text(
                    text = bullet,
                    style = style.bodyStyle,
                    color = style.textColor,
                    fontWeight = FontWeight.Medium,
                )
                ParagraphRenderer(
                    paragraph = item,
                    style = style,
                    imageLoader = imageLoader, baseUrl = baseUrl,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
