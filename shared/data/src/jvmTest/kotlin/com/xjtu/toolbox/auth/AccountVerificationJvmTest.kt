package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.network.PersistentCookieJar
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** 验证新账号用单独一份会话：没通过时当前账号什么都没变，通过了直接带着登好的状态换过去。 */
class AccountVerificationJvmTest {
    private val run = System.nanoTime()
    private val current = Account("a$run", "p")
    private val added = Account("b$run", "q")
    private val logins = mutableListOf<String>()
    private var rejected = emptySet<String>()

    private inner class Jwxt : SiteSession(LoginType.JWXT.siteKey(), "教务", mustUseWebVpn = false) {
        override suspend fun runLogin(username: String, password: String, backend: SessionBackend) {
            logins += username
            if (username in rejected) throw PasswordInvalidatedException("教务")
            backend.cookieJar.saveFromResponse(CAS, listOf(Cookie.Builder().name("TGC").value(username).domain(CAS.host).build()))
        }
    }

    private val manager = newTestManager().apply {
        registerSites({ Jwxt() })
        reconfigureForAccount(AccountContext.suffixFor(current.accountId))
        setCredentials(current.accountId, current.password)
    }

    private fun tgc() = manager.backend(AccessMode.NORMAL).cookieJar.findCookieByName("TGC")?.value
    private fun leftover() = PersistentCookieJar("cookies_normal_verifying").findCookieByName("TGC")

    @AfterTest
    fun wipe() = listOf(current, added).forEach { SessionBackend.wipe(AccountContext.suffixFor(it.accountId)) }

    @Test
    fun `验证期间当前账号照常能用，通过后不必再登一次`() = runBlocking {
        val site = manager.getSite("jwxt").apply { ensureLogin() }
        manager.verify(added, withYwtb = false)
        assertEquals(current.accountId, manager.credentials?.first)
        assertEquals(current.accountId, tgc())
        assertTrue(site.hasLogin)

        manager.adopt(added)
        manager.setCredentials(added.accountId, added.password)
        assertEquals(AccountContext.suffixFor(added.accountId), manager.accountSuffix)
        assertEquals(added.accountId, tgc())
        manager.getSite("jwxt").ensureLogin()
        assertEquals(listOf(current.accountId, added.accountId), logins)
        assertNull(leftover())
        assertFailsWith<AccountSwitchedException> { site.ensureLogin(force = true) }
        Unit
    }

    @Test
    fun `没通过时当前账号的登录状态和熔断都不变，临时的登录状态不留下`() = runBlocking {
        val site = manager.getSite("jwxt").apply { ensureLogin() }
        rejected = setOf(added.accountId)
        assertFailsWith<PasswordInvalidatedException> { manager.verify(added, withYwtb = false) }
        manager.discard()
        assertFalse(manager.passwordInvalidated.value)
        assertEquals(current.accountId, tgc())
        assertTrue(site.hasLogin)
        assertNull(leftover())
    }

    @Test
    fun `同一账号改了密码重新登录：熔断解除，开着的页面拿着的站点会话接着能用`() = runBlocking {
        val site = manager.getSite("jwxt")
        rejected = setOf(current.accountId)
        assertFailsWith<PasswordInvalidatedException> { site.ensureLogin() }
        assertTrue(manager.passwordInvalidated.value)

        rejected = emptySet()
        val renewed = current.copy(password = "new")
        manager.verify(renewed, withYwtb = false)
        manager.adopt(renewed)
        assertFalse(manager.passwordInvalidated.value)
        manager.setCredentials(renewed.accountId, renewed.password)
        assertSame(site, manager.getSite("jwxt"))
        site.ensureLogin()
    }

    private companion object {
        val CAS = "https://login.xjtu.edu.cn/cas/login".toHttpUrl()
    }
}
