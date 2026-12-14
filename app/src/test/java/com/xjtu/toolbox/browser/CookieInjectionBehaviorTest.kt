package com.xjtu.toolbox.browser

import okhttp3.Cookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpCookie
import java.net.URI

/**
 * WebView cookie 注入验证（CodeRabbit 八轮）：把 host-only 与域两类 cookie 经
 * [serializeCookieForWebView] 序列化后的输出按 Set-Cookie 语义记账，再查询可见性。
 *
 * 验证边界（为什么这样分层，而不是直接断言「子域收不到 host-only cookie」）：
 * - android.webkit.CookieManager（Robolectric）：只能信原主机可见性这层——影子实现
 *   对域匹配的模拟不忠实（父域查询能看到 host cookie、子域查询拿不到域 cookie）。
 * - java.net.CookieManager：**不是** RFC 6265——是 RFC 2965 语义，`domainMatches`
 *   对「host 以 .domain 结尾」一律放行（不看 Domain 属性有无），所以 host-only
 *   「子域不可见」在这层永远断言不出来。域 cookie「子域可见」在宽松语义下成立，
 *   在更严格的 RFC 6265 下同样成立，这条断言有效。
 * - host-only「子域不可见」的行为等价物是**形状**断言：RFC 6265 规定 Domain 属性
 *   缺失 ⇒ host-only flag 置位 ⇒ 只发完全相同的 host。因此断言
 *   `HttpCookie.parse(序列化输出).domain == null` 即可，行为由标准规则蕴含。
 *   真实 chromium CookieManager 的跨子域行为差异属 connectedAndroidTest（设备测试）
 *   范畴，不在单测内。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CookieInjectionBehaviorTest {

    @Test
    fun `host-only cookie 注入后原主机可见_兄弟子域不可见`() {
        val cm = android.webkit.CookieManager.getInstance()
        cm.setAcceptCookie(true)
        val serialized = serializeCookieForWebView(
            Cookie.Builder().name("TGC").value("ticket-1").hostOnlyDomain("cas.xjtu.edu.cn").build(),
        )
        assertTrue("序列化输出不应带 Domain（host-only）", !serialized.contains("Domain=", ignoreCase = true))
        cm.setCookie("https://cas.xjtu.edu.cn/", serialized)
        assertEquals("TGC=ticket-1", cm.getCookie("https://cas.xjtu.edu.cn/"))
        assertNull("host-only cookie 不应发给兄弟子域", cm.getCookie("https://sso.cas.xjtu.edu.cn/"))
        assertNull("host-only cookie 不应发给无关域", cm.getCookie("https://example.com/"))
    }

    @Test
    fun `域cookie注入后原主机可见`() {
        val cm = android.webkit.CookieManager.getInstance()
        cm.setAcceptCookie(true)
        val serialized = serializeCookieForWebView(
            Cookie.Builder().name("SID").value("session-1").domain("xjtu.edu.cn").build(),
        )
        assertTrue("域 cookie 的序列化输出应保留 Domain", serialized.contains("Domain=xjtu.edu.cn", ignoreCase = true))
        cm.setCookie("https://www.xjtu.edu.cn/", serialized)
        assertEquals("SID=session-1", cm.getCookie("https://www.xjtu.edu.cn/"))
    }

    // ── 标准解析器对序列化形状的裁决（host-only 行为由 RFC 6265 规则蕴含）────────

    /** 用 java.net.CookieManager 记账（put = 接收 Set-Cookie）。 */
    private fun cookieStoreWith(serialized: String, url: String): CookieManager =
        CookieManager(null, CookiePolicy.ACCEPT_ALL).apply {
            put(URI.create(url), mapOf("Set-Cookie" to listOf(serialized)))
        }

    /** RFC 语义查询：get 返回会发给该 URI 的 Cookie 头（形如 "TGC=ticket-1"），无则 null。 */
    private fun cookieHeaderFor(store: CookieManager, uri: String): String? =
        store.get(URI.create(uri), emptyMap())?.entries
            ?.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value?.firstOrNull()

    @Test
    fun `host-only 序列化无Domain属性_RFC6265语义下仅原主机可见`() {
        val serialized = serializeCookieForWebView(
            Cookie.Builder().name("TGC").value("ticket-1").hostOnlyDomain("cas.xjtu.edu.cn").build(),
        )
        // RFC 6265：Domain 属性缺失 ⇒ host-only flag ⇒ 只发给完全相同的 host。
        // 标准解析器确认输出确实不带 Domain 属性——行为由该规则蕴含。
        assertNull(
            "host-only 序列化不得带 Domain 属性（带了就会被发给整个注册域）",
            HttpCookie.parse(serialized).first().domain,
        )
        // 注入记账后原主机可见
        val store = cookieStoreWith(serialized, "https://cas.xjtu.edu.cn/")
        assertEquals("TGC=ticket-1", cookieHeaderFor(store, "https://cas.xjtu.edu.cn/"))
    }

    @Test
    fun `域cookie发给注册域下的子域`() {
        val serialized = serializeCookieForWebView(
            Cookie.Builder().name("SID").value("session-1").domain("xjtu.edu.cn").build(),
        )
        // 序列化输出可被标准解析还原出 Domain 属性
        assertEquals("xjtu.edu.cn", HttpCookie.parse(serialized).first().domain)
        val store = cookieStoreWith(serialized, "https://www.xjtu.edu.cn/")
        assertEquals("SID=session-1", cookieHeaderFor(store, "https://www.xjtu.edu.cn/"))
        // java.net 是 RFC 2965 宽松域匹配：宽松语义下子域都拿得到，
        // 更严格的 RFC 6265（WebView 实现）下同样成立
        assertEquals("域 cookie 应发给注册域下的其它子域", "SID=session-1", cookieHeaderFor(store, "https://lib.xjtu.edu.cn/"))
    }
}
