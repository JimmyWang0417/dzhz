package com.xjtu.toolbox.ui.components

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 加载、空、出错、没开放只有 `StateComponents.kt` 那一套，短提示只有 `showBriefMessage` 一个出口。
 * 页面自己再写一套，主题的图和颜色就接不上，各页长得也不一样。扫全仓生产源码，拦下面几种写法：
 *
 * - 自己定义 `EmptyState` / `ErrorState` / `LoadingState` 这类组件；
 * - 整块加载自己放 `InfiniteProgressIndicator`、`MorphingLoader` 或不写尺寸的 `CircularProgressIndicator`
 *   （按钮里、列表底部的小圈写明 `size` 就行）；
 * - 直接 `Toast.makeText`，或弹不带操作的 Snackbar（要「撤销」按钮时用 `showReplacing`）；
 * - 手写「暂无××」「没有找到××」「加载失败」这种文字。这条靠关键词认，换个说法就漏，只能算提醒。
 */
class PageStateGuardTest {

    private class Rule(val what: String, val pattern: Regex, val allowed: Map<String, String>, val ok: (code: String, at: MatchResult) -> Boolean = { _, _ -> false })

    private val rules = listOf(
        Rule(
            "自己定义了状态组件，用 StateComponents.kt 里的",
            Regex("""\bfun\s+(?:\w+\.)?(?:Empty|Error|Loading|Closed|Failed|NoData)(?:State|View|Block|Page|Placeholder|Indicator|Retry)\s*\("""),
            mapOf("ui/components/StateComponents.kt" to "就是那一套"),
        ),
        Rule(
            "整块加载用 LoadingState，放不进去的用 ThemedLoader",
            Regex("""\b(?:InfiniteProgressIndicator|MorphingLoader)\s*\("""),
            mapOf(
                "ui/components/StateComponents.kt" to "默认加载动画",
                "ui/components/MorphingLoader.kt" to "定义",
                "plugin/PluginsPage.kt" to "安装弹窗里和一行进度文字并排的小圈",
            ),
        ),
        Rule(
            "不写尺寸的大转圈：整块加载用 LoadingState，小圈写明 size",
            Regex("""\bCircularProgressIndicator\s*\("""),
            mapOf("desktop/DesktopTermReport.kt" to "手账是自己的深色封面，不跟主题"),
            ok = { code, at -> Regex("""\bsize\s*[=(]|\.size\(""").containsMatchIn(call(code, at.range.last)) },
        ),
        Rule(
            "短提示走 showBriefMessage；带按钮的用 showReplacing",
            Regex("""\bToast\.makeText\s*\(|\bshowSnackbar\s*\("""),
            mapOf(
                "platform/Toast.android.kt" to "App 不在前台时的兜底",
                "ui/components/AppSnackbar.kt" to "showReplacing 自己",
            ),
        ),
        Rule(
            "手写的空、出错文字，换成 EmptyState / ErrorState",
            Regex("""\bText\s*\(\s*"(?:暂无|没有找到|没有匹配|没有符合|未找到|加载失败)"""),
            mapOf(
                "agent/AgentWidget.kt" to "对话卡片里的一行",
                "pay/PaymentCodeScreen.kt" to "代金券卡片里的一行",
                "venue/VenueScreen.kt" to "订单卡片里的一行",
                "jiaocai/JiaocaiSearchContent.kt" to "搜索结果上方的一行说明",
                "lms/LmsLearningRecordsView.kt" to "记录列表里的一行",
                "notification/NoticeSourcePicker.kt" to "来源选择弹层里的一行",
                "community/DiscussionsScreen.kt" to "置顶帖下面的一行",
            ),
        ),
    )

    @Test
    fun `状态画面和短提示都走统一组件`() {
        val root = File("../..").canonicalFile
        val sources = productionSources(root)
        assertTrue(sources.size > 500, "没扫到源码，仓库根认错了：$root")
        val found = sources.flatMap { f ->
            val path = f.relativeTo(root).invariantSeparatorsPath
            offenders(f.readText()).map { (rule, line) -> Triple(path, rule, line) }
        }
        val bad = found.filter { (path, rule, _) -> rule.allowed.keys.none { path.endsWith(it) } }
        assertTrue(bad.isEmpty(), bad.joinToString("\n", "\n") { (path, rule, line) -> "$path:$line  ${rule.what}" })
        // 名单里已经没有这种写法的条目删掉，免得以后借着它混进来
        val stale = rules.flatMap { rule -> rule.allowed.keys.filter { file -> found.none { it.second === rule && it.first.endsWith(file) } } }
        assertTrue(stale.isEmpty(), "这几条例外已经用不上了，从名单里删掉：$stale")
    }

    @Test
    fun `检查本身认得出违规写法`() {
        val bad = """
            internal fun BoxScope.EmptyState(title: String) { }
            Box { InfiniteProgressIndicator() }
            Box { CircularProgressIndicator() }
            CircularProgressIndicator(strokeWidth = 3.dp)
            Toast.makeText(context, "好了", Toast.LENGTH_SHORT).show()
            scope.launch { host.showSnackbar("好了") }
            Text(
                "暂无数据",
            )
        """.trimIndent()
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), offenders(bad).map { it.second }.sorted())
        val good = """
            EmptyState("暂无数据")
            ErrorState(message, onRetry = { load() })
            CircularProgressIndicator(
                size = 18.dp,
                strokeWidth = 2.dp,
            )
            CircularProgressIndicator(Modifier.size(16.dp))
            showBriefMessage("好了")
            snackbar.showReplacing("已删除", actionLabel = "撤销")
            // Text("暂无数据") 写在注释里不算
        """.trimIndent()
        assertEquals(emptyList(), offenders(good).map { it.second })
    }

    private fun offenders(src: String): List<Pair<Rule, Int>> {
        // 只去掉整行注释：字符串里的文案要留着给最后一条规则看
        val code = src.lines().joinToString("\n") { if (it.trimStart().startsWith("//") || it.trimStart().startsWith("*")) "" else it }
        return rules.flatMap { rule ->
            rule.pattern.findAll(code).filterNot { rule.ok(code, it) }.map { rule to 1 + code.substring(0, it.range.first).count { c -> c == '\n' } }
        }
    }

    /** 从 [open] 处的左括号到配对的右括号。 */
    private fun call(code: String, open: Int): String {
        var depth = 0
        for (i in open until code.length) when (code[i]) {
            '(' -> depth++
            ')' -> if (--depth == 0) return code.substring(open, i + 1)
        }
        return code.substring(open)
    }

    private fun productionSources(root: File): List<File> = root.walkTopDown()
        .onEnter { it == root || !(it.name == "build" || it.name.startsWith(".") || it.name == "node_modules" || it.name == "thirdparty") }
        .filter { f ->
            f.extension == "kt" && f.relativeTo(root).invariantSeparatorsPath.split('/').let { parts ->
                val i = parts.indexOf("src")
                i >= 0 && i + 1 < parts.size && (parts[i + 1] == "main" || parts[i + 1].endsWith("Main"))
            }
        }.toList()
}
