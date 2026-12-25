package com.xjtu.toolbox.agent

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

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
    fun `中间没写出来的空单元格留出空位，后面的列不往前挪`() {
        val bytes = xlsx("xl/worksheets/sheet1.xml" to """<sheetData><row r="2"><c r="B2"><v>1</v></c><c r="D2"><v>95</v></c></row></sheetData>""")
        assertEquals("\t1\t\t95", AgentDocReader.xlsxText(bytes))
    }
}
