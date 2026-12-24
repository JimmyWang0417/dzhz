package com.xjtu.toolbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 拦住没设计过的窄灰胶囊：`TextButton` 不给颜色、也不撑满宽度，画出来就是一块默认灰底
 * （约定见 `docs/ui-guidelines.md` 的「按钮」）。
 *
 * 只拦这一种，因为它一眼能从源码看出来。弹窗里成对的「取消 / 确定」用了 `weight`，整行按钮用了 `fillMaxWidth`，
 * 该不该是灰的要看场景，这里不管。桌面和网页自己的页面（`desktop/`、`web/`）也不管。
 *
 * 放在 `:app`：只改 feature 的 PR 会跑这里的单测，不会跑 `:shared:designsystem` 的。
 */
class PlainTextButtonGuardTest {

    /** 查过、可以保留的文件 → 为什么。 */
    private val reviewed = mapOf(
        "app/src/main/java/com/xjtu/toolbox/plugin/PluginUiRenderer.kt" to "按插件给的描述画按钮，宽度由传进来的 modifier 决定",
    )

    @Test
    fun `不留没设计过的窄灰胶囊`() {
        val repoRoot = File("..").canonicalFile
        val sources = productionSources(repoRoot)
        assertTrue("没扫到源码，仓库根认错了：$repoRoot", sources.size > 500)
        val offenders = sources.flatMap { f ->
            val path = f.relativeTo(repoRoot).invariantSeparatorsPath
            if (path in reviewed) emptyList() else findOffenders(f.readText()).map { "$path:$it" }
        }
        assertTrue(
            "这些 TextButton 会画成默认灰胶囊。次要动作换成 TextLink，和主按钮并排的加 appTonalTextButtonColors()：\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `检查本身认得出违规写法`() {
        val src = """
            import top.yukonga.miuix.kmp.basic.TextButton
            // TextButton(text = "注释里的不算", onClick = {})
            TextButton(text = "重试", onClick = onRetry)
            TextButton(
                text = "a)", // 括号和注释（colors = 
                onClick = { go() },
            )
            TextButton(text = "取消", onClick = {}, modifier = Modifier.weight(1f))
            TextButton(text = "关闭", onClick = {}, modifier = Modifier.fillMaxWidth())
            TextButton(text = "拒绝", colors = appTonalTextButtonColors(), onClick = {})
            CouiToolbarTextButton(text = "x", onClick = {})
            /* TextButton(text = "块注释", onClick = {}) */
            val sample = "TextButton(onClick = {})"
            fun TextButton(text: String) = Unit
        """.trimIndent()
        assertEquals(listOf(3, 4), findOffenders(src))
    }

    private val call = Regex("""(?<!\w)(?<!fun )TextButton\s*\(""")
    private val styled = Regex("""\bcolors\s*=|\bfillMaxWidth\s*\(|\bweight\s*\(""")

    /** 违规调用所在行号。 */
    private fun findOffenders(src: String): List<Int> {
        val code = stripStringsAndComments(src)
        return call.findAll(code)
            .filterNot { styled.containsMatchIn(arguments(code, it.range.last + 1)) }
            .map { m -> code.substring(0, m.range.first).count { it == '\n' } + 1 }
            .toList()
    }

    /** 从左括号后面取到配对的右括号。 */
    private fun arguments(code: String, start: Int): String {
        var depth = 1
        for (i in start until code.length) {
            when (code[i]) {
                '(', '{', '[' -> depth++
                ')', '}', ']' -> if (--depth == 0) return code.substring(start, i)
            }
        }
        return code.substring(start)
    }

    /** 各模块的生产源集：KMP 模块是 `src/<xxx>Main/`，安卓模块是 `src/main/`。 */
    private fun productionSources(root: File): List<File> =
        root.walkTopDown()
            .onEnter { dir ->
                dir == root || !(dir.name == "build" || dir.name.startsWith(".") || dir.name == "node_modules" ||
                    dir.parentFile == root && (dir.name == "desktop" || dir.name == "web"))
            }
            .filter { f ->
                f.isFile && f.extension == "kt" &&
                    f.relativeTo(root).invariantSeparatorsPath.split('/').let { parts ->
                        val i = parts.indexOf("src")
                        i >= 0 && i + 1 < parts.size && (parts[i + 1] == "main" || parts[i + 1].endsWith("Main"))
                    }
            }
            .toList()
}
