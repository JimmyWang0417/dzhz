package com.xjtu.toolbox.community

import kotlin.test.*

class CommunityImagesTest {
    @Test
    fun insertedImageWithParenthesesRoundTripsWithoutLeavingATailInThePreview() {
        val url = "https://raw.githubusercontent.com/example/repo/main/pic(2).png"
        val markdown = communityImageMarkdown(url)
        assertEquals(listOf(url), communityImageUrls(markdown))
        assertEquals("", withoutCommunityImages(markdown).trim())
    }

    @Test
    fun thumbnailsFollowMixedSourceOrderAndIgnoreAttributeLookalikes() {
        val a = "https://example.org/a.jpg"
        val b = "https://example.org/b.png"
        val body = """<img data-src="https://example.org/ignored" SRC="$a"/> ![b](<$b> "描述") ![a]($a)"""
        assertEquals(listOf(a, b), communityImageUrls(body))
        assertEquals("", withoutCommunityImages(body).trim())
    }

    @Test
    fun imageLinksAreHttpsAndCannotCloseTheMarkdownDestination() {
        assertEquals("\n![图片](<https://example.org/a(b).png>)\n", communityImageMarkdown(" https://example.org/a(b).png "))
        listOf("https://", "http://example.org/a.png", "javascript:alert(1)", "https://example.org/a>\n[evil](x)", "https://example.org/a b").forEach {
            assertFailsWith<IllegalArgumentException> { communityImageMarkdown(it) }
        }
    }
}
