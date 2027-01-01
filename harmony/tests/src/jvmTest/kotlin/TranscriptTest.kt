package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.dzpz.DzpzDocuments
import com.xjtu.toolbox.dzpz.LinkageResult
import com.xjtu.toolbox.dzpz.SubmitResult
import com.xjtu.toolbox.dzpz.TranscriptApiCore
import com.xjtu.toolbox.dzpz.TranscriptSource
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import io.ktor.http.parseQueryString
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException

class TranscriptTest {
    @Test
    fun sharedWorkflowPreservesTheFormsAndDownloadsUnmodifiedPdfBytes() = runBlocking {
        val exchanges = mutableListOf<String>()
        val pdf = pdfOfSize(8 * 1024 * 1024 + 1)
        withTranscript(handler = { request ->
            val path = request.url.encodedPath
            exchanges += path
            when (path) {
                "/login/Login.jsp" -> if (request.url.parameters["code"] == null) {
                    assertNull(request.headers[HttpHeaders.Cookie])
                    respond("", HttpStatusCode.Found, headersOf(
                        HttpHeaders.Location to listOf("/login/Login.jsp?code=fixture"),
                        HttpHeaders.SetCookie to listOf("oauth2_redirect_uri=fixture; Path=/; Secure"),
                    ))
                } else {
                    assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "oauth2_redirect_uri=fixture")
                    respond("", HttpStatusCode.Found, headersOf(
                        HttpHeaders.Location to listOf("/wui/index.html"),
                        HttpHeaders.SetCookie to listOf("loginidweaver=17; Path=/; Secure; HttpOnly"),
                    ))
                }
                "/wui/index.html" -> respond("fixture")
                LOAD -> {
                    val form = request.form()
                    when {
                        form["iscreate"] == "1" -> {
                            assertEquals("29", form["workflowid"])
                            assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "loginidweaver=17")
                            respond(createForm)
                        }
                        form["sessionkey"] == "create-session" -> respond(reloadForm("70"))
                        else -> {
                            assertEquals("forward-session", form["sessionkey"])
                            respond(downloadInfo)
                        }
                    }
                }
                LINKAGE -> {
                    val form = request.form()
                    assertEquals("17", form["f_weaver_belongto_userid"])
                    assertEquals("fixture-linkage", form["linkageUUID"])
                    if (form["linkageid"] == "43,64") {
                        assertEquals("17", form["field7250"])
                        assertEquals("", form["field7243"])
                        respond("""{"assignInfo_64":{"changeValue":{"field7237":{"value":"synthetic-id"},"field7536":{"value":"2025"}}}}""")
                    } else {
                        assertEquals("2", form["field7243"])
                        respond("""{"assignInfo_43":{"changeValue":{"field7247":{"value":"template+test"},"field7241":{"value":"分类"}}}}""")
                    }
                }
                OPERATION -> {
                    val form = request.form()
                    if (form["src"] == "save") {
                        assertEquals("synthetic-id", form["field7237"])
                        assertEquals("template+test", form["field7247"])
                        assertEquals("2025", form["field7536"])
                        assertEquals("fixture + 申请", form["requestname"])
                        assertEquals("", form["field7244"])
                        assertEquals("101", form["17_29_addrequest_submit_token"])
                        respond("""{"data":{"type":"SUCCESS","resultInfo":{"requestid":12,"sessionkey":"create-session"},"submitParams":{"17_29_addrequest_submit_token":102}}}""")
                    } else {
                        assertEquals("submit", form["src"])
                        assertEquals("70", form["field7244"])
                        assertEquals("fixture auth", form["authStr"])
                        assertEquals("103", form["17_12_request_submit_token"])
                        respond("""{"data":{"type":"SUCCESS","resultInfo":{"sessionkey":"forward-session"},"submitParams":{"17_12_request_submit_token":104}}}""")
                    }
                }
                GENERATE -> {
                    val form = request.form()
                    assertEquals("12", form["reqid"])
                    assertEquals("2", form["cjdlx"])
                    assertEquals("17", form["uid"])
                    assertEquals("", form["cjdwj"])
                    respond("ok")
                }
                CHECK -> {
                    assertEquals("2026-01-02", request.form()["sqrq"])
                    respond("1")
                }
                "/weaver/file/download" -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("$ORIGIN/spa/workflow/static4form/index.html", request.headers["Referer"])
                    assertEquals("fixture+value", request.url.parameters["ticket"])
                    respond(pdf)
                }
                else -> error("Unexpected fixture path: $path")
            }
        }) { _, source ->
            val form = source.loadCreateForm(DzpzDocuments.TRANSCRIPT.workflowId)
            assertEquals(listOf(2), form.typeOptions.map { it.value })
            val linkage = source.getLinkageData(form, 2)
            val first = source.submitCreate(form, linkage, 2)
            assertEquals(SubmitResult(12, "create-session", 102), first)
            source.generatePreviewPdf(form.workflowId, 2, first.requestId)
            val second = source.reloadAndForward(form, first, 2)
            assertEquals(SubmitResult(12, "forward-session", 104), second)
            val info = source.getDownloadInfo(second)
            assertEquals("合成成绩单.pdf", info.filename)
            assertContentEquals(pdf, source.downloadPdf(info.downloadUrl))
        }
        assertEquals(
            listOf("/login/Login.jsp", "/login/Login.jsp", "/wui/index.html", LOAD, LINKAGE, LINKAGE,
                OPERATION, GENERATE, LOAD, CHECK, OPERATION, LOAD, "/weaver/file/download"),
            exchanges,
        )
    }

    @Test
    fun anonymousProbeRetriesOAuthAndTheDownloadInfoUsesTheOriginalFallback() = runBlocking {
        var attempts = 0
        var probes = 0
        withTranscript(handler = { request ->
            when (request.url.encodedPath) {
                "/login/Login.jsp" -> {
                    attempts++
                    respond("fixture")
                }
                "/api/system/info/getOSinfo" -> {
                    assertEquals("$ORIGIN/wui/index.html", request.headers["Referer"])
                    assertNotNull(request.url.parameters["__random__"])
                    respond(if (++probes == 1) """{"resourceid":0}""" else """{"resourceid":17}""")
                }
                LOAD -> respond("""{"params":{"authStr":"fixture","authSignatureStr":"signature"},"maindata":{"field7244":{"value":"70","specialobj":{"name":"合成成绩单.pdf"}}}}""")
                else -> error("Unexpected fixture path")
            }
        }) { session, source ->
            assertEquals("17", session.transcriptUserId())
            val data = source.getDownloadInfo(SubmitResult(12, "forward-session", 104))
            assertEquals("合成成绩单.pdf", data.filename)
            assertEquals(
                "$ORIGIN/weaver/weaver.file.FileDownload?fileid=70&download=1&requestid=12&desrequestid=0" +
                    "&authStr=fixture&authSignatureStr=signature&f_weaver_belongto_userid=17&f_weaver_belongto_usertype=0&fromrequest=1",
                data.downloadUrl,
            )
        }
        assertEquals(2, attempts)
        assertEquals(2, probes)
    }

    @Test
    fun rejectedWorkflowWritesEvictTheSiteAndAreNeverReplayed() = runBlocking {
        var posts = 0
        withTranscript(handler = { request ->
            when (request.url.encodedPath) {
                "/login/Login.jsp" -> cookieLogin()
                LOAD -> respond(createForm)
                OPERATION -> {
                    assertEquals("save", request.form()["src"])
                    posts++
                    respond("", HttpStatusCode.TemporaryRedirect,
                        headersOf(HttpHeaders.Location, "https://login.xjtu.edu.cn/cas/login"))
                }
                else -> error("A workflow POST must not follow a login redirect")
            }
        }) { session, source ->
            val form = source.loadCreateForm(29)
            val linkage = LinkageResult("fixture", "2025", "template", "category", "29")
            assertFailsWith<AuthExpiredException> { source.submitCreate(form, linkage, 2) }
            assertFalse(session.isSiteReady(LoginType.DZPZ))
        }
        assertEquals(1, posts)
    }

    @Test
    fun missingGeneratedDocumentStopsBeforeTheSecondSubmit() = runBlocking {
        val exchanges = mutableListOf<String>()
        withTranscript(handler = { request ->
            val path = request.url.encodedPath
            exchanges += path
            when (path) {
                "/login/Login.jsp" -> cookieLogin()
                LOAD -> respond(if (request.form()["iscreate"] == "1") createForm else reloadForm(""))
                CHECK -> respond("1")
                else -> error("No forward or download may run")
            }
        }) { _, source ->
            val form = source.loadCreateForm(29)
            assertFailsWith<IllegalStateException> {
                source.reloadAndForward(form, SubmitResult(12, "create-session", 102), 2)
            }
        }
        assertEquals(listOf("/login/Login.jsp", LOAD, LOAD, CHECK), exchanges)
    }

    @Test
    fun htmlCannotMasqueradeAsAPdfAndDownloadCannotFollowAnUnrelatedRedirect() = runBlocking {
        withTranscript(handler = { request ->
            when (request.url.encodedPath) {
                "/login/Login.jsp" -> cookieLogin()
                "/html" -> respond("<html>fixture error</html>")
                "/redirect" -> respond("", HttpStatusCode.Found,
                    headersOf(HttpHeaders.Location, "https://jwapp.xjtu.edu.cn/fixture"))
                else -> error("An unrelated download host must not be contacted")
            }
        }) { _, source ->
            assertFailsWith<IllegalStateException> { source.downloadPdf("$ORIGIN/html") }
            assertFailsWith<CampusHttpError> { source.downloadPdf("$ORIGIN/redirect") }
            assertFailsWith<IllegalArgumentException> { source.downloadPdf("https://fixture.invalid/file") }
        }
    }

    @Test
    fun downloadBudgetRequiresASuccessfulPdfAndEnforcesTheActualByteCount() = runBlocking {
        val limit = TRANSCRIPT_PDF_LIMIT.toInt()
        val casLimit = 8 * 1024 * 1024
        withTranscript(handler = { request ->
            when (request.url.encodedPath) {
                "/login/Login.jsp" -> cookieLogin()
                "/to-pdf" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/limit"))
                "/limit" -> respond(pdfOfSize(limit))
                "/over" -> respond(pdfOfSize(limit + 1), headers = headersOf(HttpHeaders.ContentLength, limit.toString()))
                "/truncated" -> respond(pdfOfSize(64), headers = headersOf(HttpHeaders.ContentLength, "65"))
                "/html-large" -> respond(ByteArray(casLimit + 1), headers = headersOf(HttpHeaders.ContentType, "application/pdf"))
                "/error-large" -> respond(pdfOfSize(casLimit + 1), HttpStatusCode.ServiceUnavailable)
                LOAD -> if (request.form()["workflowid"] == "29") {
                    val json = ByteArray(casLimit) { ' '.code.toByte() }
                    createForm.encodeToByteArray().copyInto(json)
                    respond(json)
                } else {
                    respond(pdfOfSize(casLimit + 1))
                }
                else -> error("Unexpected fixture path")
            }
        }) { _, source ->
            val exact = source.downloadPdf("$ORIGIN/to-pdf")
            assertEquals(limit, exact.size)
            assertTrue(exact.hasPdfHeader())
            assertEquals(10, exact.last().toInt())
            assertEquals("成绩单 PDF 过大", assertFailsWith<IOException> { source.downloadPdf("$ORIGIN/over") }.message)
            assertEquals("成绩单 PDF 下载不完整", assertFailsWith<IOException> { source.downloadPdf("$ORIGIN/truncated") }.message)
            for (path in listOf("/html-large", "/error-large")) {
                assertEquals("认证响应过大", assertFailsWith<IOException> { source.downloadPdf("$ORIGIN$path") }.message)
            }
            assertEquals(2, source.loadCreateForm(29).typeOptions.single().value)
            assertEquals("认证响应过大", assertFailsWith<IOException> { source.loadCreateForm(30) }.message)
        }
    }

    @Test
    fun closingTheAccountSessionCancelsThePendingPdfDownload() = runBlocking {
        val requested = CompletableDeferred<Unit>()
        withTranscript(handler = { request ->
            when (request.url.encodedPath) {
                "/login/Login.jsp" -> cookieLogin()
                "/pending" -> {
                    requested.complete(Unit)
                    awaitCancellation()
                }
                else -> error("A cancelled download must not be retried")
            }
        }) { session, source ->
            val download = launch {
                source.downloadPdf("$ORIGIN/pending")
                fail("The closed session returned a download")
            }
            withTimeout(5_000) { requested.await() }
            session.close()
            withTimeout(5_000) { download.join() }
            assertTrue(download.isCancelled)
        }
    }

    private suspend fun withTranscript(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
        block: suspend (CampusSession, TranscriptSource) -> Unit,
    ) {
        val client = CasClient.create(engine = MockEngine { request ->
            if (request.url.toString() == "https://login.xjtu.edu.cn/cas/jwt/publicKey") {
                respond(publicKey)
            } else {
                handler(request)
            }
        })
        val session = CampusSession(Account("synthetic-account", "synthetic-password", fpVisitorId = "fixture"), MfaCoordinator(), client)
        try {
            block(session, TranscriptApiCore(session::transcriptUserId, session::requestTranscript))
        } finally {
            session.close()
        }
    }

    private fun MockRequestHandleScope.cookieLogin() =
        respond("fixture", headers = headersOf(HttpHeaders.SetCookie, "loginidweaver=17; Path=/; Secure"))

    private fun HttpRequestData.form() = parseQueryString(
        assertIs<OutgoingContent.ByteArrayContent>(body).bytes().decodeToString().replace("+", "%20"),
    ).also { assertEquals(HttpMethod.Post, method) }

    private companion object {
        fun pdfOfSize(size: Int): ByteArray = ByteArray(size).also { bytes ->
            "%PDF-1.7\n".encodeToByteArray().copyInto(bytes)
            val footer = "\n%%EOF\n".encodeToByteArray()
            footer.copyInto(bytes, bytes.size - footer.size)
            bytes[bytes.size / 2] = -1
        }

        val publicKey by lazy {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            Base64.getEncoder().encodeToString(key.public.encoded)
        }
        const val ORIGIN = DzpzLogin.BASE_URL
        const val LOAD = "/api/workflow/reqform/loadForm"
        const val LINKAGE = "/api/workflow/linkage/reqDataInputResult"
        const val OPERATION = "/api/workflow/reqform/requestOperation"
        const val GENERATE = "/api/xjtuapi/procfiles"
        const val CHECK = "/api/xjtuapi/checksubmit"
        val createForm = """
            {"params":{"linkageUUID":"fixture-linkage"},
             "submitParams":{"17_29_addrequest_submit_token":101},
             "maindata":{"field7249":{"value":"2026-01-02"},"field-1":{"value":"fixture + 申请"}},
             "tableInfo":{"main":{"fieldinfomap":{"7243":{"selectattr":{"selectitemlist":[
               {"selectname":"测试类型","selectvalue":"2"},{"selectname":"已停用","selectvalue":7,"cancel":1}
             ]}}}}}}
        """.trimIndent()
        fun reloadForm(docId: String) = """
            {"params":{"authStr":"fixture auth"},
             "submitParams":{"17_12_request_submit_token":103},
             "maindata":{"field7244":{"value":"$docId"}}}
        """.trimIndent()
        val downloadInfo = """
            {"maindata":{"field7564":{"specialobj":{"filedatas":[
              {"filename":"合成成绩单.pdf","loadlink":"/weaver/file/download?ticket=fixture%2Bvalue"}
            ]}}}}
        """.trimIndent()
    }
}
