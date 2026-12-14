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
}
