package com.xjtu.toolbox.agent

import org.junit.Assert.*
import org.junit.Test

class AgentArticleLinkTest {
    @Test fun wechatLinkKeepsItsArticleAndSignatureParameters() {
        val url = "https://mp.weixin.qq.com/s?__biz=MzA%3D%3D&mid=123&idx=1&sn=a%2Bb&chksm=abc#rd"
        assertEquals(url, AgentArticleLink.fromUrl(url))
        assertEquals(url, AgentArticleLink.fromText("分享一篇文章\n$url"))
        assertEquals("请阅读这篇文章，概括主要内容和要点：\n$url", AgentArticleLink.prompt(url))
    }

    @Test fun shareTextExtractsTheFirstWebLinkAndDropsSurroundingPunctuation() {
        assertEquals("https://example.com/article?id=5", AgentArticleLink.fromText("推荐看看（https://example.com/article?id=5）。"))
        assertEquals("https://example.com/a", AgentArticleLink.fromText("文章 https://example.com/a\n来源 https://example.com/b"))
        assertEquals("https://example.com/topic_(test)", AgentArticleLink.fromText("(https://example.com/topic_(test))"))
        assertEquals("https://example.com/?a=1&b=2", AgentArticleLink.fromText("<a href=\"https://example.com/?a=1&amp;b=2\">文章</a>"))
    }

    @Test fun unsupportedOrMissingLinksAreIgnored() {
        listOf(null, "", "文章标题", "file:///sdcard/a.html", "javascript:alert(1)", "content://provider/article", "xjtu://agent?q=hello")
            .forEach { assertNull(AgentArticleLink.fromUrl(it)); assertNull(AgentArticleLink.fromText(it)) }
    }

    @Test fun longParenthesisTailIsTrimmedLinearlyAndKeepsUnbalancedOnesExactly() {
        // 原先 while + count + dropLast 是 O(n²)：10 万个 `)` 会卡住主线程。改成一次计数按索引裁后，输出必须与原先逐个 dropLast 相同
        val url = "https://example.com/a"
        assertTrue(AgentArticleLink.fromText("$url" + ")".repeat(100_000)) == url)
        // 有配对的左括号：只去掉「多出来」的右括号（与原先语义一致）
        assertEquals("https://example.com/a(b)", AgentArticleLink.fromText("见 $url(b))) 结尾"))
        // 无链接时仍是 null，且不会因为长串括号变慢
        assertNull(AgentArticleLink.fromText(")".repeat(100_000) + " 只是一串括号"))
    }

    // ── 没写协议的裸链接（#1056 审查：选中文字里只有主机名时也要能按读文章准备草稿） ──

    @Test fun bareWebLinksAreRecognizedWithoutScheme() {
        assertEquals("https://mp.weixin.qq.com/s?__biz=abc&sn=xyz", AgentArticleLink.fromBareText("推荐看看 mp.weixin.qq.com/s?__biz=abc&sn=xyz 这篇文章"))
        assertEquals("https://www.bilibili.com/video/BV1xx", AgentArticleLink.fromBareText("【标题】www.bilibili.com/video/BV1xx"))
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", AgentArticleLink.fromBareText("（jwxt.xjtu.edu.cn/cjcx?xq=1）"))
        // 全角括号/句号包住的裸链接：只去掉多余标点（半角右括号不计入）
        assertEquals("https://example.com/a", AgentArticleLink.fromBareText("见 example.com/a。"))
        // 没写协议且带端口的也算
        assertEquals("https://example.com:8443/path", AgentArticleLink.fromBareText("内网 example.com:8443/path"))
        // 带协议的链接不走这里（由 fromText 负责）
        assertNull(AgentArticleLink.fromBareText("看看 https://mp.weixin.qq.com/s/abc"))
    }

