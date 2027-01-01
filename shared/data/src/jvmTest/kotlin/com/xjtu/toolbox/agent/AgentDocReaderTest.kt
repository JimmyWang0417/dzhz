package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.JvmZipCodec
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.encoding.Base64
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class AgentDocReaderTest {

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

    private object Backend : AgentDocBackend {
        override val zip = JvmZipCodec
        override suspend fun pdf(name: String, bytes: ByteArray, options: AgentDocReader.Options, ocr: AgentOcrClient?) =
            AgentDocReader.Doc("pdf")

        override fun image(name: String, bytes: ByteArray) = AgentDocReader.imageDoc(name, bytes)
    }

    private suspend fun read(name: String, bytes: ByteArray, pages: String? = null, ocr: AgentOcrClient? = null) =
        AgentDocReader.read(Backend, name, bytes, AgentDocReader.Options(pages), ocr)

    @BeforeTest
    fun resetCache() {
        AgentDocReader.clearOcrCache()
    }

    @Test
    fun readsDocxPptxAndXlsxWithSharedStringsAndSparseColumns() = runTest {
        val docx = makeZip(
            listOf(
                "word/document.xml" to "<w:document><w:body><w:p><w:r><w:t>Hello &amp; 世界</w:t></w:r></w:p><w:p><w:r><w:t>第二段</w:t></w:r></w:p></w:body></w:document>",
            ),
        )
        val docResult = read("notes.docx", docx)
        assertTrue(docResult.text.contains("Hello & 世界\n第二段"))
        assertTrue(docResult.text.contains(ToolReply.EXTERNAL_DATA))

        val pptx = makeZip(
            listOf(
                "ppt/slides/slide2.xml" to "<p:sld><a:t>第二页</a:t><a:t>内容</a:t></p:sld>",
                "ppt/slides/slide1.xml" to "<p:sld><a:t>标题</a:t></p:sld>",
            ),
        )
        val pptResult = read("deck.pptx", pptx, "1-2")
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
        val xlsResult = read("grades.xlsx", xlsx)
        assertTrue(xlsResult.text.contains("课程\t学分\t备注\n4\t\t备注"), xlsResult.text)
        assertFalse("已截断" in xlsResult.text || "未读取" in xlsResult.text)
        assertFalse(AgentDocReader.xlsxText(xlsx, JvmZipCodec).truncated)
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
        val result = AgentDocReader.xlsxText(xlsx, JvmZipCodec)
        assertTrue(result.truncated)
        assertTrue(result.text.length <= xlsxLimit, "expected bounded XLSX output, got ${result.text.length}")
        assertTrue(result.text.startsWith(bigCell))
    }

    private val xlsxLimit = 2 * 1024 * 1024
    private val lastCell = "B".repeat(62) + "末尾"

    /** 64 行共享文本，加上 64 个行间换行和最后一格的 64 个字符，恰好达到提取上限。 */
    private fun boundaryXlsx(tail: String = lastCell, secondSheetRows: String = ""): ByteArray {
        val shared = "A".repeat(32_766)
        val rows = """<row><c t="s"><v>0</v></c></row>""".repeat(64) +
            """<row><c t="inlineStr"><is><t>$tail</t></is></c></row>"""
        fun sheet(content: String) = "<worksheet><sheetData>$content</sheetData></worksheet>"
        return makeZip(
            listOf(
                "xl/sharedStrings.xml" to "<sst><si><t>$shared</t></si></sst>",
                "xl/worksheets/sheet1.xml" to sheet(rows),
                "xl/worksheets/sheet2.xml" to sheet(secondSheetRows),
            ),
        )
    }

    private suspend fun readXlsx(bytes: ByteArray, pages: String? = null): String =
        read("table.xlsx", bytes, pages).text

    private fun workbook(
        relationships: String,
        vararg parts: Pair<String, String>,
        order: List<String> = listOf("first", "second"),
    ): ByteArray {
        val sheets = order.joinToString("") { """<x:sheet name="$it" rel:id='$it'/>""" }
        return makeZip(
            listOf(
                "xl/workbook.xml" to """<x:workbook xmlns:x="urn:test" xmlns:rel="urn:rels"><x:sheets>$sheets</x:sheets></x:workbook>""",
                "xl/_rels/workbook.xml.rels" to """<Relationships>$relationships</Relationships>""",
            ) + parts,
        )
    }

    private fun relation(id: String, target: String, type: String = "worksheet", mode: String = "Internal") =
        """<Relationship Target='$target' Id="$id" TargetMode="$mode" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/$type"/>"""

    private fun worksheet(text: String) =
        "<worksheet><sheetData><row><c><v>$text</v></c></row></sheetData></worksheet>"

    @Test
    fun xlsxUsesWorkbookOrderAndOnlyReferencedWorksheetParts() {
        val bytes = workbook(
            relation("second", "/xl/worksheets/ShEeT_two.XML") +
                relation("graph", "chartsheets/chart1.xml", "chartsheet") +
                relation("first", "semesters/../semesters/a&amp;b.xml") +
                relation("text", "strings/words.xml", "sharedStrings"),
            "xl/worksheets/sheet1.xml" to worksheet("废弃页"),
            "xl/chartsheets/chart1.xml" to "<chartsheet/>",
            "xl/worksheets/ShEeT_two.XML" to worksheet("第二页"),
            "xl/semesters/a&b.xml" to """<worksheet><sheetData><row><c t="s"><v>0</v></c></row></sheetData></worksheet>""",
            "xl/strings/words.xml" to "<sst><si><t>第一页</t></si></sst>",
            order = listOf("first", "graph", "second"),
        )
        assertEquals(AgentDocReader.XlsxText("第一页\n第二页", false), AgentDocReader.xlsxText(bytes, JvmZipCodec))
    }

    @Test
    fun xlsxUnreadableReferenceFailsInsteadOfReturningPartialTextOrTruncationNotice() = runTest {
        val first = relation("first", "worksheets/sheet1.xml")
        for (second in listOf(
            "", // 缺少关系
            relation("second", "missing.xml"),
            relation("second", "broken.xml"),
            relation("second", "invalid-string.xml"),
            relation("second", "worksheets/sheet1.xml", mode = "External"),
            relation("second", "../../xl/worksheets/sheet1.xml"),
        )) {
            val bytes = workbook(
                first + second,
                "xl/worksheets/sheet1.xml" to worksheet("前一页"),
                "xl/broken.xml" to "<worksheet><sheetData></worksheet>",
                "xl/invalid-string.xml" to """<worksheet><sheetData><row><c t='s'><v>0</v></c></row></sheetData></worksheet>""",
            )
            val text = readXlsx(bytes)
            assertTrue(text.startsWith("error: failed; action: read_xlsx;"), text)
            assertFalse("前一页" in text || "文字读取上限" in text)
        }
    }

    @Test
    fun xlsxMetadataAndSheetsShareTheUncompressedByteBudget() = runTest {
        val xml = worksheet("1").padEnd(16 * 1024 * 1024)
        val bytes = workbook(
            relation("first", "a.xml") + relation("second", "b.xml"),
            "xl/a.xml" to xml,
            "xl/b.xml" to xml,
        )
        assertTrue("文件过大" in readXlsx(bytes))
    }

    @Test
    fun textChunkContinuesWithTheWholeEmojiAndTheCorrectPageNumber() = runTest {
        val prefix = "A".repeat(5999)
        val bytes = (prefix + "🧪").encodeToByteArray()
        val first = read("notes.txt", bytes, "1").text
        val last = read("notes.txt", bytes, "2").text
        assertTrue("（第 1/2 段）：\n$prefix\n" in first && "pages=2" in first)
        assertTrue("（第 2/2 段）：\n🧪\n" in last && "pages=" !in last)
    }

    @Test
    fun xlsxExactlyAtLimitWithOnlyBlankRowsLeftIsComplete() = runTest {
        val bytes = boundaryXlsx(secondSheetRows = "<row><c/></row><row><c><v> </v></c></row>")
        val result = AgentDocReader.xlsxText(bytes, JvmZipCodec)
        assertEquals(xlsxLimit, result.text.length)
        assertTrue(result.text.endsWith(lastCell))
        assertFalse(result.truncated)
        val first = readXlsx(bytes)
        assertTrue("pages=2" in first)
        assertFalse("已截断" in first || "未读取" in first)
    }

    @Test
    fun xlsxExactlyFullFirstSheetStillDetectsUnreadTextOnNextSheet() {
        val bytes = boundaryXlsx(secondSheetRows = "<row><c/></row><row><c><v>42</v></c></row>")
        val result = AgentDocReader.xlsxText(bytes, JvmZipCodec)
        assertTrue(result.truncated)
        assertEquals(xlsxLimit, result.text.length)
        assertTrue(result.text.endsWith(lastCell))
    }

    @Test
    fun xlsxCutInsideSurrogatePairDoesNotLeaveHalfACharacter() {
        val prefix = lastCell.dropLast(1)
        val bytes = boundaryXlsx(tail = prefix + "🧪")
        val result = AgentDocReader.xlsxText(bytes, JvmZipCodec)
        assertTrue(result.truncated)
        assertEquals(xlsxLimit - 1, result.text.length)
        assertTrue(result.text.endsWith(prefix))
    }

    @Test
    fun xlsxCutInsideLastCellWarnsOnFirstAndLastChunk() = runTest {
        val bytes = boundaryXlsx(tail = lastCell + "未提取的内容")
        val result = AgentDocReader.xlsxText(bytes, JvmZipCodec)
        assertEquals(xlsxLimit, result.text.length)
        assertTrue(result.text.endsWith(lastCell))
        assertTrue(result.truncated)

        val first = readXlsx(bytes)
        val last = readXlsx(bytes, "350") // 每段 6000 字符，第 350 段是可读取的最后一段。
        for (text in listOf(first, last)) {
            assertTrue("已截断" in text && "未读取" in text)
            assertTrue(ToolReply.EXTERNAL_DATA in text)
            assertFalse("未提取的内容" in text)
        }
        assertTrue("pages=2" in first)
        assertTrue(lastCell in last)
        assertFalse("pages=" in last)
    }

    @Test
    fun textFallsBackToGbkWhenUtf8HasTooManyReplacements() = runTest {
        val gbk = "西交大老课件".repeat(40).toByteArray(Charset.forName("GBK"))
        assertTrue("西交大老课件" in read("old.txt", gbk).text)
        assertTrue("正常 UTF-8 文本" in read("new.txt", "正常 UTF-8 文本".encodeToByteArray()).text)
    }

    /** 调整过顺序的演示文稿，文件名编号和放映顺序对不上；用户说的「第几页」是放映的页。 */
    @Test
    fun slidesAreNumberedInShowOrderNotByFileName() = runTest {
        val pptx = makeZip(
            listOf(
                "ppt/presentation.xml" to """<p:sldIdLst><p:sldId id="257" r:id="rId3"/><p:sldId id="256" r:id="rId2"/></p:sldIdLst>""",
                "ppt/_rels/presentation.xml.rels" to
                    """<Relationships><Relationship Id="rId2" Target="slides/slide1.xml"/><Relationship Target="/ppt/slides/slide2.xml" Id="rId3"/></Relationships>""",
                "ppt/slides/slide1.xml" to "<a:t>后放</a:t>",
                "ppt/slides/slide2.xml" to "<a:t>先放</a:t>",
            ),
        )
        assertEquals("【第 1 页】先放\n【第 2 页】后放", AgentDocReader.officeText("a.pptx", pptx, JvmZipCodec))
        assertTrue("【第 1 页】先放" in read("a.pptx", pptx, "1").text)
    }

    /** 分享进来的文档取全部文字，读不出的给 null。 */
    @Test
    fun officeTextReturnsNullWhenThereIsNothingToRead() {
        val docx = makeZip(listOf("word/document.xml" to "<w:p><w:r><w:t>第一段</w:t></w:r></w:p><w:p><w:r><w:t>第二段</w:t></w:r></w:p>"))
        assertEquals("第一段\n第二段", AgentDocReader.officeText("a.docx", docx, JvmZipCodec))
        assertEquals(null, AgentDocReader.officeText("a.docx", makeZip(listOf("word/other.xml" to "x")), JvmZipCodec))
        assertEquals(null, AgentDocReader.officeText("a.doc", docx, JvmZipCodec))
    }

    @Test
    fun oversizedPartsAreRefusedButUnreadMediaIsNot() = runTest {
        val big = " ".repeat(17 * 1024 * 1024)
        val body = "<w:p><w:t>正文</w:t></w:p>"
        assertTrue("文件过大" in read("bomb.docx", makeZip(listOf("word/document.xml" to big))).text)
        assertTrue("正文" in read("video.docx", makeZip(listOf("word/document.xml" to body, "word/media/a.mp4" to big))).text)
    }

    /** 单个部件的上限是 16 MB，刚好到上限要能读，多一个字节才拒绝。 */
    @Test
    fun partSizeLimitIsExact() = runTest {
        val body = "<w:p><w:t>正文</w:t></w:p>"
        fun docx(extra: Int) = makeZip(
            listOf("word/document.xml" to body + " ".repeat(16 * 1024 * 1024 - body.encodeToByteArray().size + extra)),
        )
        assertTrue("正文" in read("full.docx", docx(0)).text)
        assertTrue("文件过大" in read("over.docx", docx(1)).text)
    }

    /** 加密的 docx 外面是 OLE 容器，不是压缩包；损坏的压缩包目录还在，内容解不开。 */
    @Test
    fun encryptedAndDamagedFilesAreExplained() = runTest {
        val ole = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()) + ByteArray(2048)
        val damaged = makeZip(listOf("word/document.xml" to "<w:p><w:t>${"正文".repeat(200)}</w:t></w:p>"))
        for (i in 50..60) damaged[i] = (damaged[i].toInt() xor 0x5A).toByte()
        for (bytes in listOf(ole, damaged)) assertTrue("文件损坏或已加密" in read("a.docx", bytes).text)
    }

    @Test
    fun wrongPageNumberIsExplainedInsteadOfThrown() = runTest {
        val pptx = makeZip(listOf("ppt/slides/slide1.xml" to "<a:t>标题</a:t>"))
        assertTrue("页码需在 1-1 内" in read("deck.pptx", pptx, "9").text)
    }

    @Test
    fun imageReturnsDataUrlAndLruCacheEvictsOldestBeyond64() = runTest {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val img = read("scan.jpg", jpeg)
        assertEquals(listOf("data:image/jpeg;base64," + Base64.encode(jpeg)), img.images)

        var calls = 0
        val fakeOcr = object : AgentOcrClient {
            override suspend fun recognize(fileName: String, bytes: ByteArray): AgentOcrClient.Result {
                calls++
                return AgentOcrClient.Result.Ok(listOf("page-$fileName"))
            }
        }
        AgentDocReader.cachedOcr(fakeOcr, "k0", "f0", byteArrayOf(0))
        for (i in 1..63) {
            AgentDocReader.cachedOcr(fakeOcr, "k$i", "f$i", byteArrayOf(i.toByte()))
        }
        AgentDocReader.cachedOcr(fakeOcr, "k0", "f0", byteArrayOf(0))
        assertEquals(64, calls)
        AgentDocReader.cachedOcr(fakeOcr, "k64", "f64", byteArrayOf(64))
        assertEquals(65, calls)
        AgentDocReader.cachedOcr(fakeOcr, "k0", "f0", byteArrayOf(0))
        assertEquals(65, calls)
        AgentDocReader.cachedOcr(fakeOcr, "k1", "f1", byteArrayOf(1))
        assertEquals(66, calls)
    }

    @Test
    fun legacyOfficeUsesOcrOnceAndExplainsWithoutIt() = runTest {
        val without = read("legacy.doc", byteArrayOf(9, 9, 9)).text
        assertTrue(without.startsWith("result: needs_ocr;") && Backend.legacyOfficeNote in without, without)

        var calls = 0
        val ocr = object : AgentOcrClient {
            override suspend fun recognize(fileName: String, bytes: ByteArray): AgentOcrClient.Result {
                calls++
                return AgentOcrClient.Result.Ok(listOf("第一页文字", "第二页文字"))
            }
        }
        assertTrue("【第 1 页】第一页文字" in read("old.ppt", byteArrayOf(7, 8, 9), "1-2", ocr).text)
        assertTrue("【第 2 页】第二页文字" in read("old.ppt", byteArrayOf(7, 8, 9), "2", ocr).text)
        assertEquals(1, calls)
    }
}
