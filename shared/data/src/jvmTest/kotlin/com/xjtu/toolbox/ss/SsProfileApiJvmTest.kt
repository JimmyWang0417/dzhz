package com.xjtu.toolbox.ss

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.auth.AccessMode
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.SiteSnapshots
import com.xjtu.toolbox.auth.SsSession
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.network.PersistentCookieJar
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.profile.loadStudentInfo
import com.xjtu.toolbox.webvpn.WebVpnUtil
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class SsProfileApiJvmTest {
    /** 学校的一次应答；[landing] 是跟随跳转后停下的地址，不写就是请求的地址。 */
    private class Reply(val body: String = "", val status: Int = 200, val landing: String? = null)

    /** 只记登录次数和是否静默，不真去登录。 */
    private class RecordingSite : SiteSession(SsSession.SITE_KEY, "智慧社区", mustUseWebVpn = false) {
        val logins = mutableListOf<Boolean>()

        override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) {
            logins += silentLogin
        }
    }

    @Test
    fun casLoginLandingReportsExpiredAuthentication() = runBlocking<Unit> {
        val loginUrl = XJTULogin.LOGIN_URL
        for (url in listOf(loginUrl, WebVpnUtil.getVpnUrl(loginUrl))) {
            val site = SsSession().answering { Reply(landing = url) }
            assertFailsWith<AuthExpiredException> { SsProfileApi(site).load(listOf(SsProfileApi.Part.BASE)) }
        }
    }

    @Test
    fun upstreamHttpFailureRemainsAReadFailure() = runBlocking<Unit> {
        val site = SsSession().answering { Reply(status = 503) }
        val failure = assertFailsWith<IOException> { SsProfileApi(site).load(listOf(SsProfileApi.Part.BASE)) }
        assertEquals(IOException::class, failure::class)
    }

    @Test
    fun `学工应用退回统一认证时补登一次并取回资料`() = runBlocking<Unit> {
        val site = signedInSite()
        site.answering { url -> if (site.logins.isEmpty()) Reply(landing = XJTULogin.LOGIN_URL) else school(url) }

        val loaded = SsProfileApi(site).load(listOf(SsProfileApi.Part.BASE))

        assertEquals(listOf(listOf(SsProfileApi.Field("XM", "姓名", "测试同学"))), loaded[SsProfileApi.Part.BASE])
        assertEquals(listOf(false), site.logins)
    }

    @Test
    fun `补登后仍退回统一认证就停下，打开页面时全程静默，点重试时允许短信验证`() = runBlocking<Unit> {
        for (interactive in listOf(false, true)) {
            val site = signedInSite()
            site.answering { Reply(landing = XJTULogin.LOGIN_URL) }

            assertFailsWith<AuthExpiredException> { site.manager!!.loadStudentInfo(interactive) }
            // 进站登录一次，学工应用退回统一认证后补登一次
            assertEquals(List(2) { !interactive }, site.logins)
        }
    }

    @Test
    fun `学校拒绝个别栏目时跳过该栏，不重新登录`() = runBlocking<Unit> {
        val site = signedInSite()
        site.answering { url -> if ("getStuFamilyInfo" in url.encodedPath) Reply(status = 403) else school(url) }

        val loaded = SsProfileApi(site).load(listOf(SsProfileApi.Part.BASE, SsProfileApi.Part.FAMILY))

        assertEquals(setOf(SsProfileApi.Part.BASE), loaded.keys)
        assertEquals(emptyList(), site.logins)
    }

    /** 学工系统正常时的应答：一个学生角色，基本信息只有姓名。 */
    private fun school(url: HttpUrl): Reply {
        val path = url.encodedPath
        return Reply(
            when {
                "index.do" in path -> """<script>var c = {APPID: "1", "USERID": "2"}</script>"""
                "getAppConfig" in path -> """{"HEADER":{"dropMenu":[{"id":"r1","active":"true"}]}}"""
                "changeAppRole" in path -> """{"success":"true"}"""
                "setXgCommonAppRole" in path -> """{"returnCode":"#E000000000000"}"""
                "getStuFieldSet" in path -> """{"data":{}}"""
                "getStuBaseInfo" in path -> """{"data":{"XM":"测试同学"}}"""
                else -> """{"models":[
                    {"name":"bjxsjbxxbd","controls":[{"name":"XM","caption":"姓名"}]},
                    {"name":"xsjtcybd","controls":[{"name":"CYXM","caption":"姓名"}]}]}"""
            },
        )
    }

    private fun signedInSite(): RecordingSite {
        FakeCampusProxy.installFakeUpstreams()
        return RecordingSite().also {
            SessionManager().apply {
                setCredentials("student", "password")
                register(it)
            }
        }
    }

    /** 让站点的请求都由 [reply] 应答。 */
    private fun <T : SiteSession> T.answering(reply: (HttpUrl) -> Reply): T {
        FakeCampusProxy.installFakeUpstreams()
        val namespace = "ss-profile-test-${UUID.randomUUID()}"
        bind(
            SessionBackend(
                AccessMode.NORMAL,
                PersistentCookieJar(namespace),
                SiteSnapshots(secureKeyValueStore(namespace)),
                webVpnInterceptor = Interceptor { chain ->
                    val answer = reply(chain.request().url)
                    val landing = answer.landing ?: chain.request().url.toString()
                    Response.Builder()
                        .request(chain.request().newBuilder().url(landing).build())
                        .protocol(Protocol.HTTP_1_1)
                        .code(answer.status)
                        .message("Test response")
                        .body(answer.body.toResponseBody())
                        .build()
                },
            ),
        )
        return this
    }
}
