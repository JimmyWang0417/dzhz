package com.xjtu.toolbox.auth

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.Url
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.http.parseQueryString
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import javax.crypto.Cipher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.json.Json

class CasAuthenticationTest {
    @Test
    fun jwxtSubmitsTheCasFormWithAnRsaEncryptedPasswordAndFollowsTheLandingAsGet() =
        withMockCas({
            openLoginPage()
            get(PUBLIC_KEY_URL) { request ->
                assertTrue(request.headers[HttpHeaders.Referrer] == LOGIN_URL, "Public key request lost the CAS referrer")
                respond(publicKey)
            }
            post(LOGIN_URL) { request ->
                val form = assertEncryptedCredentials(request)
                assertFields(
                    form,
                    "execution" to "synthetic&step+1",
                    "_eventId" to "submit",
                    "submit1" to "Login1",
                    "fpVisitorId" to VISITOR,
                    "captcha" to "",
                    "currentMenu" to "1",
                    "failN" to "0",
                    "mfaState" to "",
                    "geolocation" to "",
                    "trustAgent" to "",
                )
                redirectTo(LANDING_URL)
            }
            get(LANDING_URL) { respond("Synthetic JWXT landing") }
        }) { client ->
            val login = JwxtLogin(session = client, visitorId = VISITOR)
            val result = login.login(USERNAME, PASSWORD)

            assertEquals(LoginState.SUCCESS, result.state)
            assertTrue(login.hasLogin)
            assertSame(login.client, result.session)
        }

    @Test
    fun casUnauthorizedInvalidatesTheWrongPasswordAndBlocksResubmission() = runTest {
        try {
            withMockCas({
                openLoginPage()
                post(LOGIN_URL) { request ->
                    assertEncryptedCredentials(request, username = WRONG_USERNAME, password = WRONG_PASSWORD)
                    respond("", HttpStatusCode.Unauthorized)
                }
            }) { client ->
                val login = newLogin(client)
                val error = assertFailsWith<PasswordInvalidatedException> {
                    login.authenticate(username = WRONG_USERNAME, password = WRONG_PASSWORD)
                }

                assertEquals(SITE_NAME, error.siteName)
                assertFalse(login.hasLogin)
                assertFailsWith<CasGate.ThrottledException> { login.login(WRONG_USERNAME, WRONG_PASSWORD) }
            }
        } finally {
            CasGate.forgetRejected(WRONG_USERNAME)
            CasGate.recordSuccess()
        }
    }

    @Test
    fun jwxtUnauthorizedDoesNotInvalidateCasCredentials() =
        withMockCas({
            openLoginPage()
            post(LOGIN_URL) { redirectTo(LANDING_URL) }
            get(LANDING_URL) { respond("", HttpStatusCode.Unauthorized) }
        }) { client ->
            val login = newLogin(client)
            val result = login.login(USERNAME, PASSWORD)

            assertEquals(LoginState.FAIL, result.state)
            assertFalse(result.credentialRejected)
            assertFalse(login.hasLogin)
        }

    @Test
    fun rejectsCrossOriginRedirectsThatWouldReplayThePasswordForm() {
        for (status in listOf(HttpStatusCode.TemporaryRedirect, HttpStatusCode.PermanentRedirect)) {
            withMockCas({
                openLoginPage()
                post(LOGIN_URL) { request ->
                    assertEncryptedCredentials(request)
                    redirectTo(LANDING_URL, status)
                }
            }) { client ->
                val login = newLogin(client)
                val error = assertFailsWith<IOException> { login.login(USERNAME, PASSWORD) }
                assertEquals("认证请求不能跨站重发", error.message)
                assertFalse(login.hasLogin)
            }
        }
    }

    @Test
    fun rejectsPlainHttpAndUnapprovedHostsAfterPasswordSubmission() {
        for (destination in listOf("http://login.xjtu.edu.cn/cas/fixture", "https://redirect.invalid/fixture")) {
            withMockCas({
                openLoginPage()
                post(LOGIN_URL) { request ->
                    assertEncryptedCredentials(request)
                    redirectTo(destination)
                }
            }) { client ->
                val login = newLogin(client)
                val error = assertFailsWith<IOException> { login.login(USERNAME, PASSWORD) }
                assertEquals("认证跳转地址无效", error.message)
                assertFalse(login.hasLogin)
            }
        }
    }