    @Test fun bareLinkKeepsQueryAndFragmentWithoutSlashAndAcceptsRareTldsWithClearShape() {
        // #1056 审查：主机后面直接跟 ? / #（没写 /）时，查询串和锚点不能丢
        assertEquals("https://example.com/?article=123#section", AgentArticleLink.fromBareText("看 example.com?article=123#section。"))
        assertEquals("https://example.com/#top", AgentArticleLink.fromBareText("见 example.com#top"))
        // 有 www. 前缀 / 端口 / 路径等明确网址形态时，不再卡常见顶级域白名单（www.example.museum/article 也要认）
        assertEquals("https://www.example.museum/article", AgentArticleLink.fromBareText("www.example.museum/article"))
        assertEquals("https://www.bbc.co.uk/news/world", AgentArticleLink.fromBareText("来源 www.bbc.co.uk/news/world。"))
        assertEquals("https://example.museum/collection/1", AgentArticleLink.fromBareText("展品 example.museum/collection/1"))
        // 仍有歧义的裸名（无 www./端口/后缀）继续用白名单挡文件名
        assertNull(AgentArticleLink.fromBareText("README.md"))
        assertNull(AgentArticleLink.fromBareText("report.pdf"))
        assertNull(AgentArticleLink.fromBareText("main.py"))
        // 邮件地址两边的候选都不能被当成链接：本地部分（help.org）与域名（xjtu.edu.cn）都不行
        assertNull(AgentArticleLink.fromBareText("help.org@xjtu.edu.cn"))
        assertNull(AgentArticleLink.fromBareText("xjtu@mail.xjtu.edu.cn"))
        assertNull(AgentArticleLink.fromBareText("first.last@example.com"))
        // #1056 审查：本地部分带点 / 加号的完整邮箱（help.org.uk@…、help.org+tag@…）整段剔掉，不再漏出 help.org
        assertNull(AgentArticleLink.fromBareText("help.org.uk@xjtu.edu.cn"))
        assertNull(AgentArticleLink.fromBareText("help.org+tag@xjtu.edu.cn"))
        assertNull(AgentArticleLink.fromBareText("发到 help.org.uk@xjtu.edu.cn 就行"))
        // 但独立出现的 help.org 仍然照常认作链接；同一段文字里邮箱被剔掉、真正的链接照样能找到
        assertEquals("https://help.org/", AgentArticleLink.fromBareText("help.org"))
        assertEquals("https://mp.weixin.qq.com/s/abc", AgentArticleLink.fromBareText("发到 help.org.uk@xjtu.edu.cn，或看 mp.weixin.qq.com/s/abc"))
    }

    @Test fun portBearingFileLineReferencesAreNotMistakenForLinks() {
        // #1056 审查：带端口的裸名也要过顶级域白名单，`build.gradle.kts:12`、`README.md:80` 这种文件名:行号 不是链接
        assertNull(AgentArticleLink.fromBareText("build.gradle.kts:12"))
        assertNull(AgentArticleLink.fromBareText("README.md:80"))
        assertNull(AgentArticleLink.fromBareText("App.kt:123 和 main.py:45"))
        // 白名单里的顶级域带端口仍然认
        assertEquals("https://example.com:8080/", AgentArticleLink.fromBareText("example.com:8080"))
        assertEquals("https://example.com:8443/path", AgentArticleLink.fromBareText("内网 example.com:8443/path"))
        // www. 前缀或路径/查询/锚点后缀的明确网址形态不卡白名单
        assertEquals("https://www.example.museum/article", AgentArticleLink.fromBareText("www.example.museum/article"))
        assertEquals("https://example.museum:8443/a", AgentArticleLink.fromBareText("example.museum:8443/a"))
    }

    @Test fun bareLinkDetectionRejectsPlainTextFilesEmailsAndNumbers() {
        listOf(
            "明天下午三点开组会",
            "版本 1.2.3，占比 3.14%",
            "README.md、main.py、report.pdf、screenshot.png、build.gradle.kts",
            "发到 xjtu@mail.xjtu.edu.cn 或 first.last@example.com",
            "服务器 202.117.17.144 和 127.0.0.1",
            "时间是 10:30，编号 12345.678",
            "节 1.2、第 3.4 条",
            "",
        ).forEach { text ->
            assertNull(text, AgentArticleLink.fromBareText(text))
        }
    }
}
