package com.xjtu.toolbox.auth

import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 取数类都经 [SiteChannel] 发请求：什么时候重发、令牌带给谁，在这里守住。 */
class SiteChannelJvmTest {
    private class CouponSite : SiteSession("coupon", "餐券", mustUseWebVpn = false) {
        override suspend fun runLogin(username: String, password: String, backend: SessionBackend) {
            localToken[SiteRules.AUTH_TOKEN] = "secret"
        }
    }

    private fun reply(request: Request, code: Int, body: String = "{}", type: String = "application/json") =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("test")
            .header("Content-Type", type).body(body.toResponseBody()).build()

    private val post = CasRequest("https://egc.xjtu.edu.cn/app/voucher/activate", json = "{}")

    private fun site(answer: (Request) -> Response): Pair<CouponSite, MutableList<Request>> {
        val sent = mutableListOf<Request>()
        val manager = newTestManager()
        val site = CouponSite().answeredBy(manager) { chain -> sent += chain.request(); answer(chain.request()) }
        manager.setCredentials("a", "p")
        return site to sent
    }

    @Test
    fun `登录失效时查询和重复无害的操作补发一次，提交只发一次`() {
        for ((call, times) in listOf(SiteCall.READ to 2, SiteCall.REPEATABLE to 2, SiteCall.SUBMIT to 1)) {
            val (site, sent) = site { reply(it, 401) }
            runBlocking { assertFailsWith<AuthExpiredException> { site.send(post, call) } }
            assertEquals(times, sent.size, "$call")
        }
    }

    @Test
    fun `提交被带去登录页时不跟过去，也不当成功`() {
        val (site, sent) = site {
            reply(it, 302).newBuilder().header("Location", "https://login.xjtu.edu.cn/cas/login").build()
        }
        runBlocking { assertFailsWith<AuthExpiredException> { site.send(post, SiteCall.SUBMIT) } }
        assertEquals(1, sent.size)
    }

    @Test
    fun `不判断登录失效的请求原样交回，不重登`() {
        val (site, sent) = site { reply(it, 403, "没有权限") }
        val reply = runBlocking { site.send(post, SiteCall.RAW) }
        assertEquals(403 to "没有权限", reply.code to reply.text)
        assertEquals(1, sent.size)
        assertFalse(site.hasLogin)
    }

    /** 图片地址是学校返回的，可能在别的主机上。 */
    @Test
    fun `取图不带令牌，业务请求才带`() {
        val (site, sent) = site { reply(it, 200, "x", "image/png") }
        runBlocking {
            site.ensureLogin()
            site.read(post)
            assertEquals("x", site.image("https://cdn.example.com/a.png")?.decodeToString())
        }
        assertEquals("secret", sent.first().header("Authorization"))
        assertNull(sent.last().header("Authorization"))
    }

    @Test
    fun `取图时被带去登录页、地址不合法，都当作没有图`() {
        val (site, _) = site { reply(it, 200, "<html>登录</html>", "text/html; charset=utf-8") }
        runBlocking {
            assertNull(site.image("https://egc.xjtu.edu.cn/a.png"))
            assertNull(site.image("不是地址"))
        }
    }

    @Test
    fun `校园卡流水里出现「未登录」字样时不算登录失效`() {
        assertFalse(SiteRules.campusCardExpired("""{"code":200,"data":{"records":[{"resume":"未登录设备消费"}]}}"""))
        assertFalse(SiteRules.campusCardExpired("""{"code":200,"data":{"records":[{"resume":"未登录设备"""), "长流水只预读到一半")
        assertTrue(SiteRules.campusCardExpired("""{"code":401,"message":"请重新登录"}"""))
        assertTrue(SiteRules.campusCardExpired("""{"code":500,"message":"用户未登录"}"""))
    }

    /** 活动结束后学堂关掉下载，回 403；重登多少次都一样。 */
    @Test
    fun `学堂的 403 是没有权限，不重登`() {
        assertFalse(SiteRules.authStatus("lms", 403))
        assertTrue(SiteRules.authStatus("lms", 401))
        assertTrue(SiteRules.authStatus("jwxt", 403))
    }
}
