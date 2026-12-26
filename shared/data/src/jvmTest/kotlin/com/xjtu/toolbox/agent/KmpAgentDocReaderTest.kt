package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.BoundedZip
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
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class KmpAgentDocReaderTest {

    private val jvmZipCodec = object : BoundedZip.Codec {
        override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
            if (previous == 0u) {
                val crc = CRC32()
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
                val mask = if (crc and 1u != 0u) 0xedb88320u else 0u
                crc = (crc shr 1) xor mask
            }
        }
        return crc.inv()
    }

    private fun makeZip(entries: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, text) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun noopBackend(
        onPdf: suspend (AgentOcrClient?, Boolean) -> KmpAgentDoc = { _, _ -> KmpAgentDoc("pdf") },
    ): KmpAgentDocBackend = object : KmpAgentDocBackend {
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
    fun readsDocxPptxAndXlsxWithSharedStringsAndSparseColumns() = runTest {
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

        // 验证 #1241 增强：sharedStrings 查表、制表符分列、缺失列按 r="C2" 补空位
        val xlsx = makeZip(
            listOf(
                "xl/sharedStrings.xml" to "<sst><si><t>课程</t></si><si><t>学分</t></si><si><t>备注</t></si></sst>",
                "xl/worksheets/sheet1.xml" to
                    "<worksheet><sheetData>" +
                    "<row><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c><c r=\"C1\" t=\"s\"><v>2</v></c></row>" +
                    "<row><c r=\"A2\"><v>4</v></c><c r=\"C2\" t=\"s\"><v>2</v></c></row>" +
                    "</sheetData></worksheet>",
            ),
        )
        val xlsResult = KmpAgentDocReader.read(noopBackend(), "grades.xlsx", xlsx, KmpAgentDocOptions(null), null, jvmZipCodec)
        assertTrue(xlsResult.text.contains("课程\t学分\t备注\n4\t\t备注"), xlsResult.text)
    }

    @Test
    fun xlsxRepeatedSharedStringsStayBounded() {
        val bigCell = "A".repeat(32_000)
        val rows = buildString {
            repeat(120) { i ->
                append("<row><c r=\"A${i + 1}\" t=\"s\"><v>0</v></c></row>")
            }
        }
        val xlsx = makeZip(
            listOf(
                "xl/sharedStrings.xml" to "<sst><si><t>$bigCell</t></si></sst>",
                "xl/worksheets/sheet1.xml" to "<worksheet><sheetData>$rows</sheetData></worksheet>",
            ),
        )
        val text = KmpAgentDocReader.xlsxText(xlsx, jvmZipCodec)
        assertTrue(text.length <= 2 * 1024 * 1024, "expected bounded XLSX output, got ${text.length}")
        assertTrue(text.startsWith(bigCell))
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
        KmpAgentDocReader.cachedOcr(fakeOcr, "k0", "f0", byteArrayOf(0))
        for (i in 1..63) {
            KmpAgentDocReader.cachedOcr(fakeOcr, "k$i", "f$i", byteArrayOf(i.toByte()))
        }
        KmpAgentDocReader.cachedOcr(fakeOcr, "k0", "f0", byteArrayOf(0))
        assertEquals(64, calls)
        KmpAgentDocReader.cachedOcr(fakeOcr, "k64", "f64", byteArrayOf(64))
        assertEquals(65, calls)
        KmpAgentDocReader.cachedOcr(fakeOcr, "k0", "f0", byteArrayOf(0))
        assertEquals(65, calls)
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
}
