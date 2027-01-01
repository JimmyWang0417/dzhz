package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class AccountGatewayTicketsTest {
    private val gateway = "https://${WebVpnUrl.INSTITUTION}"
    private val ticket = requireNotNull(officialLoginCookie(WebVpnUrl.INSTITUTION))

    @Test fun onlyTheAccountGatewaySessionIsShared() = runTest {
        val account = AccountGatewayTickets(AcceptAllCookiesStorage())
        val other = AccountGatewayTickets(AcceptAllCookiesStorage())
        val seen = mutableListOf<String?>()
        fun site(pool: AccountGatewayTickets) = CasClient.create(pool.siteStorage(), MockEngine { request ->
            seen += request.headers[HttpHeaders.Cookie]
            val headers = when {
                request.url.encodedPath == "/login" && request.url.parameters["domain"] == "1" -> headersOf(HttpHeaders.SetCookie to listOf(
                    "$ticket=domain-fixture; Domain=${WebVpnUrl.INSTITUTION}; Path=/; Secure; HttpOnly",
                    "$ticket=evil; Domain=xjtu.edu.cn; Path=/; Secure; HttpOnly",
                ))
                request.url.encodedPath == "/login" -> headersOf(HttpHeaders.SetCookie to listOf(
                    "$ticket=fixture; Path=/; Secure; HttpOnly",
                    "SESSION=private; Path=/; Secure; HttpOnly",
                ))
                request.url.encodedPath == "/wrapped" -> headersOf(HttpHeaders.SetCookie, "$ticket=other; Path=/; Secure; HttpOnly")
                else -> Headers.Empty
            }
            respond("", headers = headers)
        })
        val a = site(account)
        val b = site(account)
        val c = site(other)
        val d = site(AccountGatewayTickets(AcceptAllCookiesStorage()))
        try {
            suspend fun read(client: CasClient, url: String): String? {
                client.exchange(CasRequest(url), followRedirects = false)
                return seen.last()
            }
            assertNull(read(a, "$gateway/login"))
            assertTrue(read(a, "$gateway/")!!.contains("SESSION=private"))
            assertEquals("$ticket=fixture", read(b, "$gateway/wrapped"))
            assertEquals("$ticket=fixture", read(b, "$gateway/"))
            assertNull(read(c, "$gateway/"))
            assertNull(read(b, "https://login.xjtu.edu.cn/cas/login"))
            assertNull(read(d, "$gateway/login?domain=1"))
            val e = site(account)
            try {
                account.close()
                assertNull(read(b, "$gateway/"))
                assertNull(read(e, "$gateway/"))
            } finally {
                e.close()
            }
            val domainPool = AccountGatewayTickets(AcceptAllCookiesStorage())
            val d1 = site(domainPool)
            val d2 = site(domainPool)
            try {
                assertNull(read(d1, "$gateway/login?domain=1"))
                assertEquals("$ticket=domain-fixture", read(d2, "$gateway/"))
            } finally {
                d1.close()
                d2.close()
                domainPool.close()
            }
        } finally {
            a.close()
            b.close()
            c.close()
            d.close()
            account.close()
            other.close()
        }
    }
}
