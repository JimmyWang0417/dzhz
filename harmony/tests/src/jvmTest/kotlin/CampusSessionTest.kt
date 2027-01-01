package com.xjtu.toolbox.auth

import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.library.LibraryRequests
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.library.parseLibrarySeatQr
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.judge.*
import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.AttendanceRead
import com.xjtu.toolbox.pay.PaymentCodeApiCore
import com.xjtu.toolbox.pay.PaymentEndpoint
import com.xjtu.toolbox.iclassface.*
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.profile.*
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.ss.SsActivityEndpoint
import com.xjtu.toolbox.ss.SsActivityRequest
import com.xjtu.toolbox.ss.KtorSsProfileSite
import com.xjtu.toolbox.ss.SsProfileApi
import com.xjtu.toolbox.inbox.SchoolInboxEndpoint
import com.xjtu.toolbox.lms.LmsLogin
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.*
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import com.xjtu.toolbox.home.HomeSessionWarmup
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.io.IOException

class CampusSessionTest {
    @Test fun warmupKeepsTheRankedCutoffAndDoesNotSubstituteOtherSites() {
        val ranked = listOf("unknown", "new_attendance", "ss", "jwxt", "dzpz")
        assertEquals(listOf(LoginType.ATTENDANCE, LoginType.SS, LoginType.JWXT), HomeSessionWarmup.rankedSites(ranked))
        assertEquals(10 * 60_000L, HomeSessionWarmup.FOREGROUND_INTERVAL_MS)
    }

    @Test fun warmupReusesOnlyTheAuthenticatedApplicationReadAndRespectsTheSameExpiry() = runBlocking<Unit> {
        val clock = TestTimeSource()
        val mine = SsActivityRequest(SsActivityEndpoint.MINE, "{}")
        val list = SsActivityRequest(SsActivityEndpoint.LIST, "{}")
        var reads = 0
        var payload = """{"code":1,"data":{"code":0}}"""
        val client = CasClient.create(engine = MockEngine { request ->
            when (request.url.toString()) {
                PUBLIC_KEY_URL -> respond(publicKey)
                CAS_LOGIN -> respond("fixture", headers = headersOf(HttpHeaders.SetCookie, "TGC=synthetic; Path=/cas; Secure; HttpOnly"))
                SsLogin.APP_INDEX -> respond("fixture")
                SsLogin.ROLE_CONFIG, SsLogin.MENU_INFO, list.request.url -> respond("""{"code":0}""")
                mine.request.url -> { reads++; respond(payload) }
                else -> error("unexpected request")
            }
        })
        val session = CampusSession(Account("fixture", "synthetic", fpVisitorId = "fixture"), MfaCoordinator(),
            client, validationClock = clock)
        try {
            val site = LoginType.SS
            session.loginSite(site, interactive = false)
            client.exchange(CasRequest(CAS_LOGIN), followRedirects = false)
            clock += 5.minutes
            session.activityCall(list, interactive = false)
            assertFalse(session.recentlyValidated(site))
            session.activityCall(mine, interactive = false)
            assertFalse(session.recentlyValidated(site))
            session.warmExistingSite(site)
            assertFalse(session.recentlyValidated(site))
            assertEquals(2, reads)
            payload = """{"code":"0","data":{"rows":[]}}"""
            session.activityCall(mine)
            assertTrue(session.recentlyValidated(site))
            session.warmExistingSite(site)
            assertEquals(3, reads)
            clock += 5.minutes
            session.warmExistingSite(site)
            assertEquals(4, reads)
            assertTrue(session.recentlyValidated(site))
        } finally { session.close() }
    }

    @Test fun warmupNeverStartsLoginAndOnlyRenewsTheBoundSessionAfterAValidResponse() = runBlocking<Unit> {
        val clock = TestTimeSource()
        val calls = mutableListOf<String>()
        var accept = false
        val client = CasClient.create(engine = MockEngine { req ->
            val url = req.url.toString()
            when {
                url == PUBLIC_KEY_URL -> respond(publicKey)
                url == CAS_LOGIN -> {
                    calls += "ticket"
                    respond("fixture", headers = headersOf(HttpHeaders.SetCookie, "TGC=synthetic; Path=/cas; Secure; HttpOnly"))
                }
                url == SsLogin.APP_INDEX -> {
                    calls += "ss-login"
                    respond("fixture")
                }
                url == SsLogin.ROLE_CONFIG || url == SsLogin.MENU_INFO -> respond("""{"code":0}""")
                url == "${SsLogin.APP_BASE}/${SsLogin.MY_APPLICATIONS}" -> {
                    calls += "ss"
                    if (accept) respond("""{"code":0}""") else redirect(CAS_LOGIN)
                }
                url == DzpzLogin.DZPZ_LOGIN_ENTRY -> {
                    calls += "dzpz-login"
                    respond("fixture", headers = headersOf(HttpHeaders.SetCookie, "loginidweaver=17; Path=/; Secure"))
                }
                url.startsWith(DzpzLogin.OS_INFO_URL + "?") -> {
                    calls += "dzpz"
                    respond(if (accept) """{"resourceid":"17"}""" else """{"resourceid":"18"}""")
                }
                else -> error("unexpected request")
            }
        })
        val session = CampusSession(Account("fixture", "synthetic", fpVisitorId = "fixture"), MfaCoordinator(),
            client, validationClock = clock)
        val sites = listOf(LoginType.SS, LoginType.DZPZ)
        try {
            for (site in sites) {
                session.warmExistingSite(site)
                assertFalse(session.isSiteReady(site))
                session.loginSite(site, interactive = false)
            }
            // SS uses APP_INDEX for the initial login and postLogin role discovery.
            assertEquals(listOf("ss-login", "ss-login", "dzpz-login"), calls)
            calls.clear()
            clock += 5.minutes
            sites.forEach { session.warmExistingSite(it) }
            assertTrue(calls.isEmpty())
            client.exchange(CasRequest(CAS_LOGIN), followRedirects = false)
            session.warmExistingSite(LoginType.JWXT)
            sites.forEach {
                session.warmExistingSite(it)
                assertFalse(session.recentlyValidated(it))
                assertTrue(session.isSiteReady(it))
            }
            assertEquals(listOf("ticket", "ss", "dzpz"), calls)
            accept = true
            for (site in sites) {
                session.warmExistingSite(site)
                assertTrue(session.recentlyValidated(site))
                session.warmExistingSite(site)
            }
            assertEquals(listOf("ticket", "ss", "dzpz", "ss", "dzpz"), calls)
        } finally { session.close() }
        assertFailsWith<CancellationException> { session.warmExistingSite(LoginType.SS) }
    }

