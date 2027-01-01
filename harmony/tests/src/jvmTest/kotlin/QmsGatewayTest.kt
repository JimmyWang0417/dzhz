package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.judge.QmsProtocol
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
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

// Gateway-proxied QMS tests previously injected CampusSession(gatewayFactory = ...),
// which upstream/dev #1544 removed in favor of private CasClient.create() inside CampusSession.
// Direct-mode QMS channel behavior and QmsOrigins policy checks remain active here.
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
        val mode: String = SettingsStore.NETWORK_DIRECT,
        private val expireReads: Int = 0,
        private val redirect: HttpStatusCode = HttpStatusCode.Found,
    ) {
        var probes = 0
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
                    serve(this, request, request.url.toString())
                }
            }),
            networkMode = { mode },
            allSitesViaWebVpn = enabled,
            gatewayCodec = vpn,
        )

        private fun serve(scope: MockRequestHandleScope, request: HttpRequestData, url: String): HttpResponseData = with(scope) {
            if (url.startsWith(QmsProtocol.BASE + "/api/")) {
                assertEquals(QmsProtocol.LOGIN_URL, request.headers[HttpHeaders.Referrer])
                assertEquals("XMLHttpRequest", request.headers["X-Requested-With"])
            }
            when (url) {
                "https://login.xjtu.edu.cn/cas/jwt/publicKey" -> respond(publicKey)
                QmsProtocol.LOGIN_URL -> {
                    assertEquals(HttpMethod.Get, request.method)
                    logins++
                    respond("landing")
                }
                QmsProtocol.TASKS_API -> {
                    assertEquals(HttpMethod.Get, request.method)
                    if (++reads <= expireReads) respond("", redirect, headersOf(HttpHeaders.Location, "https://login.xjtu.edu.cn/cas/login"))
                    else respond("""{"data":[]}""")
                }
                QmsProtocol.BASE + QmsProtocol.submit.path("q-fixture"),
                QmsProtocol.BASE + QmsProtocol.recall.path("q-fixture") -> {
                    val body = assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes().decodeToString()
                    writes += request.method to body
                    respond("", redirect, headersOf(HttpHeaders.Location, "https://login.xjtu.edu.cn/cas/login"))
                }
                else -> error("unexpected QMS request")
            }
        }

        suspend fun tasks() = session.channel(LoginType.QMS, interactive = true).read(
            CasRequest(QmsProtocol.TASKS_API, mapOf("Referer" to QmsProtocol.LOGIN_URL, "X-Requested-With" to "XMLHttpRequest")),
        )
    }

    @Test fun directQmsUsesConfiguredModeWithoutOpeningGateway() = runTest {
        for (fixture in listOf(
            Fixture(enabled = false),
            Fixture(enabled = false, mode = SettingsStore.NETWORK_AUTO),
            Fixture(mode = SettingsStore.NETWORK_DIRECT),
        )) with(fixture) {
            try {
                val reply = tasks()
                assertEquals(200, reply.code)
                assertEquals("""{"data":[]}""", reply.text)
                assertEquals(1, logins)
                assertEquals(1, reads)
                assertEquals(0, probes)
                assertFalse(session.browserUsesGateway(LoginType.QMS))
            } finally { session.close() }
        }
    }

    @Test fun loginExpiryRenewsAndReplaysTheReadAtMostOnce() = runTest {
        for (expirations in 1..2) with(Fixture(expireReads = expirations)) {
            try {
                if (expirations == 1) assertEquals(200, tasks().code)
                else assertFailsWith<AuthExpiredException> { tasks() }
                assertEquals(2, logins)
                assertEquals(2, reads)
            } finally { session.close() }
        }
    }

    @Test fun redirectNeverReplaysSubmissionOrRecall() = runTest {
        for (status in listOf(HttpStatusCode.TemporaryRedirect, HttpStatusCode.PermanentRedirect)) {
            for (endpoint in listOf(QmsProtocol.submit, QmsProtocol.recall)) with(Fixture(redirect = status)) {
                try {
                    val json = if (endpoint == QmsProtocol.submit) """{"status":"ENABLED"}""" else """{"status":"DRAFT"}"""
                    val url = QmsProtocol.BASE + endpoint.path("q-fixture")
                    val req = CasRequest(url, mapOf("Referer" to QmsProtocol.LOGIN_URL, "X-Requested-With" to "XMLHttpRequest"), json = json)
                    assertFailsWith<AuthExpiredException> {
                        session.channel(LoginType.QMS, interactive = true).send(req, SiteCall.SUBMIT, method = endpoint.method)
                    }
                    assertEquals(listOf(HttpMethod.parse(endpoint.method) to json), writes)
                    assertEquals(1, logins)
                    assertFalse(session.browserUsesGateway(LoginType.QMS))
                } finally { session.close() }
            }
        }
    }
}
