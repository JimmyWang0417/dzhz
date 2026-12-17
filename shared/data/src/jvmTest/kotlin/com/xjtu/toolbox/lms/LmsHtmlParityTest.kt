package com.xjtu.toolbox.lms

import kotlin.test.Test
import kotlin.test.assertEquals
import org.jsoup.Jsoup

class LmsHtmlParityTest {
    private fun upstream(html: String): String {
        val body = Jsoup.parse(html).body()
        body.select("*").forEach { el -> el.textNodes().forEach { it.text(it.text()) } }
        body.select("p, div, li, h1, h2, h3, h4, h5, h6, tr, blockquote").after("\n")
        return body.wholeText().lines().joinToString("\n") { it.trim() }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    @Test fun activityDetailsAndLmsTextFollowTheMobileRules() {
        for (sample in listOf(
            "<div>报名&nbsp;流程<br/>  现场\n   确认</div><p>讲座 &amp; 讨论</p>",
            "<h2>Hello</h2><blockquote>One <b>two</b> three</blockquote>",
            "<p>first<p>second<ul><li>A<li>B</ul>",
            "<html><head><title>Hidden</title></head><body>X<script>x</script>Y</body></html>",
            "<table><tr><td>1</td><td>2</td></tr><tr><td>3</td></tr></table>",
            "abc<br><br><br><br>def &lt;123&gt; &#x67;</br>",
        )) assertEquals(upstream(sample), htmlToPlainText(sample))
    }

    @Test fun deepMarkupDoesNotExhaustTheCallStack() {
        assertEquals("活动", htmlToPlainText("<div>".repeat(2000) + "活动" + "</div>".repeat(2000)))
    }
}
