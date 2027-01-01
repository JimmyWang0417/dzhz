package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.BrowserCookieInstall
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.BrowserSessionHandoff
import com.xjtu.toolbox.account.browserCookieInstalls
import com.xjtu.toolbox.archive.StoredArchiveZip
import com.xjtu.toolbox.browser.SCHOOL_COOKIE_HOSTS
import com.xjtu.toolbox.browser.keepOutOfWebView
import com.xjtu.toolbox.officialservices.OfficialServicesQuery
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.platform.JvmZipCodec
import com.xjtu.toolbox.platform.keyValueStore
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SchoolWhitelistBrowserCookiesTest {

    @Test
    fun schoolCookieHostsMatchAndroidWhitelistExactly() {
        assertEquals(16, SCHOOL_COOKIE_HOSTS.size)
        assertEquals(
            setOf(
                "login.xjtu.edu.cn", "cas.xjtu.edu.cn", "org.xjtu.edu.cn",
                "jwxt.xjtu.edu.cn", "ywtb.xjtu.edu.cn",
                "kq.xjtu.edu.cn", "bk-kq.xjtu.edu.cn", "yjs-kq.xjtu.edu.cn",
                "ncard.xjtu.edu.cn", "rg.lib.xjtu.edu.cn", "jwapp.xjtu.edu.cn",
                "lg.xjtu.edu.cn", "lms-new.xjtu.edu.cn", "lms-h5.xjtu.edu.cn", "webvpn.xjtu.edu.cn",
                "identity1.xjtu.edu.cn",
            ),
            SCHOOL_COOKIE_HOSTS.toSet(),
        )
    }

    @Test
    fun schoolWhitelistExportsBusinessIdentity1AndDeepWebVpnWhileKeepingCasSessionOut() = runTest {
        val nowMs = GMTDate(0, 0, 12, 1, io.ktor.util.date.Month.JANUARY, 2026).timestamp
        val deepPath = "/https/77726476706e69737468656265737421/"
        val client = CasClient.create(engine = MockEngine { request ->
            val setCookies = when (request.url.host) {
                "login.xjtu.edu.cn" -> listOf(
                    "TGC=cas-tgc; Path=/cas; Secure; HttpOnly",
                    "SESSION=cas-flow-secret; Path=/cas; Secure; HttpOnly",
                    "CASTGC_EXTRA=blocked; Domain=login.xjtu.edu.cn; Path=/; Secure; HttpOnly",
                    "campus_wide=ok; Domain=xjtu.edu.cn; Path=/; Secure",
                    "SESSION=wide-ok; Domain=xjtu.edu.cn; Path=/; HttpOnly",
                )
                "cas.xjtu.edu.cn" -> listOf(
                    "TGC=legacy-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict",
                    "SESSION=legacy-flow-secret; Path=/cas; Secure; HttpOnly",
                )
                "identity1.xjtu.edu.cn" -> listOf(
                    "SESSION=id1-session; Path=/; HttpOnly; SameSite=Lax",
                )
                "jwxt.xjtu.edu.cn" -> listOf(
                    "JSESSIONID=jwxt-sid; Path=/jwapp",
                    "cross_evil=nope; Domain=evil.example.org; Path=/",
                    "cross_sibling=nope; Domain=org.xjtu.edu.cn; Path=/",
                    "chip=skip; Path=/; Secure; Partitioned",
                    "weak_none=downgraded; Path=/; SameSite=None",
                    "secure_none=kept; Path=/; Secure; SameSite=None",
                    "persistent=keep; Path=/; Max-Age=3600; HttpOnly",
                    "expires_future=keep2; Path=/; Expires=Wed, 01 Jan 2098 00:00:00 GMT; Secure",
                    "expired=drop; Path=/; Expires=Thu, 01 Jan 1970 00:00:01 GMT; Secure",
                )
                "webvpn.xjtu.edu.cn" -> listOf(
                    "wengine_vpn_ticketwebvpn_xjtu_edu_cn=vpn-ticket; Path=/; Secure; HttpOnly",
                    "vpn_deep=deep-val; Path=$deepPath; Secure; HttpOnly; SameSite=Lax",
                )
                else -> emptyList()
            }
            respond("", headers = headersOf(HttpHeaders.SetCookie to setCookies))
        })
        try {
            client.exchange(CasRequest("https://login.xjtu.edu.cn/cas/login"), followRedirects = false)
            client.exchange(CasRequest("https://cas.xjtu.edu.cn/cas/login"), followRedirects = false)
            client.exchange(CasRequest("https://identity1.xjtu.edu.cn/oauth/authorize"), followRedirects = false)
            client.exchange(CasRequest("https://jwxt.xjtu.edu.cn/jwapp/"), followRedirects = false)
            client.exchange(CasRequest("https://webvpn.xjtu.edu.cn${deepPath}index"), followRedirects = false)

            val exported = client.schoolWhitelistCookies(
                extraDomains = listOf("evil.example.org", "xjtu.edu.cn.evil.com", "10.0.0.1", "sub.xjtu.edu.cn"),
                nowMs = nowMs,
            )
            // Every exported URL must be strictly https://*.xjtu.edu.cn/ and pass BrowserCookieInstall.forSchoolHost.
            val allowedHosts = SCHOOL_COOKIE_HOSTS.toSet() + "sub.xjtu.edu.cn"
            assertTrue(exported.isNotEmpty())
            for ((url, line) in exported) {
                assertTrue(url.startsWith("https://") && url.endsWith(".xjtu.edu.cn/"), url)
                val install = assertNotNull(BrowserCookieInstall.forSchoolHost(url, line, allowedHosts), "Rejected: $url -> $line")
                assertFalse("cas-tgc" in install.toString() || "vpn-ticket" in install.toString())
            }
            val byName = exported.groupBy({ it.second.substringBefore('=') }, { it })

            // CAS flow SESSION and non-TGC host-only cookies on login/cas MUST never leak.
            assertTrue(exported.none { "cas-flow-secret" in it.second })
            assertTrue(exported.none { "legacy-flow-secret" in it.second })
            assertTrue(exported.none { it.second.startsWith("CASTGC_EXTRA=") })
            // Cross-domain, sibling, Partitioned, and expired cookies MUST never leak.
            assertTrue(exported.none { it.second.startsWith("cross_evil=") })
            assertTrue(exported.none { it.second.startsWith("cross_sibling=") })
            assertTrue(exported.none { it.second.startsWith("chip=") })
            assertTrue(exported.none { it.second.startsWith("expired=") })

            // CAS TGC is preserved with default SameSite=Lax when unspecified, and Strict when explicit.
            assertEquals(
                listOf("https://login.xjtu.edu.cn/" to "TGC=cas-tgc; Path=/cas; Secure; HttpOnly; SameSite=Lax"),
                byName["TGC"]?.filter { it.first == "https://login.xjtu.edu.cn/" },
            )
            assertEquals(
                listOf("https://cas.xjtu.edu.cn/" to "TGC=legacy-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict"),
                byName["TGC"]?.filter { it.first == "https://cas.xjtu.edu.cn/" },
            )
            // Domain-wide xjtu.edu.cn cookie is preserved with Domain=xjtu.edu.cn and emitted once.
            val wide = byName.getValue("campus_wide").single()
            assertEquals("campus_wide=ok; Domain=xjtu.edu.cn; Path=/; Secure; SameSite=Lax", wide.second)
            // Domain-wide SESSION on xjtu.edu.cn matches Android keepOutOfWebView allowance; business SESSION passes.
            assertEquals(2, byName.getValue("SESSION").size)
            assertTrue(byName.getValue("SESSION").any { it.second == "SESSION=wide-ok; Domain=xjtu.edu.cn; Path=/; HttpOnly; SameSite=Lax" })
            assertTrue(byName.getValue("SESSION").any {
                it.first == "https://identity1.xjtu.edu.cn/" && it.second == "SESSION=id1-session; Path=/; HttpOnly; SameSite=Lax"
            })
            // Attributes preserved without forcing Secure, HttpOnly, or SameSite=Strict.
            assertEquals(
                "JSESSIONID=jwxt-sid; Path=/jwapp; SameSite=Lax",
                byName.getValue("JSESSIONID").single().second,
            )
            assertEquals(
                "weak_none=downgraded; Path=/; SameSite=Lax",
                byName.getValue("weak_none").single().second,
            )
            assertEquals(
                "secure_none=kept; Path=/; Secure; SameSite=None",
                byName.getValue("secure_none").single().second,
            )
            assertEquals(
                "persistent=keep; Path=/; Max-Age=3600; HttpOnly; SameSite=Lax",
                byName.getValue("persistent").single().second,
            )
            assertEquals(
                "expires_future=keep2; Path=/; Expires=Wed, 01 Jan 2098 00:00:00 GMT; Secure; SameSite=Lax",
                byName.getValue("expires_future").single().second,
            )
            // Deep-path WebVPN cookie survives path-agnostic query.
            assertEquals(
                "https://webvpn.xjtu.edu.cn/" to "vpn_deep=deep-val; Path=$deepPath; Secure; HttpOnly; SameSite=Lax",
                byName.getValue("vpn_deep").single(),
            )
        } finally {
            client.close()
        }
    }

    @Test
    fun maxAgeZeroDeletesPreviouslyIndexedSchoolCookie() = runTest {
        var clearing = false
        val client = CasClient.create(engine = MockEngine {
            val header = if (clearing) "JSESSIONID=gone; Path=/; Max-Age=0" else "JSESSIONID=alive; Path=/; HttpOnly"
            respond("", headers = headersOf(HttpHeaders.SetCookie, header))
        })
        try {
            client.exchange(CasRequest("https://jwxt.xjtu.edu.cn/"), followRedirects = false)
            assertTrue(client.schoolWhitelistCookies().any { it.second.startsWith("JSESSIONID=alive;") })
            clearing = true
            client.exchange(CasRequest("https://jwxt.xjtu.edu.cn/"), followRedirects = false)
            assertTrue(client.schoolWhitelistCookies().none { it.second.startsWith("JSESSIONID=") })
        } finally {
            client.close()
        }
    }

    @Test
    fun sharedGatewayTicketAppearsInSchoolWhitelistCookies() = runTest {
        val tickets = AccountGatewayTickets()
        val first = CasClient.create(
            cookies = tickets.siteStorage(),
            engine = MockEngine {
                respond(
                    "",
                    headers = headersOf(
                        HttpHeaders.SetCookie,
                        "wengine_vpn_ticketwebvpn_xjtu_edu_cn=shared-ticket; Path=/; Secure; HttpOnly",
                    ),
                )
            },
        )
        val second = CasClient.create(
            cookies = tickets.siteStorage(),
            engine = MockEngine { respond("") },
        )
        try {
            first.exchange(CasRequest("https://webvpn.xjtu.edu.cn/"), followRedirects = false)
            val secondCookies = second.schoolWhitelistCookies()
            assertTrue(
                secondCookies.any {
                    it.first == "https://webvpn.xjtu.edu.cn/" &&
                        it.second == "wengine_vpn_ticketwebvpn_xjtu_edu_cn=shared-ticket; Path=/; Secure; HttpOnly; SameSite=Lax"
                },
            )
        } finally {
            first.close()
            second.close()
            tickets.close()
        }
    }

    @Test
    fun forSchoolHostRejectsUnsafeUrlsDomainsAndAttributes() {
        assertNotNull(BrowserCookieInstall.forSchoolHost("https://jwxt.xjtu.edu.cn/", "sid=1; Path=/; SameSite=Lax"))
        assertNotNull(BrowserCookieInstall.forSchoolHost("https://jwxt.xjtu.edu.cn:443/", "sid=1; Domain=.xjtu.edu.cn; Path=/; Secure; SameSite=None"))
        for ((url, line) in listOf(
            "http://jwxt.xjtu.edu.cn/" to "sid=1; Path=/",
            "https://xjtu.edu.cn/" to "sid=1; Path=/",
            "https://evil.example.org/" to "sid=1; Path=/",
            "https://jwxt.xjtu.edu.cn.evil.org/" to "sid=1; Path=/",
            "https://jwxt.xjtu.edu.cn:8443/" to "sid=1; Path=/",
            "https://user@jwxt.xjtu.edu.cn/" to "sid=1; Path=/",
            "https://login.xjtu.edu.cn/" to "SESSION=cas; Path=/cas; Secure; HttpOnly",
            "https://cas.xjtu.edu.cn/" to "foo=bar; Domain=cas.xjtu.edu.cn; Path=/",
            "https://jwxt.xjtu.edu.cn/" to "sid=1; Domain=evil.org; Path=/",
            "https://jwxt.xjtu.edu.cn/" to "sid=1; Domain=org.xjtu.edu.cn; Path=/",
            "https://jwxt.xjtu.edu.cn/" to "sid=1; Domain=xjtu.edu.cn; Domain=jwxt.xjtu.edu.cn; Path=/",
            "https://jwxt.xjtu.edu.cn/" to "sid=1; Path=/; SameSite=None",
            "https://jwxt.xjtu.edu.cn/" to "sid=1; Path=/; Max-Age=0",
            "https://jwxt.xjtu.edu.cn/" to "sid=1; Path=/; Partitioned",
            "https://jwxt.xjtu.edu.cn/" to "sid=1\r\nSet-Cookie: a=b; Path=/",
            "https://jwxt.xjtu.edu.cn/" to "sid=1; Path=/; Unknown=1",
            "https://unlisted.xjtu.edu.cn/" to "sid=1; Path=/; SameSite=Lax",
        )) {
            assertNull(BrowserCookieInstall.forSchoolHost(url, line), "Should reject $url -> $line")
        }
        assertNotNull(
            BrowserCookieInstall.forSchoolHost(
                "https://unlisted.xjtu.edu.cn/",
                "sid=1; Path=/; SameSite=Lax",
                SCHOOL_COOKIE_HOSTS.toSet() + "unlisted.xjtu.edu.cn",
            ),
        )
        assertFalse(keepOutOfWebView("TGC", null, "login.xjtu.edu.cn"))
        assertTrue(keepOutOfWebView("SESSION", null, "login.xjtu.edu.cn"))
        assertTrue(keepOutOfWebView("SESSION", "cas.xjtu.edu.cn", "cas.xjtu.edu.cn"))
        assertFalse(keepOutOfWebView("SESSION", ".xjtu.edu.cn", "login.xjtu.edu.cn"))
        assertFalse(keepOutOfWebView("JSESSIONID", "jwxt.xjtu.edu.cn", "jwxt.xjtu.edu.cn"))
    }

    @Test
    fun schoolWhitelistSelectsOnlyTargetSiteWithoutLeakingUnrelatedGateways() = runTest {
        val vpn = CampusWebVpnCodec(::webVpnAesCfb128)
        val directStorage = AcceptAllCookiesStorage()
        val jwxtStorage = AcceptAllCookiesStorage()
        val ywtbStorage = AcceptAllCookiesStorage()
        directStorage.addCookie(Url("https://jwxt.xjtu.edu.cn/"), Cookie(name = "DIRECT_ONLY", value = "direct-val", path = "/"))
        directStorage.addCookie(Url("https://unlisted.xjtu.edu.cn/"), Cookie(name = "UNLISTED_DIRECT", value = "u-val", path = "/"))
        jwxtStorage.addCookie(Url("https://jwxt.xjtu.edu.cn/"), Cookie(name = "JWXT_VPN", value = "jwxt-val", path = "/"))
        ywtbStorage.addCookie(Url("https://ywtb.xjtu.edu.cn/"), Cookie(name = "YWTB_VPN", value = "ywtb-val", path = "/"))

        val directClient = CasClient.create(cookies = directStorage, engine = MockEngine { respond("") })
        val jwxtVpnClient = CasClient.create(
            cookies = jwxtStorage,
            engine = MockEngine { respond("") },
            isolatedOrigins = AcademicOrigins(LoginType.JWXT, vpn),
        )
        val ywtbVpnClient = CasClient.create(
            cookies = ywtbStorage,
            engine = MockEngine { respond("") },
            isolatedOrigins = AcademicOrigins(LoginType.YWTB, vpn),
        )
        val session = CampusSession(
            Account("fixture", "synthetic"),
            MfaCoordinator(),
            directClient,
            gatewayCodec = vpn,
        )
        try {
            session.sites[LoginType.JWXT] = JwxtLogin(jwxtVpnClient)
            session.sites[LoginType.YWTB] = YwtbLogin(ywtbVpnClient)

            val ywtbInstalls = session.schoolWhitelistBrowserCookies(vpn.toVpnUrl("https://ywtb.xjtu.edu.cn/"))
            assertTrue(ywtbInstalls.any { it.line.startsWith("YWTB_VPN=ywtb-val;") })
            assertTrue(ywtbInstalls.none { "JWXT_VPN" in it.line || "DIRECT_ONLY" in it.line })

            val jwxtInstalls = session.schoolWhitelistBrowserCookies(vpn.toVpnUrl("https://jwxt.xjtu.edu.cn/"))
            assertTrue(jwxtInstalls.any { it.line.startsWith("JWXT_VPN=jwxt-val;") })
            assertTrue(jwxtInstalls.none { "YWTB_VPN" in it.line || "DIRECT_ONLY" in it.line })

            val fallbackInstalls = session.schoolWhitelistBrowserCookies(vpn.toVpnUrl("https://ehall.xjtu.edu.cn/"))
            assertTrue(fallbackInstalls.any { it.line.startsWith("JWXT_VPN=jwxt-val;") })
            assertTrue(fallbackInstalls.none { "YWTB_VPN" in it.line || "DIRECT_ONLY" in it.line })

            val directInstalls = session.schoolWhitelistBrowserCookies("https://unlisted.xjtu.edu.cn/")
            assertTrue(directInstalls.any { it.line.startsWith("DIRECT_ONLY=direct-val;") })
            assertTrue(directInstalls.any { it.url == "https://unlisted.xjtu.edu.cn/" && it.line.startsWith("UNLISTED_DIRECT=u-val;") })
            assertTrue(directInstalls.none { "JWXT_VPN" in it.line || "YWTB_VPN" in it.line })
        } finally {
            ywtbVpnClient.close()
            jwxtVpnClient.close()
            session.close()
        }
    }

    @Test
    fun schoolWhitelistScopePreservesHandoffSingleUseAndOwnerGuards() = runTest {
        val loginUrl = "https://login.xjtu.edu.cn/cas/login"
        val vpnUrl = "https://webvpn.xjtu.edu.cn/https/77726476706e69737468656265737421/"
        val client = CasClient.create(engine = MockEngine { request ->
            val headers = when (request.url.host) {
                "login.xjtu.edu.cn" -> listOf(
                    "TGC=cas-tgc; Path=/cas; Secure; HttpOnly",
                    "SESSION=cas-temp; Path=/cas; Secure; HttpOnly",
                )
                "webvpn.xjtu.edu.cn" -> listOf(
                    "wengine_vpn_ticketwebvpn_xjtu_edu_cn=vpn-ticket; Path=/; Secure; HttpOnly",
                )
                else -> emptyList()
            }
            respond("", headers = headersOf(HttpHeaders.SetCookie to headers))
        })
        val session = CampusSession(Account("fixture", "synthetic"), MfaCoordinator(), client)
        try {
            client.exchange(CasRequest(loginUrl), followRedirects = false)
            client.exchange(CasRequest(vpnUrl), followRedirects = false)

            assertTrue(session.browserCookieInstalls("https://evil.example.org/", BrowserLoginScope.SCHOOL_WHITELIST).isEmpty())
            val installs = session.browserCookieInstalls(vpnUrl, BrowserLoginScope.SCHOOL_WHITELIST)
            assertTrue(installs.any { it.url == "https://login.xjtu.edu.cn/" && it.line.startsWith("TGC=cas-tgc;") })
            assertTrue(installs.any { it.url == "https://webvpn.xjtu.edu.cn/" && it.line.startsWith("wengine_vpn_ticketwebvpn_xjtu_edu_cn=vpn-ticket;") })
            assertTrue(installs.none { "cas-temp" in it.line })

            var active = true
            val handoff = BrowserSessionHandoff(vpnUrl, { active }) {
                session.browserCookieInstalls(vpnUrl, BrowserLoginScope.SCHOOL_WHITELIST)
            }
            assertEquals(installs.size, handoff.consume(vpnUrl).size)
            assertTrue(handoff.consume(vpnUrl).isEmpty())

            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val switching = BrowserSessionHandoff(vpnUrl, { active }) {
                started.complete(Unit)
                release.await()
                installs
            }
            val pending = async { switching.consume(vpnUrl) }
            started.await()
            active = false
            release.complete(Unit)
            assertTrue(pending.await().isEmpty())
        } finally {
            session.close()
        }
    }

    @Test
    fun officialServicesRawJsonCacheContractIsolatesAccountsAndPreservesFullDetails() {
        val sampleRaw = """
            {
              "code": 0,
              "message": "ok",
              "data": [
                {
                  "label": "教学",
                  "services": [
                    {
                      "id": "svc-1",
                      "serviceName": "课程表",
                      "serviceUrl": "https://jwxt.xjtu.edu.cn/",
                      "iconUrl": "https://superapp.xjtu.edu.cn/icon.png",
                      "serviceDepartmentName": "教务处",
                      "serviceDesc": "查看本学期课表",
                      "servicePhone": "029-82660000",
                      "needLocalNetWork": true
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val storeA = keyValueStore("official_services_cache_" + casSha256("u1".encodeToByteArray()).toHexString())
        val storeB = keyValueStore("official_services_cache_" + casSha256("u2".encodeToByteArray()).toHexString())
        try {
            storeA.putStringDurably(OfficialServicesQuery.CACHE_KEY, sampleRaw)
            assertNull(storeB.getString(OfficialServicesQuery.CACHE_KEY))

            val restored = assertNotNull(storeA.getString(OfficialServicesQuery.CACHE_KEY))
            assertEquals(sampleRaw, restored)
            val parsed = OfficialServicesQuery.parse(restored).single().services.single()
            assertEquals("https://jwxt.xjtu.edu.cn/", parsed.url)
            assertEquals("https://superapp.xjtu.edu.cn/icon.png", parsed.icon)
            assertEquals("查看本学期课表", parsed.description)
            assertTrue(parsed.campusOnly)

            storeB.putStringDurably(OfficialServicesQuery.CACHE_KEY, """{"code":0,"data":[]}""")
            storeA.erasePartition()
            assertNull(storeA.getString(OfficialServicesQuery.CACHE_KEY))
            assertNotNull(storeB.getString(OfficialServicesQuery.CACHE_KEY))
        } finally {
            storeA.erasePartition()
            storeB.erasePartition()
        }
    }

    @Test
    fun scoreReportCanonicalArchiveEntryRoundTripsSymmetrically() {
        val store = keyValueStore("score_report_2253415556")
        try {
            val canonical = """{"at":1700000000000,"grades":[{"course":"高数","score":"95"}]}"""
            store.putStringDurably("score_report_2253415556", canonical)
            val rel = "accounts/_2253415556/files/schedule/score_report.json"
            val zip = StoredArchiveZip.encode(
                mapOf(
                    "manifest.json" to """{"format":"xjtu-toolbox-archive","version":1}""",
                    rel to assertNotNull(store.getString("score_report_2253415556")),
                ),
            )
            val reader = BoundedZip(zip, 100, 1024L * 1024, JvmZipCodec)
            val bytes = ByteArray(reader.size(rel))
            var offset = 0
            reader.read(rel) { chunk, count ->
                chunk.copyInto(bytes, offset, 0, count)
                offset += count
            }
            val roundTripped = bytes.decodeToString(throwOnInvalidSequence = true)
            val obj = Json.parseToJsonElement(roundTripped) as JsonObject
            assertEquals(1700000000000L, (obj["at"] as JsonPrimitive).longOrNull)
            assertEquals(1, (obj["grades"] as JsonArray).size)
            assertEquals(canonical, roundTripped)
        } finally {
            store.erasePartition()
        }
    }
}
