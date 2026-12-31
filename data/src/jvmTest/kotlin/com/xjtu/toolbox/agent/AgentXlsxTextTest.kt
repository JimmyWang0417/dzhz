package com.xjtu.toolbox.agent

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AgentXlsxTextTest {
    private fun xlsx(vararg parts: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> parts.forEach { (name, xml) -> zip.putNextEntry(ZipEntry(name)); zip.write(xml.toByteArray()) } }
    }.toByteArray()

    @Test
    fun `文本单元格换成表里的字，按行列输出，不混进序号`() {
        val bytes = xlsx(
            "xl/worksheets/sheet1.xml" to """<worksheet><cols><col min="1"/></cols><sheetData>
                <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
                <row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2" s="3"><v>95</v></c><c r="C2" s="1"/></row>
                <row r="3"><c r="A3" t="inlineStr"><is><t>李四</t></is></c><c r="B3"><f>A1</f><v>88.5</v></c></row>
                </sheetData></worksheet>""",
            "xl/sharedStrings.xml" to """<sst><si><t>姓名</t></si><si><r><t>成</t></r><r><t>绩</t></r></si><si><t xml:space="preserve">张三 &amp; 甲</t></si></sst>""",
        )
        assertEquals("姓名\t成绩\n张三 & 甲\t95\n李四\t88.5", AgentDocReader.xlsxText(bytes))
    }

    @Test
    fun `分享进来的文档取全部文字，幻灯片标页码，读不出的给 null`() {
        val docx = xlsx("word/document.xml" to "<w:p><w:r><w:t>第一段</w:t></w:r></w:p><w:p><w:r><w:t>第二段</w:t></w:r></w:p>")
        assertEquals("第一段\n第二段", AgentDocReader.officeText("a.docx", docx))
        val pptx = xlsx("ppt/slides/slide10.xml" to "<a:t>末页</a:t>", "ppt/slides/slide2.xml" to "<a:t>标题</a:t>")
        assertEquals("【第 1 页】标题\n【第 2 页】末页", AgentDocReader.officeText("a.pptx", pptx))
        assertEquals(null, AgentDocReader.officeText("a.docx", xlsx("word/other.xml" to "x")))
        assertEquals(null, AgentDocReader.officeText("a.doc", docx))
    }

    @Test
    fun `幻灯片按放映顺序编页，不按文件名`() {
        val pptx = xlsx(
            "ppt/presentation.xml" to """<p:sldIdLst><p:sldId id="257" r:id="rId3"/><p:sldId id="256" r:id="rId2"/></p:sldIdLst>""",
            "ppt/_rels/presentation.xml.rels" to """<Relationships><Relationship Id="rId2" Target="slides/slide1.xml"/><Relationship Target="/ppt/slides/slide2.xml" Id="rId3"/></Relationships>""",
            "ppt/slides/slide1.xml" to "<a:t>后放</a:t>", "ppt/slides/slide2.xml" to "<a:t>先放</a:t>",
        )
        assertEquals("【第 1 页】先放\n【第 2 页】后放", AgentDocReader.officeText("a.pptx", pptx))
    }

    @Test
    fun `解压后过大的文档拒绝读取`() {
        val bomb = xlsx("word/document.xml" to " ".repeat(17 * 1024 * 1024))
        assertFailsWith<IllegalStateException> { AgentDocReader.officeText("a.docx", bomb) }
    }

    @Test
    fun `中间没写出来的空单元格留出空位，后面的列不往前挪`() {
        val bytes = xlsx("xl/worksheets/sheet1.xml" to """<sheetData><row r="2"><c r="B2"><v>1</v></c><c r="D2"><v>95</v></c></row></sheetData>""")
        assertEquals("\t1\t\t95", AgentDocReader.xlsxText(bytes))
    }
}