    @Test fun warmupCoversReadOnlySitesAndFailsClosedWithoutStartingLogin() = runBlocking<Unit> {
        val clock = TestTimeSource()
        val calls = mutableListOf<String>()
        var mode = "ok"
        val jwtPayload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"idToken":"synthetic-id"}""".encodeToByteArray())
        val jwt = "header.$jwtPayload.sig"
        val client = CasClient.create(engine = MockEngine { req ->
            val url = req.url.toString()
            when {
                url == PUBLIC_KEY_URL -> respond(publicKey)
                url == CAS_LOGIN -> {
                    calls += "ticket"
                    respond("fixture", headers = headersOf(HttpHeaders.SetCookie, "TGC=synthetic; Path=/cas; Secure; HttpOnly"))
                }
                url == JwappLogin.JWAPP_URL -> redirect("http://jwapp.xjtu.edu.cn/app/index?token=synthetic-jwapp")
                url == com.xjtu.toolbox.jwapp.JwappEndpoints.SCHOOL_TIME -> {
                    calls += "jwapp"
                    assertEquals(HttpMethod.Get, req.method)
                    assertEquals("synthetic-jwapp", req.headers[JwappLogin.TOKEN_HEADER])
                    when (mode) {
                        "ok" -> respond("""{"code":200,"data":{"xnxqdm":"2026-2027-1"}}""")
                        "html" -> respond("<html>login</html>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
                        else -> redirect(CAS_LOGIN)
                    }
                }
                url == AttendanceLogin.entryUrlFor(XJTULogin.AccountType.UNDERGRADUATE) ->
                    redirect("https://${AttendanceLogin.UNDERGRAD_HOST}/student-pc?loginRequestId=r1&ticket=t1")
                url == "https://${AttendanceLogin.UNDERGRAD_HOST}/student-pc?loginRequestId=r1&ticket=t1" -> respond("landing")
                url == "https://${AttendanceLogin.UNDERGRAD_HOST}${AttendanceLogin.EXCHANGE_PATH}" ->
                    respond("""{"code":0,"data":{"tokenValue":"synthetic-kq"}}""")
                url == "https://${AttendanceLogin.UNDERGRAD_HOST}/sa${AttendanceRead.PROFILE.path}" -> {
                    calls += "attendance"
                    assertEquals(HttpMethod.Get, req.method)
                    assertEquals("synthetic-kq", req.headers[AttendanceLogin.TOKEN_HEADER])
                    assertEquals(AttendanceLogin.SYSTEM_VALUE, req.headers[AttendanceLogin.SYSTEM_HEADER])
                    if (mode == "ok") respond("""{"code":0,"data":{}}""") else respond("""{"code":4001,"message":"expired"}""")
                }
                req.url == Url(YwtbLogin.YWTB_LOGIN_URL) ->
                    redirect("https://ywtb.xjtu.edu.cn/?path=https%3A%2F%2Fywtb.xjtu.edu.cn%2Fmain.html%23%2FIndex&ticket=$jwt")
                req.url.host == "ywtb.xjtu.edu.cn" && req.url.encodedPath == "/" && req.url.parameters["ticket"] == jwt ->
                    respond("landing")
                url == com.xjtu.toolbox.ywtb.YwtbProfile.URL -> {
                    calls += "ywtb"
                    assertEquals(HttpMethod.Get, req.method)
                    assertEquals("synthetic-id", req.headers[YwtbToken.HEADER])
                    if (mode == "ok") respond("""{"code":0,"data":{"attributes":{"userName":"fixture","userUid":"fixture"}}}""")
                    else respond("""{"code":-1001,"message":"未登录"}""")
                }
                url == CampusCardLogin.LOGIN_URL -> redirect("$CARD_ORIGIN/plat/?ticket=synthetic-card")
                url == "$CARD_ORIGIN/plat/?ticket=synthetic-card" -> respond("landing")
                url == CampusCardLogin.TOKEN_URL -> respond("""{"access_token":"synthetic-card-token"}""")
                url == CampusCardLogin.USER_URL -> {
                    calls += "card"
                    assertEquals(HttpMethod.Get, req.method)
                    assertEquals("bearer synthetic-card-token", req.headers["synjones-auth"])
                    when (mode) {
                        "ok" -> respond("""{"code":200,"data":{"cardAccount":"card-1","name":"fixture","sno":"fixture"}}""")
                        "mismatch" -> respond("""{"code":200,"data":{"cardAccount":"card-2","name":"fixture","sno":"fixture"}}""")
                        else -> respond("""{"code":401,"message":"Unauthorized"}""")
                    }
                }
                url == QmsProtocol.LOGIN_URL -> respond("landing")
                url == QmsProtocol.TASKS_API -> {
                    calls += "qms"
                    assertEquals(HttpMethod.Get, req.method)
                    if (mode == "ok") respond("""{"data":[]}""")
                    else respond("<html>expired</html>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
                }
                else -> error("unexpected request: $url")
            }
        })
        val session = CampusSession(
            Account("fixture", "synthetic", fpVisitorId = "fixture"), MfaCoordinator(),
            client, validationClock = clock,
        )
        val sites = listOf(LoginType.JWAPP, LoginType.ATTENDANCE, LoginType.YWTB, LoginType.CAMPUS_CARD, LoginType.QMS)
        try {
            // Unauthenticated sites never trigger login.
            sites.forEach { session.warmExistingSite(it) }
            assertTrue(calls.isEmpty())

            sites.forEach { session.loginSite(it, interactive = false) }
            calls.clear()
            mode = "fail"

            // Fresh sessions are skipped.
            sites.forEach { session.warmExistingSite(it) }
            assertTrue(calls.isEmpty())

            // Without a login ticket nothing is sent even after expiry.
            clock += 5.minutes
            sites.forEach { session.warmExistingSite(it) }
            assertTrue(calls.isEmpty())

            client.exchange(CasRequest(CAS_LOGIN), followRedirects = false)
            calls.clear()

            // Invalid/redirect/HTML/wrong-code responses keep recentlyValidated false.
            sites.forEach {
                session.warmExistingSite(it)
                assertFalse(session.recentlyValidated(it), it.name)
                assertTrue(session.isSiteReady(it), it.name)
            }
            assertEquals(listOf("jwapp", "attendance", "ywtb", "card", "qms"), calls)

            // Card account mismatch fails closed.
            calls.clear()
            mode = "mismatch"
            session.warmExistingSite(LoginType.CAMPUS_CARD)
            assertFalse(session.recentlyValidated(LoginType.CAMPUS_CARD))
            assertEquals(listOf("card"), calls)

            // Valid responses renew each site and skip duplicate probes within the 5-minute window.
            calls.clear()
            mode = "ok"
            sites.forEach {
                session.warmExistingSite(it)
                assertTrue(session.recentlyValidated(it), it.name)
                session.warmExistingSite(it)
            }
            assertEquals(listOf("jwapp", "attendance", "ywtb", "card", "qms"), calls)

            // Unmapped sites remain skipped.
            calls.clear()
            listOf(LoginType.JWXT, LoginType.LMS, LoginType.LIBRARY, LoginType.COUPON, LoginType.FITNESS, LoginType.ICLASSFACE)
                .forEach { session.warmExistingSite(it) }
            assertTrue(calls.isEmpty())
        } finally { session.close() }
    }


    @Test
    fun checkinsUseTheSelectedDateAndRetryOnlyConfirmedExpiry() = runBlocking {
        var logins = 0
        var queries = 0
        val day = LocalDate(2026, 6, 4)
        val row = "<tr><td>1</td><td>Fixture &amp; Test</td><td>S01</td>" +
            "<td>08:05</td><td><strong>Room</strong> 3</td><td>Card</td></tr>"
        withSession(handler = { request ->
            when (request.url) {
                Url(IclassfaceLogin.LOGIN_URL) -> {
                    logins++
                    redirect(IclassfaceLogin.FACE_DETECT_URL)
                }
                Url(IclassfaceLogin.FACE_DETECT_URL) -> respond("synthetic landing")
                Url(IclassfaceLogin.CHECKIN_URL) -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals(IclassfaceLogin.CHECKIN_URL, request.headers["Referer"])
                    assertEquals("date=2026-06-04", request.bodyText())
                    when (++queries) {
                        1 -> redirect(CAS_LOGIN)
                        2 -> respond("<table><thead>$row</thead><tbody>$row<tr><td>summary</td></tr></tbody></table>")
                        3 -> respond("<table><tbody></tbody></table>")
                        4 -> respond("<table>$row</table>")
                        5 -> redirect("https://example.invalid/other")
                        else -> error("Unexpected replay")
                    }
                }
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            val source = AppIclassfaceSource(object : IclassfaceSite({ session.checkinRecords(it, false) }) {})
            val expected = CheckinRecord("Fixture & Test", "S01", "08:05", "Room 3", "Card")
            assertEquals(listOf(expected), source.fetchRecords(day))
            assertTrue(source.fetchRecords(day).isEmpty())
            assertEquals(listOf(expected), source.fetchRecords(day))
            assertFailsWith<CampusHttpError> { source.fetchRecords(day) }
            assertEquals(2, logins)
            assertEquals(5, queries)
        }
    }

    @Test
    fun checkinsRejectOtherActionsBeforeLogin() = runBlocking {
        withSession(handler = { error("No request expected") }) { session ->
            val url = IclassfaceLogin.CHECKIN_URL
            val headers = mapOf("Referer" to url)
            val date = "date" to "2026-06-04"
            for (request in listOf(
                CasRequest(IclassfaceLogin.FACE_DETECT_URL, headers, listOf(date)),
                CasRequest(url, headers + ("Cookie" to "fixture"), listOf(date)),
                CasRequest(url, headers, listOf(date, date)),
                CasRequest(url, headers, listOf("other" to date.second)),
                CasRequest(url, headers, listOf("date" to "invalid")),
                CasRequest(url, headers),
            )) assertFailsWith<IllegalArgumentException> { session.checkinRecords(request, true) }
        }
    }

    @Test
    fun sharedTeachingRequestsKeepOriginalHeadersAndNeverReplayAnEmptyPost() = runBlocking {
        var queries = 0
        val referer = JWXT_QUERY + "/index.do"
        val headers = mapOf("Referer" to referer, "X-Requested-With" to "XMLHttpRequest", "Accept" to "application/json")
        withSession(handler = { request ->
            when (request.url) {
                Url(JWXT_URL) -> respond("synthetic site")
                Url(JWXT_QUERY) -> {
                    ++queries
                    assertEquals(HttpMethod.Post, request.method)
                    headers.forEach { (key, value) -> assertEquals(value, request.headers[key]) }
                    if (queries == 1) {
                        assertEquals("course=abc+%2B+def", request.bodyText())
                        respond("ok")
                    } else {
                        assertEquals("", request.bodyText())
                        respond("", HttpStatusCode.Unauthorized)
                    }
                }
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            for (request in listOf(
                CasRequest(CAS_LOGIN),
                CasRequest(JWXT_QUERY, mapOf("Cookie" to "fixture")),
                CasRequest(JWXT_QUERY, mapOf("Referer" to CAS_LOGIN)),
            )) {
                assertFailsWith<IllegalArgumentException> { session.requestJwxt(request, false) }
            }
            assertEquals("ok", session.requestJwxt(CasRequest(JWXT_QUERY, headers, listOf("course" to "abc + def")), false))
            assertFailsWith<AuthExpiredException> {
                session.requestJwxt(CasRequest(JWXT_QUERY, headers, emptyList()), false)
            }
            assertEquals(2, queries)
        }
    }

    @Test
    fun getReauthenticatesAfterACasRedirect() = runBlocking {
        var signIns = 0
        var requests = 0
        withSession(handler = { request ->
            when (request.url) {
                Url(JWXT_URL) -> {
                    signIns++
                    respond("synthetic site")
                }
                Url(JWXT_QUERY) -> {
                    assertEquals(HttpMethod.Get, request.method)
                    if (++requests == 1) redirect(CAS_LOGIN) else respond("renewed")
                }
                Url(CAS_LOGIN) -> respond("synthetic CAS response without a form")
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            assertEquals("renewed", session.requestJwxt(CasRequest(JWXT_QUERY), false))
            assertEquals(2, signIns)
            assertEquals(2, requests)
        }
    }

    @Test
    fun aSecondExpiredResponseEvictsTheSiteWithoutAnotherReplay() = runBlocking {
        var signIns = 0
        var requests = 0
        withSession(handler = { request ->
            when (request.url) {
                Url(JWXT_URL) -> {
                    signIns++
                    respond("synthetic site")
                }
                Url(JWXT_QUERY) -> {
                    if (++requests <= 2) respond(CAS_FORM) else respond("renewed")
                }
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            assertFailsWith<AuthExpiredException> { session.requestJwxt(CasRequest(JWXT_QUERY), false) }
            assertFalse(LoginType.JWXT in session.readySites.value)
            assertEquals(2, requests)
            assertEquals(2, signIns)
            assertEquals("renewed", session.requestJwxt(CasRequest(JWXT_QUERY), false))
            assertEquals(3, signIns)
            assertEquals(setOf(LoginType.JWXT), session.readySites.value)
            session.close()
            assertTrue(session.readySites.value.isEmpty())
        }
    }

    @Test
    fun expiredFormPostIsNeverReplayedAndPreservesSpacesAndLiteralPluses() = runBlocking {
        var signIns = 0
        var posts = 0
        withSession(handler = { request ->
            when (request.url) {
                Url(JWXT_URL) -> {
                    signIns++
                    respond("synthetic site")
                }
                Url(JWXT_QUERY) -> if (request.method == HttpMethod.Post) {
                    posts++
                    val fields = request.bodyText().split('&').map { field ->
                        URLDecoder.decode(field.substringBefore('='), Charsets.UTF_8) to
                            URLDecoder.decode(field.substringAfter('='), Charsets.UTF_8)
                    }
                    assertEquals(listOf("name" to " a b ", "name" to "a+b", "empty" to ""), fields)
                    respond("", HttpStatusCode.Unauthorized)
                } else respond("renewed")
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            assertFailsWith<AuthExpiredException> {
                session.requestJwxt(
                    CasRequest(JWXT_QUERY, form = listOf("name" to " a b ", "name" to "a+b", "empty" to "")),
                    false,
                )
            }
            assertEquals(1, posts)
            assertEquals(1, signIns)
            assertEquals("renewed", session.requestJwxt(CasRequest(JWXT_QUERY), false))
            assertEquals(2, signIns)
        }
    }

    @Test
    fun unrelatedRedirectAndForbiddenDoNotReauthenticate() = runBlocking {
        var signIns = 0
        var requests = 0
        val unrelated = "https://fixture.xjtu.edu.cn/other"
        withSession(handler = { request ->
            when (request.url) {
                Url(JWXT_URL) -> {
                    signIns++
                    respond("synthetic site")
                }
                Url(JWXT_QUERY) -> if (++requests == 1) redirect(unrelated)
                    else respond("synthetic denial", HttpStatusCode.Forbidden)
                Url(unrelated) -> respond("", HttpStatusCode.Unauthorized)
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            assertEquals("校园请求跳转到非预期站点",
                assertFailsWith<IOException> { session.requestJwxt(CasRequest(JWXT_QUERY), false) }.message)
            assertEquals("服务返回 HTTP 403",
                assertFailsWith<IOException> { session.requestJwxt(CasRequest(JWXT_QUERY), false) }.message)
            assertEquals(1, signIns)
            assertEquals(2, requests)
        }
    }

    @Test
    fun balanceUsesLoginProfileAndRefreshesItAfterExpiry() = runBlocking {
        var profiles = 0
        var requests = 0
        withSession(handler = { request ->
            when (request.url.encodedPath) {
                "/berserker-base/redirect" -> redirect(CARD_ORIGIN + "/plat/?ticket=synthetic")
                "/plat/" -> respond("synthetic card landing")
                "/berserker-auth/oauth/token" -> respond("""{"access_token":"synthetic"}""")
                "/berserker-base/user" -> respond(
                    """{"code":200,"data":{"cardAccount":"card-${++profiles}","name":"fixture","sno":"fixture"}}""",
                )
                "/berserker-app/ykt/tsm/queryCard" -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("bearer synthetic", request.headers["Synjones-Auth"])
                    if (++requests == 2) respond("""{"code":401}""")
                    else respond("""{"code":200,"data":{"card":[{"elec_accamt":123,"unsettle_amount":0}]}}""")
                }
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            val api = com.xjtu.toolbox.card.CampusCardApiCore(session::readCard)
            assertEquals("card-1", api.getCardInfo().account)
            assertEquals("card-2", api.getCardInfo().account)
            assertEquals(1.23, api.getCardInfo().balance)
            assertEquals(2, profiles)
            assertEquals(4, requests)
        }
    }

    @Test
    fun campusCardRebuildsBearerHeaderOnlyForConfirmedJsonExpiry() = runBlocking {
        var tokens = 0
        var requests = 0
        val businessError = """{"code":4010,"data":{"code":401,"message":"Unauthorized"}}"""
        withSession(handler = { request ->
            when (request.url.encodedPath) {
                "/berserker-base/redirect" -> redirect(CARD_ORIGIN + "/plat/?ticket=synthetic")
                "/plat/" -> respond("synthetic card landing")
                "/berserker-auth/oauth/token" -> respond("""{"access_token":"synthetic-${++tokens}"}""")
                "/berserker-base/user" -> respond(
                    """{"code":200,"data":{"cardAccount":"fixture","name":"fixture","sno":"fixture"}}""",
                )
                "/fixture/card" -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("bearer synthetic-$tokens", request.headers["Synjones-Auth"])
                    when (++requests) {
                        1 -> respond(businessError)
                        2 -> respond("""{"code":"401"}""")
                        4 -> respond("""{"message":"synthetic token 已过期"}""")
                        else -> respond("""{"code":200}""")
                    }
                }
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            assertEquals(businessError, session.readCard(CARD_ORIGIN + "/fixture/card", false).body)
            assertEquals(1, tokens)
            assertEquals("""{"code":200}""", session.readCard(CARD_ORIGIN + "/fixture/card", false).body)
            assertEquals(2, tokens)
            assertEquals("""{"code":200}""", session.readCard(CARD_ORIGIN + "/fixture/card", false).body)
            assertEquals(3, tokens)
            assertEquals(5, requests)
        }
    }

    @Test
    fun libraryRenewsTheGatewayAfterSameHostLoginLanding() = runBlocking {
        var seatLogins = 0
        var gatewayLogins = 0
        var requests = 0
        val library = CampusSession.LIBRARY_GATEWAY
        val page = LibraryRequests.page(LibraryRequests.MY, interactive = false)
        val query = library + LibraryRequests.MY
        withSession(handler = { request ->
            when (request.url) {
                Url("$library/seat/") -> {
                    seatLogins++
                    respond("synthetic seat page")
                }
                Url(query) -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("$library/seat/", request.headers[HttpHeaders.Referrer])
                    if (++requests == 1) redirect("/login/") else respond("renewed")
                }
                Url("$WEBVPN_ORIGIN/login/") -> respond("synthetic gateway before login")
                Url("$WEBVPN_ORIGIN/login?cas_login=true") -> {
                    gatewayLogins++
                    redirect("$library/seat/previous")
                }
                Url("$library/seat/previous") -> respond("synthetic seat denial", HttpStatusCode.Forbidden)
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            assertEquals("renewed", session.libraryRequest(page).text)
            assertEquals(1, gatewayLogins)
            assertEquals(2, seatLogins)
            assertEquals(2, requests)
        }
    }

    @Test
    fun lmsReadReceiptsNeverReplayOnExpiryOrRedirect() = runBlocking {
        var signIns = 0
        var writes = 0
        withSession(handler = { request ->
            when {
                request.url.toString().substringBefore('?') == LmsLogin.AUTH_URL -> {
                    signIns++
                    val state = assertNotNull(request.url.parameters["state"])
                    redirect(LmsLogin.REDIRECT_URI + "?code=synthetic&state=$state")
                }
                request.url.encodedPath == "/auth/callback" -> respond("synthetic LMS callback")
                request.url == Url(LmsLogin.TOKEN_URL) -> respond("""{"access_token":"synthetic"}""")
                request.url.encodedPath == "/next/api/login" ->
                    respond("", headers = headersOf(LmsLogin.SESSION_HEADER, "synthetic-session"))
                request.url.encodedPath == "/api/org-bulletin/bulletins/9/read" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("", request.bodyText())
                    when (++writes) {
                        1 -> respond("", HttpStatusCode.Created)
                        2 -> redirect("https://example.invalid/")
                        else -> respond("", HttpStatusCode.Unauthorized)
                    }
                }
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            val messages = com.xjtu.toolbox.lms.LmsMessageApi(
                read = { error("unexpected read") }, user = { 123 }, organization = { null },
                post = session::markLmsRead,
            )
            val bulletin = com.xjtu.toolbox.lms.LmsBulletin(id = 9)
            assertTrue(messages.markBulletinRead(bulletin))
            assertFailsWith<IOException> { messages.markBulletinRead(bulletin) }
            assertFailsWith<AuthExpiredException> { messages.markBulletinRead(bulletin) }
            assertEquals(3, writes)
            assertEquals(1, signIns)
        }
    }

    @Test
    fun lmsBrowserWarmupUsesLmsPkceAndDoesNotExposeLmsCookieToIdentityOrigin() = runBlocking {
        var authorizeCalls = 0
        var probeCookie = ""
        withSession(handler = { request ->
            when {
                request.url.toString().substringBefore('?') == LmsLogin.AUTH_URL -> {
                    authorizeCalls++
                    val state = assertNotNull(request.url.parameters["state"])
                    if (authorizeCalls == 1) {
                        redirect("${LmsLogin.REDIRECT_URI}?code=synthetic&state=$state")
                    } else {
                        assertEquals("lms-web", request.url.parameters["client_id"])
                        assertEquals("S256", request.url.parameters["code_challenge_method"])
                        probeCookie = request.headers[HttpHeaders.Cookie].orEmpty()
                        redirect("${LmsLogin.BASE_URL}/")
                    }
                }
                request.url.encodedPath == "/auth/callback" -> respond("synthetic LMS callback")
                request.url == Url(LmsLogin.TOKEN_URL) -> respond("""{"access_token":"synthetic"}""")
                request.url.encodedPath == "/next/api/login" ->
                    respond("", headers = headersOf(LmsLogin.SESSION_HEADER, "synthetic-session"))
                request.url == Url("${LmsLogin.BASE_URL}/") -> respond("synthetic LMS landing")
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            session.loginSite(LoginType.LMS, interactive = false)
            session.prepareLmsBrowserSso()
            assertEquals(2, authorizeCalls)
            assertTrue(session.isSiteReady(LoginType.LMS))
            assertFalse(probeCookie.contains("session=synthetic-session"))
        }
    }

    @Test
    fun lmsBrowserWarmupKeepsExistingSessionWhenProbeHasNetworkFailure() = runBlocking {
        var authorizeCalls = 0
        var apiReads = 0
        withSession(handler = { request ->
            when {
                request.url.toString().substringBefore('?') == LmsLogin.AUTH_URL -> {
                    authorizeCalls++
                    if (authorizeCalls == 2) throw IOException("synthetic probe outage")
                    val state = assertNotNull(request.url.parameters["state"])
                    redirect("${LmsLogin.REDIRECT_URI}?code=synthetic&state=$state")
                }
                request.url.encodedPath == "/auth/callback" -> respond("synthetic LMS callback")
                request.url == Url(LmsLogin.TOKEN_URL) -> respond("""{"access_token":"synthetic"}""")
                request.url.encodedPath == "/next/api/login" ->
                    respond("", headers = headersOf(LmsLogin.SESSION_HEADER, "synthetic-session"))
                request.url == Url(LmsLogin.BASE_URL + "/api/fixture") -> {
                    apiReads++
                    assertTrue(request.headers[HttpHeaders.Cookie].orEmpty().contains("session=synthetic-session"))
                    respond("synthetic API result")
                }
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            session.loginSite(LoginType.LMS, interactive = false)
            session.prepareLmsBrowserSso()
            assertTrue(session.isSiteReady(LoginType.LMS))
            assertEquals("synthetic API result", session.requestLms(LmsLogin.BASE_URL + "/api/fixture", null, false))
            assertEquals(2, authorizeCalls)
            assertEquals(1, apiReads)
        }
    }

    @Test
    fun lmsBrowserWarmupCancelsWhenItsAccountSessionCloses() = runBlocking {
        var authorizeCalls = 0
        val probeStarted = CompletableDeferred<Unit>()
        val holdProbe = CompletableDeferred<Unit>()
        val client = CasClient.create(engine = MockEngine { request ->
            if (request.url == Url(PUBLIC_KEY_URL)) return@MockEngine respond(publicKey)
            when {
                request.url.toString().substringBefore('?') == LmsLogin.AUTH_URL -> {
                    authorizeCalls++
                    val state = assertNotNull(request.url.parameters["state"])
                    if (authorizeCalls == 1) redirect("${LmsLogin.REDIRECT_URI}?code=synthetic&state=$state")
                    else {
                        probeStarted.complete(Unit)
                        holdProbe.await()
                        redirect("${LmsLogin.BASE_URL}/")
                    }
                }
                request.url.encodedPath == "/auth/callback" -> respond("synthetic LMS callback")
                request.url == Url(LmsLogin.TOKEN_URL) -> respond("""{"access_token":"synthetic"}""")
                request.url.encodedPath == "/next/api/login" ->
                    respond("", headers = headersOf(LmsLogin.SESSION_HEADER, "synthetic-session"))
                request.url == Url("${LmsLogin.BASE_URL}/") -> respond("synthetic LMS landing")
                else -> error("Unexpected fixture request")
            }
        })
        val session = CampusSession(
            Account("fixture", "synthetic", fpVisitorId = "fixture"), MfaCoordinator(), client,
        )
        try {
            session.loginSite(LoginType.LMS, interactive = false)
            val warmup = async { session.prepareLmsBrowserSso() }
            withTimeout(5_000) { probeStarted.await() }
            session.close()
            assertFailsWith<CancellationException> { withTimeout(5_000) { warmup.await() } }
            Unit
        } finally {
            holdProbe.complete(Unit)
            session.close()
        }
    }

    @Test
    fun siteReadersRejectOtherCampusUrlsBeforeLogin() = runBlocking {
        withSession(handler = { error("foreign site must be rejected before login") }) { session ->
            assertFailsWith<IllegalArgumentException> { session.requestLms(JWXT_QUERY, "", false) }
            assertFailsWith<IllegalArgumentException> { session.requestLms("$CARD_ORIGIN/fixture/card", null, false) }
            assertFailsWith<IllegalArgumentException> { session.readCard(JWXT_QUERY, false) }
            assertFailsWith<IllegalArgumentException> { session.requestJwxt(CasRequest(LmsLogin.COURSES_URL), false) }
        }
    }

    @Test
    fun emptyLmsPostUsesZeroBytesWithJsonMimeAndBusinessForbiddenKeepsTheSite() = runBlocking {
        var signIns = 0
        var posts = 0
        val query = LmsLogin.BASE_URL + "/api/fixture"
        withSession(handler = { request ->
            when {
                request.url.toString().substringBefore('?') == LmsLogin.AUTH_URL -> {
                    signIns++
                    val state = assertNotNull(request.url.parameters["state"])
                    redirect(LmsLogin.REDIRECT_URI + "?code=synthetic&state=$state")
                }
                request.url.encodedPath == "/auth/callback" -> respond("synthetic LMS callback")
                request.url == Url(LmsLogin.TOKEN_URL) -> respond("""{"access_token":"synthetic"}""")
                request.url.encodedPath == "/next/api/login" ->
                    respond("", headers = headersOf(LmsLogin.SESSION_HEADER, "synthetic-session"))
                request.url == Url(query) && request.method == HttpMethod.Post -> {
                    posts++
                    LmsLogin.API_HEADERS.forEach { (key, value) -> assertEquals(value, request.headers[key]) }
                    assertEquals(ContentType.Application.Json, request.body.contentType?.withoutParameters())
                    assertContentEquals(byteArrayOf(), assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes())
                    respond("没有权限", HttpStatusCode.Forbidden)
                }
                request.url == Url(query) -> {
                    assertEquals(HttpMethod.Get, request.method)
                    respond("synthetic data")
                }
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            assertEquals("服务返回 HTTP 403",
                assertFailsWith<IOException> { session.requestLms(query, "", false) }.message)
            assertEquals("synthetic data", session.requestLms(query, null, false))
            assertEquals(1, posts)
            assertEquals(1, signIns)
        }
    }

    @Test
    fun lmsAttachmentKeepsTheSchoolCookieInTheSessionAndFollowsTheOriginalSignedHop() = runBlocking {
        val lms = LmsLogin.BASE_URL
        val namedCookie = "synthetic_lms=fixture"
        val blob = "$lms/api/uploads/15/blob?old=private"
        val media = "https://media.xjtu.edu.cn/fixture.pdf?signature=sample"
        val payload = "%PDF-fixture".encodeToByteArray()
        var mediaReads = 0
        val anonymous = HttpClient(MockEngine { request ->
            mediaReads++
            assertEquals(Url(media), request.url)
            assertEquals(HttpMethod.Get, request.method)
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers[HttpHeaders.Authorization])
            respond(payload, headers = headersOf(HttpHeaders.ContentType, "application/pdf"))
        }) { followRedirects = false }
        try {
            withSession(handler = { request ->
                when {
                    request.url.toString().substringBefore('?') == LmsLogin.AUTH_URL -> {
                        val state = assertNotNull(request.url.parameters["state"])
                        redirect(LmsLogin.REDIRECT_URI + "?code=synthetic&state=$state")
                    }
                    request.url.encodedPath == "/auth/callback" -> respond("synthetic LMS callback")
                    request.url == Url(LmsLogin.TOKEN_URL) -> respond("""{"access_token":"synthetic"}""")
                    request.url.encodedPath == "/next/api/login" -> respond("", headers = headersOf(
                        LmsLogin.SESSION_HEADER to listOf("synthetic-session"),
                        HttpHeaders.SetCookie to listOf("$namedCookie; Domain=xjtu.edu.cn; Path=/; Secure"),
                    ))
                    request.url == Url(blob) -> {
                        assertEquals(HttpMethod.Get, request.method)
                        assertTrue(request.headers[HttpHeaders.Cookie].orEmpty().contains(namedCookie))
                        redirect(media)
                    }
                    request.url.encodedPath == "/api/uploads/16/blob" -> respond("", HttpStatusCode.Forbidden)
                    else -> error("Unexpected synthetic request")
                }
            }) { session ->
                val attachment = session.lmsAttachment(blob, "document.pdf", "application/pdf", anonymous)
                assertContentEquals(payload, attachment.bytes)
                assertEquals(1, mediaReads)
                assertEquals(403, assertFailsWith<CampusHttpError> {
                    session.lmsAttachment("/api/uploads/16/blob", "document.pdf", "application/pdf", anonymous)
                }.status)
                assertEquals(1, mediaReads)
            }
        } finally {
            anonymous.close()
        }
    }

    @Test
    fun closeCancelsMfaInputAndTheOperationWaitingForItsLock() = runBlocking {
        val mfa = MfaCoordinator()
        val detach = mfa.attachMfaHost()
        try {
            withSession(mfa, handler = { request ->
                when (request.url) {
                    Url(JWXT_URL) -> redirect(CAS_LOGIN)
                    Url(CAS_LOGIN) -> respond(SAFETY_FORM)
                    else -> error("Unexpected fixture request")
                }
            }) { session ->
                withContext(Dispatchers.IO) {
                    withTimeout(5_000) {
                        val verifying = async { session.verify(includeYwtb = false) }
                        mfa.awaitingMfaInput.first { it }
                        // The same dispatcher lets this operation enter the mutex before async returns.
                        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
                            session.requestJwxt(CasRequest(JWXT_QUERY), false)
                        }
                        assertFalse(waiting.isCompleted)
                        session.close()
                        assertFailsWith<CancellationException> { verifying.await() }
                        assertFailsWith<CancellationException> { waiting.await() }
                        assertNull(mfa.activeMfaRequest.value)
                        assertFalse(mfa.awaitingMfaInput.value)
                        assertFailsWith<CancellationException> { session.requestJwxt(CasRequest(JWXT_QUERY), false) }
                    }
                }
            }
        } finally {
            detach()
        }
    }

    @Test
    fun closeCancelsAnInFlightBusinessRequest() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        withSession(handler = { request ->
            when (request.url) {
                Url(JWXT_URL) -> respond("synthetic site")
                Url(JWXT_QUERY) -> try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    stopped.complete(Unit)
                }
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            withTimeout(5_000) {
                val request = async { session.requestJwxt(CasRequest(JWXT_QUERY), false) }
                started.await()
                session.close()
                assertFailsWith<CancellationException> { request.await() }
                stopped.await()
            }
        }
    }

    @Test
    fun callerCancellationKeepsItsCauseAndDoesNotCloseTheSession() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        var requests = 0
        withSession(handler = { request ->
            when (request.url) {
                Url(JWXT_URL) -> respond("synthetic site")
                Url(JWXT_QUERY) -> if (++requests == 1) {
                    try {
                        started.complete(Unit)
                        awaitCancellation()
                    } finally {
                        stopped.complete(Unit)
                    }
                } else respond("still available")
                else -> error("Unexpected fixture request")
            }
        }) { session ->
            withTimeout(5_000) {
                val request = async { session.requestJwxt(CasRequest(JWXT_QUERY), false) }
                started.await()
                request.cancel(CancellationException("synthetic caller cancellation"))
                assertEquals("synthetic caller cancellation",
                    assertFailsWith<CancellationException> { request.await() }.message)
                stopped.await()
                assertEquals("still available", session.requestJwxt(CasRequest(JWXT_QUERY), false))
            }
        }
    }

    @Test
    fun currentScoreTermUsesOnlyTheAuthenticatedReadEndpoint() = runBlocking {
        val url = "https://jwapp.xjtu.edu.cn/api/biz/v410/common/school/time"
        withSession(handler = { request ->
            when (request.url.host) {
                "org.xjtu.edu.cn" -> redirect("http://jwapp.xjtu.edu.cn/app/index?token=fixture")
                else -> {
                    assertEquals(url, request.url.toString())
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("fixture", request.headers[HttpHeaders.Authorization])
                    respond("""{"code":200,"data":{"xnxqdm":"2026-2027-1"}}""")
                }
            }
        }) { session ->
            assertFailsWith<IllegalArgumentException> { session.readScores(url, "{}", false) }
            assertFailsWith<IllegalArgumentException> { session.readScores(url + "/other", null, false) }
            assertContains(session.readScores(url, null, false), "2026-2027-1")
        }
    }

    @Test
    fun mobileScoreCallbackIsConsumedLocallyAndOnlyRealExpiryRetries() = runBlocking {
        var logins = 0
        var queries = 0
        val url = "https://jwapp.xjtu.edu.cn/api/biz/v410/score/scoreDetail"
        withSession(handler = { request ->
            when (request.url.host) {
                "org.xjtu.edu.cn" -> redirect("http://jwapp.xjtu.edu.cn/app/index?token=test-${++logins}")
                "jwapp.xjtu.edu.cn" -> {
                    check(request.url.toString() == url && request.method == HttpMethod.Post)
                    check(request.headers[HttpHeaders.Authorization] == "test-$logins")
                    assertEquals("{}", request.bodyText())
                    when (++queries) {
                        1 -> respond("""{"code":401,"msg":"无细则"}""")
                        2 -> respond("""{"code":401,"msg":"Authentication error"}""")
                        else -> respond("""{"code":200}""")
                    }
                }
                else -> error("Unexpected request")
            }
        }) { session ->
            assertFailsWith<IllegalArgumentException> { session.readScores(JWXT_QUERY, "{}", false) }
            assertContains(session.readScores(url, "{}", false), "无细则")
            assertEquals(1, logins)
            assertContains(session.readScores(url, "{}", false), "200")
            assertEquals(2, logins)
            assertEquals(3, queries)
        }
    }

    @Test
    fun schoolInboxOnlyReadsFixedEndpointsAndRenewsWithoutFollowingRedirects() = runBlocking {
        var logins = 0
        val reads = mutableListOf<String>()
        val endpoints = SchoolInboxEndpoint.entries.map { it.url }
        withSession(handler = { req ->
            when {
                req.url.host == "login.xjtu.edu.cn" -> {
                    val token = """{"idToken":"synthetic-${++logins}"}"""
                    val data = Base64.getUrlEncoder().withoutPadding().encodeToString(token.toByteArray())
                    redirect("https://ywtb.xjtu.edu.cn/?ticket=fixture.$data")
                }
                req.url.toString() in endpoints -> {
                    reads += req.url.toString()
                    assertEquals(HttpMethod.Get, req.method)
                    check(req.headers["x-id-token"] == "synthetic-$logins")
                    assertNull(req.headers["x-user-name"])
                    when (reads.size) {
                        1 -> respond("", HttpStatusCode.Unauthorized)
                        6 -> redirect("https://external.invalid/")
                        else -> respond("""{"code":0,"message":"未登录"}""", HttpStatusCode.Accepted)
                    }
                }
                else -> {
                    check(req.url.host != "external.invalid" && req.headers["x-id-token"] == null)
                    respond("fixture")
                }
            }
        }) { session ->
            for (endpoint in SchoolInboxEndpoint.entries) {
                val result = session.readSchoolInbox(endpoint, interactive = false)
                assertEquals(202, result.status)
                assertEquals("""{"code":0,"message":"未登录"}""", result.body)
            }
            assertEquals(listOf(endpoints.first()) + endpoints, reads)
            assertFailsWith<CampusHttpError> {
                session.readSchoolInbox(SchoolInboxEndpoint.BUS, interactive = false)
            }
            assertEquals(2, logins)
            assertEquals(6, reads.size)
        }
    }

    @Test
    fun portalOnlyRenewsOnTopLevelFailureOrCasLanding() = runBlocking {
        val valid = """{"code":0,"message":"登录过期","data":[{"code":401,"description":"未登录"}]}"""
        assertEquals(false, YwtbToken.expired(valid))
        assertEquals(true, YwtbToken.expired("""{"code":"-1001"}"""))
        assertEquals(true, YwtbToken.expired("""{"code":1,"message":"未登录"}"""))
        for (status in listOf(302, 401)) {
            var attempts = 0
            var logins = 0
            withSession(handler = { req ->
                when {
                    req.url.host == "login.xjtu.edu.cn" -> {
                        logins++
                        val token = """{"idToken":"synthetic-$logins"}"""
                        val data = Base64.getUrlEncoder().withoutPadding().encodeToString(token.toByteArray())
                        redirect("https://ywtb.xjtu.edu.cn/?ticket=fixture.$data")
                    }
                    req.url.encodedPath == "/portal-api/v1/service/list" -> {
                        check(req.headers["x-id-token"] == "synthetic-$logins")
                        if (++attempts > 1) respond(valid)
                        else if (status == 302) redirect(CAS_LOGIN)
                        else respond("", HttpStatusCode.Unauthorized)
                    }
                    else -> respond("fixture")
                }
            }) { session ->
                assertEquals(valid, session.officialServices())
                assertEquals(2, attempts)
                assertEquals(2, logins)
            }
        }
    }

    @Test
    fun portalRetriesOnceWithBothIdentityHeadersFromTheSameToken() = runBlocking {
        var logins = 0
        var reads = 0
        fun encoded(text: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray())
        fun token() = "a." + encoded("""{"sub":"test-$logins"}""") + ".b"
        withSession(handler = { req ->
            when {
                req.url.host == "login.xjtu.edu.cn" -> {
                    logins++
                    val data = encoded("""{"idToken":"${token()}"}""")
                    redirect("https://ywtb.xjtu.edu.cn/?ticket=fixture.$data")
                }
                req.url.encodedPath == "/portal-api/v1/service/list" -> {
                    check(req.headers["x-id-token"] == token() && req.headers["x-user-name"] == "test-$logins")
                    assertEquals("h5", req.headers["x-terminal-info"])
                    assertEquals("{}", req.bodyText())
                    reads++
                    respond("""{"code":-1001}""")
                }
                else -> respond("fixture")
            }
        }) { session ->
            assertFailsWith<AuthExpiredException> { session.officialServices() }
            assertEquals(2, logins)
            assertEquals(2, reads)
            assertNull(YwtbToken.subject("invalid"))
            assertNull(YwtbToken.subject("a." + encoded("""{"sub":"bad\nheader"}""")))
        }
    }

    @Test
    fun scoreRedirectCannotForwardAuthorizationEvenOnTheSameOrigin() = runBlocking {
        val url = "https://jwapp.xjtu.edu.cn/api/biz/v410/score/termScore"
        withSession(handler = { req ->
            when {
                req.url.host == "org.xjtu.edu.cn" -> redirect("https://jwapp.xjtu.edu.cn/app/index?token=test")
                req.url.toString() == url -> redirect("/unrelated")
                else -> error("Unexpected redirect")
            }
        }) { session ->
            assertFailsWith<IOException> { session.readScores(url, "{}", false) }
            Unit
        }
    }

    @Test fun publicProfileStoresDoNotCollideOnPunctuationOrSurviveRemoval() {
        val one = StudentInfoCache.publicStore("fixture-a")
        val other = StudentInfoCache.publicStore("fixture_a")
        try {
            one.putString("fixture", "first")
            other.putString("fixture", "second")
            assertEquals("first", StudentInfoCache.publicStore("fixture-a").getString("fixture"))
            one.clear()
            assertNull(StudentInfoCache.publicStore("fixture-a").getString("fixture"))
            assertEquals("second", other.getString("fixture"))
            assertFailsWith<IllegalArgumentException> { StudentInfoCache.publicStore("") }
        } finally {
            one.clear()
            other.clear()
        }
    }

    @Test fun profileOnlyCachesPublicBaseFieldsAndRejectsUnknownCaptions() {
        var stored: String? = null
        val cache = object : ScheduleCacheStore {
            override fun readJson(key: String, ttlMs: Long) = stored
            override fun readJsonStale(key: String) = stored
            override fun writeJson(key: String, json: String) { stored = json }
            override fun dropJson(key: String) { stored = null }
            override fun ageMsOfJson(key: String) = null
        }
        val base = listOf(
            SsProfileApi.Field("school", "学院", "public_fixture"),
            SsProfileApi.Field("mobile", "手机号", "personal_fixture"),
            SsProfileApi.Field("unknown", "新字段", "unknown_fixture"),
        )
        val doc = assertNotNull(studentInfoDoc(mapOf(
            SsProfileApi.Part.BASE to listOf(base),
            SsProfileApi.Part.FAMILY to listOf(listOf(SsProfileApi.Field("name", "姓名", "family_fixture"))),
        )))
        assertEquals(listOf(StudentFieldLevel.PUBLIC, StudentFieldLevel.PERSONAL, StudentFieldLevel.SENSITIVE),
            doc.parts.first().rows.single().map { it.level })
        assertEquals(StudentFieldLevel.SENSITIVE, doc.parts.last().rows.single().single().level)
        StudentInfoCache.savePublic(cache, doc)
        assertTrue("public_fixture" in stored.orEmpty())
        for (prefix in listOf("family", "personal", "unknown")) assertFalse("${prefix}_fixture" in stored.orEmpty())
        assertEquals("学院", StudentInfoCache.cachedPublic(cache)?.parts?.single()?.rows?.single()?.single()?.caption)
        stored = """[{"caption":"家庭住址","code":"address","value":"private_fixture"}]"""
        assertNull(StudentInfoCache.cachedPublic(cache))
    }

    @Test fun automaticHelloProfileStopsAtMfaWithoutPromptOrFurtherRequests() = runBlocking {
        val mfa = MfaCoordinator()
        val detach = mfa.attachMfaHost()
        val hosts = mutableListOf<String>()
        try {
            withSession(mfa, handler = { request ->
                hosts += request.url.host
                when {
                    request.url.host == "org.xjtu.edu.cn" -> redirect(CAS_LOGIN)
                    request.url == Url(CAS_LOGIN) -> respond(SAFETY_FORM)
                    else -> error("Unexpected silent profile request")
                }
            }) { session ->
                withTimeout(5_000) {
                    assertFailsWith<MfaRequiredException> { session.helloProfile(interactive = false) }
                }
                assertEquals(listOf("org.xjtu.edu.cn", "login.xjtu.edu.cn"), hosts)
                assertNull(mfa.activeMfaRequest.value)
                assertFalse(mfa.awaitingMfaInput.value)
            }
        } finally {
            detach()
        }
    }

    @Test fun helloReadsOncePerSessionAndNeverFollowsProfileRedirect() = runBlocking {
        var actual = 0
        withSession(handler = { request ->
            when {
                request.url.host == "org.xjtu.edu.cn" -> redirect("https://hello.xjtu.edu.cn/yingxin-pc/?token=fixture")
                request.url.encodedPath == "/yingxin-pc/" -> respond("landing")
                request.url.encodedPath == "/yingxin/user/afterLogin" -> {
                    assertEquals(URLProtocol.HTTPS, request.url.protocol)
                    assertTrue(request.headers["access-token"] == "fixture" && request.headers["access_token"] == "fixture")
                    ++actual
                    respond("""{"state":200,"data":{"studentBean":{"sno":"synthetic-account","professionName":"1234 示例专业","idNumber":"not_retained"}}}""")
                }
                else -> error("unexpected request")
            }
        }) { session ->
            assertNull(session.cachedHello.value)
            repeat(2) {
                val profile = session.helloProfile()
                assertSame(profile, session.cachedHello.value)
                assertTrue(profile.isFreshAt(profile.fetchedAt + 12 * 60 * 60 * 1000L - 1))
                assertFalse(profile.isFreshAt(profile.fetchedAt + 12 * 60 * 60 * 1000L))
                assertFalse(profile.isFreshAt(profile.fetchedAt - 1))
                assertEquals("示例专业", profile.professionName)
                assertFalse(profile.toString().contains("not_retained"))
            }
            assertEquals(1, actual)
            session.close()
            assertNull(session.cachedHello.value)
        }
        withSession(handler = { request ->
            when {
                request.url.host == "org.xjtu.edu.cn" -> redirect("https://hello.xjtu.edu.cn/yingxin-pc/?token=fixture")
                request.url.encodedPath == "/yingxin-pc/" -> respond("landing")
                request.url.encodedPath == "/yingxin/user/afterLogin" -> redirect("/unrelated")
                else -> error("credential sent to another endpoint")
            }
        }) { session -> assertFailsWith<AuthExpiredException> { session.helloProfile() } }
    }

    @Test fun schoolPortraitReadsOnlyTheAuthenticatedSameOriginUrlAndDoesNotFollowRedirects() = runBlocking {
        val portrait = "https://hello.xjtu.edu.cn/portrait/fixture"
        val bytes = byteArrayOf(1, 2, 3)
        for (url in listOf(portrait, "http://hello.xjtu.edu.cn/portrait/fixture", "https://external.invalid/photo")) {
            var actual = 0
            withSession(handler = { request ->
                when {
                    request.url.host == "org.xjtu.edu.cn" -> redirect("https://hello.xjtu.edu.cn/yingxin-pc/?token=fixture")
                    request.url.encodedPath == "/yingxin-pc/" -> respond("landing")
                    request.url.encodedPath == "/yingxin/user/afterLogin" ->
                        respond("""{"state":200,"data":{"studentPictureUrl":"$url","studentBean":{"sno":"synthetic-account"}}}""")
                    request.url.toString() == portrait -> {
                        assertEquals(HttpMethod.Get, request.method)
                        assertNull(request.headers["access-token"])
                        ++actual
                        if (actual == 1) respond(bytes) else redirect("https://external.invalid/redirected")
                    }
                    else -> error("portrait request escaped the trusted origin")
                }
            }) { session ->
                assertNull(session.helloPortrait(portrait))
                assertEquals(url, session.helloProfile().pictureUrl)
                assertNull(session.helloPortrait("https://hello.xjtu.edu.cn/unrelated"))
                if (url == portrait) {
                    assertContentEquals(bytes, session.helloPortrait(url))
                    assertNull(session.helloPortrait(url))
                    assertEquals(2, actual)
                } else {
                    assertNull(session.helloPortrait(url))
                    assertEquals(0, actual)
                }
            }
        }
    }

    @Test fun profileAvatarFilesSeparateAccountKeysAndSchoolPortraits() {
        val account = "fixture/../A"
        val other = "fixture____A"
        val chosen = profileAvatarFileName(account, custom = true)
        val school = profileAvatarFileName(account, custom = false)
        assertNotEquals(chosen, school)
        assertNotEquals(chosen, profileAvatarFileName(other, custom = true))
        assertNotEquals(profilePortraitCacheName(account), profilePortraitCacheName(other))
        assertTrue(listOf(chosen, school).all { it.matches(Regex("[a-zA-Z0-9_-]+[.]jpg")) })
        assertFailsWith<IllegalArgumentException> { profileAvatarFileName("", custom = true) }
    }

    @Test fun schoolProfileUsesRoleAndVisibilityAndOmitsRejectedSections() = runBlocking {
        val client = CasClient.create(engine = MockEngine { req ->
            assertEquals("ss.xjtu.edu.cn", req.url.host)
            if (req.method == HttpMethod.Post) assertEquals("XMLHttpRequest", req.headers["X-Requested-With"])
            when (req.url.encodedPath.substringAfterLast('/')) {
                "index.do" -> respond("""APPID:"123"; "USERID":"synthetic-account" """)
                "getAppConfig.do" -> respond("""{"HEADER":{"dropMenu":[{"id":"student","active":true}]}}""")
                "student.do" -> respond("""{"success":true}""")
                "setXgCommonAppRole.do" -> respond("""{"returnCode":"#E000000000000"}""")
                "getStuFieldSet.do" -> respond("""{"data":{"JBXX":[{"ZDDM":"col","SFYC":"0"},{"ZDDM":"hidden","SFYC":"1"}]}}""")
                "wdxx.do" -> respond("""{"models":[{"name":"bjxsjbxxbd","controls":[{"name":"col","caption":"学院"},{"name":"hidden","caption":"专业"}]}]}""")
                "getStuBaseInfo.do" -> respond("""{"data":{"col":"synthetic","hidden":"secret"}}""")
                "jbxx.do" -> respond("", HttpStatusCode.Forbidden)
                else -> error("unknown school lookup")
            }
        })
        try {
            val loaded = SsProfileApi(KtorSsProfileSite(client)).load(SsProfileApi.Part.entries)
            assertEquals("synthetic", loaded.values.single().single().single().value)
        } finally { client.close() }
    }

    @Test fun paymentUsesCurrentCardAuthAndNeverReplaysSelection() = runBlocking {
        var tokens = 0
        var codes = 0
        var posts = 0
        withSession(handler = { request ->
            when (request.url.encodedPath) {
                "/berserker-base/redirect" -> redirect(CARD_ORIGIN + "/plat/?ticket=synthetic")
                "/plat/" -> respond("synthetic card landing")
                "/berserker-auth/oauth/token" -> respond("""{"access_token":"synthetic-${++tokens}"}""")
                "/berserker-base/user" -> respond("""{"code":200,"data":{"cardAccount":"fixture","name":"fixture","sno":"fixture"}}""")
                else -> {
                    assertEquals("bearer synthetic-$tokens", request.headers["synjones-auth"])
                    assertEquals("h5", request.headers["synAccessSource"])
                    assertEquals("$CARD_ORIGIN/plat/pay?lite=1&payacc=000&payid=0", request.headers["Referer"])
                    when (request.url.toString()) {
                        PaymentEndpoint.CODE.url -> {
                            assertEquals(HttpMethod.Get, request.method)
                            if (++codes == 1) respond("""{"code":401}""")
                            else respond("""{"success":true,"data":{"barCodeVo":{"barcode":["01234567"]}}}""")
                        }
                        PaymentEndpoint.VOUCHERS.url -> respond(
                            """{"success":true,"data":[{},{"showCardId":"sample","tranamt":700}]}""",
                        )
                        PaymentEndpoint.SELECTION.url -> {
                            assertEquals(HttpMethod.Post, request.method)
                            assertEquals("""["sample"]""", request.bodyText())
                            if (++posts == 1) respond("""{"code":401}""")
                            else redirect("$CARD_ORIGIN/not-a-payment-endpoint")
                        }
                        else -> error("Unexpected payment request")
                    }
                }
            }
        }) { session ->
            val source = PaymentCodeApiCore({ session.isSiteReady(LoginType.CAMPUS_CARD) }) { endpoint, body ->
                session.requestPayment(endpoint, body, true)
            }
            assertFailsWith<IllegalArgumentException> { session.requestPayment(PaymentEndpoint.SELECTION, "[]", false) }
            assertFailsWith<IllegalArgumentException> { session.requestPayment(PaymentEndpoint.CODE, "[]", true) }
            assertEquals(0, tokens)
            assertEquals("01234567", session.requestPayment(PaymentEndpoint.CODE, null, false).let {
                PaymentCodeApiCore({ true }) { _, _ -> it }.getBarCode()
            })
            assertEquals(2, tokens)
            source.authenticate()
            assertEquals(700L, source.getVouchers().single().amountFen)
            assertFailsWith<AuthExpiredException> { source.updateVoucherStatus(listOf("sample", "", "sample")) }
            assertEquals(1, posts)
            assertEquals("01234567", source.getBarCode())
            assertFailsWith<CampusHttpError> { source.updateVoucherStatus(listOf("sample")) }
            assertEquals(2, posts)
        }
    }

    @Test fun paymentErrorsDoNotEchoCodesOrRawServerResponses() = runBlocking {
        for (body in listOf("secret", """{"success":false,"msg":"secret"}""",
                """{"success":true,"data":{"barCodeVo":{"barcode":["secret"]}}}""")) {
            val source = PaymentCodeApiCore({ false }) { _, _ -> body }
            assertFails { source.authenticate() }
            val failure = assertFails { source.getBarCode() }
            assertFalse(failure.stackTraceToString().contains("secret"))
        }
    }

    @Test fun timetableAttendanceStopsAtMfaWithoutPromptOrFurtherRequests() = runBlocking {
        val mfa = MfaCoordinator()
        val detach = mfa.attachMfaHost()
        val paths = mutableListOf<String>()
        try {
            withSession(mfa, handler = { request ->
                paths += request.url.encodedPath
                when {
                    request.url == Url(CAS_LOGIN) -> respond(SAFETY_FORM)
                    request.url.encodedPath == "/sa/auth/cas/login/student-pc" -> redirect(CAS_LOGIN)
                    else -> error("Unexpected silent attendance request")
                }
            }) { session ->
                session.applyIdentityType(AccountType.UNDERGRADUATE)
                withTimeout(5_000) {
                    assertFailsWith<MfaRequiredException> {
                        session.attendanceRead(AttendanceRead.TERMS, null, interactive = false)
                    }
                }
                assertEquals(listOf("/sa/auth/cas/login/student-pc", "/cas/login"), paths)
                assertNull(mfa.activeMfaRequest.value)
                assertFalse(mfa.awaitingMfaInput.value)
            }
        } finally {
            detach()
        }
    }

    @Test fun attendanceUsesResolvedSiteAndRenewsOnlyReadQueries() = runBlocking {
        var exchanges = 0
        var reads = 0
        withSession(handler = { request ->
            assertEquals(AttendanceLogin.UNDERGRAD_HOST, request.url.host)
            when (request.url.encodedPath) {
                "/sa/auth/cas/login/student-pc" -> {
                    assertNull(request.headers[AttendanceLogin.TOKEN_HEADER])
                    if (request.url.parameters["ticket"] == null) redirect("${request.url}?loginRequestId=id&ticket=test")
                    else respond("synthetic landing")
                }
                "/sa/auth/cas/exchange" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertTrue(request.bodyText().contains(""""loginRequestId":"id""""))
                    assertEquals("WEB", request.headers[AttendanceLogin.SYSTEM_HEADER])
                    respond("""{"code":0,"data":{"tokenValue":"synthetic-${++exchanges}"}}""")
                }
                "/sa/student/pc/attendance-records/page" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("WEB", request.headers[AttendanceLogin.SYSTEM_HEADER])
                    assertEquals("synthetic-$exchanges", request.headers[AttendanceLogin.TOKEN_HEADER])
                    assertEquals("""{"pageNum":1}""", request.bodyText())
                    if (++reads == 1) respond("""{"code":4001}""")
                    else respond("""{"code":0,"data":[]}""")
                }
                "/sa/student/profile" -> redirect("https://unrelated.xjtu.edu.cn/invalid")
                else -> error("Unexpected attendance request")
            }
        }) { session ->
            session.applyIdentityType(AccountType.UNDERGRADUATE)
            assertFailsWith<IllegalArgumentException> { session.attendanceRead(AttendanceRead.PROFILE, "{}") }
            assertFailsWith<IllegalArgumentException> { session.attendanceRead(AttendanceRead.STREAMS, null) }
            assertEquals(0, exchanges)
            assertEquals(200, session.attendanceRead(AttendanceRead.RECORDS, """{"pageNum":1}""").first)
            assertEquals(2, exchanges)
            assertEquals(2, reads)
            assertFailsWith<CampusHttpError> { session.attendanceRead(AttendanceRead.PROFILE, null) }
            assertEquals(2, exchanges)
        }
        Unit
    }

    @Test fun attendanceDirectFailureGoesThroughPortalToGraduateSite() = runBlocking {
        val hosts = mutableListOf<String>()
        withSession(handler = { request ->
            val host = request.url.host
            when (request.url.encodedPath) {
                "/cas/login" -> {
                    assertEquals("login.xjtu.edu.cn", host)
                    val target = "https://${AttendanceLogin.GRADUATE_HOST}/sa/auth/cas/login/student-pc"
                    assertEquals(target, request.url.parameters["service"])
                    redirect("$target?loginRequestId=id&ticket=test")
                }
                "/sa/auth/cas/login/student-pc", "/sa/auth/cas/login/pc" -> {
                    if (request.url.parameters["ticket"] == null) redirect("${request.url}?loginRequestId=id&ticket=test")
                    else respond("synthetic landing")
                }
                "/sa/auth/cas/exchange" -> {
                    hosts.add(host)
                    when (host) {
                        AttendanceLogin.UNDERGRAD_HOST -> respond("""{"code":104,"message":"fixture"}""")
                        AttendanceLogin.HOST -> respond("""{"code":0,"data":{"systemSelectionRequired":true}}""")
                        AttendanceLogin.GRADUATE_HOST -> respond("""{"code":0,"data":{"tokenValue":"synthetic"}}""")
                        else -> error("Unexpected exchange target")
                    }
                }
                "/sa/auth/portal/context" -> {
                    assertEquals(AttendanceLogin.HOST, host)
                    respond("""{"code":0,"data":{"graduate":{"scope":"YJS","available":true}}}""")
                }
                "/sa/student/profile" -> {
                    assertEquals(AttendanceLogin.GRADUATE_HOST, host)
                    assertEquals("synthetic", request.headers[AttendanceLogin.TOKEN_HEADER])
                    respond("""{"code":0,"data":{}}""")
                }
                else -> error("Unexpected portal request")
            }
        }) { session ->
            session.applyIdentityType(AccountType.UNDERGRADUATE)
            assertEquals(200, session.attendanceRead(AttendanceRead.PROFILE, null).first)
            assertEquals(listOf(AttendanceLogin.UNDERGRAD_HOST, AttendanceLogin.HOST, AttendanceLogin.GRADUATE_HOST), hosts)
        }
    }

    @Test fun qmsReadsRenewOnlyOnceAndNeverFollowAnUnknownRedirect() = runBlocking {
        var logins = 0
        var queries = 0
        withSession(handler = { request ->
            when (request.url) {
                Url(QmsProtocol.LOGIN_URL) -> { logins++; respond("landing") }
                Url(QmsProtocol.TASKS_API) -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals(QmsProtocol.LOGIN_URL, request.headers["Referer"])
                    when (++queries) {
                        1 -> redirect("//login.xjtu.edu.cn/cas/login")
                        2 -> respond("""{"data":[]}""")
                        3, 4 -> respond("<html>expired</html>")
                        5 -> redirect("https://example.invalid/unknown")
                        else -> error("unexpected retry")
                    }
                }
                else -> error("unexpected target")
            }
        }) { session ->
            val source = QmsJudgeSource(object : QmsSite({ session.qms(it, interactive = true) }) {})
            assertTrue(source.load().first.isEmpty())
            assertEquals(2, logins)
            assertFailsWith<AuthExpiredException> { source.load() }
            assertEquals(4, queries)
            assertFailsWith<CampusHttpError> { source.load() }
            assertEquals(5, queries)
        }
    }

    @Test fun directRoleFormsNeverReplayOnSameSiteRedirects() = runBlocking {
        for (status in listOf(HttpStatusCode.TemporaryRedirect, HttpStatusCode.PermanentRedirect)) {
            for (target in listOf(SsLogin.ROLE_CONFIG, SsLogin.MENU_INFO)) {
                val posts = mutableListOf<String>()
                withSession(handler = { request ->
                    if (request.url == Url(SsLogin.APP_INDEX)) respond("synthetic landing")
                    else {
                        assertEquals(HttpMethod.Post, request.method)
                        posts += request.url.toString()
                        if (request.url == Url(target)) {
                            respond("", status, headersOf(HttpHeaders.Location, SsLogin.APP_BASE + "/other.do"))
                        } else respond("""{"code":0}""")
                    }
                }) { session ->
                    assertFailsWith<IOException> { session.loginSite(LoginType.SS) }
                    assertFalse(session.isSiteReady(LoginType.SS))
                    assertEquals(if (target == SsLogin.ROLE_CONFIG) listOf(target)
                        else listOf(SsLogin.ROLE_CONFIG, target), posts)
                }
            }
        }
    }

    @Test fun activityFormReadRenewsButTheWriteDoesNotReplay() = runBlocking {
        val data = """{"name":"a + b"}"""
        val read = SsActivityRequest(SsActivityEndpoint.LIST, data)
        val write = SsActivityRequest(SsActivityEndpoint.APPLY, data)
        var reads = 0
        var writes = 0
        var roleChecks = 0
        withSession(handler = { request ->
            when (request.url) {
                Url(SsLogin.APP_INDEX) -> respond("synthetic landing")
                Url(read.request.url), Url(write.request.url) -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals(SsLogin.APP_INDEX, request.headers["Referer"])
                    assertEquals("XMLHttpRequest", request.headers["X-Requested-With"])
                    assertEquals("data=$data", URLDecoder.decode(request.bodyText(), Charsets.UTF_8))
                    if (request.url == Url(read.request.url) && ++reads == 2) {
                        respond("""{"code":0}""")
                    } else {
                        if (request.url == Url(write.request.url)) writes++
                        respond("", HttpStatusCode.Unauthorized)
                    }
                }
                else -> when (request.url.encodedPath.substringAfterLast('/')) {
                    "getSelRoleConfig.do" -> respond("""{"code":0}""")
                    "getMenuInfo.do" -> {
                        roleChecks++
                        respond("""{"code":0}""")
                    }
                    else -> error("Unexpected fixture request")
                }
            }
        }) { session ->
            assertFailsWith<IllegalArgumentException> { session.activityCall(write, interactive = false) }
            assertEquals(200 to """{"code":0}""", session.activityCall(read, interactive = false))
            assertFailsWith<AuthExpiredException> { session.activityCall(write) }
            assertEquals(2, roleChecks)
            assertEquals(2, reads)
            assertEquals(1, writes)
            assertFalse(session.isSiteReady(LoginType.SS))
        }
    }

    @Test fun qmsWritesAreNotReplayedAndKeepTheServerValidationError() = runBlocking {
        var submits = 0
        var recalls = 0
        val item = QmsQuestionnaire("q-fixture", "", "", emptyList(), "DRAFT")
        withSession(handler = { request ->
            when (request.url.encodedPath) {
                "/quality-client/my/tasks" -> respond("landing")
                "/api/quality/responses/q-fixture" -> respond(
                    """{"data":{"response":{},"labelSurvey":[{"survey":{"id":"fixture","questions":[]}}]}}"""
                )
                "/api/quality/more-survey/responses/q-fixture" -> {
                    assertEquals(HttpMethod.Put, request.method)
                    assertContains(request.bodyText(), "ENABLED")
                    submits++
                    redirect(CAS_LOGIN)
                }
                "/api/quality/student-evaluation/surveys/q-fixture/status" -> {
                    assertEquals(HttpMethod.Patch, request.method)
                    assertEquals("""{"status":"DRAFT"}""", request.bodyText())
                    when (++recalls) {
                        1 -> respond("", HttpStatusCode.Unauthorized)
                        2 -> respond("""{"violations":[{"field":"id","message":"invalid"}]}""", HttpStatusCode.BadRequest)
                        else -> error("unexpected replay")
                    }
                }
                else -> error("unexpected target")
            }
        }) { session ->
            val source = QmsJudgeSource(object : QmsSite({ session.qms(it, interactive = true) }) {})
            assertFailsWith<AuthExpiredException> { source.judge(item) }
            assertEquals(1, submits)
            assertFailsWith<AuthExpiredException> { source.undo(item) }
            assertEquals(1, recalls)
            assertEquals("id: invalid", assertFailsWith<QmsException> { source.undo(item) }.message)
            assertEquals(2, recalls)
            assertFailsWith<IllegalArgumentException> {
                session.qms(QmsRequest("PATCH", "/api/quality/fixture", "{}"), interactive = false)
            }
            for (bad in listOf("..", "bad/id", "id?query", "%2F", "bad#fragment")) {
                assertFailsWith<QmsException> { source.undo(item.copy(responseId = bad)) }
            }
        }
    }

    @Test
    fun qrCodesOnlyRecognizeTheTwoExpectedTargets() = runBlocking {
        val forbidden = CasQrLogin.Transport { error("must not contact the server") }
        for (scan in listOf(
            "http://login.xjtu.edu.cn/cas/qr/scan/test", "https://other.example/cas/qr/scan/test",
            "https://login.xjtu.edu.cn@other.example/cas/qr/scan/test", "https://login.xjtu.edu.cn/cas/qr/auth/test",
            "https://login.xjtu.edu.cn/cas/qr/scan/..", "https://login.xjtu.edu.cn/cas/qr/scan/a%2fb",
            "https://login.xjtu.edu.cn/cas/qr/scan/test/next", "https://login.xjtu.edu.cn/cas/qr/scan/",
        )) assertIs<CasQrLogin.Result.Invalid>(CasQrLogin.markScanned(forbidden, scan))
        val seat = "http://rg.lib.xjtu.edu.cn:8086/qavail/?seat=056&sp=north4southwest"
        assertFalse(CasQrLogin.isXjtuQrLogin(seat))
        assertEquals("056", parseLibrarySeatQr(seat)?.focusTarget()?.seatId)
        assertNull(parseLibrarySeatQr(seat.replace("056", "056%26next%3D1")))
    }

    private val ywtbLanding = "https://ywtb.xjtu.edu.cn/?ticket=fixture." +
        Base64.getUrlEncoder().withoutPadding().encodeToString("""{"idToken":"synthetic"}""".toByteArray())

    @Test
    fun directoryClickAndQrShareOneBrowserProbeForTheCurrentLogin() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var visits = 0
        withSession(handler = { req ->
            when {
                req.url == Url(YwtbLogin.YWTB_LOGIN_URL) -> {
                    if (++visits == 2) {
                        started.complete(Unit)
                        release.await()
                    }
                    redirect(ywtbLanding)
                }
                req.url.host == "ywtb.xjtu.edu.cn" -> respond("fixture")
                req.url.encodedPath.startsWith("/cas/qr/") -> {
                    assertEquals("synthetic", req.headers["x-id-token"])
                    respond("")
                }
                else -> error("unexpected destination")
            }
        }) { session ->
            val opening = async { session.prepareBrowserSso() }
            withTimeout(5_000) { started.await() }
            val qr = async(start = CoroutineStart.UNDISPATCHED) {
                CasQrLogin.markScanned(session::qrCall, "https://login.xjtu.edu.cn/cas/qr/scan/fixture")
            }
            release.complete(Unit)
            opening.await()
            assertIs<CasQrLogin.Result.Scanned>(qr.await())
            session.prepareBrowserSso()
            assertEquals(2, visits)
        }
    }

    @Test
    fun browserProbeRetriesAfterNetworkFailureAndRenewsOnlyOnCasLanding() = runBlocking {
        var visits = 0
        withSession(handler = { req ->
            when {
                req.url == Url(YwtbLogin.YWTB_LOGIN_URL) -> when (++visits) {
                    1, 5 -> redirect(ywtbLanding)
                    2 -> throw IOException("offline")
                    3 -> respond("", HttpStatusCode.ServiceUnavailable)
                    4 -> respond(CAS_FORM)
                    else -> error("unexpected login or probe")
                }
                req.url.host == "ywtb.xjtu.edu.cn" -> respond("fixture")
                else -> error("unexpected destination")
            }
        }) { session ->
            session.prepareBrowserSso()
            assertEquals(2, visits)
            session.prepareBrowserSso()
            assertEquals(3, visits)
            session.prepareBrowserSso()
            assertEquals(5, visits)
            session.prepareBrowserSso()
            assertEquals(5, visits)
        }
    }

    @Test
    fun closingAccountCancelsBrowserProbeAndQueuedClick() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var visits = 0
        withSession(handler = { req ->
            when {
                req.url == Url(YwtbLogin.YWTB_LOGIN_URL) -> {
                    if (++visits == 1) redirect(ywtbLanding)
                    else {
                        started.complete(Unit)
                        awaitCancellation()
                    }
                }
                req.url.host == "ywtb.xjtu.edu.cn" -> respond("fixture")
                else -> error("unexpected destination")
            }
        }) { session ->
            val opening = async { session.prepareBrowserSso() }
            withTimeout(5_000) { started.await() }
            val queued = async(start = CoroutineStart.UNDISPATCHED) { session.prepareBrowserSso() }
            session.close()
            assertFailsWith<CancellationException> { opening.await() }
            assertFailsWith<CancellationException> { queued.await() }
            assertEquals(2, visits)
        }
    }

    @Test
    fun qrAuthorizationRequiresConfirmationAndDoesNotRetryRedirects() = runBlocking {
        for (redirectPost in listOf(false, true)) {
            val paths = mutableListOf<String>()
            val link = "https://login.xjtu.edu.cn/cas/qr/scan/example-1"
            val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"idToken":"synthetic"}""".toByteArray())
            withSession(handler = { req ->
                when {
                    req.url == Url(YwtbLogin.YWTB_LOGIN_URL) ->
                        redirect("https://ywtb.xjtu.edu.cn/?ticket=fixture.$encoded")
                    req.url.host == "ywtb.xjtu.edu.cn" -> respond("fixture")
                    req.url.encodedPath.startsWith("/cas/qr/") -> {
                        assertEquals("login.xjtu.edu.cn", req.url.host)
                        assertEquals("synthetic", req.headers["x-id-token"])
                        assertTrue(req.headers.getAll(HttpHeaders.UserAgent)!!.single().endsWith(" SuperApp"))
                        paths += req.url.encodedPath
                        if (req.method == HttpMethod.Post) {
                            assertEquals("", req.bodyText())
                            if (redirectPost) redirect(CAS_LOGIN) else respond("""{"code":0}""")
                        } else respond("")
                    }
                    else -> error("unexpected destination")
                }
            }) { session ->
                val pending = assertIs<CasQrLogin.Result.Scanned>(
                    CasQrLogin.markScanned(session::qrCall, link + "?locale=ignored"))
                assertEquals(listOf("/cas/qr/scan/example-1", "/cas/qr/authorize/example-1"), paths)
                if (redirectPost) assertIs<CasQrLogin.Result.Failed>(pending.confirm())
                else assertEquals(CasQrLogin.Result.Success, pending.confirm())
                assertIs<CasQrLogin.Result.Failed>(pending.confirm())
                assertEquals(3, paths.size)
                assertEquals("/cas/qr/auth/example-1", paths.last())
            }
        }
    }

    @Test
    fun qrStopsOnExpiredCodeCancellationOrClosedAccount() = runBlocking {
        val link = "https://login.xjtu.edu.cn/cas/qr/scan/fixture"
        var requests = 0
        assertIs<CasQrLogin.Result.Expired>(CasQrLogin.markScanned({
            requests++
            CasQrLogin.Response(410)
        }, link))
        assertEquals(1, requests)
        assertFailsWith<CancellationException> {
            CasQrLogin.markScanned({ throw CancellationException("cancelled") }, link)
        }
        withSession(handler = { error("closed session cannot post") }) { session ->
            val pending = assertIs<CasQrLogin.Result.Scanned>(CasQrLogin.markScanned({
                if (it.confirm) session.qrCall(it) else CasQrLogin.Response(200)
            }, link))
            session.close()
            assertFailsWith<CancellationException> { pending.confirm() }
            Unit
        }
    }

    @Test
    fun libraryReadsRecoverOnceButBookingDoesNotReplay() = runBlocking {
        val gateway = CampusSession.LIBRARY_GATEWAY
        val origin = com.xjtu.toolbox.library.LibraryPages.BASE_URL
        val read = com.xjtu.toolbox.library.LibraryRequest("$origin/my/")
        val write = com.xjtu.toolbox.library.LibraryRequest(
            "$origin/seat/?kid=A01&sp=north2east",
            mapOf("Referer" to "$origin/seat/"),
            mode = com.xjtu.toolbox.library.LibraryRequest.Mode.CHANGE,
        )
        var logins = 0
        var reads = 0
        var writes = 0
        withSession(handler = { request ->
            when (request.url.toString()) {
                com.xjtu.toolbox.webvpn.WebVpnUrl.LOGIN_URL -> redirect("$gateway/seat/")
                "$gateway/seat/" -> { logins++; respond("fixture 座位") }
                "$gateway/my/" -> if (++reads == 1) redirect(CAS_LOGIN) else respond("synthetic booking")
                "$gateway/seat/?kid=A01&sp=north2east" -> {
                    writes++
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("$gateway/seat/", request.headers["Referer"])
                    redirect(CAS_LOGIN)
                }
                else -> error("Unexpected fixture request: ${request.url.encodedPath}")
            }
        }) { session ->
            assertEquals("synthetic booking", session.libraryRequest(read).text)
            assertEquals(2, reads)
            assertTrue(logins >= 2)
            val beforeWrite = logins
            assertFailsWith<AuthExpiredException> { session.libraryRequest(write) }
            assertEquals(1, writes)
            assertEquals(beforeWrite, logins)
            assertFailsWith<IllegalArgumentException> { session.libraryRequest(write.copy(mode = read.mode)) }
        }
    }

    @Test
    fun libraryGatewayRejectsForeignRefererAndNormalizesTheBookingLanding() {
        val base = CampusSession.LIBRARY_GATEWAY
        val proxy = LibraryGateway(base, "webvpn.xjtu.edu.cn")
        val origin = com.xjtu.toolbox.library.LibraryPages.BASE_URL
        val read = com.xjtu.toolbox.library.LibraryRequest("$origin/my/")
        assertEquals("$base/my/", proxy.request(read).url)
        assertFailsWith<IllegalArgumentException> { proxy.request(read.copy(headers = mapOf("Referer" to "https://example.invalid/"))) }
        val response = CasResponse(Url("$base/seat/"), 302, byteArrayOf(), Headers.build { append("Location", "/my/") })
        val destination = proxy.resolve(response, "/my/")
        val parsed = proxy.response(response, destination, read.mode)
        assertEquals("$origin/seat/", parsed.url)
        assertEquals("$origin/my/", parsed.header("Location"))
        assertNull(proxy.libraryUrl(Url("https://example.invalid/my/")))
    }

    @Test
    fun fitnessReadRecoveryRebuildsTheSignedRequestButWriteDoesNotReplay() = runBlocking {
        val wire = com.xjtu.toolbox.fitness.FitnessWire
        val launchBase = wire.H5_HOME_URL
        var starts = 0
        val tokensSeen = mutableListOf<String>()
        var writes = 0
        withSession(handler = { request ->
            val url = request.url.toString()
            when (url) {
                wire.LOGIN_URL -> {
                    starts++
                    redirect("$launchBase?uid=fixture&school_id=school&term_id=term&student_num=fixture&card_id=card&nonce=111111&user_type=2&token=token-$starts")
                }
                wire.USER_INFO_URL -> respond("""{"status":1,"data":{"number":"fixture"}}""")
                "${wire.LEGACY_API_ROOT}/Index/checkLogin" -> respond("""{"status":1}""")
                "${wire.API_V3}/WpCourse/myCourse" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals(wire.ORIGIN, request.headers["Origin"])
                    val encrypted = request.bodyText().split('&').single { it.startsWith("data=") }.substringAfter('=')
                    val clear = assertIs<kotlinx.serialization.json.JsonObject>(
                        wire.decryptPayload(URLDecoder.decode(encrypted, Charsets.UTF_8)),
                    )
                    tokensSeen += clear["token"].toString()
                    if (tokensSeen.size == 1) redirect(CAS_LOGIN) else respond("""{"status":1,"data":[]}""")
                }
                "${wire.API_V3}/WpCourse/taskCourse" -> {
                    writes++
                    assertEquals(HttpMethod.Post, request.method)
                    redirect(CAS_LOGIN)
                }
                else -> error("Unexpected fixture request: ${request.url.encodedPath}")
            }
        }) { session ->
            assertEquals("[]", session.sportsCall("WpCourse/myCourse", mapOf("term_id" to "term"), false, false).toString())
            assertEquals(listOf("\"token-1\"", "\"token-2\""), tokensSeen)
            assertEquals(2, starts)
            assertFailsWith<AuthExpiredException> {
                session.sportsCall("WpCourse/taskCourse", mapOf("course_id" to "fixture"), false, true)
            }
            assertFailsWith<IllegalArgumentException> {
                session.sportsCall("WpCourse/taskCourse", mapOf("course_id" to "fixture"), false, false)
            }
            assertEquals(1, writes)
            assertEquals(2, starts)
        }
    }

    @Test fun directoryCheckNeedsAnExplicitServerVerdict() {
        assertEquals(true, CampusNetworkCheck.onCampus("""{"code":0,"data":true}"""))
        assertEquals(true, CampusNetworkCheck.onCampus("""{"code":"0","data":1}"""))
        assertEquals(false, CampusNetworkCheck.onCampus("""{"code":0,"data":false}"""))
        assertEquals(false, CampusNetworkCheck.onCampus("""{"code":0,"data":"0"}"""))
        for (body in listOf("", "<html>", "{}", """{"code":401,"data":false}""",
            """{"code":0,"data":null}""", """{"code":0,"data":{}}""")) {
            assertNull(CampusNetworkCheck.onCampus(body))
        }
    }

    @Test fun directoryOfflineAndExplicitModesDoNotProbe() = runBlocking {
        var calls = 0
        withSession(handler = { calls++; respond("unexpected") }) { session ->
            assertEquals(false, session.directoryOffCampus("direct") { error("explicit") })
            assertEquals(true, session.directoryOffCampus("vpn") { error("explicit") })
            assertNull(session.directoryOffCampus("auto") { false })
            assertEquals(0, calls)
        }
    }

    @Test fun homeStatusReusesOnlyFreshSessionObservationsAndResetsOffline() = runBlocking {
        var calls = 0
        withSession(handler = { req ->
            assertEquals(Url(CampusNetworkCheck.URL), req.url)
            respond(if (++calls == 1) """{"code":0,"data":true}""" else """{"code":0,"data":false}""")
        }) { session ->
            assertEquals(true, session.displayOnCampus("direct", true))
            assertEquals(false, session.displayOnCampus("vpn", true))
            assertEquals(0, calls)
            assertEquals(false, session.directoryOffCampus("auto") { true })
            assertEquals(true, session.displayOnCampus("auto", true))
            assertEquals(1, calls)
            assertNull(session.displayOnCampus("auto", false))
            assertEquals(false, session.displayOnCampus("auto", true))
            assertEquals(2, calls)
            assertEquals(false, session.displayOnCampus("auto", true, force = true))
            assertEquals(3, calls)
        }
        assertTrue(campusVerdictFresh(100, 600099))
        assertFalse(campusVerdictFresh(100, 600100))
        assertFalse(campusVerdictFresh(100, 99))
    }

    @Test fun directoryCheckFollowsNoRedirectAndNeverStartsLogin() = runBlocking {
        var calls = 0
        withSession(handler = { req ->
            assertEquals(HttpMethod.Get, req.method)
            assertEquals(Url("https://ywtb.xjtu.edu.cn/portal-api/v2/service/networkCheck"), req.url)
            assertNull(req.headers["x-id-token"])
            when (++calls) {
                1 -> redirect("https://outside.invalid/")
                2 -> respond("""{"code":0,"data":true}""", HttpStatusCode.Unauthorized)
                3 -> respond("""{"code":0,"data":false}""")
                4 -> respond("""{"code":0,"data":true}""")
                else -> throw java.io.IOException("offline")
            }
        }) { session ->
            assertNull(session.directoryOffCampus("auto") { true })
            assertNull(session.directoryOffCampus("auto") { true })
            assertEquals(true, session.directoryOffCampus("auto") { null })
            assertEquals(false, session.directoryOffCampus("auto") { true })
            assertNull(session.directoryOffCampus("auto") { true })
            assertEquals(5, calls)
        }
    }

    @Test fun directoryCheckUsesCurrentTokenWithoutRetryingOrInvalidatingTheAccount() = runBlocking {
        var logins = 0
        var checks = 0
        withSession(handler = { req ->
            when {
                req.url.host == "login.xjtu.edu.cn" -> {
                    logins++
                    val token = """{"idToken":"synthetic-$logins"}"""
                    val data = Base64.getUrlEncoder().withoutPadding().encodeToString(token.toByteArray())
                    redirect("https://ywtb.xjtu.edu.cn/?ticket=fixture.$data")
                }
                req.url == Url(CampusNetworkCheck.URL) -> {
                    checks++
                    assertEquals("synthetic-1", req.headers["x-id-token"])
                    redirect(CAS_LOGIN)
                }
                req.url.encodedPath == "/portal-api/v1/service/list" -> respond("""{"code":0}""")
                else -> respond("fixture")
            }
        }) { session ->
            session.officialServices()
            assertNull(session.directoryOffCampus("auto") { true })
            session.officialServices()
            assertEquals(1, checks)
            assertEquals(1, logins)
        }
    }

    @Test fun directoryTimeoutIsUnknownAndDoesNotRetry() = runBlocking {
        var requests = 0
        withSession(handler = {
            requests++
            awaitCancellation()
        }) { session ->
            withTimeout(8000) {
                assertNull(session.directoryOffCampus("auto") { true })
            }
            assertEquals(1, requests)
        }
    }

    @Test fun cancellingDirectoryCallerLeavesSessionUsable() = runBlocking {
        var requests = 0
        val started = CompletableDeferred<Unit>()
        withSession(handler = {
            if (++requests == 1) {
                started.complete(Unit)
                awaitCancellation()
            }
            respond("""{"code":0,"data":true}""")
        }) { session ->
            val check = async { session.directoryOffCampus("auto") { true } }
            withTimeout(2000) { started.await() }
            check.cancelAndJoin()
            assertTrue(check.isCancelled)
            assertEquals(false, session.directoryOffCampus("auto") { true })
            assertEquals(2, requests)
        }
    }

    @Test fun closingAccountCancelsPendingDirectoryCheck() = runBlocking {
        val started = CompletableDeferred<Unit>()
        withSession(handler = {
            started.complete(Unit)
            awaitCancellation()
        }) { session ->
            val waiting = async { session.directoryOffCampus("auto") { true } }
            withTimeout(2000) { started.await() }
            session.close()
            assertFailsWith<CancellationException> { waiting.await() }
        }
        Unit
    }

    private suspend fun withSession(
        mfa: MfaCoordinator = MfaCoordinator(),
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
        test: suspend (CampusSession) -> Unit,
    ) {
        val client = CasClient.create(engine = MockEngine { request ->
            if (request.url == Url(PUBLIC_KEY_URL)) respond(publicKey) else handler(request)
        })
        val session = CampusSession(Account("synthetic-account", "synthetic-password", fpVisitorId = "synthetic-visitor"), mfa, client)
        try {
            test(session)
        } finally {
            session.close()
        }
    }

    private fun HttpRequestData.bodyText(): String =
        assertIs<OutgoingContent.ByteArrayContent>(body).bytes().decodeToString()

    private fun MockRequestHandleScope.redirect(url: String) =
        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, url))

    private companion object {
        const val JWXT_URL = XJTULogin.JWXT_URL
        const val JWXT_QUERY = "https://jwxt.xjtu.edu.cn/jwapp/fixture"
        const val CAS_LOGIN = "https://login.xjtu.edu.cn/cas/login?service=synthetic"
        const val PUBLIC_KEY_URL = "https://login.xjtu.edu.cn/cas/jwt/publicKey"
        const val CARD_ORIGIN = CampusCardLogin.BASE_URL
        const val WEBVPN_ORIGIN = "https://webvpn.xjtu.edu.cn"
        const val CAS_FORM = """<form id="fm1" action="/cas/login"><input name="execution" value="synthetic"></form>"""
        const val SAFETY_FORM = """<title>Safety Verify</title><form id="fm1">
            <input name="execution" value="synthetic">
            <input name="secState" value="synthetic">
            <input name="_eventId" value="submit">
            </form>"""

        val publicKey by lazy {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            Base64.getEncoder().encodeToString(key.public.encoded)
        }
    }
}
