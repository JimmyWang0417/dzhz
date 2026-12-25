package com.xjtu.toolbox.venue

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.auth.MfaCancelledException
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.VenueSession
import com.xjtu.toolbox.auth.withSiteLogins
import com.xjtu.toolbox.venue.VenueFakeUpstream.Companion.VENUE_A_NAME
import com.xjtu.toolbox.util.todayOnCampus
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import okhttp3.Response

class AppVenueAgentToolsJvmTest {

    @BeforeTest
    fun installFakeUpstreams() {
        // 必须早于 SessionManager() 触发进程级 HttpClients.base 初始化，避免抄走系统默认 ProxySelector。
        FakeCampusProxy.installFakeUpstreams()
    }

    @Test
    fun `登录后经真实接口层查到明天的空场，不碰验证码`() = withSiteLogins(VenueSession()) { manager, _, fake ->
        val tomorrow = todayOnCampus().plus(DatePeriod(days = 1))
        val reply = runBlocking {
            venueAgentTools(manager).execute("get_venue_slots", """{"venue":"$VENUE_A_NAME","date":"$tomorrow"}""")
        }
        assertTrue(VENUE_A_NAME in reply, reply)
        assertTrue("空 3 个：场地1、场地2、场地3" in reply, reply)
        assertTrue("full: ${VenueFakeUpstream.SLOT_OCCUPIED}" in reply, reply)
        assertEquals(0, fake.venue.captchaCalls.get())
    }

    /** [path] 的请求总是会话失效、重登总要短信验证的场馆站；非静默时用户取消验证。 */
    private class ExpiredSite(private val path: String) : SiteSession(VenueSession.SITE_KEY, "场馆预订") {
        /** 每次重登是否静默（不含夹具建立会话的首次登录）。 */
        val reLogins = mutableListOf<Boolean>()
        private var loggedIn = false
        override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) {
            if (!loggedIn) { loggedIn = true; return }
            reLogins += silentLogin
            throw if (silentLogin) MfaRequiredException(siteName) else MfaCancelledException(siteName)
        }
        override fun isAuthFailureResponse(response: Response, bodyPreview: String?) = path in response.request.url.encodedPath
    }

    private fun askExpired(path: String, args: String, interactive: Boolean): Pair<List<Boolean>, String> {
        val site = ExpiredSite(path)
        var reply = ""
        withSiteLogins(site) { manager, _, _ ->
            reply = runBlocking { venueAgentTools(manager, interactive).execute("get_venue_slots", args) }
        }
        return site.reLogins to reply
    }

    @Test
    fun `后台查询途中会话失效，重登不发短信并说明原因`() {
        for ((path, args) in listOf("" to "{}", "findOkArea" to MANY)) {
            val (reLogins, reply) = askExpired(path, args, interactive = false)
            assertEquals(listOf(true), reLogins, path)
            assertTrue("sms_verification_required_in_app" in reply, reply)
        }
    }

    @Test
    fun `对话中取消短信验证后不再为其余场馆重登`() {
        val (reLogins, reply) = askExpired("findOkArea", MANY, interactive = true)
        assertEquals(listOf(false), reLogins)
        assertTrue("sms_verification_cancelled" in reply, reply)
    }

    @Test
    fun `没有保存凭据时说明登录不了`() {
        val manager = SessionManager().apply { register(VenueSession()) }
        val reply = runBlocking { venueAgentTools(manager).execute("get_venue_slots", """{"venue":"羽毛球"}""") }
        assertTrue(reply.startsWith("error: login_failed") && "no_saved_credentials" in reply, reply)
    }

    private companion object {
        /** 匹配到多个场馆。 */
        const val MANY = """{"venue":"示例场馆"}"""
    }
}
