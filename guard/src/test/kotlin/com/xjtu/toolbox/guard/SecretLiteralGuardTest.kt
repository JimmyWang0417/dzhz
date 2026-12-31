package com.xjtu.toolbox.guard

import kotlin.test.Test
import kotlin.test.assertEquals

/** 全仓 Kotlin 文件（含测试）里不许出现 `sk-` 开头的密钥字面量，占位的假密钥也不行（#1177）。 */
class SecretLiteralGuardTest {
    private val secretKey = Regex("""(?<![A-Za-z0-9])sk-[A-Za-z0-9_-]{16,}""")

    @Test
    fun `源码里没有密钥形态的字面量`() {
        assertNoViolations(
            "疑似密钥，测试占位也不要用 sk- 开头：",
            Repo.kotlinFiles.flatMap { file -> secretLines(file.source.raw).map { "${file.path}:$it" } },
        )
    }

    @Test
    fun `检查本身认得出密钥，放过普通的连字符词`() {
        val sample = """
            val ok = "disk-cache-storage-path-0001"
            val bad = "${"sk"}-1234567890abcdef"
        """.trimIndent()
        assertEquals(listOf(2), secretLines(sample))
    }

    private fun secretLines(text: String): List<Int> =
        text.lines().withIndex().filter { secretKey.containsMatchIn(it.value) }.map { it.index + 1 }
}
