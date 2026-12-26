package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.BoundedZip
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.io.readByteArray
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.encoding.Base64
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AgentDocReaderTest {

    private val jvmZipCodec = object : BoundedZip.Codec {
        override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
            val crc = CRC32()
            // Compute per-chunk incremental CRC32 by updating only when starting from 0 or combining isn't exposed.
            // Better: track full state via ByteArray? BoundedZip passes previous=0u for single-chunk stored/deflate or running crc.
            if (previous == 0u) {
                crc.update(chunk, 0, count)
                return crc.value.toUInt()
            }
            return updateCrc32(previous, chunk, count)
        }

        override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
            val inflater = Inflater(true)
            try {
                inflater.setInput(input, offset, length)
                val buffer = ByteArray(4096)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buffer)
                    if (count > 0) emit(buffer, count)
                    else if (inflater.needsInput() || inflater.needsDictionary()) break
                }
            } finally {
                inflater.end()
            }
        }
    }

    private fun updateCrc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
        var crc = previous.inv()
        for (i in 0 until count) {
            crc = crc xor (chunk[i].toInt() and 0xff).toUInt()
            repeat(8) {
                val mask = if ((crc and 1u) != 0u) 0xedb88320u else 0u
                crc = (crc shr 1) xor mask
            }
        }
        return crc.inv()
    }

    private fun makeZip(entries: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in entries) {
                val data = content.toByteArray(Charsets.UTF_8)
                val entry = ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = data.size.toLong()
                    compressedSize = data.size.toLong()
                    crc = CRC32().also { it.update(data) }.value
                }
                zip.putNextEntry(entry)
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun noopBackend(onPdf: suspend (AgentOcrClient?, Boolean) -> KmpAgentDoc = { _, _ -> KmpAgentDoc("pdf-ok") }) =
        object : KmpAgentDocBackend {
            override suspend fun pdf(
                name: String,
                bytes: ByteArray,
                options: KmpAgentDocOptions,
                ocr: AgentOcrClient?,
                offlineOcr: Boolean,
            ): KmpAgentDoc = onPdf(ocr, offlineOcr)

            override fun image(name: String, bytes: ByteArray): KmpAgentDoc =
                KmpAgentDocReader.imageDoc(name, bytes)
        }

    @BeforeTest
    fun resetCache() {
        KmpAgentDocReader.clearOcrCache()
    }

    @Test
    fun readsDocxPptxAndXlsxViaBoundedZip() = runTest {
        val docx = makeZip(
            listOf(
                "word/document.xml" to "<w:document><w:body><w:p><w:r><w:t>Hello &amp; 世界</w:t></w:r></w:p><w:p><w:r><w:t>第二段</w:t></w:r></w:p></w:body></w:document>",
            ),
        )
        val docResult = KmpAgentDocReader.read(noopBackend(), "notes.docx", docx, KmpAgentDocOptions(null), null, jvmZipCodec)
        assertTrue(docResult.text.contains("Hello & 世界\n第二段"))
        assertTrue(docResult.text.contains(ToolReply.EXTERNAL_DATA))

        val pptx = makeZip(
            listOf(
                "ppt/slides/slide2.xml" to "<p:sld><a:t>第二页</a:t><a:t>内容</a:t></p:sld>",
                "ppt/slides/slide1.xml" to "<p:sld><a:t>标题</a:t></p:sld>",
            ),
        )
        val pptResult = KmpAgentDocReader.read(noopBackend(), "deck.pptx", pptx, KmpAgentDocOptions("1-2"), null, jvmZipCodec)
        assertTrue(pptResult.text.contains("【第 1 页】标题"))
        assertTrue(pptResult.text.contains("【第 2 页】第二页 内容"))
        assertTrue(pptResult.text.contains("共 2 页；本次页码：1,2"))

        val xlsx = makeZip(
            listOf(
                "xl/sharedStrings.xml" to "<sst><si><t>课程</t></si><si><t>学分</t></si><si><t>未使用</t></si></sst>",
                "xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row><c t="s"><v>0</v></c><c t="s"><v>1</v></c></row><row><c><v>4</v></c></row></sheetData></worksheet>""",
            ),
        )
        val xlsResult = KmpAgentDocReader.read(noopBackend(), "grades.xlsx", xlsx, KmpAgentDocOptions(null), null, jvmZipCodec)
        assertTrue(xlsResult.text.contains("课程\t学分"))
        assertFalse(xlsResult.text.contains("未使用"))
        assertTrue(xlsResult.text.contains("4"))
    }

    @Test
    fun textFallbackUsesGbkWhenUtf8HasTooManyReplacements() = runTest {
        val gbkText = "西交大老课件".repeat(40)
        val gbkBytes = gbkText.toByteArray(Charset.forName("GBK"))
        var fallbackCalls = 0
        val res = KmpAgentDocReader.read(
            backend = noopBackend(),
            name = "old.txt",
            bytes = gbkBytes,
            options = KmpAgentDocOptions(null),
            ocr = null,
            codec = jvmZipCodec,
            decodeGbk = { bytes ->
                fallbackCalls++
                String(bytes, Charset.forName("GBK"))
            },
        )
        assertEquals(1, fallbackCalls)
        assertTrue(res.text.contains("西交大老课件"))

        val utf8Bytes = "正常 UTF-8 文本".toByteArray(Charsets.UTF_8)
        val utf8Res = KmpAgentDocReader.read(
            backend = noopBackend(),
            name = "new.txt",
            bytes = utf8Bytes,
            options = KmpAgentDocOptions(null),
            ocr = null,
            codec = jvmZipCodec,
            decodeGbk = { error("should not invoke gbk fallback") },
        )
        assertTrue(utf8Res.text.contains("正常 UTF-8 文本"))
    }

    @Test
    fun imageReturnsDataUrlAndLruCacheEvictsOldestBeyond64() = runTest {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val img = KmpAgentDocReader.read(noopBackend(), "scan.jpg", jpeg, KmpAgentDocOptions(null), null, jvmZipCodec)
        assertEquals(listOf("data:image/jpeg;base64," + Base64.encode(jpeg)), img.images)

        var calls = 0
        val fakeOcr = object : AgentOcrClient {
            override suspend fun recognize(fileName: String, bytes: ByteArray): AgentOcrClient.Result {
                calls++
                return AgentOcrClient.Result.Ok(listOf("page-$fileName"))
            }
        }
        // Populate 65 keys (0..64); touch key 0 so key 1 is evicted instead of 0.
        KmpAgentDocReader.cachedOcr(fakeOcr, "k0", "f0", byteArrayOf(0))
        for (i in 1..63) {
            KmpAgentDocReader.cachedOcr(fakeOcr, "k$i", "f$i", byteArrayOf(i.toByte()))
        }
        // Access k0 -> becomes most-recently-used; k1 is now LRU.
        KmpAgentDocReader.cachedOcr(fakeOcr, "k0", "f0", byteArrayOf(0))
        assertEquals(64, calls)
        // Insert k64 -> evicts k1, keeps k0.
        KmpAgentDocReader.cachedOcr(fakeOcr, "k64", "f64", byteArrayOf(64))
        assertEquals(65, calls)
        // k0 hits cache.
        KmpAgentDocReader.cachedOcr(fakeOcr, "k0", "f0", byteArrayOf(0))
        assertEquals(65, calls)
        // k1 misses cache.
        KmpAgentDocReader.cachedOcr(fakeOcr, "k1", "f1", byteArrayOf(1))
        assertEquals(66, calls)
    }

    @Test
    fun offlineOcrNeverCallsCloudOcrForLegacyOfficeOrPdf() = runTest {
        var cloudCalls = 0
        val trapOcr = object : AgentOcrClient {
            override suspend fun recognize(fileName: String, bytes: ByteArray): AgentOcrClient.Result {
                cloudCalls++
                error("cloud OCR must never be invoked when offlineOcr=true")
            }
        }
        for (name in listOf("legacy.doc", "slides.ppt")) {
            val res = KmpAgentDocReader.read(
                backend = noopBackend(),
                name = name,
                bytes = byteArrayOf(1, 2, 3),
                options = KmpAgentDocOptions(null),
                ocr = trapOcr,
                codec = jvmZipCodec,
                offlineOcr = true,
            )
            assertTrue(res.text.contains("needs_cloud_ocr"))
            assertTrue(res.text.contains("本机离线识别"))
            assertEquals(0, cloudCalls)
        }

        var passedOcr: AgentOcrClient? = trapOcr
        var passedOffline = false
        KmpAgentDocReader.read(
            backend = noopBackend { ocr, offline ->
                passedOcr = ocr
                passedOffline = offline
                KmpAgentDoc("local")
            },
            name = "paper.pdf",
            bytes = byteArrayOf(1, 2, 3),
            options = KmpAgentDocOptions(null),
            ocr = trapOcr,
            codec = jvmZipCodec,
            offlineOcr = true,
        )
        assertEquals(null, passedOcr)
        assertEquals(true, passedOffline)
        assertEquals(0, cloudCalls)
    }

    @Test
    fun cloudModeLegacyOfficeWorksWithKeyAndExplainsWithoutKey() = runTest {
        val noKey = KmpAgentDocReader.read(
            backend = noopBackend(),
            name = "legacy.doc",
            bytes = byteArrayOf(9, 9, 9),
            options = KmpAgentDocOptions(null),
            ocr = null,
            codec = jvmZipCodec,
            offlineOcr = false,
        )
        assertTrue(noKey.text.contains("needs_cloud_ocr"))
        assertTrue(noKey.text.contains("DeepSeek Key"))

        var calls = 0
        val ocr = object : AgentOcrClient {
            override suspend fun recognize(fileName: String, bytes: ByteArray): AgentOcrClient.Result {
                calls++
                return AgentOcrClient.Result.Ok(listOf("第一页文字", "第二页文字"))
            }
        }
        val r1 = KmpAgentDocReader.read(
            noopBackend(), "old.ppt", byteArrayOf(7, 8, 9), KmpAgentDocOptions("1-2"), ocr, jvmZipCodec, offlineOcr = false,
        )
        val r2 = KmpAgentDocReader.read(
            noopBackend(), "old.ppt", byteArrayOf(7, 8, 9), KmpAgentDocOptions("2"), ocr, jvmZipCodec, offlineOcr = false,
        )
        assertEquals(1, calls)
        assertTrue(r1.text.contains("【第 1 页】第一页文字"))
        assertTrue(r2.text.contains("【第 2 页】第二页文字"))
    }

    @Test
    fun ktorOcrSendsPurposeBeforeFileStripsMarkupAndMergesBlankPageRetries() = runTest {
        var attempt = 0
        var capturedOrderOk = false
        var capturedAuth = ""
        val engine = MockEngine { req ->
            attempt++
            capturedAuth = req.headers[HttpHeaders.Authorization].orEmpty()
            assertEquals("https://ocr.example/v1/tools/ocr", req.url.toString())
            val out = ByteArrayOutputStream()
            when (val body = req.body) {
                is OutgoingContent.ByteArrayContent -> out.write(body.bytes())
                is OutgoingContent.WriteChannelContent -> {
                    val channel = io.ktor.utils.io.ByteChannel(autoFlush = true)
                    body.writeTo(channel)
                    channel.close()
                    out.write(channel.readRemaining().readByteArray())
                }
                else -> {}
            }
            val raw = out.toString(Charsets.UTF_8)
            val purposeIdx = raw.indexOf("name=\"purpose\"")
            val valueIdx = raw.indexOf("text_recognition")
            val fileIdx = raw.indexOf("name=\"file\"")
            capturedOrderOk = purposeIdx in 0 until fileIdx && valueIdx in (purposeIdx + 1) until fileIdx &&
                raw.contains("application/octet-stream")
            val payload = if (attempt == 1) {
                "\n\n{\"pages\":[{\"text\":\"<｜ref｜>title<｜/ref｜><｜box｜>[[0,0,1,1]]<｜/box｜>  第一页  \"},{\"text\":\"   \"}]}"
            } else {
                "{\"pages\":[{\"text\":\"\"},{\"text\":\"<｜p｜>第二页<｜/p｜>\"}]}"
            }
            respond(payload, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }
        val ocr = KtorDeepSeekOcr(apiKey = "sk-test", baseUrl = "https://ocr.example", client = HttpClient(engine))
        val res = ocr.recognize("scan.pdf", byteArrayOf(1, 2, 3))
        val ok = assertIs<AgentOcrClient.Result.Ok>(res)
        assertEquals(2, attempt)
        assertEquals("Bearer sk-test", capturedAuth)
        assertTrue(capturedOrderOk)
        assertEquals(listOf("第一页", "第二页"), ok.pages)
    }

    @Test
    fun ktorOcrMapsStatusCodesAndStopsOnNonRetryableFailures() = runTest {
        val nonRetryable = listOf(
            HttpStatusCode.Unauthorized to "api_key_invalid",
            HttpStatusCode.PaymentRequired to "insufficient_balance",
            HttpStatusCode.PayloadTooLarge to "file_too_large",
        )
        for ((status, expected) in nonRetryable) {
            var calls = 0
            val engine = MockEngine {
                calls++
                respond("{\"error\":{\"message\":\"boom\"}}", status, headersOf(HttpHeaders.ContentType, "application/json"))
            }
            val ocr = KtorDeepSeekOcr("sk-test", "https://ocr.example", HttpClient(engine))
            val res = assertIs<AgentOcrClient.Result.Failed>(ocr.recognize("a.pdf", byteArrayOf(1)))
            assertEquals(expected, res.reason)
            assertEquals(1, calls)
        }

        val badJsonEngine = MockEngine {
            respond("not-json", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        assertEquals(
            "bad_response",
            assertIs<AgentOcrClient.Result.Failed>(
                KtorDeepSeekOcr("sk-test", "https://ocr.example", HttpClient(badJsonEngine)).recognize("a.pdf", byteArrayOf(1)),
            ).reason,
        )

        val retryable = listOf(
            HttpStatusCode.RequestTimeout to "timeout",
            HttpStatusCode.TooManyRequests to "rate_limited",
            HttpStatusCode.InternalServerError to "server_500",
        )
        for ((status, expected) in retryable) {
            var calls = 0
            val engine = MockEngine {
                calls++
                respond("{}", status, headersOf(HttpHeaders.ContentType, "application/json"))
            }
            val ocr = KtorDeepSeekOcr("sk-test", "https://ocr.example", HttpClient(engine))
            val res = assertIs<AgentOcrClient.Result.Failed>(ocr.recognize("a.pdf", byteArrayOf(1)))
            assertEquals(expected, res.reason)
            assertEquals(3, calls)
        }

        var timeoutCalls = 0
        val timeoutEngine = MockEngine {
            timeoutCalls++
            throw HttpRequestTimeoutException("https://ocr.example/v1/tools/ocr", 1000L)
        }
        assertEquals(
            "timeout",
            assertIs<AgentOcrClient.Result.Failed>(
                KtorDeepSeekOcr("sk-test", "https://ocr.example", HttpClient(timeoutEngine)).recognize("a.pdf", byteArrayOf(1)),
            ).reason,
        )
        assertEquals(3, timeoutCalls)
    }

    @Test
    fun ktorOcrEnforcesHttpsAndAbortsWhenOwnerChanges() = runTest {
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("{\"pages\":[{\"text\":\"ok\"}]}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val httpOcr = KtorDeepSeekOcr("sk-test", "http://ocr.example", HttpClient(engine))
        val badUrl = assertIs<AgentOcrClient.Result.Failed>(httpOcr.recognize("a.pdf", byteArrayOf(1)))
        assertEquals("invalid_base_url", badUrl.reason)
        assertEquals(0, calls)

        val userInfoOcr = KtorDeepSeekOcr("sk-test", "https://user:pass@ocr.example", HttpClient(engine))
        assertEquals("invalid_base_url", assertIs<AgentOcrClient.Result.Failed>(userInfoOcr.recognize("a.pdf", byteArrayOf(1))).reason)
        assertEquals(0, calls)

        val staleOcr = KtorDeepSeekOcr("sk-test", "https://ocr.example", HttpClient(engine), current = { false })
        assertFailsWith<CancellationException> {
            staleOcr.recognize("a.pdf", byteArrayOf(1))
        }
        assertEquals(0, calls)
        assertFalse(KmpAgentDocReader.canRead("archive.exe"))
    }
}
