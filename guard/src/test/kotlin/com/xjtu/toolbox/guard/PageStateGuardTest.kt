package com.xjtu.toolbox.guard

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 加载、空、出错、没开放只用组件库 `io.github.dzhz.ui.feedback` 那一套，短提示只有 `showBriefMessage` 一个出口。
 * 页面自己再写一套，主题的图和颜色就接不上，各页长得也不一样。拦下面几种写法：
 *
 * - 自己定义 `EmptyState` / `ErrorState` / `LoadingState` 这类组件；
 * - 整块加载自己放 `MorphingLoader` 或不写尺寸的 `LoadingArc`
 *   （按钮里、列表底部的小圈写明 `size` 就行）；
 * - 直接 `Toast.makeText`，或自己挂 `BannerHost`（能撤销的用 `showUndo`）；
 * - 手写「暂无××」「没有找到××」「加载失败」这种文字。这条靠关键词认，换个说法就漏，只能算提醒。
 */
class PageStateGuardTest {

    /** 一种违规写法：[find] 给出它在源码里的位置，[allowed] 是例外的文件和原因。 */
    private class Rule(
        val what: String,
        val allowed: Map<String, String> = emptyMap(),
        val find: (KotlinText) -> Sequence<Int>,
    )

    private val explicitSize = Regex("""\bsize\s*[=(]|\.size\(""")
    private val textCallBefore = Regex("""\bText\s*\($""")
    private val stateWords = Regex("""^(?:暂无|没有找到|没有匹配|没有符合|未找到|加载失败)""")

    private val rules = listOf(
        Rule(
            "自己定义了状态组件，用组件库里的",
            find = matches("""\bfun\s+(?:\w+\.)?(?:Empty|Error|Loading|Closed|Failed|NoData)(?:State|View|Block|Page|Placeholder|Indicator|Retry)\s*\("""),
        ),
        Rule(
            "整块加载用 LoadingState，放不进去的用 ThemedLoader",
            find = matches("""\bMorphingLoader\s*\("""),
        ),
        Rule("不写尺寸的大转圈：整块加载用 LoadingState，小圈写明 size") { source ->
            Regex("""\bLoadingArc\s*\(""").findAll(source.code)
                .filterNot { explicitSize.containsMatchIn(arguments(source.code, it.range.last)) }
                .map { it.range.first }
        },
        Rule(
            "短提示走 showBriefMessage / showFailure，能撤销的用 showUndo",
            allowed = mapOf(
                "platform/Toast.android.kt" to "App 不在前台时的兜底",
                "main/BriefMessageHost.kt" to "手机外壳",
                "desktop/ToolboxDesktopApp.kt" to "桌面外壳",
                "web/ToolboxWebApp.kt" to "网页外壳",
            ),
            find = matches("""\bToast\.makeText\s*\(|\bBannerHost\s*\("""),
        ),
        Rule(
            "手写的空、出错文字，换成 EmptyState / ErrorState",
            allowed = mapOf("agent/AgentWidget.kt" to "对话卡片里的一行"),
        ) { source ->
            source.literals.asSequence()
                .filter { stateWords.containsMatchIn(it.content) }
                .filter { textCallBefore.containsMatchIn(source.code.substring(0, it.start).trimEnd()) }
                .map { it.start }
        },
    )

    private fun matches(pattern: String): (KotlinText) -> Sequence<Int> {
        val regex = Regex(pattern)
        return { source -> regex.findAll(source.code).map { it.range.first } }
    }

    @Test
    fun `状态画面和短提示都走统一组件`() {
        val found = Repo.production.flatMap { file ->
            offenders(file.source).map { (rule, line) -> Triple(file.path, rule, line) }
        }
        assertNoViolations(
            "换成组件库里的写法：",
            found.filter { (path, rule, _) -> rule.allowed.keys.none(path::endsWith) }
                .map { (path, rule, line) -> "$path:$line  ${rule.what}" },
        )
        assertNoStaleExceptions(
            rules.flatMap { rule ->
                rule.allowed.keys.filter { name -> found.none { (path, hit, _) -> hit === rule && path.endsWith(name) } }
            },
        )
    }

    @Test
    fun `检查本身认得出违规写法`() {
        val bad = """
            internal fun BoxScope.EmptyState(title: String) { }
            Box { MorphingLoader() }
            Box { LoadingArc() }
            LoadingArc(strokeWidth = 3.dp)
            Toast.makeText(context, "好了", Toast.LENGTH_SHORT).show()
            BannerHost(state)
            Text("暂无数据")
            Text(
                // 中间隔着一行很长的注释，也要认得出来：${"长".repeat(100)}
                "没有找到课程",
            )
            val shown = "${'$'}{Toast.makeText(context, text, Toast.LENGTH_SHORT).show()}"
        """.trimIndent()
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 10, 12), lines(bad))
        val good = """
            EmptyState("暂无数据")
            ErrorState(message, onRetry = { load() })
            LoadingArc(
                size = 18.dp,
                strokeWidth = 2.dp,
            )
            LoadingArc(Modifier.size(16.dp))
            showBriefMessage("好了")
            showUndo("已删除") { restore() }
            // Text("暂无数据") 写在注释里不算
        """.trimIndent()
        assertEquals(emptyList(), lines(good))
    }

    private fun lines(source: String): List<Int> = offenders(KotlinText(source)).map { it.second }.sorted()

    /** 违反的规则和所在行号。 */
    private fun offenders(source: KotlinText): List<Pair<Rule, Int>> =
        rules.flatMap { rule -> rule.find(source).map { rule to source.lineOf(it) } }

    /** 从 [open] 处的左括号到配对的右括号。 */
    private fun arguments(code: String, open: Int): String {
        var depth = 0
        for (i in open until code.length) when (code[i]) {
            '(' -> depth++
            ')' -> if (--depth == 0) return code.substring(open, i + 1)
        }
        return code.substring(open)
    }
}
