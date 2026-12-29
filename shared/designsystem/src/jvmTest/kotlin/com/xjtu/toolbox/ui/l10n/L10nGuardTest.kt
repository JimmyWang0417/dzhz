package com.xjtu.toolbox.ui.l10n

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 渐进式 L10n 防回退守卫：
 * 每完成一个模块的 l10n 迁移，就将其相对路径加入 [guardedModules]。
 * 之后该模块生产源码中若出现未豁免的硬编码中文字符串，单测直接红灯。
 *
 * 豁免方式：
 * - 单行豁免（如上游爬虫/HTML 解析关键字）：在所在行加上 `// l10n-ignore`
 * - 整文件豁免（如纯上游协议/中文词典）：在文件前 10 行内加上 `// l10n-ignore-file`
 */
class L10nGuardTest {

    private val guardedModules = listOf(
        "feature/agent-rive",
        "feature/attendance",
        "feature/jiaocai",
        "shared/navigation",
        "shared/network",
        "feature/account",
        "core",
        "feature/webvpn",
        "feature/library",
        "feature/notice",
        "feature/score",
        "feature/home",
        "shared/designsystem",
        "feature/community",
        "feature/lms",
        "data",
        "feature/settings",
        "feature/schedule",
        "feature/campus",
        "ios",
        "desktop",
        "server",
        "web",
        "shared/data",
        "app",
    )

    @Test
    fun `已迁移模块的生产源码不得出现未豁免的硬编码中文`() {
        val repoRoot = File("../..").canonicalFile
        val offenders = mutableListOf<String>()

        for (moduleDir in guardedModules) {
            val dir = File(repoRoot, moduleDir)
            assertTrue(dir.isDirectory, "守卫模块路径不存在：$dir")
            val files = productionKotlinFiles(dir)
            assertTrue(files.isNotEmpty(), "守卫模块未扫到生产源码：$moduleDir")
            for (file in files) {
                val rel = file.relativeTo(repoRoot).invariantSeparatorsPath
                for ((line, snippet) in findHardcodedCjk(file.readText())) {
                    offenders += "$rel:$line  \"$snippet\""
                }
            }
        }

        assertTrue(
            offenders.isEmpty(),
            "已纳入 L10n 守卫的模块出现硬编码中文字符串（请迁入模块 l10n/*.json，若是上游协议关键字请加 `// l10n-ignore`）：\n" +
                offenders.joinToString("\n"),
        )
    }

    @Test
    fun `守卫检查本身能识别硬编码中文、嵌套插值字符串并尊重豁免标记`() {
        val sample = """
            package demo
            // 注释里的中文不算
            /* 块注释里的中文
               也不算 */
            fun demo(ok: Boolean) {
                val bad = "未迁移的文案"
                val nested = "${'$'}{if (ok) "正常" else "缺勤"}"
                val `can't` = "反引号后的文案"
                val ignored = "上游爬虫字段" // l10n-ignore
                val okText = "English only"
            }
        """.trimIndent()

        val hits = findHardcodedCjk(sample)
        assertEquals(
            listOf("未迁移的文案", "正常", "缺勤", "反引号后的文案"),
            hits.map { it.second },
            "应命中未豁免文案、插值内嵌套中文字符串及反引号标识符后的文案，实际：$hits",
        )

        val ignoredFile = """
            // l10n-ignore-file
            package demo
            val keyword = "教务处"
        """.trimIndent()
        assertTrue(findHardcodedCjk(ignoredFile).isEmpty())
    }

    private fun productionKotlinFiles(moduleRoot: File): List<File> {
        val srcDir = File(moduleRoot, "src")
        if (!srcDir.isDirectory) return emptyList()
        return srcDir.walkTopDown()
            .filter { file ->
                if (!file.isFile || file.extension != "kt") return@filter false
                val rel = file.relativeTo(srcDir).invariantSeparatorsPath
                val sourceSet = rel.substringBefore('/')
                sourceSet == "main" || sourceSet.endsWith("Main")
            }
            .toList()
    }

