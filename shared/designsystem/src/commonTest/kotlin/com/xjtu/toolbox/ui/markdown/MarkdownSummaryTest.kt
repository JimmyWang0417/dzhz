package com.xjtu.toolbox.ui.markdown

import kotlin.test.Test
import kotlin.test.assertEquals

class MarkdownSummaryTest {
    @Test fun communityAndInboxShareTextButChooseImageDescriptions() {
        val post = "<b>通知</b> [原文](https://example.org) ![地图](https://example.org/map.png)"
        assertEquals("通知 原文 地图", markdownSummary(post))
        assertEquals("通知 原文", markdownSummary(post, imageAlt = false))
    }

    @Test fun codeKeepsLiteralTextWithoutFenceOrLanguage() {
        assertEquals("a[0]", markdownSummary("```kotlin\na[0]\n```"))
    }

    @Test fun previewDoesNotSplitAnEmoji() {
        val prefix = "字".repeat(239)
        assertEquals(prefix + "…", markdownSummary(prefix + "😀尾"))
        assertEquals(prefix + "尾", markdownSummary(prefix + "尾"))
    }
}
