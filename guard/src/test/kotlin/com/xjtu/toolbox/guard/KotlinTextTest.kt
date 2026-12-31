package com.xjtu.toolbox.guard

import kotlin.test.Test
import kotlin.test.assertEquals

/** 各条检查都靠 [KotlinText] 分清代码和文字，它认错了，检查就会漏报或误报。 */
class KotlinTextTest {
    private fun contents(source: String) = KotlinText(source).literals.map { it.content }

    @Test
    fun `注释和字符串换成空格，长度和行号不变`() {
        val source = "val a = \"x{\" // }\n/* 外 /* 内 */ } */ val b = '}'\nval `it's` = 1"
        val text = KotlinText(source)
        assertEquals(source.length, text.code.length)
        assertEquals("val a =\n val b =\nval `it's` = 1", text.code.lines().joinToString("\n") { it.trimEnd().replace(Regex("^ +"), " ") })
        assertEquals(3, text.lineOf(source.indexOf("it's")))
        assertEquals("val `it's` = 1", text.lineTextAt(source.indexOf("it's")))
    }

    @Test
    fun `模板里的字符串单独成一项`() {
        assertEquals(listOf("共  门", "一", "多"), contents("val s = \"共 \${if (n == 1) \"一\" else \"多\"} 门\""))
        assertEquals(listOf("外", "内"), contents("val s = \"\"\"外\${f { \"内\" }}\"\"\""))
    }

    @Test
    fun `模板里的表达式算代码，其中的字符串不算`() {
        val source = "val s = \"共 \${f { g(\"{\") }} 门\""
        val code = KotlinText(source).code
        assertEquals(source.length, code.length)
        assertEquals("val s = f { g( ) }", code.trim().replace(Regex(" +"), " "))
    }

    @Test
    fun `转义的引号和美元号不结束字符串`() {
        assertEquals(listOf("""a\"b\${'$'}{c""", "d"), contents("""val s = "a\"b\${'$'}{c" + "d""""))
        assertEquals(listOf("x"), contents("""val q = '"'; val e = '\''; val s = "x""""))
    }

    @Test
    fun `三引号字符串可以跨行，结尾多出来的引号算正文`() {
        assertEquals(listOf("a\n\"b\""), contents("val s = \"\"\"a\n\"b\"\"\"\""))
    }
}
