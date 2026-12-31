package com.xjtu.toolbox.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 站点登录状态的规则，各端共用。[Port] 只记发生了什么，不联网。 */
class SiteLoginStateTest {
    private var clock = 1_000L

    private inner class Port(var route: String = "直连") : SiteLoginPort<String> {
        lateinit var state: SiteLoginState<String>
        val logins = mutableListOf<String>()
        var probes = 0
        var valid: Boolean? = true
        val saved = mutableMapOf<String, String>()
        var token: String? = null
        var onLogin: suspend () -> Unit = {}

        override suspend fun prepare(foreground: Boolean, userInitiated: Boolean) = route.also(state::bind)
        var onRestore: () -> Unit = {}
        override suspend fun restore(route: String): (() -> Unit)? {
            val found = saved[route] ?: return null
            onRestore()
            return { token = found }
        }
        var onProbe: () -> Unit = {}
        override suspend fun probe(route: String): Boolean? { probes++; onProbe(); return valid }
        override suspend fun login(route: String, silent: Boolean): () -> Unit {
            logins += route
            val got = "$route-${logins.size}"
            onLogin()
            return { token = got }
        }
        override fun save(route: String) { saved[route] = checkNotNull(token) }
        override fun clear() { token = null }
        override fun removeSaved(route: String) { saved -= route }
    }

    private fun site(account: AccountLogins, port: Port, key: String = "jwxt") =
        SiteLoginState(key, "教务", account, port) { clock }.also { port.state = it }

    private fun account(rejections: MutableList<String?> = mutableListOf()): AccountLogins {
        lateinit var logins: AccountLogins
        logins = AccountLogins({ rejections += logins.passwordRejectedBy }) { clock }
        return logins
    }

    @Test
    fun `存着的凭证先探活再用，刚确认过的不重复探`() = runTest {
        val port = Port().apply { saved["直连"] = "旧令牌" }
        val state = site(account(), port)
        repeat(2) { state.ensure() }
        assertEquals(1, port.probes)
        assertEquals("旧令牌", port.token)
        assertTrue(port.logins.isEmpty())

        clock += 6 * 60_000L
        port.valid = false
        state.ensure()
        assertEquals(listOf("直连"), port.logins, "探活说失效了才重登")
    }

    @Test
    fun `一批请求同时发现失效时只登一次`() = runTest {
        val port = Port()
        val state = site(account(), port)
        state.ensure()
        val seen = state.loginEpoch
        List(5) { async { state.ensure(force = true, staleEpoch = seen) } }.awaitAll()
        assertEquals(2, port.logins.size)
    }

    @Test
    fun `一个站点登录卡住时，别的站点照常登录，也问得到登没登上`() = runTest {
        val account = account()
        val stuck = CompletableDeferred<Unit>()
        val slowPort = Port().apply { onLogin = { stuck.await() } }
        val slow = site(account, slowPort, "slow")
        val other = site(account, Port(), "other")
        val waiting = launch { slow.ensure() }
        testScheduler.runCurrent()

        other.ensure()
        assertTrue(other.hasLogin)
        assertFalse(slow.hasLogin)
        stuck.complete(Unit)
        waiting.join()
        assertTrue(slow.hasLogin)
    }

    @Test
    fun `登录途中换了路，按新的一条重来，旧的结果不留`() = runTest {
        val port = Port()
        val state = site(account(), port)
        port.onLogin = {
            if (port.logins.size == 1) {
                port.route = "网关"
                state.bind("网关")
            }
        }
        state.ensure()
        assertEquals(listOf("直连", "网关"), port.logins)
        assertEquals("网关-2", port.token)
        assertEquals(setOf("网关"), port.saved.keys)
    }

    @Test
    fun `读旧凭证途中换了路，旧路的令牌不带过来`() = runTest {
        val port = Port().apply { saved["直连"] = "旧令牌" }
        val state = site(account(), port)
        port.onRestore = {
            port.onRestore = {}
            port.route = "网关"
            state.bind("网关")
            assertNull(port.token)
        }
        state.ensure()
        assertEquals("网关-1", port.token)
    }

    @Test
    fun `探活途中换出去又换回来，凭证已清，要重新取`() = runTest {
        val port = Port().apply { saved["直连"] = "旧令牌" }
        val state = site(account(), port)
        port.onProbe = {
            port.onProbe = {}
            state.bind("网关")
            state.bind("直连")
        }
        state.ensure()
        assertTrue(state.hasLogin)
        assertEquals("旧令牌", port.token)
    }

    /** iOS 切网时还不知道新路是哪条，只说旧的不能用了。 */
    @Test
    fun `登录途中得知这条路不能用了，重新选路再登，不当作登上了`() = runTest {
        val port = Port()
        val state = site(account(), port)
        port.onLogin = {
            if (port.logins.size == 1) {
                port.route = "网关"
                state.unbind()
            }
        }
        state.ensure()
        assertEquals(listOf("直连", "网关"), port.logins)
        assertEquals("网关-2", port.token)
    }

    @Test
    fun `换回原来的路时接着用那边存着的凭证`() = runTest {
        val port = Port()
        val state = site(account(), port)
        state.ensure()
        for (route in listOf("网关", "直连")) {
            port.route = route
            state.bind(route)
            state.ensure()
        }
        assertEquals(listOf("直连", "网关"), port.logins)
        assertEquals("直连-1", port.token)
    }