    @Test
    fun casCookiesStayWithTheOwningHostAndClient() =
        withMockCas({
            get(LOGIN_URL) { request ->
                assertTrue(request.headers[HttpHeaders.Cookie].isNullOrEmpty(), "Fresh client sent a cookie")
                respond("", headers = headersOf(HttpHeaders.SetCookie, "TGC=synthetic-session; Path=/; Secure; HttpOnly"))
            }
            get(CAS_SUBDOMAIN_URL) { request ->
                assertTrue(request.headers[HttpHeaders.Cookie].isNullOrEmpty(), "Host-only CAS cookie reached a subdomain")
                respond("")
            }
            get(LOGIN_URL) { request ->
                assertTrue(request.headers[HttpHeaders.Cookie] == "TGC=synthetic-session", "CAS cookie was not retained")
                respond("")
            }
        }) { first ->
            first.casCall(CasRequest(LOGIN_URL))
            first.casCall(CasRequest(CAS_SUBDOMAIN_URL))

            withMockCas({
                get(LOGIN_URL) { request ->
                    assertTrue(request.headers[HttpHeaders.Cookie].isNullOrEmpty(), "CAS cookie reached another client")
                    respond("")
                }
            }) { second ->
                second.casCall(CasRequest(LOGIN_URL))
            }

            first.casCall(CasRequest(LOGIN_URL))
        }

    @Test
    fun leavingThePageCancelsOnlyTheInFlightCasCall() = runTest {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        withMockCas({
            get(LOGIN_URL) {
                started.complete(Unit)
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            }
            get(LOGIN_URL) { respond("next request") }
        }) { client ->
            val attempt = async(Dispatchers.IO) {
                client.withCasCaller { client.forSite { false }.casCall(CasRequest(LOGIN_URL)) }
            }
            started.await()
            attempt.cancel()
            stopped.await()
            assertFailsWith<CancellationException> { attempt.await() }
            client.withCasCaller {
                assertEquals("next request", client.casCall(CasRequest(LOGIN_URL)).casText())
            }
        }
    }

    @Test
    fun cancellingAQueuedLoginDoesNotStrandTheCredentialGate() = runTest {
        val gate = CasLock(true)
        val waiting = CompletableDeferred<Unit>()
        withMockCas({}) { client ->
            gate.lock()
            try {
                val attempt = async(Dispatchers.IO) {
                    client.withCasCaller {
                        waiting.complete(Unit)
                        gate.lock(client)
                        try { error("cancelled waiter entered gate") } finally { gate.unlock() }
                    }
                }
                waiting.await()
                attempt.cancel()
                assertFailsWith<CancellationException> { attempt.await() }
            } finally {
                gate.unlock()
            }
            gate.lock(client)
            gate.unlock()
        }
    }

