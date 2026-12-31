package com.xjtu.toolbox.guard

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `@Serializable` 类的伴生对象不能是 private / internal / protected：序列化插件把 serializer() 放进伴生对象，
 * 别的类要跨类读它；正式版经 R8 内联后变成直接读私有字段，运行时 IllegalAccessError（5.0.8 崩过）。
 * 调试版不开 R8 测不出来，所以在这里扫源码拦住。
 */
class SerializableCompanionGuardTest {
    private val restrictedCompanion = Regex("""\b(private|internal|protected)\s+companion\s+object\b""")
    private val declaration = Regex("""\b(class|interface|object)\b""")
    private val serializable = Regex("""@(kotlinx\.serialization\.)?Serializable\b""")

    @Test
    fun `Serializable 类的伴生对象是公开的`() {
        assertNoViolations(
            "这些 @Serializable 类的伴生对象要改成 public：",
            Repo.production.flatMap { file -> restrictedLines(file.source).map { "${file.path}:$it" } },
        )
    }

    @Test
    fun `检查本身认得出受限的伴生对象`() {
        val sample = """
            @Serializable
            data class Bad(val a: Int) {
                private companion object { const val X = 1 }
            }
            @Serializable data class Good(val a: Int) {
                companion object { const val X = 1 }
            }
            class Plain {
                private companion object { const val X = 1 }
            }
        """.trimIndent()
        assertEquals(listOf(3), restrictedLines(KotlinText(sample)))
    }

    /** 按花括号建出每个块的头部文本；伴生对象的上一层块头带 @Serializable 即违规。 */
    private fun restrictedLines(source: KotlinText): List<Int> {
        val code = source.code
        val headers = ArrayDeque<String>()
        val lines = mutableListOf<Int>()
        var headerStart = 0
        for (i in code.indices) {
            when (code[i]) {
                '{' -> {
                    val header = code.substring(headerStart, i)
                    if (restrictedCompanion.containsMatchIn(header) && headers.lastOrNull()?.let(::isSerializable) == true) {
                        lines += source.lineOf(i)
                    }
                    headers.addLast(header)
                    headerStart = i + 1
                }
                '}' -> {
                    headers.removeLastOrNull()
                    headerStart = i + 1
                }
                ';' -> headerStart = i + 1
            }
        }
        return lines
    }

    /** 块头里最后一个声明是否带 @Serializable：只看同一行和紧挨在上面的注解行，别把前一个声明的注解算进来。 */
    private fun isSerializable(header: String): Boolean {
        val keyword = declaration.findAll(header).lastOrNull()?.range?.first ?: return false
        val lines = header.substring(0, keyword).lines()
        val annotations = lines.dropLast(1).takeLastWhile { it.trim().startsWith("@") } + lines.last()
        return annotations.any(serializable::containsMatchIn)
    }
}
