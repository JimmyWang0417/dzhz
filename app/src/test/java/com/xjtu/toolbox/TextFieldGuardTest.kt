package com.xjtu.toolbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 拦住直接引用 `top.yukonga.miuix.kmp.basic.TextField` 的生产代码（#1237）。
 * miuix 0.9.5-rc03 的浮动 label 会折行压住正文，统一改用 `com.xjtu.toolbox.ui.components.TextField`。
 */
class TextFieldGuardTest {

    /** 查过、可以保留的文件 → 为什么。 */
    private val reviewed = emptyMap<String, String>()

    @Test
    fun `生产代码统一走 AppTextField`() {
        val repoRoot = File("..").canonicalFile
        assertTrue(
            "找不到 $APP_TEXT_FIELD_PATH",
            File(repoRoot, APP_TEXT_FIELD_PATH).isFile,
        )
        val sources = productionSources(repoRoot)
        assertTrue("没扫到源码，仓库根认错了：$repoRoot", sources.size > 500)
        val offenders = sources.flatMap { f ->
            val path = f.relativeTo(repoRoot).invariantSeparatorsPath
            if (path == APP_TEXT_FIELD_PATH || path in reviewed) emptyList()
            else findOffenders(f.readText()).map { "$path:$it" }
        }
        assertTrue(
            "这些文件仍直接引用 miuix TextField，请改用 com.xjtu.toolbox.ui.components.TextField：\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `检查本身认得出违规写法`() {
        val badExplicit = """
            package demo
            import top.yukonga.miuix.kmp.basic.TextField
            // import top.yukonga.miuix.kmp.basic.TextField
            val s = "top.yukonga.miuix.kmp.basic.TextField("
            /* top.yukonga.miuix.kmp.basic.TextField(value = "", onValueChange = {}) */
            fun f() = top.yukonga.miuix.kmp.basic.TextField("", {})
        """.trimIndent()
        assertEquals(listOf(2, 6), findOffenders(badExplicit))

        val badAlias = """
            package demo
            import top.yukonga.miuix.kmp.basic.TextField as MiuixField
        """.trimIndent()
        assertEquals(listOf(2), findOffenders(badAlias))

        val badWildcard = """
            package demo
            import top.yukonga.miuix.kmp.basic.*
            fun f() {
                TextField("", {})
                BasicTextField("", {})
            }
        """.trimIndent()
        assertEquals(listOf(4), findOffenders(badWildcard))

        val clean = """
            package demo
            import top.yukonga.miuix.kmp.basic.*
            import top.yukonga.miuix.kmp.basic.TextFieldDefaults
            import top.yukonga.miuix.kmp.basic.TextFieldColors
            import com.xjtu.toolbox.ui.components.TextField
            fun f() {
                TextField("", {})
                com.xjtu.toolbox.ui.components.TextField("", {})
                BasicTextField("", {})
            }
        """.trimIndent()
        assertEquals(emptyList<Int>(), findOffenders(clean))
    }

    private val explicitImport = Regex("""(?m)^\s*import\s+top\.yukonga\.miuix\.kmp\.basic\.TextField(?:\s|$)""")
    private val fqnCall = Regex("""top\.yukonga\.miuix\.kmp\.basic\.TextField\s*\(""")
    private val miuixWildcard = Regex("""(?m)^\s*import\s+top\.yukonga\.miuix\.kmp\.basic\.\*\s*$""")
    private val appExplicitImport = Regex("""(?m)^\s*import\s+com\.xjtu\.toolbox\.ui\.components\.TextField\s*$""")
    private val samePkg = Regex("""(?m)^\s*package\s+com\.xjtu\.toolbox\.ui\.components\s*$""")
    private val unqualifiedCall = Regex("""(?<![\w.])(?<!fun )TextField\s*\(""")

    private fun findOffenders(src: String): List<Int> {
        val code = stripStringsAndComments(src)
        val lines = mutableSetOf<Int>()
        for (m in explicitImport.findAll(code)) lines += lineOf(code, m.range.first)
        for (m in fqnCall.findAll(code)) lines += lineOf(code, m.range.first)
        if (miuixWildcard.containsMatchIn(code) && !appExplicitImport.containsMatchIn(code) && !samePkg.containsMatchIn(code)) {
            for (m in unqualifiedCall.findAll(code)) lines += lineOf(code, m.range.first)
        }
        return lines.sorted()
    }

    private fun lineOf(text: String, index: Int): Int =
        text.substring(0, index).count { it == '\n' } + 1

    /** 全仓生产源集（含 desktop/ 与 web/）：KMP 模块 `src/<xxx>Main/`，安卓模块 `src/main/`。 */
    private fun productionSources(root: File): List<File> =
        root.walkTopDown()
            .onEnter { dir ->
                dir == root || !(dir.name == "build" || dir.name.startsWith(".") || dir.name == "node_modules")
            }
            .filter { f ->
                f.isFile && f.extension == "kt" &&
                    f.relativeTo(root).invariantSeparatorsPath.split('/').let { parts ->
                        val i = parts.indexOf("src")
                        i >= 0 && i + 1 < parts.size && (parts[i + 1] == "main" || parts[i + 1].endsWith("Main"))
                    }
            }
            .toList()

    private companion object {
        const val APP_TEXT_FIELD_PATH =
            "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/components/AppTextField.kt"
    }
}
