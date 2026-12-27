package com.xjtu.toolbox.browser

import okhttp3.Cookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WebView cookie 注入序列化的属性语义（#631，CodeRabbit 六轮 #5632 / 七轮核）：
 * host-only cookie 不得带 Domain（作用范围被扩到子域），域 cookie 保留 Domain；
 * Path / Expires / Secure / HttpOnly 全保留。
 *
 * android.webkit.CookieManager 对注入值的行为：不带 Domain 的 Set-Cookie 只对注入 URL 的
 * host 生效，子域不可见；带 Domain 的按 RFC 6265 域匹配（子域可见）。因此这里对序列化
 * 输出的断言即等价于「host-only 不发给子域、域 cookie 按范围发给子域」。
 */
class CookieSerializationTest {

    @Test
    fun `host-only cookie 不带 Domain`() {
        val cookie = Cookie.Builder()
            .name("TGC")
            .value("ticket-1")
            .hostOnlyDomain("cas.xjtu.edu.cn")
            .path("/cas")
            .build()
        val s = serializeCookieForWebView(cookie)
        assertTrue(cookie.hostOnly)
        assertFalse("host-only cookie 带 Domain 会被扩到子域：$s", s.contains("Domain="))
        assertEquals("TGC=ticket-1; Path=/cas", s)
    }

    @Test
    fun `域 cookie 保留 Domain 子域可见`() {
        val cookie = Cookie.Builder()
            .name("SID")
            .value("abc")
            .domain("xjtu.edu.cn")
            .path("/")
            .build()
        val s = serializeCookieForWebView(cookie)
        assertFalse(cookie.hostOnly)
        assertTrue("域 cookie 必须带 Domain：$s", s.contains("; Domain=xjtu.edu.cn"))
    }

    @Test
    fun `Path Expires Secure HttpOnly 全保留`() {
        val cookie = Cookie.Builder()
            .name("session")
            .value("v")
            .hostOnlyDomain("webvpn.xjtu.edu.cn")
            .path("/w/portal")
            .expiresAt(1_800_000_000_000L)
            .secure()
            .httpOnly()
            .build()
        val s = serializeCookieForWebView(cookie)
        assertTrue(s.contains("; Path=/w/portal"))
        assertTrue(s.contains("; Expires="))
        assertTrue(s.contains("; Secure"))
        assertTrue(s.endsWith("; HttpOnly"))
    }

    @Test
    fun `会话 cookie 不带 Expires`() {
        val cookie = Cookie.Builder()
            .name("tmp")
            .value("1")
            .hostOnlyDomain("lms.xjtu.edu.cn")
            .build()
        val s = serializeCookieForWebView(cookie)
        assertFalse(s.contains("Expires="))
    }

    @Test
    fun `统一认证主机上只给 WebView 带 TGC`() {
        fun c(name: String, host: String) = Cookie.Builder().name(name).value("v").hostOnlyDomain(host).path("/").build()
        assertFalse(keepOutOfWebView(c("TGC", "login.xjtu.edu.cn")))
        assertTrue(keepOutOfWebView(c("SESSION", "login.xjtu.edu.cn")))
        assertTrue(keepOutOfWebView(c("SESSION", "cas.xjtu.edu.cn")))
        // 业务站点自己的会话照常注入
        assertFalse(keepOutOfWebView(c("SESSION", "ywtb.xjtu.edu.cn")))
        assertFalse(keepOutOfWebView(c("JSESSIONID", "jwxt.xjtu.edu.cn")))
        // 挂在整个学校域上的 cookie 不受影响
        val wide = Cookie.Builder().name("SID").value("v").domain("xjtu.edu.cn").path("/").build()
        assertFalse(keepOutOfWebView(wide))
    }

    @Test
    fun `删除用的 Set-Cookie 同名同路径且立即过期`() {
        val cookie = Cookie.Builder().name("SESSION").value("s-1").hostOnlyDomain("login.xjtu.edu.cn").path("/cas").secure().httpOnly().build()
        assertEquals("SESSION=; Path=/cas; Max-Age=0; Secure", expireCookieForWebView(cookie))
    }

