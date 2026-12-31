package com.xjtu.toolbox.auth

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.library.CasSafetyVerifyPage
import com.xjtu.toolbox.library.TestRsaKey
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.jvmFileKeyValueStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 带密码的请求到底发了几次：短信验证、密码被拒两种情况下，后台换站点、重启进程都不能再交。 */
class CasLoginGuardTest {
    init { FakeCampusProxy.installFakeUpstreams() }

    private val account = "2200000009"

    @BeforeTest
    @AfterTest
    fun reset() = CasGate.resetForTest()

    /** 假统一认证：登录页开着短信验证探测，`mfa/detect` 和登录表单都算一次密码提交。 */
    private class FakeCas(var needSms: Boolean = false, var rejects: Boolean = false, private val entryPage: String = LOGIN_PAGE) {
        val passwordPosts = AtomicInteger()

        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            when {
                path == "/cas/mfa/detect" -> {
                    passwordPosts.incrementAndGet()
                    Thread.sleep(50) // 留出时间让并发的后台登录排到闸门上
                    reply(request.url.toString(), """{"code":0,"data":{"state":"s-1","need":$needSms}}""")
                }
                path == "/cas/login" && request.method == "POST" -> {
                    passwordPosts.incrementAndGet()
                    if (rejects) reply(request.url.toString(), "", 401) else reply("https://site.xjtu.edu.cn/home", "<html>ok</html>")
                }
                else -> reply(LOGIN, entryPage)
            }
        }.build()

        private fun reply(url: String, body: String, code: Int = 200): Response = Response.Builder()
            .request(Request.Builder().url(url).build())
            .protocol(Protocol.HTTP_1_1).code(code).message("-")
            .body(body.toResponseBody("text/html; charset=utf-8".toMediaType()))
            .build()
    }

    private suspend fun signIn(cas: FakeCas, site: String, silent: Boolean, password: String = "synthetic") =
        withContext(Dispatchers.IO) {
            XJTULogin(LOGIN, existingClient = cas.client, visitorId = "fp", cachedRsaKey = TestRsaKey.publicKeyBase64)
                .authenticateSite(
                    account, password, site, site, XJTULogin.AccountType.UNDERGRADUATE,
                    silentLogin = silent, mfa = MfaCoordinator(), checkSession = {},
                )
        }

    @Test
    fun `后台撞上短信验证后，换站点也不再提交密码`() = runBlocking {
        val cas = FakeCas(needSms = true)
        for (site in listOf("教务", "校园卡", "考勤")) {
            assertFailsWith<MfaRequiredException> { signIn(cas, site, silent = true) }
        }
        assertEquals(1, cas.passwordPosts.get())
    }

    @Test
    fun `同时排在闸门上的后台登录也只提交一次`() = runBlocking {
        val cas = FakeCas(needSms = true)
        val results = listOf("教务", "校园卡", "考勤").map { site ->
            async { runCatching { signIn(cas, site, silent = true) }.exceptionOrNull() }
        }.awaitAll()
        assertTrue(results.all { it is MfaRequiredException }, results.toString())
        assertEquals(1, cas.passwordPosts.get())
    }

    @Test
    fun `前台不受影响，登录成功后后台恢复`() = runBlocking {
        val cas = FakeCas(needSms = true)
        assertFailsWith<MfaRequiredException> { signIn(cas, "教务", silent = true) }

        cas.needSms = false
        assertFailsWith<MfaRequiredException>("用户没登录过，后台仍然停着") { signIn(cas, "校园卡", silent = true) }
        assertEquals(1, cas.passwordPosts.get())

        signIn(cas, "教务", silent = false)
        assertFalse(CasGate.needsVerification(account))
        val afterUser = cas.passwordPosts.get()
        signIn(cas, "校园卡", silent = true)
        assertTrue(cas.passwordPosts.get() > afterUser, "解除后后台可以照常补登")
    }

    @Test
    fun `免密登录直接落到二次验证页也按账号记下，不提交密码`() = runBlocking {
        val cas = FakeCas(entryPage = CasSafetyVerifyPage.HTML)
        assertFailsWith<MfaRequiredException> { signIn(cas, "教务", silent = true) }
        assertEquals(0, cas.passwordPosts.get())
        assertTrue(CasGate.needsVerification(account))
    }

    @Test
    fun `被拒的密码重启后不再提交，并照样提示更新密码`() = runBlocking {
        val store = jvmFileKeyValueStore(File(Files.createTempDirectory("cas-gate").toFile(), "cas_gate.properties"))
        fun restart() = CasGate.resetForTest(CasGateState().apply { persistIn { store } })
        val cas = FakeCas(rejects = true)

        restart()
        assertFailsWith<PasswordInvalidatedException> { signIn(cas, "教务", silent = true) }
        val posted = cas.passwordPosts.get()

        restart()
        assertFailsWith<PasswordInvalidatedException> { signIn(cas, "教务", silent = true) }
        assertEquals(posted, cas.passwordPosts.get())
    }

    @Test
    fun `切号后才返回的密码被拒，不算到新账号头上`() {
        val manager = SessionManager()
        val before = AccountContext.switchEpoch
        AccountContext.advanceSwitchEpoch()
        manager.reportPasswordInvalidated("webvpn", "WebVPN", before)
        manager.checkPasswordValid()

        manager.reportPasswordInvalidated("webvpn", "WebVPN", AccountContext.switchEpoch)
        assertFailsWith<PasswordInvalidatedException> { manager.checkPasswordValid() }
    }

    @Test
    fun `预热撞上短信验证就停，不再逐个站点登录`() {
        val root = Files.createTempDirectory("warm-up-mfa").toFile()
        dataRootOverride = root
        try {
            val logins = AtomicInteger()
            class NeedsSms(key: String) : SiteSession(key, key, mustUseWebVpn = false) {
                override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) {
                    logins.incrementAndGet()
                    throw MfaRequiredException(siteName)
                }
            }
            val manager = SessionManager()
            listOf("a", "b", "c").forEach { manager.register(NeedsSms(it)) }
            manager.setCredentials(account, "synthetic")
            val url = "https://login.xjtu.edu.cn/cas/login".toHttpUrl()
            manager.backend(AccessMode.NORMAL).cookieJar.saveFromResponse(
                url, listOf(Cookie.Builder().name("TGC").value("t").domain("login.xjtu.edu.cn").path("/cas").build()),
            )
            runBlocking { manager.warmUp(listOf("a", "b", "c")) }
            assertEquals(1, logins.get())
        } finally {
            dataRootOverride = null
            root.deleteRecursively()
        }
    }

    private companion object {
        const val LOGIN = "https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fsite.xjtu.edu.cn%2F"
        const val LOGIN_PAGE = """<html><form id="fm1"><input type="hidden" name="execution" value="e1s1"></form>
            <script>var globalConfig = {"mfaEnabled": true};</script></html>"""
    }
}
