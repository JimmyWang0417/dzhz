package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class KtorSilentProfileTest {
    @Test fun automaticHelloProfileStopsAtMfaWithoutPromptOrCodeRequest() = runBlocking {
        val mfa = MfaCoordinator()
        val hosts = mutableListOf<String>()
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val publicKey = Base64.getEncoder().encodeToString(key.public.encoded)
        val login = "https://login.xjtu.edu.cn/cas/login?service=synthetic"
        val safety = """<title>Safety Verify</title><form id="fm1">
            <input name="execution" value="synthetic">
            <input name="secState" value="synthetic">
            <input name="_eventId" value="submit">
            </form>"""
        val client = CasClient.create(engine = MockEngine { request ->
            // The login client may fetch the service key before classifying the CAS form.
            if (request.method == HttpMethod.Get && request.url == Url("https://login.xjtu.edu.cn/cas/jwt/publicKey")) {
                return@MockEngine respond(publicKey)
            }
            hosts += request.url.host
            when {
                request.url.host == "org.xjtu.edu.cn" ->
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, login))
                request.url == Url(login) -> respond(safety)
                else -> error("Unexpected silent profile request: ${request.method.value} ${request.url.host}${request.url.encodedPath} after $hosts")
            }
        })
        val account = Account("synthetic-account", "synthetic-password", fpVisitorId = "synthetic-visitor")
        val session = CampusSession(account, mfa, client)
        val detach = mfa.attachMfaHost()
        try {
            withTimeout(5_000) {
                assertFailsWith<MfaRequiredException> { session.helloProfile() }
            }
            assertEquals(listOf("org.xjtu.edu.cn", "login.xjtu.edu.cn"), hosts)
            assertNull(mfa.activeMfaRequest.value)
            assertFalse(mfa.awaitingMfaInput.value)
        } finally {
            detach()
            session.close()
        }
    }
}