    @Test
    fun `没变的 cookie 不重写，变了、换了范围或重新开始才写`() {
        fun cookie(value: String, path: String = "/") = Cookie.Builder()
            .name("JSESSIONID").value(value).hostOnlyDomain("jwxt.xjtu.edu.cn").path(path).build()
        fun WrittenCookies.write(c: Cookie) = shouldWrite(c, serializeCookieForWebView(c))
        val written = WrittenCookies()
        assertTrue(written.write(cookie("a")))
        assertFalse("网页可能已经换了新会话，不能拿旧的盖回去", written.write(cookie("a")))
        assertTrue(written.write(cookie("a", path = "/jwapp")))
        assertTrue("App 自己换了新会话要交给网页", written.write(cookie("b")))
        written.clear()
        assertTrue(written.write(cookie("b")))
    }

    @Test
    fun `开放平台跳到 SS 后不再追加 SS 域以免覆盖网页刚换到的会话`() {
        val org = "org.xjtu.edu.cn"
        val ss = "ss.xjtu.edu.cn"
        // 中间经过统一认证时仍按首跳判断，落地后的再次导航和补新也不能补写旧值。
        assertEquals(listOf("login.xjtu.edu.cn"), navigationCookieDomains(org, "login.xjtu.edu.cn", true))
        assertTrue(navigationCookieDomains(org, ss, true).isEmpty())
        assertTrue(navigationCookieDomains("$org.", "$ss.", true).isEmpty())
    }

    @Test
    fun `直开 SS、其他服务和受控页面保留原来的同步范围`() {
        val org = "org.xjtu.edu.cn"
        val ss = "ss.xjtu.edu.cn"
        assertEquals(listOf(ss), navigationCookieDomains(ss, ss, true))
        assertEquals(listOf(ss), navigationCookieDomains("jwxt.xjtu.edu.cn", ss, true))
        assertEquals(listOf("jwxt.xjtu.edu.cn"), navigationCookieDomains(org, "jwxt.xjtu.edu.cn", true))
        assertEquals(listOf(ss), navigationCookieDomains(org, ss, restrictToSchool = false))
    }

    @Test
    fun `只有统一认证换票那一步才等补新`() {
        listOf(
            "https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fjwxt.xjtu.edu.cn%2F",
            "https://login.xjtu.edu.cn/cas/login",
            "https://cas.xjtu.edu.cn/cas/login?service=http://a.xjtu.edu.cn/x|y",
        ).forEach { assertTrue(it, isCasLoginPage(it)) }
        listOf(
            "https://login.xjtu.edu.cn/cas/logout",
            "https://login.xjtu.edu.cn/cas/captcha.jpg",
            "https://jwxt.xjtu.edu.cn/cas/login?ticket=ST-1",
            "https://login.xjtu.edu.cn.evil.example/cas/login",
            "https://news.xjtu.edu.cn/",
        ).forEach { assertFalse(it, isCasLoginPage(it)) }
    }

    @Test
    fun `late resume only survives on its own login path`() {
        val login = "https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fa.xjtu.edu.cn%2F"
        val other = "https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fb.xjtu.edu.cn%2F"
        val direct = LateCampusOpen(kotlinx.coroutines.Job(), login, null)
        assertTrue(direct.covers(login))
        assertFalse(direct.covers(other))
        assertFalse(direct.covers(com.xjtu.toolbox.webvpn.WebVpnUtil.WEBVPN_LOGIN_URL))

        val target = "https://webvpn.xjtu.edu.cn/https/abc/a"
        val gateway = LateCampusOpen(kotlinx.coroutines.Job(), login, target)
        assertTrue(gateway.covers(target))
        assertTrue(gateway.covers(com.xjtu.toolbox.webvpn.WebVpnUtil.WEBVPN_LOGIN_URL))
        assertFalse(gateway.covers("https://webvpn.xjtu.edu.cn/https/abc/b"))
        assertFalse(gateway.covers(other))
    }
}
