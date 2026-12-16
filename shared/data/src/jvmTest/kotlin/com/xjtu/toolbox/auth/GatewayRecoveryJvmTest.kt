package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnUtil
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import java.util.concurrent.TimeUnit

/**
 * CodeRabbit 八轮要求的网关恢复与重放行为验证：
 * 1. [isGatewayLanding] 纯判据——相对 Location（先按请求 URL resolve 成绝对）与
 *    绝对 Location 都能命中网关登录页；普通业务 Location 不会误判；
 * 2. 集成：认证失效 + Location 指向网关登录页 → 网关标记过期 + 自动重登 + 重放，
 *    第二次仍失效时抛 [AuthExpiredException]，重放最多一次（服务器恰好收到 2 个请求）；
 * 3. 普通 3xx（Location 非登录页）原样返回调用方，不触发重认证。
 */
class GatewayRecoveryJvmTest {

    // SessionManager and XJTULogin can initialize the process-wide client before site fixtures run.
    init { com.xjtu.toolbox.FakeCampusProxy.installFakeUpstreams() }

    private class AlwaysFailSite : SiteSession("gateway-test", "网关测试站") {
        override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) = Unit
        override fun isAuthFailureResponse(response: okhttp3.Response, bodyPreview: String?) = true
    }

    private class PlainSite : SiteSession("gateway-plain", "网关测试站") {
        override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) = Unit
    }

    /** 统一显式绑 127.0.0.1 并改写请求 host：`server.url()` 的 host 是 localhost，Linux 解析成 ::1 连不上。 */
    private fun startServer(): MockWebServer = MockWebServer().apply {
        start(java.net.InetAddress.getByName("127.0.0.1"), 0)
    }

    private fun localUrl(server: MockWebServer, path: String) =
        server.url(path).newBuilder().host("127.0.0.1").build()

    // ── 纯判据：相对 / 绝对 Location ─────────────────────────
    @Test
    fun `相对Location先resolve再判_WebVPN代理下命中网关登录页`() {
        // WebVPN 代理 URL 的 host 就是网关主机：Location: /login resolve 后应命中
        val proxied = WebVpnUtil.getVpnUrl("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do").toHttpUrl()
        assertTrue(isGatewayLanding(proxied, "/login"))
    }

    @Test
    fun `绝对Location命中网关登录页`() {
        val proxied = WebVpnUtil.getVpnUrl("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do").toHttpUrl()
        assertTrue(isGatewayLanding(proxied, "https://webvpn.xjtu.edu.cn/login"))
        // 注意：WEBVPN_LOGIN_URL 带 ?cas_login=true，是「续登中」的合法落点，不算登录前页
        assertFalse(isGatewayLanding(proxied, WebVpnUtil.WEBVPN_LOGIN_URL))
    }

    @Test
    fun `普通业务Location不误判`() {
        val proxied = WebVpnUtil.getVpnUrl("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do").toHttpUrl()
        assertFalse(isGatewayLanding(proxied, "/logout"))
        assertFalse(isGatewayLanding(proxied, "https://example.com/next"))
        // 直连业务站的相对 /login：resolve 后 host 是业务站，不是网关
        assertFalse(isGatewayLanding("https://jwxt.xjtu.edu.cn/".toHttpUrl(), "/login"))
        // 但响应 URL 本身是网关登录页时命中（跟随重定向的场景）
        assertTrue(isGatewayLanding("https://webvpn.xjtu.edu.cn/login".toHttpUrl(), null))
    }

    // ── 集成：网关过期标记 + 重放一次 ─────────────────────────
    @Test
    fun `Location指向网关登录页时重登重放一次_第二次失效即抛`() {
        val server = startServer()
        try {
            repeat(2) {
                server.enqueue(
                    MockResponse.Builder()
                        .code(302)
                        .setHeader("Location", "https://webvpn.xjtu.edu.cn/login")
                        .build(),
                )
            }
            val mgr = SessionManager()
            mgr.setCredentials("user", "pass")
            val site = AlwaysFailSite()
            mgr.register(site)
            val request = Request.Builder().url(localUrl(server, "/biz")).build()
            try {
                kotlinx.coroutines.runBlocking {
                    site.executeWithReAuth(request, followRedirects = false)
                }
                fail("第二次仍失效应抛 AuthExpiredException")
            } catch (e: AuthExpiredException) {
                // 预期：重放一次后放弃
            }
            // 恰好两次：一次首发 + 一次重认证后的重放，没有第二次重放
            assertNotNull(server.takeRequest(500, TimeUnit.MILLISECONDS), "首发应到达")
            assertNotNull(server.takeRequest(500, TimeUnit.MILLISECONDS), "重认证后应重放一次")
            assertNull(server.takeRequest(500, TimeUnit.MILLISECONDS), "不应有第二次重放")
        } finally {
            server.close()
        }
    }

    @Test
    fun `普通3xx原样返回调用方_不触发重认证`() {
        val server = startServer()
        try {
            server.enqueue(
                MockResponse.Builder()
                    .code(302)
                    .setHeader("Location", "https://example.com/next")
                    .build(),
            )
            val mgr = SessionManager()
            val site = PlainSite()
            mgr.register(site)
            val request = Request.Builder().url(localUrl(server, "/biz")).build()
            val response = kotlinx.coroutines.runBlocking {
                site.executeWithReAuth(request, followRedirects = false)
            }
            response.use {
                assertEquals(302, it.code, "3xx 应原样返回")
                assertEquals("https://example.com/next", it.headers["Location"])
            }
            // 只有一个请求：没有重认证、没有重放
            assertNotNull(server.takeRequest(500, TimeUnit.MILLISECONDS))
            assertNull(server.takeRequest(500, TimeUnit.MILLISECONDS))
        } finally {
            server.close()
        }
    }
}
