package com.xjtu.toolbox.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 可保存状态（`rememberSaveable`、列表滚动位置、顶栏折叠状态等）都要放在函数的提前 `return` 之前。
 *
 * 同一函数里的几份共用一个存储键，按调用顺序取回。提前返回时少取一份，剩下的那份会被下次的第一个取走，
 * 类型不符就闪退（#1478）。
 */
class SaveableOrderGuardTest {
    private val state = """\bremember(?:Saveable(?:StateHolder)?|\w*(?:Lazy|Pager|Scroll|AppBar)\w*(?:State|Behavior))\b\s*(?=[(<{])"""
    /** 只认不带值的 `return`（带不带标签都算）：带值的多半是函数末尾的返回值。 */
    private val token = Regex("""[{}]|\breturn\b(?:@\w+)?(?=[ \t]*[\r\n}])|$state""")
    private val ignored = Regex("/\\*[\\s\\S]*?\\*/|\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|//[^\\n]*")

    private class Block(val start: Int) {
        val states = mutableListOf<Int>()
        val returns = mutableListOf<Int>()
    }

    /** 夹在两份可保存状态之间的提前返回所在的行号。 */
    private fun misplacedReturns(source: String): List<Int> {
        val code = ignored.replace(source) { match -> match.value.replace(Regex("[^\\n]"), " ") }
        val blocks = ArrayDeque<Block>()
        val lines = mutableListOf<Int>()
        for (match in token.findAll(code)) {
            val at = match.range.first
            when {
                match.value == "{" -> blocks.addLast(Block(at))
                match.value == "}" -> {
                    val block = blocks.removeLastOrNull() ?: break
                    block.returns.firstOrNull { r -> block.states.any { it < r } && block.states.any { it > r } }
                        ?.let { r -> lines += code.take(r).count { it == '\n' } + 1 }
                }
                match.value.startsWith("return") -> {
                    // 不带标签的离开所在的函数（含局部函数），带标签的只离开标签所指的那一层
                    val label = match.value.substringAfter('@', "")
                    val target = Regex(if (label.isEmpty()) """\bfun\b""" else """\b$label\b""")
                    val outermost = blocks.indexOfLast { block ->
                        target.containsMatchIn(code.substring(0, block.start).takeLastWhile { it !in "{};" })
                    }
                    if (outermost >= 0 || label.isEmpty()) blocks.drop(maxOf(outermost, 0)).forEach { it.returns += at }
                }
                // 函数声明不是调用
                Regex("""\bfun\s+$""").containsMatchIn(code.substring(maxOf(0, at - 20), at)) -> Unit
                else -> blocks.lastOrNull()?.states?.add(at)
            }
        }
        return lines
    }

    @Test
    fun `可保存状态要放在提前返回之前`() {
        val root = File("../..").canonicalFile
        val sources = root.walkTopDown()
            .onEnter { it == root || !(it.name == "build" || it.name == "thirdparty" || it.name == "node_modules" || it.name.startsWith(".")) }
            .filter { it.isFile && it.extension == "kt" }
            .filter { Regex("/src/(main|\\w+Main)/").containsMatchIn("/" + it.relativeTo(root).invariantSeparatorsPath) }
            .toList()
        assertTrue(sources.size > 500, "没扫到源码，仓库根认错了：$root")
        val offenders = sources.flatMap { file ->
            val text = file.readText()
            if ("@Composable" !in text) emptyList()
            else misplacedReturns(text).map { "${file.relativeTo(root).invariantSeparatorsPath}:$it" }
        }
        assertTrue(offenders.isEmpty(), "把 return 之后的可保存状态移到它前面：\n" + offenders.joinToString("\n"))
    }

    @Test
    fun `检查本身认得出错误写法`() {
        val bad = "@Composable fun Page() {\n var open by rememberSaveable { mutableStateOf(false) }\n if (empty) {\n return\n }\n val list = rememberLazyListState()\n}"
        assertEquals(listOf(4), misplacedReturns(bad))
        assertEquals(emptyList(), misplacedReturns(bad.replace(" return\n", " return@click\n")))
        assertEquals(emptyList(), misplacedReturns(bad.replace("if (empty) {", "fun load() {")))
        assertEquals(listOf(4), misplacedReturns(bad.replace("rememberLazyListState", "rememberSaveableStateHolder")))
    }

    @Test
    fun `内容块里的提前返回只看标签所指的那一层`() {
        val bad = "@Composable fun Page() {\n Column {\n var open by rememberSaveable { mutableStateOf(false) }\n if (empty) {\n return@Column\n }\n val list = rememberLazyListState()\n }\n}"
        assertEquals(listOf(5), misplacedReturns(bad))
        assertEquals(emptyList(), misplacedReturns(bad.replace("if (empty) {\n return@Column", "LaunchedEffect(Unit) {\n return@LaunchedEffect")))
    }
}
