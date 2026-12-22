package com.xjtu.toolbox.auth

import com.xjtu.toolbox.judge.QmsProtocol
import com.xjtu.toolbox.judge.QmsRequest
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class QmsOriginsTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
    private val policy = QmsOrigins(vpn)
    private val login = QmsProtocol.LOGIN_URL
    private val submit = "/api/quality/more-survey/responses/R-1"
    private val recall = "/api/quality/student-evaluation/surveys/R-1/status"
    private val groups = "/api/quality/tasks/T.1/student-evaluation/grouped-courses?status=DRAFT&page=0&size=1000&tableMode=CARD"

    @Test fun requestsBindTheExactMethodBodyAndQueryToEachEndpoint() {
        for ((path, method) in listOf(
            QmsProtocol.TASKS_PATH to "GET", groups to "GET", groups.replace("DRAFT", "ENABLED") to "GET",
            "/api/quality/responses/R~a_1" to "GET", submit to "PUT", recall to "PATCH",
        )) {
            val body = if (method == "GET") null else "{}"
            val query = QmsRequest(method, path, body)
            val url = Url(query.request.url)
            val wire = assertNotNull(policy.wire(url))
            assertEquals(WebVpnUrl.INSTITUTION, wire.host)
            assertEquals(url, policy.logical(wire))
            assertEquals(method != "GET", policy.canPost(url))
            assertFailsWith<IllegalArgumentException> { QmsRequest(method, path, if (body == null) "{}" else null) }
            for (wrong in listOf("GET", "POST", "PUT", "PATCH", "DELETE") - method) {
                assertFailsWith<IllegalArgumentException> { QmsRequest(wrong, path, if (wrong == "GET") null else "{}") }
            }
        }
        for (path in listOf(
            "/api/quality/other", "/api/quality/responses/", "/api/quality/responses/a%2Fb",
            "/api/quality/responses/a..b", "$groups&status=ENABLED", groups.replace("DRAFT", "OTHER"),
            groups.replace("page=0", "page=2"), "$submit?other=1", "$recall/extra",
        )) {
            assertFailsWith<IllegalArgumentException> { QmsRequest("GET", path, null) }
            assertNull(policy.wire(Url(QmsProtocol.BASE + path)))
        }
    }

    @Test fun loginAndRedirectsStayOnTheApprovedLogicalOrigins() {
        for (raw in listOf(login, "$login?ticket=ST-fixture")) {
            val url = Url(raw)
            assertEquals(url, policy.logical(assertNotNull(policy.wire(url))))
            assertFalse(policy.canPost(url))
        }
        for (raw in listOf(
            "$login?ticket=a&ticket=b", "$login?ticket=a&next=other", "$login#fragment",
            login.replace("https:", "http:"), login.replace(".cn/", ".cn:444/"),
            login.replace("qms.", "other."), "https://login.xjtu.edu.cn$submit",
        )) {
            assertNull(policy.wire(Url(raw)))
            assertNull(policy.wire(Url(vpn.toVpnUrl(raw))))
        }
        val url = Url(QmsProtocol.TASKS_API)
        val wire = assertNotNull(policy.wire(url))
        val headers = policy.redirectHeaders(url, wire, headersOf(HttpHeaders.Location, "/cas/login"))
        assertTrue(policy.requiresLogin(CasResponse(url, 302, byteArrayOf(), headers)))
        assertFailsWith<CasOriginRejected> {
            policy.redirectHeaders(url, wire, headersOf(HttpHeaders.Location, vpn.toVpnUrl("https://other.xjtu.edu.cn/")))
        }
        assertNull(policy.header(HttpHeaders.Cookie, "other=fixture"))
        assertNull(policy.header(HttpHeaders.Authorization, "fixture"))
    }

    @Test fun gatewayPreservesTheBusinessHeadersWithoutFollowingWriteRedirects() = runTest {
        val sent = mutableListOf<HttpMethod>()
        val client = CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
            sent += request.method
            assertEquals(vpn.toVpnUrl(login), request.headers[HttpHeaders.Referrer])
            assertEquals("application/json, text/plain, */*", request.headers[HttpHeaders.Accept])
            assertEquals("XMLHttpRequest", request.headers["X-Requested-With"])
            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, vpn.toVpnUrl(login)))
        })
        try {
            for ((method, path) in listOf(HttpMethod.Put to submit, HttpMethod.Patch to recall)) {
                val query = QmsRequest(method.value, path, "{}")
                val response = client.exchange(query.request, followRedirects = false, bodyMethod = method)
                assertEquals(307, response.code)
                assertEquals(Url(query.request.url), response.casUrl)
            }
            assertEquals(listOf(HttpMethod.Put, HttpMethod.Patch), sent)
        } finally { client.close() }
    }
}
