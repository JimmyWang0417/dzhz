package com.xjtu.toolbox.ui.markdown

import dev.snipme.highlights.model.SyntaxLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [highlightCode] 与 [fenceLanguage] 的断言；染色在 commonTest（JVM）上跑得动，顺便当解析器不崩的冒烟。 */
class CodeHighlightTest {

    @Test
    fun `围栏信息串映射到语言`() {
        assertEquals(SyntaxLanguage.KOTLIN, fenceLanguage("kotlin"))
        assertEquals(SyntaxLanguage.KOTLIN, fenceLanguage("Kt"))
        assertEquals(SyntaxLanguage.PYTHON, fenceLanguage("python"))
        assertEquals(SyntaxLanguage.JAVASCRIPT, fenceLanguage("js"))
        assertEquals(SyntaxLanguage.SHELL, fenceLanguage("bash"))
        assertEquals(null, fenceLanguage(""))
        assertEquals(null, fenceLanguage("mermaid"))
        assertEquals(null, fenceLanguage("text"))
    }

    @Test
    fun `认识的语言染出颜色，不认识的原样返回`() {
        val theme = codeTheme(dark = false)
        val kotlin = highlightCode("val answer = 42 // 命中", SyntaxLanguage.KOTLIN, theme)
        assertEquals("val answer = 42 // 命中", kotlin.text)
        assertTrue(kotlin.spanStyles.isNotEmpty(), "val / 42 / 注释应带染色")

        val plain = highlightCode("val answer = 42", null, theme)
        assertEquals("val answer = 42", plain.text)
        assertTrue(plain.spanStyles.isEmpty())
    }

    @Test
    fun `解析器对怪输入不崩，染坏了也不比不染色更差`() {
        val theme = codeTheme(dark = true)
        for (code in listOf("", "\n\n", "((((", "\"未闭合", "中文注释😀", "```x")) {
            val s = highlightCode(code, SyntaxLanguage.KOTLIN, theme)
            assertEquals(code, s.text)
        }
        // 区间越界被钳住：染色范围不越过文本
        val s = highlightCode("val a = 1", SyntaxLanguage.JAVA, theme)
        s.spanStyles.forEach { assertTrue(it.start >= 0 && it.end <= s.text.length) }
    }
}
