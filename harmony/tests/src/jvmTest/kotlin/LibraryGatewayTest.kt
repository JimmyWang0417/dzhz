package com.xjtu.toolbox.auth

import com.xjtu.toolbox.library.*
import com.xjtu.toolbox.library.LibraryRequest.Mode
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class LibraryGatewayTest {
    private val host = "webvpn.xjtu.edu.cn"
    private val base = "https://$host/http-8086/library"
    private val gateway = LibraryGateway(base, host)

    private fun reject(call: LibraryRequest) {
        assertFailsWith<IllegalArgumentException> { gateway.request(call) }
    }

    @Test fun serviceBuildsTheSameFloorAndSeatRequestsForBothTransports() = runBlocking {
        val service = LibraryService(exchange = { call ->
            val wire = gateway.request(call)
            assertEquals("$base/qspace?lang=zh&floor=f1", wire.url)
            assertEquals("$base/seat/", wire.headers["Referer"])
            assertEquals("XMLHttpRequest", wire.headers["X-Requested-With"])
            assertNull(wire.form)
            LibraryResponse(call.url, 200, """{"sp":{"area":"east"}}""", viaWebVpn = true)
        })
        assertEquals(mapOf("area" to "east"), service.getFloorAreas("f1"))
        for ((url, call) in listOf(
            "/qseat?sp=area" to LibraryRequests.seats("area", "f1"),
            "/qseatuist?sp=area" to LibraryRequests.seats("area", "f1", plan = true),
        )) {
            val wire = gateway.request(call)
            assertEquals(base + url, wire.url)
            assertEquals("$base/qspace?lang=zh&floor=f1", wire.headers["Referer"])
            reject(call.copy(url = call.url + "&sp=extra"))
            reject(call.copy(headers = mapOf("Referer" to "https://other.invalid/seat/")))
            reject(call.copy(headers = mapOf("X-Requested-With" to "other")))
            reject(call.copy(headers = mapOf("Cookie" to "other")))
        }
    }

    @Test fun readsAndImagesAllowOnlyCanonicalRedirects() {
        for (path in listOf("/modify", "/modify/", "/my", "/my/", "/seat/", "/seat/my", "/seat/my/", "/updateseat/", "/seatui/")) {
            assertEquals(base + path, gateway.request(LibraryRequests.page(path)).url)
            assertEquals(base + path, gateway.request(LibraryRequest(path)).url)
            assertTrue(LibraryRequests.canRedirect(path))
        }
        val qr = LibraryRequests.availability(LibrarySeatQr("056", "a_b"))
        assertEquals("$base/qavail/?seat=056&sp=a_b", gateway.request(qr).url)
        reject(qr.copy(url = qr.url + "&extra=1"))
        reject(qr.copy(url = qr.url.replace("056", "0".repeat(33))))
        val image = LibraryRequests.image("a_1.jpg")
        assertEquals("$base/static/images/ui10/a_1.jpg", gateway.request(image).url)
        reject(image.copy(mode = Mode.READ))
        reject(image.copy(url = image.url.replace("a_1", "../other")))
    }

    @Test fun stateChangingGetsCannotBeReplayedAsReads() {
        for ((name, parameter) in mapOf("cancel" to "cancel", "ruguan1" to "firstruguan", "leave" to "midleave", "return" to "midreturn")) {
            val url = assertNotNull(LibraryPages.buildActionUrl(name, "001"))
            val request = assertNotNull(LibraryRequests.action(url)).request
            assertEquals("$base/my/?$parameter=1&ri=001", gateway.request(request).url)
            reject(request.copy(mode = Mode.READ))
            reject(request.copy(url = url + "&ri=002"))
            assertFalse(LibraryRequests.canRedirect(url.removePrefix(LibraryPages.BASE_URL)))
        }
        val alternate = assertNotNull(LibraryRequests.action("/seat/my?ri=001&cancel=1")).request
        assertEquals("$base/seat/my/?cancel=1&ri=001", gateway.request(alternate).url)
        assertEquals("$base/seat/my", gateway.request(alternate).headers["Referer"])
        reject(alternate.copy(url = "/seat/my?ri=001&cancel=1"))
        for (swap in listOf(true, false)) {
            val call = assertNotNull(LibraryRequests.seatChange("A01", "area", swap))
            val page = if (swap) "/updateseat/" else "/seat/"
            assertEquals("$base$page?kid=A01&sp=area", gateway.request(call).url)
            reject(call.copy(mode = Mode.READ))
            reject(call.copy(url = call.url + "&kid=extra"))
        }
    }

    @Test fun formAndCookieAreBoundToTheirOwnOperations() {
        val html = """<input name="csrf_token" value="abc"><input id="email" value="x"><input id="tel" value="">"""
        val fields = assertNotNull(LibraryPages.campusForm(html, LibraryCampus.XINGQING))
        val post = LibraryRequests.modify(fields, false)
        assertEquals(fields.toList(), gateway.request(post).form)
        assertFalse(post.interactive)
        reject(post.copy(mode = Mode.READ))
        reject(post.copy(url = "/my/"))
        reject(post.copy(form = fields.toList() + ("email" to "y")))
        reject(post.copy(form = fields.toList().drop(1)))
        val cookie = LibraryRequests.proxyCookie("/my/", 123L)
        assertEquals("https://$host/wengine-vpn/cookie?method=get&host=rg.lib.xjtu.edu.cn&scheme=http&path=/my/&vpn_timestamp=123",
            gateway.request(cookie).url)
        reject(cookie.copy(url = cookie.url.replace(host, "other.invalid")))
        reject(cookie.copy(url = cookie.url.replace("/my/", "/modify")))
        reject(cookie.copy(url = cookie.url + "&vpn_timestamp=1"))
        reject(cookie.copy(form = fields.toList()))
    }

    // toVpnUrl 对网关原址不做包装。用非默认端口生成同一主机的编码，再还原为默认 HTTPS 路径。
    private val vpn = CampusWebVpnCodec(::webVpnAesCfb128)
    private val wrappedGateway = vpn.toVpnUrl("https://$host:8443/").replace("/https-8443/", "/https/")
    private val authorization = "${CampusOAuth.URL}?state=fixture%2F1+2"
    private val httpAuthorization = authorization.replaceFirst("https:", "http:")

    @Test fun libraryUpgradesOnlyAuthorizationRedirectsAndNeverPostsToThem() {
        val policy = LibraryOrigins(vpn)
        val seat = Url("${LibraryPages.BASE_URL}/seat/")
        val wireSeat = assertNotNull(policy.wire(seat))
        fun redirect(target: String) =
            policy.redirectHeaders(seat, wireSeat, headersOf(HttpHeaders.Location, target))[HttpHeaders.Location]
        for (url in listOf(authorization, CampusOAuth.SW_URL)) {
            val http = url.replaceFirst("https:", "http:")
            assertEquals(url, redirect(http))
            assertEquals(url, redirect(vpn.toVpnUrl(http)))
            assertFalse(policy.canPost(Url(url)))
            assertNull(policy.wire(Url(http)))
            assertNull(policy.wire(Url(vpn.toVpnUrl(http))))
        }
        for (url in listOf(
            httpAuthorization.replace(CampusOAuth.HOST, "other.xjtu.edu.cn"),
            httpAuthorization.replace(CampusOAuth.HOST, "${CampusOAuth.HOST}:8080"),
            httpAuthorization.replace(CampusOAuth.AUTHORIZE, "${CampusOAuth.AUTHORIZE}/extra"),
            httpAuthorization + "#fragment",
            authorization.replace(CampusOAuth.AUTHORIZE, "${CampusOAuth.ROOT}oauth/token"),
        )) {
            assertFailsWith<CasOriginRejected> { redirect(url) }
            assertFailsWith<CasOriginRejected> { redirect(vpn.toVpnUrl(url)) }
        }
    }

    @Test fun wrappedGatewayLoginIsOnlyAValidCasLoginRedirect() {
        val policy = LibraryOrigins(vpn)
        val cas = Url(CasEndpoint.LOGIN.url)
        val wrapped = wrappedGateway + "login?ticket=synthetic%2F1+2"
        fun redirect(source: Url, target: String) =
            policy.redirectHeaders(source, Url(vpn.toVpnUrl(source.toString())), headersOf(HttpHeaders.Location, target))
                .get(HttpHeaders.Location)
        assertEquals("https://$host/login?ticket=synthetic%2F1+2", redirect(cas, wrapped))
        assertNull(policy.logical(Url(wrapped)))
        assertNull(policy.wire(Url(wrapped)))
        assertFalse(policy.canPost(Url("https://$host/login")))
        for (source in listOf(Url(CasEndpoint.DETECT.url), Url("${LibraryPages.BASE_URL}/seat/"))) {
            assertFailsWith<CasOriginRejected> { redirect(source, wrapped) }
        }
        for (target in listOf(
            wrapped.replace("/https/", "/http/"),
            wrapped.replace("/https/", "/https-8443/"),
            wrapped.replace("https://", "http://"),
            wrapped.replace(host, "$host:8443"),
            wrapped.replace(host, "user@$host"),
            wrapped + "#fragment",
            wrappedGateway + "login/extra",
            wrappedGateway + Url(wrapped).encodedPathAndQuery.removePrefix("/"),
            vpn.toVpnUrl("https://other.xjtu.edu.cn/login"),
        )) assertFailsWith<CasOriginRejected> { redirect(cas, target) }
    }

    @Test fun libraryColdStartCompletesWebVpnCasAndUnwrapsActionLinks() = runBlocking {
        val keyPair = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pubKey = java.util.Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val casLoginUrl = "https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fwebvpn.xjtu.edu.cn%2Flogin%3Fcas_login%3Dtrue"
        val wrappedCas = vpn.toVpnUrl(casLoginUrl)
        val wrappedCasPath = io.ktor.http.Url(wrappedCas).encodedPathAndQuery
        var hasTicket = false
        var casLogins = 0
        var detectCalls = 0
        var authorizations = 0
        val seatCallback = "${LibraryPages.BASE_URL}/seat/?code=fixture"
        val engine = io.ktor.client.engine.mock.MockEngine { request ->
            val raw = request.url.toString()
            assertTrue(request.url.isHttps)
            assertEquals(host, request.url.host)
            val logical = if (request.url.host == host && !com.xjtu.toolbox.webvpn.WebVpnUrl.isGatewayRoot(request.url.encodedPath)) {
                vpn.fromVpnUrl(raw) ?: raw
            } else raw
            when {
                raw == com.xjtu.toolbox.webvpn.WebVpnUrl.LOGIN_URL -> {
                    if (hasTicket) {
                        respond("gateway-home")
                    } else {
                        respond(
                            "",
                            io.ktor.http.HttpStatusCode.Found,
                            io.ktor.http.headersOf(io.ktor.http.HttpHeaders.Location, wrappedCasPath),
                        )
                    }
                }
                logical.startsWith("https://login.xjtu.edu.cn/cas/login") && request.method == io.ktor.http.HttpMethod.Get -> {
                    respond(
                        """<html><form id="fm1"><input name="execution" value="e1s1"/></form></html>""",
                        headers = io.ktor.http.headersOf(io.ktor.http.HttpHeaders.ContentType, "text/html"),
                    )
                }
                logical == "https://login.xjtu.edu.cn/cas/mfa/detect" -> {
                    detectCalls++
                    respond("""{"code":0,"data":{"state":"NONE","need":false}}""")
                }
                logical.startsWith("https://login.xjtu.edu.cn/cas/login") && request.method == io.ktor.http.HttpMethod.Post -> {
                    casLogins++
                    respond(
                        "",
                        io.ktor.http.HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, Url(wrappedGateway + "login?ticket=fixture").encodedPathAndQuery),
                    )
                }
                raw == "https://$host/login?ticket=fixture" -> {
                    assertEquals(io.ktor.http.HttpMethod.Get, request.method)
                    hasTicket = true
                    respond(
                        "",
                        io.ktor.http.HttpStatusCode.Found,
                        io.ktor.http.headersOf(
                            io.ktor.http.HttpHeaders.Location to listOf("https://$host/"),
                            io.ktor.http.HttpHeaders.SetCookie to listOf(
                                "wengine_vpn_ticketwebvpn_xjtu_edu_cn=tok; Domain=webvpn.xjtu.edu.cn; Path=/; Secure; HttpOnly",
                            ),
                        ),
                    )
                }
                raw == "https://$host/" -> respond("gateway-ok")
                logical == "${LibraryPages.BASE_URL}/seat/" -> {
                    assertTrue(hasTicket, "Library seat must not be requested before WebVPN ticket is acquired")
                    assertTrue(request.headers[HttpHeaders.Cookie].orEmpty().contains("wengine_vpn_ticketwebvpn_xjtu_edu_cn=tok"))
                    respond(
                        "",
                        io.ktor.http.HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, Url(vpn.toVpnUrl(httpAuthorization)).encodedPathAndQuery),
                    )
                }
                logical == authorization -> {
                    assertEquals(vpn.toVpnUrl(authorization), raw)
                    assertEquals(io.ktor.http.HttpMethod.Get, request.method)
                    authorizations++
                    respond("", io.ktor.http.HttpStatusCode.Found, headersOf(HttpHeaders.Location, vpn.toVpnUrl(seatCallback)))
                }
                logical == seatCallback -> {
                    assertEquals(io.ktor.http.HttpMethod.Get, request.method)
                    respond("<div class=\"btn-group\">座位</div>")
                }
                logical == "${LibraryPages.BASE_URL}/my/" -> {
                    val cancelHref = vpn.toVpnUrl("${LibraryPages.BASE_URL}/my/?cancel=1&ri=12345")
                    respond(
                        """<html><body><div class="well"><h3>已预约</h3><hr/>东一楼&nbsp;A01<a href="$cancelHref">取消预约</a></div></body></html>""",
                    )
                }
                else -> error("unexpected request: $raw (logical=$logical)")
            }
        }
        val session = CampusSession(
            com.xjtu.toolbox.account.Account("fixture", "synthetic", rsaPublicKey = pubKey, rsaKeyTime = System.currentTimeMillis(), fpVisitorId = "vis"),
            MfaCoordinator(),
            CasClient.create(engine = io.ktor.client.engine.mock.MockEngine { error("Library must use isolated LibraryOrigins client") }),
            libraryClientFactory = { CasClient.create(engine = engine, isolatedOrigins = LibraryOrigins(vpn)) },
            gatewayCodec = vpn,
        )
        try {
            val response = session.libraryRequest(LibraryRequests.page(LibraryRequests.MY, interactive = false))
            assertEquals(200, response.code)
            assertEquals(1, casLogins)
            assertEquals(1, detectCalls)
            assertEquals(1, authorizations)
            val parsed = LibraryPages.parseMyPage(response.text, response.url)
            val booked = assertIs<LibraryPages.MyPage.Booked>(parsed)
            assertEquals("${LibraryPages.BASE_URL}/my/?cancel=1&ri=12345", booked.info.actionUrls["取消预约"])
            assertEquals(
                io.ktor.http.Url("https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fwebvpn.xjtu.edu.cn%2Flogin%3Fcas_login%3Dtrue"),
                casPlainUrl(io.ktor.http.Url(wrappedCas)),
            )
        } finally {
            session.close()
        }
    }
}
