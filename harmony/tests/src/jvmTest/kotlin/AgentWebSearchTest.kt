package com.xjtu.toolbox.agent

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentWebSearchTest {

    private fun mockClient(handler: MockRequestHandler): HttpClient =
        HttpClient(MockEngine(handler)) {
            expectSuccess = false
            followRedirects = false
        }

    private fun htmlHeaders(vararg extra: Pair<String, String>) = headersOf(
        *buildList<Pair<String, List<String>>> {
            add(HttpHeaders.ContentType to listOf("text/html; charset=utf-8"))
            extra.forEach { (k, v) -> add(k to listOf(v)) }
        }.toTypedArray(),
    )

    @Test
    fun ssrfGuardBlocksNonHttpUserinfoLocalAndPrivateIpLiterals() {
        val blocked = listOf(
            // Schemes & malformed syntax
            "",
            "file:///etc/passwd",
            "ftp://example.com/file",
            "javascript:alert(1)",
            "data:text/html,hi",
            "https://user:pass@example.com/",
            "http://127.0.0.1@example.com/",
            "https://@example.com/",
            "https://example.com\\@127.0.0.1/",
            "https://127%2e0%2e0%2e1/",
            "https://example.com/a b",
            "https://example.com/\nfoo",
            // Local / internal hostnames
            "http://localhost/",
            "http://LOCALHOST./",
            "https://sub.localhost/path",
            "http://printer.local./",
            "http://metadata.google.internal/",
            "http://intranet/",
            // Loopback, decimal/octal/hex/short IPv4
            "http://127.0.0.1/",
            "http://127.0.0.2:8080/",
            "http://127.0.0.1./",
            "http://127.1/",
            "http://127.0.1/",
            "http://2130706433/",
            "http://0177.0.0.1/",
            "http://017700000001/",
            "http://012.0.0.1/",
            "http://0x7f000001/",
            "http://0x7f.0.0.1/",
            "http://0x7f.0x1/",
            "http://09.0.0.1/",
            "http://127.0.0.999/",
            // RFC1918, link-local, CGNAT, 0/8, multicast, reserved
            "http://0.0.0.0/",
            "http://0/",
            "http://0x0/",
            "http://10.0.0.1/",
            "http://172.16.0.1/",
            "http://172.31.255.255/",
            "http://192.168.1.1/",
            "http://169.254.169.254/latest/meta-data",
            "http://100.64.0.1/",
            "http://100.127.255.255/",
            "http://192.0.0.1/",
            "http://192.0.2.1/",
            "http://198.18.0.5/",
            "http://198.19.255.1/",
            "http://198.51.100.1/",
            "http://203.0.113.1/",
            "http://224.0.0.1/",
            "http://239.255.255.255/",
            "http://240.0.0.1/",
            "http://255.255.255.255/",
            // IPv6 loopback, unspecified, ULA, link-local, multicast, doc, mapped/compat/NAT64/6to4
            "http://[::1]/",
            "http://[::]/",
            "http://[fc00::1]/",
            "http://[fd00::1]/",
            "http://[fe80::1]/",
            "http://[fe80::1%25eth0]/",
            "http://[ff02::1]/",
            "http://[2001:db8::1]/",
            "http://[::ffff:127.0.0.1]/",
            "http://[::ffff:7f00:1]/",
            "http://[0:0:0:0:0:ffff:10.0.0.1]/",
            "http://[::ffff:172.16.0.1]/",
            "http://[::ffff:192.168.1.1]/",
            "http://[::ffff:169.254.169.254]/",
            "http://[::ffff:100.64.0.1]/",
            "http://[::ffff:0.0.0.0]/",
            "http://[::ffff:224.0.0.1]/",
            "http://[::ffff:198.18.0.1]/",
            "http://[::ffff:240.0.0.1]/",
            "http://[::127.0.0.1]/",
            "http://[64:ff9b::127.0.0.1]/",
            "http://[2002:7f00:0001::]/",
            "http://[::1/",
        )
        blocked.forEach { url ->
            assertFalse(KtorAgentWebPolicy.isPublicHttpUrl(url), "Expected blocked: $url")
        }

        val allowed = listOf(
            "http://org.xjtu.edu.cn/list.htm",
            "https://mp.weixin.qq.com/s/abc",
            "https://12306.cn/",
            "http://202.117.0.20/",
            "http://8.8.8.8/",
            "http://172.32.0.1/",
            "http://100.128.0.1/",
            "https://[2001:4860:4860::8888]/",
            "http://[::ffff:8.8.8.8]/",
        )
        allowed.forEach { url ->
            assertTrue(KtorAgentWebPolicy.isPublicHttpUrl(url), "Expected allowed: $url")
        }
    }

    @Test
    fun dnsResolutionHookBlocksPrivateAndEmptyResolutions() = runBlocking {
        assertFailsWith<IllegalArgumentException> {
            KtorAgentWebPolicy.requirePublicHttpUrl("https://rebind.example.com/") { listOf("93.184.216.34", "10.0.0.8") }
        }
        assertFailsWith<IllegalArgumentException> {
            KtorAgentWebPolicy.requirePublicHttpUrl("https://empty.example.com/") { emptyList() }
        }
        val ok = KtorAgentWebPolicy.requirePublicHttpUrl("https://public.example.com/") { listOf("93.184.216.34") }
        assertEquals("public.example.com", ok.host)
    }

    @Test
    fun redirectsVerifySsrfOnEveryHopAndEnforceMaxFiveHops() = runBlocking {
        val blockedTargets = listOf(
            "http://127.0.0.1/secret",
            "http://169.254.169.254/latest/meta-data",
            "http://[::ffff:10.0.0.1]/admin",
            "file:///etc/passwd",
            "//127.0.0.1/evil",
            "https://internal.example.com/private",
        )
        for (target in blockedTargets) {
            val visited = mutableListOf<String>()
            mockClient { req ->
                visited += req.url.toString()
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, target))
            }.use { http ->
                val wechat = KtorWechatSearch(
                    client = http,
                    resolveHost = { host ->
                        if (host == "internal.example.com") listOf("192.168.1.50") else listOf("203.0.114.10")
                    },
                )
                val out = wechat.readArticle("https://mp.weixin.qq.com/s/start")
                assertNotNull(out)
                assertTrue(out.startsWith("error: failed; action: web_fetch"), "target=$target out=$out")
                assertEquals(listOf("https://mp.weixin.qq.com/s/start"), visited, "Blocked hop must never execute for $target")
            }
        }

        // Exactly 5 redirect hops succeed (hop 5 returns 200 OK).
        val fiveHopVisited = mutableListOf<String>()
        val articleBody = "这是一段足够长的微信公众号正文内容，用于验证五次公开跳转后的文章提取功能可以正常工作。"
        mockClient { req ->
            fiveHopVisited += req.url.toString()
            val path = req.url.encodedPath
            when (path) {
                "/s/0" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/s/1"))
                "/s/1" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "2"))
                "/s/2" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://mp.weixin.qq.com/s/3"))
                "/s/3" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://mp.weixin.qq.com/s/4"))
                "/s/4" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://mp.weixin.qq.com/s/5"))
                "/s/5" -> respond(
                    """<html><head><title>跳转成功</title></head><body><div id="js_content"><p>$articleBody</p></div></body></html>""",
                    HttpStatusCode.OK,
                    htmlHeaders(),
                )
                else -> error("Unexpected path: $path")
            }
        }.use { http ->
            val out = KtorWechatSearch(client = http).readArticle("https://mp.weixin.qq.com/s/0")
            assertNotNull(out)
            assertTrue(out.contains("标题：跳转成功"), out)
            assertTrue(out.contains(articleBody), out)
            assertEquals(6, fiveHopVisited.size)
        }

        // 6 redirect hops fail with too_many_redirects.
        val sixHopVisited = mutableListOf<String>()
        mockClient { req ->
            sixHopVisited += req.url.toString()
            val step = req.url.encodedPath.substringAfterLast('/').toInt()
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://mp.weixin.qq.com/s/${step + 1}"))
        }.use { http ->
            val out = KtorWechatSearch(client = http).readArticle("https://mp.weixin.qq.com/s/0")
            assertEquals(ToolReply.failed("web_fetch", "too_many_redirects"), out)
            assertEquals(6, sixHopVisited.size)
        }
    }

    @Test
    fun cookiesAreIsolatedPerInstanceAndCrossDomainCookiesAreRejected() = runBlocking {
        val searchCookies = mutableListOf<String?>()
        mockClient { req ->
            when {
                req.url.host == "weixin.sogou.com" && req.url.encodedPath == "/" -> respond(
                    "ok",
                    HttpStatusCode.OK,
                    htmlHeaders(
                        HttpHeaders.SetCookie to "SNUID=abc123; Path=/; Domain=.sogou.com",
                    ),
                )
                req.url.host == "weixin.sogou.com" && req.url.encodedPath == "/weixin" -> {
                    searchCookies += req.headers[HttpHeaders.Cookie]
                    respond(
                        """
                        <html><body><ul class="news-list">
                          <li><div class="txt-box"><h3><a href="/link?url=hello">测试文章</a></h3><p class="txt-info">摘要内容</p></div></li>
                        </ul></body></html>
                        """.trimIndent(),
                        HttpStatusCode.OK,
                        htmlHeaders(),
                    )
                }
                req.url.host == "mp.weixin.qq.com" -> respond(
                    "<html><body>empty</body></html>",
                    HttpStatusCode.OK,
                    htmlHeaders(
                        HttpHeaders.SetCookie to "EVIL=1; Domain=.sogou.com; Path=/",
                        HttpHeaders.SetCookie to "BADTLD=1; Domain=.com; Path=/",
                    ),
                )
                else -> error("Unexpected request: ${req.url}")
            }
        }.use { sharedTransport ->
            val first = KtorWechatSearch(client = sharedTransport)
            val result = first.execute("wechat_search", """{"query":"校历"}""")
            assertTrue(result.contains("测试文章"), result)
            assertTrue(searchCookies.single().orEmpty().contains("SNUID=abc123"), "Expected seeded cookie: $searchCookies")

            // Cross-domain and single-label Set-Cookie from mp.weixin.qq.com must be ignored.
            first.readArticle("https://mp.weixin.qq.com/s/test")
            first.execute("wechat_search", """{"query":"校历"}""")
            val secondCookieHeader = searchCookies.last().orEmpty()
            assertTrue(secondCookieHeader.contains("SNUID=abc123"))
            assertFalse(secondCookieHeader.contains("EVIL=1"), "Cross-domain cookie leaked: $secondCookieHeader")
            assertFalse(secondCookieHeader.contains("BADTLD=1"), "Single-label domain cookie leaked: $secondCookieHeader")
        }

        // Second instance does not share the first instance's cookies.
        var secondInstanceSawFirstCookie = false
        mockClient { req ->
            if (req.url.encodedPath == "/weixin") {
                secondInstanceSawFirstCookie = req.headers[HttpHeaders.Cookie].orEmpty().contains("SNUID=abc123")
                respond("""<html><body><ul class="news-list"></ul></body></html>""", HttpStatusCode.OK, htmlHeaders())
            } else {
                respond("ok", HttpStatusCode.OK, htmlHeaders())
            }
        }.use { http ->
            KtorWechatSearch(client = http).execute("wechat_search", """{"query":"校历"}""")
            assertFalse(secondInstanceSawFirstCookie)
        }
    }

    @Test
    fun sogouSearchParsingHandlesSelectorsRelativeLinksEntitiesDedupAndLimit() {
        val html = """
            <html><body>
              <ul class="news-list">
                <li id="sogou_vr_11002601_box_0">
                  <div class="img-box"><a target="_blank" href="https://weixin.sogou.com/link?url=thumb">缩略图</a></div>
                  <div class="txt-box">
                    <h3><a href="/link?url=article1&amp;type=2">校历 &amp; 放假&#x4e2d;</a></h3>
                    <p class="txt-info">秋季   学期&nbsp;&lt;安排&gt;</p>
                  </div>
                </li>
                <li id="sogou_vr_11002601_box_1">
                  <div class="txt-box">
                    <h3><a href="https://weixin.sogou.com/link?url=article1&amp;type=2">重复链接</a></h3>
                    <p class="txt-info">应去重</p>
                  </div>
                </li>
                <li id="sogou_vr_11002601_box_2">
                  <div class="txt-box">
                    <h3><a href="//weixin.sogou.com/link?url=article2">班车时刻</a></h3>
                    <div class="s-p">创新港   路线</div>
                  </div>
                </li>
                <li id="sogou_vr_11002601_box_3">
                  <div class="txt-box">
                    <h3><a href="javascript:alert(1)">危险链接</a></h3>
                  </div>
                </li>
                <li id="sogou_vr_11002601_box_4">
                  <div class="txt-box">
                    <h3><a href="https://weixin.sogou.com/link?url=article3">第三条</a></h3>
                  </div>
                </li>
              </ul>
            </body></html>
        """.trimIndent()
        val rows = KtorWechatSearch.parseResults(html, limit = 2, baseUrl = "https://weixin.sogou.com/weixin?type=2&query=x")
        assertEquals(2, rows.size)
        assertEquals("校历 & 放假中", rows[0].title)
        assertEquals("https://weixin.sogou.com/link?url=article1&type=2", rows[0].link)
        assertEquals("秋季 学期 <安排>", rows[0].snippet)
        assertEquals("班车时刻", rows[1].title)
        assertEquals("https://weixin.sogou.com/link?url=article2", rows[1].link)
        assertEquals("创新港 路线", rows[1].snippet)
    }

    @Test
    fun wechatArticleParsingExtractsJsContentAndStripsScriptsStylesAndNav() {
        val wechatHtml = """
            <html>
              <head><title>西安交大 &amp; 通知</title><style>.x{color:red}</style></head>
              <body>
                <div class="rich_media_title">壳标题不应出现在正文</div>
                <div id="js_content" style="visibility:hidden">
                  <script>var secret = "ignore_me";</script>
                  <style>.hidden { display: none; }</style>
                  <p>第一段：校历已发布，详见教务处通知。秋季学期从九月开始，请同学们及时查看学院安排。</p>
                  <p>第二段：&nbsp;&lt;测试&gt;&amp;符号<br/>换行后继续&emsp;显示。</p>
                </div>
              </body>
            </html>
        """.trimIndent()
        assertEquals("西安交大 & 通知", KtorAgentWebPolicy.extractTitle(wechatHtml))
        val text = KtorAgentWebPolicy.extractArticleText(wechatHtml, "https://mp.weixin.qq.com/s/abc")
        assertTrue(text.contains("第一段：校历已发布"), text)
        assertTrue(text.contains("第二段： <测试>&符号\n换行后继续 显示。"), text)
        assertFalse(text.contains("壳标题不应出现在正文"), text)
        assertFalse(text.contains("ignore_me"), text)
        assertFalse(text.contains("display: none"), text)

        val generalHtml = """
            <html><body>
              <nav>忽略导航</nav>
              <header>忽略页眉</header>
              <h1>教务公告</h1>
              <p>见 <a href="/info.html">教务处</a>。</p>
              <script>captcha()</script>
              <footer>忽略页脚</footer>
            </body></html>
        """.trimIndent()
        val generalText = KtorAgentWebPolicy.extractArticleText(generalHtml, "http://dean.xjtu.edu.cn/")
        assertTrue(generalText.contains("教务公告"), generalText)
        assertTrue(generalText.contains("[教务处](http://dean.xjtu.edu.cn/info.html)"), generalText)
        assertFalse(generalText.contains("忽略导航"), generalText)
        assertFalse(generalText.contains("captcha()"), generalText)
        assertFalse(generalText.contains("忽略页脚"), generalText)

        val truncated = KtorAgentWebPolicy.truncateMarkdown("abcdef", maxLength = 3)
        assertTrue(truncated.startsWith("abc"))
        assertTrue(truncated.contains("truncated"))
    }

    @Test
    fun captchaAndWeChatBlocksFailClearlyWithoutRetryingOrBypassing() = runBlocking {
        // Sogou PC captcha stops immediately without trying weixinwap.
        val searchPaths = mutableListOf<String>()
        mockClient { req ->
            searchPaths += req.url.encodedPath
            when (req.url.encodedPath) {
                "/" -> respond("ok", HttpStatusCode.OK, htmlHeaders())
                "/weixin" -> respond("<html>请完成验证 sogou.com/antispider 访问过于频繁</html>", HttpStatusCode.OK, htmlHeaders())
                else -> error("Should not bypass captcha via ${req.url}")
            }
        }.use { http ->
            val out = KtorWechatSearch(client = http).execute("wechat_search", """{"query":"创新港"}""")
            assertEquals(ToolReply.failed("wechat_search", "captcha_or_blocked"), out)
            assertEquals(listOf("/", "/weixin"), searchPaths)
        }

        // WeChat empty #js_content / environment warning reports wechat_blocked.
        assertTrue(KtorAgentWebPolicy.looksLikeWeChatBlock("<html>环境异常</html>"))
        assertTrue(KtorAgentWebPolicy.looksLikeWeChatBlock("""<div id="js_content"></div>"""))
        assertFalse(KtorAgentWebPolicy.looksLikeWeChatBlock("<html><p>普通网页</p></html>"))

        // Sogou jump link returning captcha must not be retried with extraOffset or APP_UA.
        var jumpHits = 0
        mockClient {
            jumpHits++
            respond("<html>geetest 验证码</html>", HttpStatusCode.OK, htmlHeaders())
        }.use { http ->
            val out = KtorWechatSearch(client = http).readArticle("https://weixin.sogou.com/link?url=" + "a".repeat(40))
            assertEquals(ToolReply.failed("web_fetch", "captcha_or_blocked"), out)
            assertEquals(1, jumpHits)
        }

        mockClient {
            respond("<html>环境异常，请在微信客户端打开链接</html>", HttpStatusCode.OK, htmlHeaders())
        }.use { http ->
            val out = KtorWechatSearch(client = http).readArticle("https://mp.weixin.qq.com/s/blocked")
            assertEquals(ToolReply.failed("web_fetch", "wechat_blocked"), out)
        }
    }

    @Test
    fun deepSeekWebToolsSearchFetchErrorsRetryAndOwnership(): Unit = runBlocking {
        val paths = mutableListOf<String>()
        var lastAuth: String? = null
        var lastBody: String? = null
        var hits = 0
        var response: Pair<HttpStatusCode, String> = HttpStatusCode.OK to "{}"
        var extraHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

        mockClient { req ->
            hits++
            paths += req.url.encodedPath
            lastAuth = req.headers[HttpHeaders.Authorization]
            lastBody = req.body.toByteArray().decodeToString()
            respond(response.second, response.first, extraHeaders)
        }.use { http ->
            val tools = KtorDeepSeekWebTools(
                apiKey = "synthetic-search-token",
                localFetch = { url -> if ("mp.weixin.qq.com" in url) "本地公众号正文" else null },
                own = { OwnIdentity("2234567890", "测试账号") },
                client = http,
            )

            // Definitions and tool metadata match Android/JVM contract.
            assertTrue(tools.isExternalSource("web_search"))
            assertTrue(tools.isExternalSource("web_fetch"))
            assertTrue(tools.runsInParallel("web_search"))
            assertTrue(tools.runsInParallel("web_fetch"))
            assertEquals("deepseek_web", tools.rateLimitKeyOf("web_search"))
            assertNull(tools.rateLimitKeyOf("other"))
            assertNull(tools.approvalFor("web_search", """{"query":"校历"}""", ToolCallContext(tainted = true)))
            assertNotNull(
                tools.approvalFor(
                    "web_fetch",
                    """{"url":"https://example.test/student?uid=2234567890"}""",
                    ToolCallContext(),
                ),
            )
            assertNull(
                tools.approvalFor(
                    "web_fetch",
                    """{"url":"https://dean.xjtu.edu.cn/xl.htm"}""",
                    ToolCallContext(tainted = true),
                ),
            )

            // Search success parsing + count clamped to 1..20.
            response = HttpStatusCode.OK to """
                {"results":[
                  {"title":"创新港班车","url":"https://gs.xjtu.edu.cn/1.htm","snippet":"短摘要",
                   "summary":"班车  时刻\n调整","site_name":"研究生院","date":"2026-09-01T08:00:00Z"},
                  {"title":"无摘要","url":"https://example.com/","snippet":"只有短摘要","summary":""}
                ]}
            """.trimIndent()
            val searchOut = tools.execute("web_search", """{"query":"创新港 班车","limit":50}""")
            assertEquals(listOf("/v1/tools/search"), paths)
            assertEquals("Bearer synthetic-search-token", lastAuth)
            assertTrue(lastBody!!.contains("\"count\":20"), lastBody)
            assertTrue(searchOut.contains("[1] 创新港班车｜https://gs.xjtu.edu.cn/1.htm｜研究生院｜2026-09-01｜班车 时刻 调整"), searchOut)
            assertTrue(searchOut.contains("[2] 无摘要｜https://example.com/｜只有短摘要"), searchOut)

            // Empty result, missing query, and over-length query.
            response = HttpStatusCode.OK to """{"results":[]}"""
            assertEquals(ToolReply.empty("query: 无"), tools.execute("web_search", """{"query":"无"}"""))
            assertEquals(ToolReply.missing("query"), tools.execute("web_search", "{}"))
            assertEquals(ToolReply.outOfRange("query", "1-128 chars"), tools.execute("web_search", """{"query":"${"字".repeat(129)}"}"""))
            assertEquals(2, hits)

            // Fetch: SSRF rejected before localFetch/network; WeChat goes to localFetch; others go to DeepSeek.
            assertEquals(ToolReply.badFormat("url", "http(s)://…"), tools.execute("web_fetch", """{"url":"file:///etc/passwd"}"""))
            assertEquals(
                ToolReply.failed("web_fetch", KtorAgentWebPolicy.BLOCKED_MESSAGE),
                tools.execute("web_fetch", """{"url":"http://127.0.0.1/secret"}"""),
            )
            assertEquals("本地公众号正文", tools.execute("web_fetch", """{"url":"https://mp.weixin.qq.com/s/a"}"""))
            assertEquals(2, hits)

            response = HttpStatusCode.OK to """{"title":"校历","content":"# 2026-2027 校历"}"""
            val fetchOut = tools.execute("web_fetch", """{"url":"https://dean.xjtu.edu.cn/xl.htm"}""")
            assertTrue(fetchOut.startsWith("标题：校历\n"), fetchOut)
            assertTrue(fetchOut.contains("# 2026-2027 校历"))
            assertEquals("/v1/tools/fetch", paths.last())

            // Error mappings and retry behavior.
            response = HttpStatusCode.PaymentRequired to """{"error":{"message":"Insufficient Balance"}}"""
            val before402 = hits
            assertEquals(ToolReply.failed("web_search", "insufficient_balance"), tools.execute("web_search", """{"query":"x"}"""))
            assertEquals(before402 + 1, hits)

            response = HttpStatusCode.TooManyRequests to "{}"
            val before429 = hits
            assertEquals(ToolReply.failed("web_fetch", "rate_limited"), tools.execute("web_fetch", """{"url":"https://a.example.com"}"""))
            assertEquals(before429 + 2, hits)

            response = HttpStatusCode.BadRequest to """{"error":{"message":"query too long"}}"""
            assertEquals(ToolReply.failed("web_search", "query too long"), tools.execute("web_search", """{"query":"y"}"""))

            response = HttpStatusCode.Found to ""
            val before302 = hits
            assertEquals(ToolReply.failed("web_fetch", "http_302"), tools.execute("web_fetch", """{"url":"https://a.example.com"}"""))
            assertEquals(before302 + 1, hits)

            // Oversized Content-Length is rejected cleanly.
            extraHeaders = headersOf(
                HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                HttpHeaders.ContentLength to listOf((3L * 1024 * 1024).toString()),
            )
            response = HttpStatusCode.OK to "{}"
            assertEquals(ToolReply.failed("web_search", "response_too_large"), tools.execute("web_search", """{"query":"z"}"""))

            // Non-HTTPS baseUrl is rejected without sending credentials.
            val beforeInsecure = hits
            val insecure = KtorDeepSeekWebTools(apiKey = "synthetic-search-token", baseUrl = "http://api.deepseek.com", client = http)
            assertEquals(ToolReply.failed("web_search", "invalid_base_url"), insecure.execute("web_search", """{"query":"z"}"""))
            assertEquals(beforeInsecure, hits)

            // Stale account cancels immediately.
            val stale = KtorDeepSeekWebTools(apiKey = "synthetic-search-token", client = http, current = { false })
            assertFailsWith<CancellationException> { stale.execute("web_search", """{"query":"z"}""") }
        }
    }
}
