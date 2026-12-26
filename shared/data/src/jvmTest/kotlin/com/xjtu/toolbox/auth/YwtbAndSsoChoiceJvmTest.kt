package com.xjtu.toolbox.auth

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class YwtbAndSsoChoiceJvmTest {

    private fun fakeJwt(idToken: String): String {
        val header = Base64.UrlSafe.encode("""{"alg":"none"}""".encodeToByteArray()).trimEnd('=')
        val payload = Base64.UrlSafe.encode("""{"idToken":"$idToken"}""".encodeToByteArray()).trimEnd('=')
        return "$header.$payload.sig"
    }

    private fun htmlResponse(url: String, html: String, code: Int = 200): Response =
        Response.Builder()
            .request(Request.Builder().url(url).build())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("OK")
            .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
            .build()

    @Test
    fun `YwtbLogin retries once with TGC when initial response lacks ticket`() {
        val jwt = fakeJwt("tok-123")
        var calls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                calls++
                val req = chain.request()
                if (calls == 1) {
                    htmlResponse(req.url.toString(), "<html><form>auto-submit</form></html>")
                } else {
                    htmlResponse("https://ywtb.xjtu.edu.cn/?ticket=$jwt", "<html>ok</html>")
                }
            }
            .build()
        val login = YwtbLogin(session = client, visitorId = "fp-test", cachedRsaKey = "unused")
        val result = login.login()
        assertEquals(LoginState.SUCCESS, result.state)
        assertEquals(2, calls)
        assertEquals("tok-123", login.idToken)
    }

    @Test
    fun `YwtbLogin escalates SafetyVerify page encountered on retry`() {
        var calls = 0
        val safetyHtml = """
            <html><head><title>Safety Verify</title></head><body>
            <form id="fm1">
            <input type="hidden" name="secState" value="sec-1" />
            <input type="hidden" name="execution" value="exec-1" />
            <input type="hidden" name="_eventId" value="submit" />
            </form>
            </body></html>
        """.trimIndent()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                calls++
                val req = chain.request()
                if (calls == 1) {
                    htmlResponse(req.url.toString(), "<html>pending</html>")
                } else {
                    htmlResponse(req.url.toString(), safetyHtml)
                }
            }
            .build()
        val login = YwtbLogin(session = client, visitorId = "fp-test", cachedRsaKey = "unused")
        val result = login.login()
        assertEquals(LoginState.REQUIRE_MFA, result.state)
        assertEquals(MFAFlow.SAFETY_VERIFY, result.mfaContext?.flow)
        assertEquals(2, calls)
    }

    @Test
    fun `casLandingUrls resolves relative Location headers`() {
        val resp = Response.Builder()
            .request(Request.Builder().url("https://ywtb.xjtu.edu.cn/sso/callback").build())
            .protocol(Protocol.HTTP_1_1)
            .code(302)
            .message("Found")
            .header("Location", "/?ticket=rel-ticket")
            .body("".toResponseBody(null))
            .build()
        val resolved = resp.casLandingUrls().map { it.toString() }.toList()
        assertTrue("https://ywtb.xjtu.edu.cn/?ticket=rel-ticket" in resolved, "got $resolved")
    }

    @Test
    fun `XJTULogin SSO open handles account choice page without failing`() {
        val choiceHtml = """
            <html>
            <input type="hidden" name="execution" value="e1s1" />
            <div class="account-wrap"><div class="name">本科</div><el-radio class="checkbox-radio" label="u-undergrad"></el-radio></div>
            <div class="account-wrap"><div class="name">研究生</div><el-radio class="checkbox-radio" label="u-grad"></el-radio></div>
            </html>
        """.trimIndent()
        var secondBody = ""
        val jwt = fakeJwt("tok-choice")
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.method == "GET") {
                    htmlResponse(req.url.toString(), choiceHtml)
                } else {
                    val buf = okio.Buffer()
                    req.body?.writeTo(buf)
                    secondBody = buf.readUtf8()
                    htmlResponse("https://ywtb.xjtu.edu.cn/?ticket=$jwt", "<html>ok</html>")
                }
            }
            .build()
        val login = YwtbLogin(session = client, visitorId = "fp-test", cachedRsaKey = "unused")
        val first = login.login(accountType = XJTULogin.AccountType.UNDERGRADUATE)
        assertEquals(LoginState.REQUIRE_ACCOUNT_CHOICE, first.state)
        assertEquals(2, first.accountChoices?.size)

        val second = login.login(accountType = XJTULogin.AccountType.UNDERGRADUATE)
        assertEquals(LoginState.SUCCESS, second.state)
        assertTrue("useDefault=false" in secondBody, secondBody)
        assertTrue("username=u-undergrad" in secondBody, secondBody)
        assertEquals("tok-choice", login.idToken)
    }

    @Test
    fun `YwtbLogin still fails cleanly when retry also lacks ticket`() {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain -> htmlResponse(chain.request().url.toString(), "<html>no ticket</html>") }
            .build()
        val login = YwtbLogin(session = client, visitorId = "fp-test", cachedRsaKey = "unused")
        val ex = assertFailsWith<Exception> { login.login() }
        assertTrue(ex.message.orEmpty().contains("YWTB ticket"), "unexpected: ${ex.message}")
    }
}