    internal fun findHardcodedCjk(source: String): List<Pair<Int, String>> =
        KotlinCjkStringScanner(source).scan()
}

/** 轻量 Kotlin 字符串扫描器：正确跳过注释，并递归扫描 `${ ... }` 插值表达式内的嵌套字符串。 */
private class KotlinCjkStringScanner(private val source: String) {
    private val lines = source.lines()
    private val hits = mutableListOf<Pair<Int, String>>()
    private val cjkRegex = Regex("""[\u4e00-\u9fff]""")
    private var i = 0
    private val n = source.length
    private var line = 1

    fun scan(): List<Pair<Int, String>> {
        if (lines.take(10).any { it.contains("l10n-ignore-file") }) return emptyList()
        scanCode(stopAtClosingBrace = false)
        return hits
    }

    private fun scanCode(stopAtClosingBrace: Boolean) {
        var braceDepth = 0
        while (i < n) {
            val c = source[i]
            when {
                c == '\n' -> { line++; i++ }
                startsWith("//") -> skipLineComment()
                startsWith("/*") -> skipBlockComment()
                startsWith("\"\"\"") -> readTripleString()
                c == '"' -> readDoubleString()
                c == '`' -> skipBacktickIdentifier()
                c == '\'' -> skipCharLiteral()
                stopAtClosingBrace && c == '{' -> { braceDepth++; i++ }
                stopAtClosingBrace && c == '}' -> {
                    i++
                    if (braceDepth == 0) return
                    braceDepth--
                }
                else -> i++
            }
        }
    }

    private fun skipLineComment() {
        val end = source.indexOf('\n', i)
        i = if (end == -1) n else end
    }

    private fun skipBlockComment() {
        var depth = 1
        i += 2
        while (i < n && depth > 0) {
            when {
                source[i] == '\n' -> { line++; i++ }
                startsWith("/*") -> { depth++; i += 2 }
                startsWith("*/") -> { depth--; i += 2 }
                else -> i++
            }
        }
    }

    private fun skipBacktickIdentifier() {
        i++
        while (i < n && source[i] != '`' && source[i] != '\n') i++
        if (i < n && source[i] == '`') i++
    }

    private fun skipCharLiteral() {
        i++
        if (i < n && source[i] == '\\') i += 2
        while (i < n && source[i] != '\'' && source[i] != '\n') i++
        if (i < n && source[i] == '\'') i++
    }

    private fun readTripleString() {
        val startLine = line
        i += 3
        val sb = StringBuilder()
        while (i < n && !startsWith("\"\"\"")) {
            when {
                startsWith("\${") -> {
                    i += 2
                    scanCode(stopAtClosingBrace = true)
                }
                source[i] == '\n' -> { sb.append('\n'); line++; i++ }
                else -> { sb.append(source[i]); i++ }
            }
        }
        if (startsWith("\"\"\"")) i += 3
        recordIfCjk(startLine, sb.toString())
    }

    private fun readDoubleString() {
        val startLine = line
        i++
        val sb = StringBuilder()
        while (i < n) {
            val ch = source[i]
            when {
                ch == '\\' && i + 1 < n -> { sb.append(ch).append(source[i + 1]); i += 2 }
                startsWith("\${") -> {
                    i += 2
                    scanCode(stopAtClosingBrace = true)
                }
                ch == '"' -> { i++; break }
                ch == '\n' -> { line++; i++; break }
                else -> { sb.append(ch); i++ }
            }
        }
        recordIfCjk(startLine, sb.toString())
    }

    private fun recordIfCjk(startLine: Int, content: String) {
        if (cjkRegex.containsMatchIn(content) && !lines.getOrNull(startLine - 1).orEmpty().contains("l10n-ignore")) {
            hits += startLine to content.trim().take(40)
        }
    }

    private fun startsWith(token: String): Boolean = source.startsWith(token, i)
}