    @Test
    fun closingTheSessionPropagatesCancellationWhileSendingAnMfaCode() = runTest {
        val mfa = MfaCoordinator()
        val detach = mfa.attachMfaHost()
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        try {
            withMockCas({
                openLoginPage(mfaEnabled = true)
                detectMfa()
                get(MFA_PHONE_URL) { respond(phoneResponse) }
                post(MFA_SEND_URL) {
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        stopped.complete(Unit)
                    }
                }
            }) { client ->
                val login = newLogin(client)
                val attempt = async(Dispatchers.IO) { login.authenticate(mfa = mfa) }
                started.await()
                client.close()

                assertFailsWith<CancellationException> { attempt.await() }
                stopped.await()
                assertFalse(login.hasLogin)
                assertNull(mfa.activeMfaRequest.value)
            }
        } finally {
            detach()
        }
    }

    @Test
    fun silentMfaStopsAfterDetectionWithoutSendingSmsOrPrompting() = runTest {
        val mfa = MfaCoordinator()
        withMockCas({
            openLoginPage(mfaEnabled = true)
            detectMfa()
        }) { client ->
            val login = newLogin(client)
            val error = assertFailsWith<MfaRequiredException> { login.authenticate(mfa = mfa, silent = true) }

            assertEquals(SITE_NAME, error.siteName)
            assertFalse(login.hasLogin)
            assertNull(mfa.activeMfaRequest.value)
            assertFalse(mfa.awaitingMfaInput.value)
        }
    }

    @Test
    fun interactiveMfaSendsOnceAndRetriesARejectedCodeBeforeResumingLogin() = runTest {
        val mfa = MfaCoordinator()
        val dialog: MfaDialogSource = mfa
        val detach = dialog.attachMfaHost()
        try {
            withMockCas({
                openLoginPage(mfaEnabled = true)
                detectMfa()
                sendMfaCode()
                validateMfaCode("000000", """{"code":1,"message":"Synthetic rejection"}""")
                validateMfaCode()
                post(LOGIN_URL) { request ->
                    val form = assertEncryptedCredentials(request)
                    assertFields(form, "execution" to "synthetic&step+1", "mfaState" to MFA_STATE, "trustAgent" to "true")
                    redirectTo(LANDING_URL)
                }
                get(LANDING_URL) { respond("Synthetic JWXT landing") }
            }) { client ->
                val login = newLogin(client)
                val attempt = launch { login.authenticate(mfa = mfa) }
                val prompt = dialog.activeMfaRequest.filterNotNull().first()
                assertSame<MfaDialogRequest?>(mfa.activeMfaRequest.value, prompt)
                assertEquals(SITE_NAME, prompt.siteName)
                assertEquals(MFAFlow.MFA_DETECT, checkNotNull(mfa.activeMfaRequest.value).mfaContext.flow)
                assertTrue(mfa.awaitingMfaInput.value)

                assertTrue(prompt.submit("000000"))
                prompt.rejections.first { it == 1 }
                assertSame<MfaDialogRequest?>(prompt, mfa.activeMfaRequest.value)
                assertTrue(prompt.submit(MFA_CODE))
                attempt.join()

                assertTrue(login.hasLogin)
                assertNull(mfa.activeMfaRequest.value)
                assertFalse(mfa.awaitingMfaInput.value)
            }
        } finally {
            detach()
        }
    }

    @Test
    fun cancellingTheMfaPromptStopsBeforeCodeValidationOrPasswordResubmission() = runTest {
        val mfa = MfaCoordinator()
        val dialog: MfaDialogSource = mfa
        val detach = dialog.attachMfaHost()
        try {
            withMockCas({
                openLoginPage(mfaEnabled = true)
                detectMfa()
                sendMfaCode()
            }) { client ->
                val login = newLogin(client)
                val attempt = launch {
                    val error = assertFailsWith<MfaCancelledException> { login.authenticate(mfa = mfa) }
                    assertEquals(SITE_NAME, error.siteName)
                }
                val prompt = dialog.activeMfaRequest.filterNotNull().first()
                assertSame<MfaDialogRequest?>(mfa.activeMfaRequest.value, prompt)
                assertEquals(SITE_NAME, prompt.siteName)
                assertTrue(prompt.cancel())
                attempt.join()

                assertFalse(login.hasLogin)
                assertNull(mfa.activeMfaRequest.value)
                assertFalse(mfa.awaitingMfaInput.value)
            }
        } finally {
            detach()
        }
    }

    @Test
    fun safetyVerifyPostsTheHiddenFormToTheOriginalUrlWithoutSendingSmsAgain() = runTest {
        // The dialog obtains the phone number on Dispatchers.IO. Keep the login's
        // MFA timeout on a real clock as well, so virtual time cannot outrun that call.
        withContext(Dispatchers.Default) {
            val mfa = MfaCoordinator()
            val dialog: MfaDialogSource = mfa
            val detach = dialog.attachMfaHost()
            try {
                withMockCas({
                    get(JWXT_URL) { redirectTo(SAFETY_URL) }
                    get(SAFETY_URL) { respond(safetyPage) }
                    get("$CAS_ORIGIN/cas/sec/initByType/securephone?state=$MFA_STATE") { respond(phoneResponse) }
                    validateMfaCode()
                    post(SAFETY_URL) { request ->
                        assertTrue(request.headers[HttpHeaders.Referrer] == SAFETY_URL, "Safety form lost its referrer")
                        val form = readForm(request)
                        assertFields(
                            form,
                            "secState" to MFA_STATE,
                            "execution" to "synthetic-safety-step",
                            "_eventId" to "syntheticVerify",
                            "submit" to "SyntheticLogin",
                            "geolocation" to "",
                            "fpVisitorId" to VISITOR,
                        )
                        assertFalse(form.contains("password"), "Safety form contained a password")
                        assertFalse(form.contains("username"), "Safety form contained a username")
                        respond("Synthetic CAS confirmation")
                    }
                    get(JWXT_URL) { respond("Synthetic JWXT landing") }
                }) { client ->
                    val login = newLogin(client)
                    val attempt = launch { login.authenticate(mfa = mfa) }
                    val prompt = dialog.activeMfaRequest.filterNotNull().first()
                    assertSame<MfaDialogRequest?>(mfa.activeMfaRequest.value, prompt)
                    assertEquals(SITE_NAME, prompt.siteName)
                    assertEquals(MFAFlow.SAFETY_VERIFY, checkNotNull(mfa.activeMfaRequest.value).mfaContext.flow)
                    assertTrue(prompt.getPhoneNumber() == MASKED_PHONE)
                    assertTrue(prompt.submit(MFA_CODE))
                    attempt.join()

                    assertTrue(login.hasLogin)
                    assertNull(mfa.activeMfaRequest.value)
                    assertFalse(mfa.awaitingMfaInput.value)
                }
            } finally {
                detach()
            }
        }
    }

    private suspend fun JwxtLogin.authenticate(
        username: String = USERNAME,
        password: String = PASSWORD,
        mfa: MfaCoordinator? = null,
        silent: Boolean = false,
    ) = authenticateSite(
        username = username,
        password = password,
        siteKey = "jwxt",
        siteName = SITE_NAME,
        accountType = XJTULogin.AccountType.POSTGRADUATE,
        silentLogin = silent,
        mfa = mfa,
        checkSession = {},
    )

    private fun newLogin(client: CasClient) =
        JwxtLogin(session = client, visitorId = VISITOR, cachedRsaKey = publicKey)

    private fun MockCas.openLoginPage(mfaEnabled: Boolean = false) {
        get(JWXT_URL) { redirectTo(LOGIN_URL) }
        get(LOGIN_URL) {
            respond(
                """
                <form id="fm1"><input type="hidden" name="execution" value="synthetic&amp;step+1"></form>
                <script>const mfaEnabled = $mfaEnabled</script>
                """.trimIndent()
            )
        }
    }

    private fun MockCas.detectMfa() {
        post("$CAS_ORIGIN/cas/mfa/detect") { request ->
            assertFields(assertEncryptedCredentials(request), "fpVisitorId" to VISITOR)
            respond("""{"data":{"state":"$MFA_STATE","need":true}}""")
        }
    }

    private fun MockCas.sendMfaCode() {
        get(MFA_PHONE_URL) { respond(phoneResponse) }
        post(MFA_SEND_URL) { request ->
            assertJson(request, """{"gid":"$MFA_GID"}""")
            respond("""{"code":0}""")
        }
    }

    private fun MockCas.validateMfaCode(
        code: String = MFA_CODE,
        response: String = """{"code":0,"data":{"status":"2"}}""",
    ) {
        post("$CAS_ORIGIN/attest/api/guard/securephone/valid") { request ->
            assertJson(request, """{"gid":"$MFA_GID","code":"$code"}""")
            respond(response)
        }
    }

    private fun assertEncryptedCredentials(
        request: HttpRequestData,
        username: String = USERNAME,
        password: String = PASSWORD,
    ): Parameters {
        val form = readForm(request)
        assertFields(form, "username" to username)
        val field = form.getAll("password")?.singleOrNull().orEmpty()
        assertTrue(field.startsWith("__RSA__"), "CAS password field lacked its RSA marker")
        assertFalse(form.entries().any { (_, values) -> values.any { password in it } }, "CAS form contained plaintext")
        val decrypted = runCatching {
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.DECRYPT_MODE, rsaKeys.private)
            cipher.doFinal(Base64.getDecoder().decode(field.removePrefix("__RSA__")))
        }.getOrNull()
        try {
            assertTrue(decrypted?.decodeToString() == password, "CAS password did not decrypt to the fixture password")
        } finally {
            decrypted?.fill(0)
        }
        return form
    }

    private fun readForm(request: HttpRequestData): Parameters {
        assertTrue(
            request.body.contentType?.withoutParameters() == ContentType.Application.FormUrlEncoded,
            "Expected a form-encoded request",
        )
        return parseQueryString(readBody(request))
    }

    private fun assertFields(form: Parameters, vararg fields: Pair<String, String>) {
        for ((name, value) in fields) {
            assertTrue(form.getAll(name) == listOf(value), "Unexpected value or field count for $name")
        }
    }

    private fun assertJson(request: HttpRequestData, expected: String) {
        assertTrue(request.body.contentType?.withoutParameters() == ContentType.Application.Json, "Expected JSON")
        val actual = runCatching { Json.parseToJsonElement(readBody(request)) }.getOrNull()
        assertTrue(actual == Json.parseToJsonElement(expected), "Unexpected MFA request fields")
    }

    private fun readBody(request: HttpRequestData): String =
        assertNotNull(request.body as? OutgoingContent.ByteArrayContent, "Expected a byte-array request body")
            .bytes().decodeToString()

    private fun MockRequestHandleScope.redirectTo(url: String, status: HttpStatusCode = HttpStatusCode.Found) =
        respond("", status, headersOf(HttpHeaders.Location, url))

    private inline fun withMockCas(setup: MockCas.() -> Unit, test: (CasClient) -> Unit) {
        MockCas().use { mock ->
            mock.setup()
            test(mock.client)
            mock.assertComplete()
        }
    }

    private class MockCas : AutoCloseable {
        private class Exchange(
            val method: HttpMethod,
            val url: Url,
            val reply: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
        )

        private val pending = ConcurrentLinkedQueue<Exchange>()
        val client = CasClient.create(engine = MockEngine { request ->
            val expected = assertNotNull(pending.poll(), "Unexpected mock CAS request")
            assertEquals(expected.method, request.method)
            assertEquals(com.xjtu.toolbox.network.APP_UA, request.headers[HttpHeaders.UserAgent])
            assertTrue(expected.url == request.url, "Unexpected mock CAS request URL")
            if (request.method == HttpMethod.Get) {
                assertTrue(request.body is OutgoingContent.NoContent, "GET carried a request body")
            }
            expected.reply(this, request)
        })

        fun get(url: String, reply: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) {
            pending.add(Exchange(HttpMethod.Get, Url(url), reply))
        }

        fun post(url: String, reply: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) {
            pending.add(Exchange(HttpMethod.Post, Url(url), reply))
        }

        fun assertComplete() = assertEquals(0, pending.size, "Expected mock CAS requests were not sent")

        override fun close() = client.close()
    }

    private companion object {
        // Production hostnames are matched only inside MockEngine.
        const val JWXT_URL = XJTULogin.JWXT_URL
        const val CAS_ORIGIN = "https://login.xjtu.edu.cn"
        const val LOGIN_URL = "$CAS_ORIGIN/cas/login?service=synthetic"
        const val CAS_SUBDOMAIN_URL = "https://synthetic.login.xjtu.edu.cn/cas/fixture"
        const val PUBLIC_KEY_URL = "$CAS_ORIGIN/cas/jwt/publicKey"
        const val LANDING_URL = "$JWXT_URL?ticket=synthetic-ticket"
        const val SAFETY_URL = "$CAS_ORIGIN/cas/sec/verify?flow=synthetic"
        const val USERNAME = "synthetic+student"
        const val PASSWORD = "synthetic-密碼+&="
        const val WRONG_USERNAME = "synthetic-wrong-password-user"
        const val WRONG_PASSWORD = "synthetic-invalid-password"
        const val VISITOR = "synthetic-visitor"
        const val SITE_NAME = "合成教务"
        const val MFA_STATE = "synthetic-state"
        const val MFA_PHONE_URL = "$CAS_ORIGIN/cas/mfa/initByType/securephone?state=$MFA_STATE"
        const val MFA_SEND_URL = "$CAS_ORIGIN/attest/api/guard/securephone/send"
        const val MFA_GID = "synthetic-gid"
        const val MASKED_PHONE = "***-***-0000"
        const val MFA_CODE = "123456"

        val rsaKeys by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
        val publicKey by lazy {
            val der = Base64.getEncoder().encodeToString(rsaKeys.public.encoded)
            "-----BEGIN PUBLIC KEY-----\n$der\n-----END PUBLIC KEY-----"
        }
        val phoneResponse = """{"code":0,"data":{"gid":"$MFA_GID","securePhone":"$MASKED_PHONE"}}"""
        val safetyPage = """
            <title>Safety Verify</title>
            <form id="fm1">
                <input type="hidden" name="secState" value="$MFA_STATE">
                <input type="hidden" name="execution" value="synthetic-safety-step">
                <input type="hidden" name="_eventId" value="syntheticVerify">
                <input type="hidden" name="submit" value="SyntheticLogin">
            </form>
        """.trimIndent()
    }
}