    @Test
    fun `途中切了账号，登录作废，旧密码被拒也不算到新账号头上`() = runTest {
        for (failure in listOf(null, PasswordInvalidatedException("教务"), IOException("断开"))) {
            val rejections = mutableListOf<String?>()
            val account = account(rejections)
            val port = Port().apply { onLogin = { account.close(); failure?.let { throw it } } }
            val state = site(account, port)
            assertFailsWith<AccountSwitchedException> { state.ensure() }
            assertFalse(state.hasLogin)
            assertNull(port.token)
            assertTrue(port.saved.isEmpty())
            assertTrue(rejections.isEmpty())
            assertFailsWith<AccountSwitchedException> { state.ensure() }
        }
    }

    @Test
    fun `插件站点注销只关自己，说的是站点已注销`() = runTest {
        val account = account()
        val port = Port()
        val plugin = site(account, port, "plugin")
        plugin.ensure()
        plugin.close()
        assertTrue(port.saved.isEmpty())
        assertFailsWith<AuthExpiredException> { plugin.ensure() }
        site(account, Port()).ensure()
    }

    @Test
    fun `登录失败后后台先歇着，用户点开照常登`() = runTest {
        val port = Port().apply { onLogin = { throw IOException("站点故障") } }
        val state = site(account(), port)
        assertFailsWith<IOException> { state.ensure(silent = true) }
        assertFailsWith<LoginCooldownException> { state.ensure(silent = true) }
        assertEquals(1, port.logins.size)
        port.onLogin = {}
        state.ensure(userInitiated = true)
        assertTrue(state.hasLogin)
    }

    @Test
    fun `密码被拒后各站点都不再提交，确认过密码才放行`() = runTest {
        val rejections = mutableListOf<String?>()
        val account = account(rejections)
        val refused = site(account, Port().apply { onLogin = { throw PasswordInvalidatedException("教务") } })
        assertFailsWith<PasswordInvalidatedException> { refused.ensure(userInitiated = true) }
        val otherPort = Port()
        val other = site(account, otherPort, "ywtb")
        assertFailsWith<PasswordInvalidatedException> { other.ensure(userInitiated = true) }
        assertTrue(otherPort.logins.isEmpty())
        account.liftRejection()
        other.ensure()
        assertEquals(listOf("教务", null), rejections)
    }

    private class Gateway(var ticket: Boolean, val failure: IOException? = null) : GatewayPort {
        var resumes = 0
        var logins = 0
        var alive = false
        override fun hasTicket() = ticket
        override suspend fun resume(): Boolean { resumes++; return alive }
        override suspend fun login(foreground: Boolean) { logins++; failure?.let { throw it } }
    }

    @Test
    fun `网关能免密续上就不交密码，确认过两分钟内不再问`() = runTest {
        val port = Gateway(ticket = true).apply { alive = true }
        val gateway = GatewayLogin(account(), LoginGate(), port) { clock }
        repeat(2) { gateway.ensure(foreground = true) }
        assertEquals(1 to 0, port.resumes to port.logins)
        clock += 121_000L
        gateway.ensure(foreground = true)
        assertEquals(2, port.resumes)
    }

    /** iOS 各站点各有各的路，网关票据共用。 */
    @Test
    fun `两条路同时要登网关，只交一次密码`() = runTest {
        var ticket = false
        var logins = 0
        class Shared : GatewayPort {
            override fun hasTicket() = ticket
            override suspend fun resume(): Boolean { yield(); return ticket }
            override suspend fun login(foreground: Boolean) { logins++; yield(); ticket = true }
        }
        val account = account()
        val ticketGate = LoginGate()
        List(2) { async { GatewayLogin(account, LoginGate(), Shared(), ticketGate) { clock }.ensure(foreground = true) } }.awaitAll()
        assertEquals(1, logins)
    }

    @Test
    fun `网关刚登失败，页面自己取数的先歇着，用户点的照常登`() = runTest {
        val port = Gateway(ticket = false, LoginFailedException("登录过于频繁"))
        val gateway = GatewayLogin(account(), LoginGate(), port) { clock }
        assertFailsWith<LoginFailedException> { gateway.ensure(foreground = true, userInitiated = false) }
        assertFailsWith<LoginCooldownException> { gateway.ensure(foreground = true, userInitiated = false) }
        assertEquals(1, port.logins)
        assertFailsWith<LoginFailedException> { gateway.ensure(foreground = true) }
        assertEquals(2, port.logins)
    }

    @Test
    fun `网关已认账号时业务站报错不算失败，真断网仍算`() = runTest {
        GatewayLogin(account(), LoginGate(), Gateway(ticket = true, LoginFailedException("业务站 403"))) { clock }.ensure(true)
        for (port in listOf(Gateway(ticket = false, LoginFailedException("没登上")), Gateway(ticket = true, IOException("断网")))) {
            val gateway = GatewayLogin(account(), LoginGate(), port) { clock }
            assertFailsWith<IOException> { gateway.ensure(foreground = false) }
            assertFalse(gateway.isReady)
        }
    }
}
