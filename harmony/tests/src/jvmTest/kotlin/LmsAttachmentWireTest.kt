package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.CAS_RESPONSE_LIMIT
import com.xjtu.toolbox.auth.CasClient
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.CasResponse
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LmsAttachmentWireTest {
    @Test
    fun originalAttachmentChoiceAndAnnotationNamesAreShared() = runBlocking {
        val upload = LmsUpload(id = 9, name = "Sample.PDF", previewUrl = "preview", attachmentUrl = "marked")
        assertEquals("$LMS_SITE_URL/api/uploads/9/blob", lmsUploadContentUrl(upload, allowPreview = true))
        assertEquals("marked", lmsUploadContentUrl(upload.copy(id = 0), allowPreview = false))
        val previewOnly = upload.copy(id = 0, attachmentUrl = "")
        assertEquals("preview", lmsUploadContentUrl(previewOnly, allowPreview = true))
        assertNull(lmsUploadContentUrl(previewOnly, allowPreview = false))
        assertEquals("explicit", lmsUploadContentUrl(upload.copy(downloadUrl = "explicit"), allowPreview = false))

        val submission = LmsSubmissionListResponse(list = listOf(LmsSubmissionItem(id = 1, uploads = listOf(upload))))
        val rules = Json.parseToJsonElement(
            """{"rules":[{"origin_name":"sample.pdf","marked_attachment_url":"https://fixture.invalid/file.pdf"}]}""",
        ).jsonObject
        val result = submission.withMarkedAttachments { id -> assertEquals(1, id); rules }
        assertEquals("https://fixture.invalid/file.pdf", result.list.single().uploads.single().attachmentUrl)
        assertEquals(submission, submission.withMarkedAttachments { throw IOException("no marker") })
        assertFailsWith<CancellationException> { submission.withMarkedAttachments { throw CancellationException() } }
        Unit
    }

    @Test
    fun untrustedOriginOrRedirectIsRejectedAndForbiddenKeepsItsStatus() = runBlocking {
        assertFailsWith<IOException> {
            readLmsAttachment("https://example.invalid/attachment", "a.pdf", "application/pdf",
                readLms = { error("untrusted URL reached the session") }, readMedia = { error("unexpected public transfer") })
        }
        val initial = "$LMS_SITE_URL/api/uploads/8/blob"
        for (target in listOf("https://example.invalid/attachment", "http://media.xjtu.edu.cn/file",
            "https://media.xjtu.edu.cn@external.invalid/file")) {
            val error = assertFailsWith<CampusHttpError> {
                readLmsAttachment(initial, "a.pdf", "application/pdf", readLms = {
                    CasResponse(Url(it), 302, byteArrayOf(), headersOf(HttpHeaders.Location, target))
                }, readMedia = { error("untrusted redirect reached the public client") })
            }
            assertEquals(302, error.status)
        }
        assertEquals(403, assertFailsWith<CampusHttpError> {
            readLmsAttachment(initial, "a.pdf", "application/pdf",
                readLms = { CasResponse(Url(it), 403, byteArrayOf(), Headers.Empty) },
                readMedia = { error("unexpected public transfer") })
        }.status)
    }

    @Test
    fun truncatedOrHtmlResponseCannotBecomeAFile() = runBlocking {
        val initial = "$LMS_SITE_URL/api/uploads/8/blob"
        val pdf = "%PDF-fixture".encodeToByteArray()
        suspend fun response(contents: ByteArray, headers: Headers) =
            readLmsAttachment(initial, "a.pdf", "application/pdf",
                readLms = { CasResponse(Url(it), 200, contents, headers) },
                readMedia = { error("unexpected public transfer") })
        assertContentEquals(pdf, response(pdf, headersOf(HttpHeaders.ContentLength, pdf.size.toString())).bytes)
        assertFailsWith<IOException> { response(pdf, headersOf(HttpHeaders.ContentLength, "400")) }
        assertFailsWith<IOException> { response("<html>fixture</html>".encodeToByteArray(), Headers.Empty) }
        assertFailsWith<IOException> { response(byteArrayOf(), Headers.Empty) }
        Unit
    }

    @Test
    fun existingAnonymousReadEnforcesTheOrdinaryResponseBudget() = runBlocking {
        val target = Url("https://media.xjtu.edu.cn/fixture")
        val tooLarge = ByteArray((CAS_RESPONSE_LIMIT + 1).toInt())
        val client = HttpClient(MockEngine { respond(tooLarge) }) { followRedirects = false }
        try {
            assertFailsWith<IOException> { client.readLmsMedia(target) }
        } finally {
            client.close()
        }
        Unit
    }

    @Test
    fun userSavingCanStreamPastThePreviewLimitWithoutSendingCookiesToTheMediaHost() = runBlocking {
        val bytes = ByteArray((CAS_RESPONSE_LIMIT + 1).toInt()) { (it % 127).toByte() }
        val headers = headersOf(HttpHeaders.ContentLength, bytes.size.toString())
        val url = "$LMS_SITE_URL/api/uploads/8/blob"
        for (redirect in listOf(false, true)) {
            val media = "https://media.xjtu.edu.cn/fixture"
            val client = CasClient.create(engine = MockEngine { request ->
                assertEquals(url, request.url.toString())
                if (redirect) respond("", io.ktor.http.HttpStatusCode.Found, headersOf(HttpHeaders.Location, media))
                else respond(bytes, headers = headers)
            })
            val anonymous = HttpClient(MockEngine { request ->
                assertTrue(redirect)
                assertEquals(media, request.url.toString())
                assertNull(request.headers[HttpHeaders.Cookie])
                respond(bytes, headers = headers)
            }) { followRedirects = false }
            try {
                var consumed = 0
                val download = LmsDownloadBody("a.pdf", "application/pdf") { chunk ->
                    assertTrue(chunk.size <= 64 * 1024)
                    assertEquals(bytes[consumed], chunk.first())
                    assertEquals(bytes[consumed + chunk.size - 1], chunk.last())
                    consumed += chunk.size
                }
                val saved = streamLmsAttachment(url, download, readLms = {
                    client.exchange(
                        CasRequest(it),
                        sameOriginOnly = true,
                        streamHook = com.xjtu.toolbox.auth.CasStreamHook { _, response ->
                            download.receive(response, mayBeLogin = true)
                        },
                    )
                }, anonymous = anonymous)
                assertEquals(bytes.size, consumed)
                assertEquals(LmsSavedAttachment(bytes.size.toLong(), "application/pdf"), saved)
            } finally {
                anonymous.close()
                client.close()
            }
        }
    }

    @Test
    fun cancelledOrTruncatedStreamNeverBecomesASavedAttachment() = runBlocking {
        val media = "https://media.xjtu.edu.cn/fixture"
        val bytes = ByteArray(90_000)
        for (cancel in listOf(false, true)) {
            val declared = if (cancel) bytes.size else bytes.size + 1
            val client = HttpClient(MockEngine {
                respond(bytes, headers = headersOf(HttpHeaders.ContentLength, declared.toString()))
            }) { followRedirects = false }
            try {
                val body = LmsDownloadBody("a.pdf", "application/pdf") { if (cancel) throw CancellationException() }
                suspend fun save() = streamLmsAttachment(media, body, { error("unexpected CAS request") }, client)
                if (cancel) assertFailsWith<CancellationException> { save() }
                else assertFailsWith<IllegalStateException> { save() }
                assertFailsWith<IOException> { body.result() }
            } finally {
                client.close()
            }
        }
    }


    @Test
    fun inlineImagesKeepCredentialsOnOriginAndNeverRetryPublicRedirects() = runBlocking {
        val requests = mutableListOf<String>()
        val session = mutableListOf<String>()
        val image = byteArrayOf(1, 2, 3)
        val public = HttpClient(MockEngine { request ->
            requests += request.url.host
            for (header in listOf(HttpHeaders.Cookie, HttpHeaders.Authorization, HttpHeaders.Referrer)) {
                assertNull(request.headers[header])
            }
            when (request.url.encodedPath) {
                "/redirect" -> respond("", io.ktor.http.HttpStatusCode.Found, headersOf(HttpHeaders.Location, LMS_SITE_URL))
                "/fake" -> respond("<html>login</html>")
                else -> respond(image)
            }
        }) { followRedirects = false }
        try {
            suspend fun read(url: String) = public.lmsInlineImage(url) { session += it; image }
            assertContentEquals(image, read("/api/preview"))
            assertContentEquals(image, read("https://lms-new.xjtu.edu.cn.example.org/photo"))
            assertNull(read("https://example.org/redirect"))
            assertNull(read("https://example.org/fake"))
            for (bad in listOf("file:///photo", "//example.org/photo", "http://example.org/photo",
                "https://name@example.org/photo", "https://example.org:8443/photo")) assertNull(read(bad))
            assertEquals(listOf("$LMS_SITE_URL/api/preview"), session)
            assertEquals(listOf("lms-new.xjtu.edu.cn.example.org", "example.org", "example.org"), requests)
            assertFailsWith<CancellationException> {
                public.lmsInlineImage("/cancel") { throw CancellationException() }
            }
        } finally {
            public.close()
        }
        Unit
    }
}
