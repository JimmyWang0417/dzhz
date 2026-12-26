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
    fun `标签里多一个引号，不影响后面的内容`() {
        for (attr in listOf("""width="20%"\"""", """title="关于“双一流"讲座\"""", """title = "a>b" '""")) {
            val doc = HtmlDom.parseDocument("<table><tr><td ${attr.replace("\\", "")}>一</td><td>二</td></tr></table>")
            assertEquals(listOf("一", "二"), doc.elements().filter { it.tag == "td" }.map { it.text() }.toList(), attr)
        }
    }

    @Test
    fun `解码拉丁扩展与希腊字母命名实体`() {
        assertEquals("Poincaré", HtmlDom.decodeEntities("Poincar&eacute;"))
        assertEquals("α + β = γ", HtmlDom.decodeEntities("&alpha; + &beta; = &gamma;"))
    }

    @Test
    fun `公式符号要带分号才解码，网址参数不动`() {
        assertEquals("∑x ∈ R，√2 ≈ 1.4", HtmlDom.decodeEntities("&sum;x &isin; R，&radic;2 &asymp; 1.4"))
        val url = "https://e.xjtu.edu.cn/?a=1&sub=2&part=3&image=4&not=5"
        assertEquals(url, HtmlDom.decodeEntities(url))
    }

    @Test
    fun `单元格里多余的结束标签不关闭表格外的容器`() {
        val html = """<div id="box"><table><tr><td>甲</div></td></tr></table><p>后文</p></div><p>外面</p>"""
        val box = HtmlDom.parseDocument(html).elements().first { it.attr("id") == "box" }
        assertEquals("甲 后文", box.text())
    }
}
