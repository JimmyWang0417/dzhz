package com.xjtu.toolbox.auth

import com.xjtu.toolbox.library.*
import com.xjtu.toolbox.library.LibraryRequest.Mode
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
}
