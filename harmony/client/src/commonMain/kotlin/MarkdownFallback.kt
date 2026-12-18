package com.xjtu.toolbox.ui.markdown

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.xjtu.toolbox.community.withoutCommunityImages
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// The OHOS compiler has no JetBrains Markdown / Coil binaries. Keep content selectable
// and avoid sending requests for third-party embeds from authenticated pages.
@Composable
fun GithubMarkdown(markdown: String, modifier: Modifier = Modifier,
                   color: Color = MiuixTheme.colorScheme.onSurface,
                   textStyle: TextStyle = MiuixTheme.textStyles.body1) {
    SelectionContainer { Text(markdown, modifier, color = color, style = textStyle) }
}

fun markdownSummary(markdown: String, imageAlt: Boolean = true): String =
    (if (imageAlt) markdown else mapOutsideCode(markdown, ::withoutCommunityImages))
        .lineSequence().joinToString(" ") { it.trim() }.take(300)

@Composable
fun MarkdownText(text: String, color: Color, modifier: Modifier = Modifier,
                 onLink: (String) -> Unit = {}, images: MarkdownImageLoader = MarkdownImageLoader.None,
                 typesetMath: Boolean = true, bodyStyle: TextStyle = MiuixTheme.textStyles.body1) =
    GithubMarkdown(text, modifier, color, bodyStyle)
