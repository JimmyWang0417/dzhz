package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.judge.QmsProtocol
import com.xjtu.toolbox.judge.QmsRequest
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class QmsGatewayTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
    private val publicKey by lazy {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        Base64.getEncoder().encodeToString(key.public.encoded)
    }

    private inner class Fixture(
        enabled: Boolean = true,
        val mode: String = SettingsStore.NETWORK_VPN,
        val viaVpn: Boolean = true,
        private val expireReads: Int = 0,
        private val redirect: HttpStatusCode = HttpStatusCode.Found,
    ) {
        var probes = 0
        var gateways = 0
        var logins = 0
        var reads = 0
        val writes = mutableListOf<Pair<HttpMethod, String>>()
        val session = CampusSession(
            Account("fixture", "synthetic", rsaPublicKey = publicKey, rsaKeyTime = System.currentTimeMillis()),
            MfaCoordinator(),
            CasClient.create(engine = MockEngine { request ->
                if (request.url == Url(CampusNetworkCheck.URL)) {
                    probes++
                    respond("""{"code":0,"data":false}""")
                } else {
                    assertFalse(viaVpn, "unexpected direct QMS request")
                    serve(this, request, request.url.toString())
                }
            }),
            networkMode = { mode },
            allSitesViaWebVpn = enabled,
            gatewayCodec = vpn,
            gatewayFactory = { policy ->
                assertTrue(viaVpn, "direct QMS must not create a gateway client")
                CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
                    assertTrue(request.url.isHttps)
                    assertEquals(WebVpnUrl.INSTITUTION, request.url.host)
                    val wire = request.url.toString()
                    val logical = if (wire == WebVpnUrl.LOGIN_URL) wire else assertNotNull(vpn.fromVpnUrl(wire))
                    serve(this, request, logical)
                })
            },
        )

        private fun serve(scope: MockRequestHandleScope, request: HttpRequestData, url: String): HttpResponseData = with(scope) {
            if (url.startsWith(QmsProtocol.BASE + "/api/")) {
                val referer = if (viaVpn) vpn.toVpnUrl(QmsProtocol.LOGIN_URL) else QmsProtocol.LOGIN_URL
                assertEquals(referer, request.headers[HttpHeaders.Referrer])
                assertEquals("XMLHttpRequest", request.headers["X-Requested-With"])
            }
            when (url) {
                WebVpnUrl.LOGIN_URL -> {
                    assertTrue(viaVpn)
                    assertEquals(HttpMethod.Get, request.method)
                    gateways++
                    respond("gateway ready")
                }
                "https://login.xjtu.edu.cn/cas/jwt/publicKey" -> respond(publicKey)
                QmsProtocol.LOGIN_URL -> {
                    assertEquals(HttpMethod.Get, request.method)
                    logins++
                    respond("landing")
                }
                QmsProtocol.TASKS_API -> {
                    assertEquals(HttpMethod.Get, request.method)
                    if (++reads <= expireReads) respond("", redirect, headersOf(HttpHeaders.Location, "/login"))
                    else respond("""{"data":[]}""")
                }
                QmsProtocol.BASE + QmsProtocol.submit.path("q-fixture"),
                QmsProtocol.BASE + QmsProtocol.recall.path("q-fixture") -> {
                    val body = assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes().decodeToString()
                    writes += request.method to body
                    respond("", redirect, headersOf(HttpHeaders.Location, "/login"))
                }
                else -> error("unexpected QMS request")
            }
        }

        suspend fun tasks() = session.qms(QmsRequest("GET", QmsProtocol.TASKS_PATH, null), interactive = true)
    }

    @Test fun offCampusQmsUsesTheGatewayOnlyWithTheSettingEnabled() = runTest {
        for (fixture in listOf(
            Fixture(),
            Fixture(mode = SettingsStore.NETWORK_AUTO),
            Fixture(enabled = false, viaVpn = false),
            Fixture(enabled = false, mode = SettingsStore.NETWORK_AUTO, viaVpn = false),
            Fixture(mode = SettingsStore.NETWORK_DIRECT, viaVpn = false),
        )) with(fixture) {
            try {
                assertEquals(200 to """{"data":[]}""", tasks())
                assertEquals(1, logins)
                assertEquals(1, reads)
                assertEquals(if (mode == SettingsStore.NETWORK_AUTO && viaVpn) 1 else 0, probes)
                assertEquals(if (viaVpn) 1 else 0, gateways)
                assertEquals(viaVpn, session.browserUsesGateway(LoginType.QMS))
            } finally { session.close() }
        }
    }

    @Test fun gatewayLoginExpiryRenewsAndReplaysTheReadAtMostOnce() = runTest {
        for (expirations in 1..2) with(Fixture(expireReads = expirations)) {
            try {
                if (expirations == 1) assertEquals(200, tasks().first)
                else assertFailsWith<AuthExpiredException> { tasks() }
                assertEquals(2, gateways)
                assertEquals(2, logins)
                assertEquals(2, reads)
                assertEquals(expirations == 1, session.browserUsesGateway(LoginType.QMS))
            } finally { session.close() }
        }
    }

    @Test fun redirectNeverReplaysSubmissionOrRecall() = runTest {
        for (status in listOf(HttpStatusCode.TemporaryRedirect, HttpStatusCode.PermanentRedirect)) {
            for (endpoint in listOf(QmsProtocol.submit, QmsProtocol.recall)) with(Fixture(redirect = status)) {
                try {
                    val json = if (endpoint == QmsProtocol.submit) """{"status":"ENABLED"}""" else """{"status":"DRAFT"}"""
                    val query = QmsRequest(endpoint.method, endpoint.path("q-fixture"), json)
                    assertFailsWith<AuthExpiredException> { session.qms(query, interactive = true) }
                    assertEquals(listOf(HttpMethod.parse(endpoint.method) to json), writes)
                    assertEquals(1, gateways)
                    assertEquals(1, logins)
                    assertFalse(session.browserUsesGateway(LoginType.QMS))
                } finally { session.close() }
            }
        }
    }
}
