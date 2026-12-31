package com.xjtu.toolbox.auth

import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/** 每个账号一份会话：切号后旧会话拿着的一切都不能再用，也不影响新账号。 */
class AccountSessionJvmTest {
    private class Site(private val login: () -> Unit = {}) : SiteSession("t", "测试站", mustUseWebVpn = false) {
        override suspend fun runLogin(username: String, password: String, backend: SessionBackend) = login()
    }

    private class Case(val sent: Int, val send: suspend (SiteSession) -> Response)

    private val request = Request.Builder().url("https://jwxt.xjtu.edu.cn/x").build()

    private fun reply(request: Request, code: Int) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(code).message("test").body("".toResponseBody()).build()

    @Test
    fun `切号时在途的请求作废，新账号拿到另一份站点会话`() {
        val manager = newTestManager()
        manager.registerSites({ Site() })
        val old = manager.getSite("t")
        old.answeredBy(manager) { chain ->
            manager.reconfigureForAccount("_other")
            reply(chain.request(), 200)
        }
        runBlocking {
            assertFailsWith<AccountSwitchedException> { old.executeWithReAuth(request) }
            assertFailsWith<AccountSwitchedException> { old.ensureLogin() }
        }
        assertNotSame(old, manager.getSite("t"))
    }

    @Test
    fun `旧账号密码被拒的结果晚到，新账号不受影响`() {
        val manager = newTestManager()
        manager.registerSites({
            Site {
                manager.reconfigureForAccount("_other")
                throw PasswordInvalidatedException("测试站")
            }
        })
        manager.setCredentials("a", "p")
        runBlocking { assertFailsWith<AccountSwitchedException> { manager.getSite("t").ensureLogin() } }
        assertFalse(manager.passwordInvalidated.value)
    }

    @Test
    fun `登录失效后查询重发一次，提交不重发`() {
        val post = request.newBuilder().post("body".toRequestBody()).build()
        for (case in listOf(
            Case(2) { it.executeWithReAuth(request) },
            Case(2) { it.executeQuery(post) },
            Case(1) { it.executeWithReAuth(post) },
        )) {
            var sent = 0
            val manager = newTestManager()
            val site = Site().answeredBy(manager) { sent++; reply(it.request(), 401) }
            manager.setCredentials("a", "p")
            runBlocking { assertFailsWith<AuthExpiredException> { case.send(site) } }
            assertEquals(case.sent, sent)
        }
    }

    @Test
    fun `退出登录后站点会话和熔断都清掉`() {
        val manager = newTestManager()
        val site = manager.register(Site())
        manager.setCredentials("a", "p")
        runBlocking { site.ensureLogin() }
        assertTrue(site.hasLogin)
        manager.clearCredentials()
        assertFalse(site.hasLogin)
        runBlocking { assertFailsWith<AuthExpiredException> { site.ensureLogin() } }
    }
}
