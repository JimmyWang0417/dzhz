package com.xjtu.toolbox.html.dom

import kotlin.test.Test
import kotlin.test.assertEquals

/** HtmlDom 的表格隐式闭合与命名实体解码回归测试。 */
class HtmlDomTest {
    @Test
    fun `省略结束标签的单元格与行会被平铺解析`() {
        val html = """
            <table>
            <tr><td>课程名<td>书名<td>作者</tr>
            <tr><td>数学<td>教材甲<td>作者甲</tr>
            </table>
        """.trimIndent()
        val doc = HtmlDom.parseDocument(html)
        val rows = doc.elements().filter { it.tag == "tr" }.toList()
        assertEquals(2, rows.size)
        val dataCells = rows[1].elements().filter { it.tag == "td" }.map { it.text() }.toList()
        assertEquals(listOf("数学", "教材甲", "作者甲"), dataCells)
    }

    @Test
    fun `省略行结束标签时相邻行互不嵌套`() {
        val html = "<table><tr><td>一<td>二<tr><td>三<td>四</table>"
        val doc = HtmlDom.parseDocument(html)
        val rows = doc.elements().filter { it.tag == "tr" }.toList()
        assertEquals(2, rows.size)
        assertEquals(listOf("一", "二"), rows[0].elements().filter { it.tag == "td" }.map { it.text() }.toList())
        assertEquals(listOf("三", "四"), rows[1].elements().filter { it.tag == "td" }.map { it.text() }.toList())
    }

    @Test
    fun `解码拉丁扩展与希腊字母命名实体`() {
        assertEquals("Poincaré", HtmlDom.decodeEntities("Poincar&eacute;"))
        assertEquals("α + β = γ", HtmlDom.decodeEntities("&alpha; + &beta; = &gamma;"))
    }
}
