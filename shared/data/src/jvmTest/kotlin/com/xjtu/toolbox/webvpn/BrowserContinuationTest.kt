package com.xjtu.toolbox.webvpn

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrowserContinuationTest {
    private val gateway = "https://webvpn.xjtu.edu.cn"
    private val landing = "$gateway/login"
    private val login = "$landing?cas_login=true"
    private val home = "$gateway/https/fixture/home"
    private val order = "$gateway/https/fixture/order"
    private fun flow() = BrowserContinuation(order) { it == home }

    @Test fun fragmentChangesFinishTheDocumentWithoutRelaxingTheOrderLanding() {
        val state = flow()
        state.start("$home#first")
        assertFalse(state.isLoadingDocument("$home?other=1#second"))
        assertTrue(state.isLoadingDocument("$home#second"))
        assertNull(state.finish("$home#second"))
        assertFalse(state.isLoadingDocument(home))
        assertNull(state.finish(home))
        state.start(home)
        assertEquals(order, state.finish(home))
    }

    @Test fun androidInterceptionAndSuccessfulArkWebGetHaveTheSameLimit() {
        val android = flow()
        val ark = flow()
        repeat(3) { index ->
            val expected = login.takeIf { index < 2 }
            assertEquals(expected, android.gatewayRedirect(landing, "GET"))
            ark.start(landing)
            assertEquals(expected, ark.finish(landing, allowGatewayLogin = true))
            assertNull(ark.finish(landing, allowGatewayLogin = true))
        }
        for (state in listOf(android, ark)) {
            state.start(home)
            assertEquals(order, state.finish(home))
            state.start(home)
            assertNull(state.finish(home))
        }
    }

    @Test fun unrelatedRequestsCannotTriggerOrConsumeTheLoginAllowance() {
        val state = flow()
        for (url in listOf(login, "$landing?ticket=", "$landing?cas_login=", "$landing?ticket=x",
            "$gateway.evil.test/login", "$gateway:444/login", "$gateway@other.test/login",
            "https://u@webvpn.xjtu.edu.cn/login", "http://webvpn.xjtu.edu.cn/login", "$gateway/login/extra")) {
            assertNull(state.gatewayRedirect(url, "GET"), url)
        }
        assertNull(state.gatewayRedirect(landing, "POST"))
        state.start(landing)
        assertNull(state.finish(landing))
        state.start(home)
        assertEquals(login, state.gatewayRedirect("$gateway:443/login/", "GET"))
        assertNull(state.finish(home))
        assertEquals(login, state.gatewayRedirect(landing, "GET"))
    }

    @Test fun failureOrSupersededMainFrameCannotOpenAnOrder() {
        val state = flow()
        state.start(home)
        state.fail("$home#fragment")
        assertNull(state.finish(home))
        state.start(home)
        state.start(landing)
        assertNull(state.finish(home))
        state.fail(landing)
        assertNull(state.finish(landing, allowGatewayLogin = true))
        state.start(home)
        state.fail(landing)
        assertEquals(order, state.finish(home))
    }
}
