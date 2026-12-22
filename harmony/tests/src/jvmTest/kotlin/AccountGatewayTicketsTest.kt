package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class AccountGatewayTicketsTest {
    private val gateway = "https://${WebVpnUrl.INSTITUTION}"
    private val ticket = requireNotNull(officialLoginCookie(WebVpnUrl.INSTITUTION))

    @Test fun onlyTheAccountGatewaySessionIsShared() = runTest {
        val account = AccountGatewayTickets()
        val other = AccountGatewayTickets()
        val seen = mutableListOf<String?>()
        fun site(pool: AccountGatewayTickets) = CasClient.create(pool.siteStorage(), MockEngine { request ->
            seen += request.headers[HttpHeaders.Cookie]
            val headers = when (request.url.encodedPath) {
                "/login" -> headersOf(HttpHeaders.SetCookie to listOf(
                    "$ticket=fixture; Path=/; Secure; HttpOnly",
                    "SESSION=private; Path=/; Secure; HttpOnly",
                ))
                "/wrapped" -> headersOf(HttpHeaders.SetCookie, "$ticket=other; Path=/; Secure; HttpOnly")
                else -> Headers.Empty
            }
            respond("", headers = headers)
        })
        val a = site(account)
        val b = site(account)
        val c = site(other)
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
            account.close()
            assertNull(read(b, "$gateway/"))
        } finally {
            a.close()
            b.close()
            c.close()
            account.close()
            other.close()
        }
    }
}
