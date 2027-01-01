package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.BrowserCookieInstall
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.browserCookieInstalls
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OfficialBrowserCookiesTest {
    @Test fun failedDirectoryWarmupPreservesOnlyTheExistingGatewaySession() = runTest {
        val target = "https://webvpn.xjtu.edu.cn/fixture"
        val client = CasClient.create(engine = MockEngine { request ->
            if (request.url.host != "webvpn.xjtu.edu.cn") throw kotlinx.io.IOException("synthetic failure")
            respond("", headers = headersOf(HttpHeaders.SetCookie to listOf(
                "wengine_vpn_ticketwebvpn_xjtu_edu_cn=fixture; Path=/; Secure; HttpOnly",
            )))
        })
        val session = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), client)
        try {
            client.exchange(CasRequest(target), followRedirects = false)
            val item = session.browserCookieInstalls(target, BrowserLoginScope.DIRECTORY_TAP).single()
            assertEquals(target, item.url)
            assertTrue(item.line.startsWith("wengine_vpn_ticketwebvpn_xjtu_edu_cn=fixture;"))
            assertTrue(BrowserCookieInstall.forIssuer(target, "TGC=fixture") == null)
            assertTrue(BrowserCookieInstall.forIssuer("https://login.xjtu.edu.cn/cas/login", item.line) == null)
        } finally {
            session.close()
        }
    }

    @Test fun schoolLinkInstallsOnlyAtTheActualLoginIssuer() = runTest {
        val login = "https://login.xjtu.edu.cn/cas/login"
        val client = CasClient.create(engine = MockEngine {
            respond("", headers = headersOf(HttpHeaders.SetCookie to listOf(
                "TGC=synthetic; Domain=xjtu.edu.cn; Path=/cas; Secure; HttpOnly",
                "SESSION=temporary; Path=/cas; Secure; HttpOnly",
            )))
        })
        val session = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), client)
        try {
            client.exchange(CasRequest(login), followRedirects = false)
            for (page in listOf(DzpzLogin.DZPZ_LOGIN_ENTRY, SsLogin.APP_INDEX)) {
                assertTrue(session.browserCookieInstalls(page, BrowserLoginScope.TARGET_ONLY).isEmpty())
                val item = session.browserCookieInstalls(page, BrowserLoginScope.SCHOOL_LINK).single()
                assertEquals(login, item.url)
                assertEquals("TGC=synthetic; Path=/cas; Secure; HttpOnly; SameSite=Strict", item.line)
                assertTrue("synthetic" !in item.toString())
            }
            for (page in listOf("http://ss.xjtu.edu.cn/", "https://ss.xjtu.edu.cn.example.org/",
                "https://user@ss.xjtu.edu.cn/", "https://ss.xjtu.edu.cn:8443/")) {
                assertTrue(session.browserCookieInstalls(page, BrowserLoginScope.SCHOOL_LINK).isEmpty())
            }
        } finally {
            session.close()
        }
    }

    @Test
    fun onlyTheSelectedHostAndOriginalPathReceiveTheLoginCookie() = runTest {
        var requests = 0
        val client = CasClient.create(engine = MockEngine {
            requests++
            respond("", headers = headersOf(HttpHeaders.SetCookie to listOf(
                "TGC=fixture; Domain=xjtu.edu.cn; Path=/cas; Secure; HttpOnly",
                "SESSION=temporary; Path=/cas; Secure; HttpOnly",
                "custom=unrelated; Path=/cas; Secure; HttpOnly",
            )))
        })
        val session = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), client)
        try {
            client.exchange(CasRequest("https://login.xjtu.edu.cn/cas/login"), followRedirects = false)
            assertEquals(
                listOf("TGC=fixture; Path=/cas; Secure; HttpOnly; SameSite=Strict"),
                session.officialBrowserCookies("https://login.xjtu.edu.cn:443/cas/login"),
            )
            for (url in listOf(
                "https://login.xjtu.edu.cn/",
                "https://login.xjtu.edu.cn/casual",
                "https://cas.xjtu.edu.cn/cas/login",
                "http://login.xjtu.edu.cn/cas/login",
                "https://login.xjtu.edu.cn:8443/cas/login",
                "https://user@login.xjtu.edu.cn/cas/login",
                "https://@login.xjtu.edu.cn/cas/login",
                "https://login.xjtu.edu.cn.example.invalid/cas/login",
                "https://login.xjtu.edu.cn/cas/login\r\n",
            )) assertTrue(session.officialBrowserCookies(url).isEmpty())
            assertEquals(1, requests)
        } finally {
            session.close()
        }
    }

    @Test
    fun prewarmedSchoolSitesKeepTheirCookiesInTheNativeClient() = runTest {
        // The SS cookie name is synthetic. No site cookie or sibling-issued TGC is transferable.
        val sites = mapOf(DzpzLogin.DZPZ_LOGIN_ENTRY to "loginidweaver", SsLogin.APP_INDEX to "fixture_session")
        for ((target, name) in sites) {
            var requests = 0
            val client = CasClient.create(engine = MockEngine { request ->
                if (++requests == 1) {
                    respond("", headers = headersOf(HttpHeaders.SetCookie to listOf(
                        "$name=17; Path=/; Secure; HttpOnly",
                        "TGC=fixture; Path=/; Secure; HttpOnly",
                    )))
                } else {
                    assertTrue("$name=17" in request.headers[HttpHeaders.Cookie].orEmpty())
                    respond("")
                }
            })
            val session = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), client)
            try {
                repeat(2) { client.exchange(CasRequest(target), followRedirects = false) }
                val destination = if (target == SsLogin.APP_INDEX) "$target#/hdxq?HDDM=fixture"
                    else "${DzpzLogin.BASE_URL}/"
                assertTrue(session.officialBrowserCookies(destination).isEmpty())
                assertEquals(2, requests)
            } finally {
                session.close()
            }
        }
    }

    @Test
    fun missingPathInsecureExpiredAndInjectedCookiesAreUnavailable() = runTest {
        val headers = listOf(
            "TGC=fixture; Secure; HttpOnly",
            "TGC=fixture; Path=/cas; HttpOnly",
            "TGC=fixture; Path=/cas; Secure; HttpOnly; Max-Age=0",
            "TGC=fixture; Path=/cas; Secure; HttpOnly; mAx-AgE=600",
            "TGC=fixture; Path=/cas; Secure; HttpOnly; Max-Age=600; MAX-AGE=invalid",
            "TGC=fixture; Path=/cas; Secure; HttpOnly; Expires=Wed, 01 Jan 2098 00:00:00 GMT",
            "TGC=fixture; Path=/cas; Secure; HttpOnly; Expires=invalid",
            "TGC=fixture; Path=/cas; Secure; HttpOnly; Partitioned",
            "TGC=fixture; Path=/cas; Secure; HttpOnly; Expires=Thu, 01 Jan 1970 00:00:01 GMT",
            "TGC=bad%0D%0Avalue; Path=/cas; Secure; HttpOnly",
            "TGC=bad,value; Path=/cas; Secure; HttpOnly",
        )
        val target = "https://login.xjtu.edu.cn/cas/login"
        for (header in headers) {
            val client = CasClient.create(engine = MockEngine {
                respond("", headers = headersOf(HttpHeaders.SetCookie, header))
            })
            val session = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), client)
            try {
                client.exchange(CasRequest(target), followRedirects = false)
                assertTrue(session.officialBrowserCookies(target).isEmpty())
            } finally {
                session.close()
            }
        }
    }

    @Test
    fun explicitSameSitePoliciesArePreservedOrTightened() = runTest {
        val target = "https://login.xjtu.edu.cn/cas/login"
        for (attribute in listOf("SameSite=Strict", "samesite=Lax", "SAMESITE=None")) {
            val client = CasClient.create(engine = MockEngine {
                respond("", headers = headersOf(
                    HttpHeaders.SetCookie, "TGC=fixture; Path=/cas; Secure; HttpOnly; $attribute",
                ))
            })
            val session = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), client)
            try {
                client.exchange(CasRequest(target), followRedirects = false)
                assertEquals(
                    listOf("TGC=fixture; Path=/cas; Secure; HttpOnly; SameSite=Strict"),
                    session.officialBrowserCookies(target),
                )
            } finally {
                session.close()
            }
        }
    }

    @Test
    fun aReplacementWithoutVerifiableLifetimeLosesExportEligibility() = runTest {
        val target = "https://login.xjtu.edu.cn/cas/login"
        var suffix = ""
        val client = CasClient.create(engine = MockEngine {
            respond("", headers = headersOf(
                HttpHeaders.SetCookie, "TGC=fixture; Path=/cas; Secure; HttpOnly$suffix",
            ))
        })
        val session = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), client)
        try {
            client.exchange(CasRequest(target), followRedirects = false)
            assertEquals(1, session.officialBrowserCookies(target).size)
            suffix = "; Max-Age=invalid"
            client.exchange(CasRequest(target), followRedirects = false)
            assertTrue(session.officialBrowserCookies(target).isEmpty())
        } finally {
            session.close()
        }
    }

    @Test
    fun aSiblingCannotMarkItsDomainCookieAsTheCasHostsOwnCookie() = runTest {
        val client = CasClient.create(engine = MockEngine {
            respond("", headers = headersOf(
                HttpHeaders.SetCookie,
                "TGC=sibling; Domain=xjtu.edu.cn; Path=/; Secure; HttpOnly; CasBrowserIssuer=login.xjtu.edu.cn",
            ))
        })
        val session = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), client)
        try {
            client.exchange(CasRequest("https://ywtb.xjtu.edu.cn/"), followRedirects = false)
            assertTrue(session.officialBrowserCookies("https://login.xjtu.edu.cn/cas/login").isEmpty())
        } finally {
            session.close()
        }
    }

    @Test
    fun faceCheckInExportsOnlyHostOnlyTgcForCasHosts() = runTest {
        val faceHome = "https://bk-kq.xjtu.edu.cn/studenth5/student/home"
        val client = CasClient.create(engine = MockEngine { request ->
            val host = request.url.host
            val cookies = when (host) {
                "login.xjtu.edu.cn" -> listOf(
                    "TGC=login-tgc; Path=/cas; Secure; HttpOnly",
                    "SESSION=cas-session; Path=/cas; Secure; HttpOnly",
                )
                "cas.xjtu.edu.cn" -> listOf(
                    "TGC=cas-tgc; Path=/cas; Secure; HttpOnly",
                    "JSESSIONID=other; Path=/cas; Secure; HttpOnly",
                )
                "bk-kq.xjtu.edu.cn" -> listOf(
                    "X-Business-Token=pc-token; Path=/; Secure; HttpOnly",
                    "TGC=forged-tgc; Path=/; Secure; HttpOnly",
                )
                "ywtb.xjtu.edu.cn" -> listOf(
                    "YWTB_SESSION=portal-secret; Path=/; Secure; HttpOnly",
                )
                else -> emptyList()
            }
            respond("", headers = headersOf(HttpHeaders.SetCookie to cookies))
        })
        val session = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), client)
        try {
            client.exchange(CasRequest("https://login.xjtu.edu.cn/cas/login"), followRedirects = false)
            client.exchange(CasRequest("https://cas.xjtu.edu.cn/cas/login"), followRedirects = false)
            client.exchange(CasRequest("https://bk-kq.xjtu.edu.cn/studenth5/student/home"), followRedirects = false)
            client.exchange(CasRequest("https://ywtb.xjtu.edu.cn/"), followRedirects = false)

            val installs = session.browserCookieInstalls(faceHome, BrowserLoginScope.FACE_CHECK_IN)
            assertEquals(
                listOf(
                    "https://login.xjtu.edu.cn/cas/login" to "TGC=login-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict",
                    "https://cas.xjtu.edu.cn/cas/login" to "TGC=cas-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict",
                ),
                installs.map { it.url to it.line },
            )
            assertTrue(installs.none { "bk-kq" in it.url || "ywtb" in it.url })
            assertTrue(installs.none { "pc-token" in it.line || "portal-secret" in it.line || "cas-session" in it.line || "forged-tgc" in it.line })
            assertTrue(installs.none { "Domain=" in it.line })
            assertTrue(session.browserCookieInstalls("https://evil.example/studenth5/student/home", BrowserLoginScope.FACE_CHECK_IN).isEmpty())
            assertTrue(session.browserCookieInstalls("https://kq.xjtu.edu.cn/studenth5/student/home", BrowserLoginScope.FACE_CHECK_IN).isEmpty())
        } finally {
            session.close()
        }

        // A Domain=xjtu.edu.cn TGC from login.xjtu.edu.cn is also stripped to host-only.
        val domainClient = CasClient.create(engine = MockEngine {
            respond("", headers = headersOf(HttpHeaders.SetCookie to listOf(
                "TGC=domain-tgc; Domain=xjtu.edu.cn; Path=/cas; Secure; HttpOnly",
                "SESSION=cas-session; Path=/cas; Secure; HttpOnly",
            )))
        })
        val domainSession = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), domainClient)
        try {
            domainClient.exchange(CasRequest("https://login.xjtu.edu.cn/cas/login"), followRedirects = false)
            val installs = domainSession.browserCookieInstalls(faceHome, BrowserLoginScope.FACE_CHECK_IN)
            assertEquals(
                listOf("https://login.xjtu.edu.cn/cas/login" to "TGC=domain-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict"),
                installs.map { it.url to it.line },
            )
            assertTrue(installs.none { "Domain=" in it.line })
        } finally {
            domainSession.close()
        }
    }
}
