package com.xjtu.toolbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 防止疑似 `sk-` 密钥字面量（含测试占位假键）出现在全仓 Kotlin 文件里（见 issue #1177）。
 *
 * 放在 `:app` 的理由同 [PlainTextButtonGuardTest]：只改单个 feature 的 PR 也会跑这里的单测。
 */
class SecretLiteralGuardTest {

    /** 疑似 OpenAI 风格密钥的字面量特征。 */
    private val skKeyPattern = Regex("""(?<![A-Za-z0-9])sk-[A-Za-z0-9_-]{16,}""")

    private val skipDirs = setOf("build", ".gradle", ".git", "node_modules", "thirdparty", ".kotlin", ".idea")

    @Test
    fun `所有 Kotlin 文件不许出现 sk- 密钥形态字面量`() {
        val repoRoot = File("..").canonicalFile
        val sources = kotlinFiles(repoRoot)
        assertTrue("没扫到源码，仓库根认错了：$repoRoot", sources.size > 500)
        val offenders = sources
            .filterNot { it.name == "SecretLiteralGuardTest.kt" }
            .flatMap { file ->
                val path = file.relativeTo(repoRoot).invariantSeparatorsPath
                findSkKeyLines(file.readText()).map { "$path:$it" }
            }
        assertTrue(
            "检测到疑似 sk- 密钥字面量（测试占位请勿使用 sk- 前缀）：\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `扫描器本身能识别 sk- 密钥形态并放过普通连字符词`() {
        val keys = """
            val ok = "disk-cache-storage-path-0001"
            val bad = "${"sk"}-1234567890abcdef"
        """.trimIndent()
        assertEquals(listOf(2), findSkKeyLines(keys))
    }

    private fun findSkKeyLines(src: String): List<Int> =
        src.lineSequence()
            .mapIndexedNotNull { index, line -> if (skKeyPattern.containsMatchIn(line)) index + 1 else null }
            .toList()

    private fun kotlinFiles(root: File): List<File> =
        root.walkTopDown()
            .onEnter { dir -> dir == root || (!dir.name.startsWith(".") && dir.name !in skipDirs) }
            .filter { file -> file.isFile && file.extension == "kt" }
            .toList()
}
