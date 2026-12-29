package com.xjtu.toolbox.ui.glass

import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollOffset
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberReportedLazyGridState
import io.github.dzhz.ui.glass.rememberReportedLazyListState
import io.github.dzhz.ui.glass.rememberReportedScrollState
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 守住顶栏模糊滚动位置上报规矩：凡是用 [PageScaffold] / `CommunityPage` 且页内含滚动容器的页面，
 * 都必须把真实滚动位置报给顶栏（[ReportScrollPosition] / [ReportScrollOffset] / `rememberReported*State` /
 * `rememberRetainedLazyListState`），避免退回增量估算时滚深回拉丢模糊或回弹残留。
 */
class ScrollReportGuardTest {

    private val scaffoldCall = Regex("""\b(PageScaffold|CommunityPage)\s*\(""")
    private val scrollContainer = Regex(
        """\b(LazyColumn|LazyVerticalGrid|LazyVerticalStaggeredGrid)\s*[({]|\.\s*verticalScroll\s*\(""",
    )
    private val scrollReport = Regex(
        """\b(ReportScrollPosition|ReportScrollOffset|rememberReportedLazyListState|""" +
            """rememberReportedLazyGridState|rememberReportedScrollState|rememberRetainedLazyListState|PageList|PageColumn)\b""",
    )

    /**
     * 核对过、确认正文主列表已由自适应网格（内部自动上报）或独立组件处理，本文件里的滚动仅位于弹窗/底板/侧栏。
     * 条目过时同样会让测试失败。
     */
    private val reviewed = mapOf(
        "feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/bus/BusScreen.kt" to
            "主列表用 AdaptiveCardGrid（内置上报），verticalScroll 仅用于宽屏侧栏",
        "feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/campusmap/CampusMapScreen.kt" to
            "正文是地图，没有主列表；LazyColumn 仅用于搜索结果和底部面板",
        "feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/emptyroom/EmptyRoomScreen.kt" to
            "主列表用 AdaptiveRowGrid（内置上报），verticalScroll 仅用于选楼弹窗与宽屏侧栏",
        "feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/SchoolCourseScreen.kt" to
            "主列表用 AdaptiveCardGrid（内置上报），verticalScroll 仅用于课程详情底板",
        "feature/score/src/commonMain/kotlin/com/xjtu/toolbox/degree/DegreeScreen.kt" to
            "主列表用 AdaptiveCardGrid（内置上报），verticalScroll 仅用于详情弹窗",
        "feature/score/src/commonMain/kotlin/com/xjtu/toolbox/jwapp/JwappScoreScreen.kt" to
            "主列表由成绩分组列表负责上报，verticalScroll 仅用于 GPA 映射说明底板与弹窗",
    )

    @Test
    fun `带折叠顶栏的滚动页面必须上报真实滚动位置`() {
        val repoRoot = File("../..").canonicalFile
        val sources = productionSources(repoRoot)
        assertTrue(sources.size > 500, "没扫到源码，仓库根认错了：$repoRoot")

        val missing = sources.mapNotNull { file ->
            val path = file.relativeTo(repoRoot).invariantSeparatorsPath
            if (isMissingReport(file.readText())) path else null
        }.toSet()

        val stale = reviewed.keys - missing
        assertTrue(stale.isEmpty(), "这几条已经不再触发，请从 reviewed 中移除：$stale")

        val offenders = (missing - reviewed.keys).sorted()
        assertTrue(
            offenders.isEmpty(),
            "以下页面使用了 PageScaffold / CommunityPage 且含滚动容器，但未接入真实滚动位置上报；\n" +
                "请改用 PageList，或 rememberReportedLazyListState / rememberReportedLazyGridState / rememberReportedScrollState，" +
                "或调用 ReportScrollPosition：\n" + offenders.joinToString("\n"),
        )
    }

    @Test
    fun `检查本身认得出漏接与已接写法`() {
        val missingLazy = """
            @Composable fun BadList() {
                PageScaffold("标题") {
                    LazyColumn { item { Text("hi") } }
                }
            }
        """.trimIndent()
        assertTrue(isMissingReport(missingLazy))

        val missingScroll = """
            @Composable fun BadScroll() {
                CommunityPage("标题", onBack = {}) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {}
                }
            }
        """.trimIndent()
        assertTrue(isMissingReport(missingScroll))

        val goodReported = """
            @Composable fun GoodList() {
                PageScaffold("标题") {
                    LazyColumn(state = rememberReportedLazyListState()) {}
                }
            }
        """.trimIndent()
        assertFalse(isMissingReport(goodReported))

        val goodRetained = """
            @Composable fun GoodRetained() {
                PageScaffold("标题") {
                    LazyColumn(state = rememberRetainedLazyListState("k")) {}
                }
            }
        """.trimIndent()
        assertFalse(isMissingReport(goodRetained))

        val noScroll = """
            @Composable fun StaticPage() {
                PageScaffold("标题") { Box(Modifier.fillMaxSize()) }
            }
        """.trimIndent()
        assertFalse(isMissingReport(noScroll))
    }

    private fun isMissingReport(src: String): Boolean {
        val code = stripStringsAndComments(src)
        return scaffoldCall.containsMatchIn(code) &&
            scrollContainer.containsMatchIn(code) &&
            !scrollReport.containsMatchIn(code)
    }

    private fun productionSources(root: File): List<File> =
        root.walkTopDown()
            .onEnter { dir -> dir == root || !(dir.name == "build" || dir.name == "thirdparty" || dir.name.startsWith(".") || dir.name == "node_modules") }
            .filter { f ->
                f.isFile && f.extension == "kt" &&
                    f.relativeTo(root).invariantSeparatorsPath.let { path ->
                        path.split('/').let { parts ->
                            val i = parts.indexOf("src")
                            i >= 0 && i + 1 < parts.size && (parts[i + 1] == "main" || parts[i + 1].endsWith("Main"))
                        }
                    }
            }
            .toList()

    /** 去掉注释与字符串，避免注释里的示例触发误判。 */
    private fun stripStringsAndComments(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        while (i < src.length) {
            when {
                src.startsWith("//", i) -> {
                    val end = src.indexOf('\n', i).let { if (it < 0) src.length else it }
                    i = end
                }
                src.startsWith("/*", i) -> {
                    val end = src.indexOf("*/", i + 2).let { if (it < 0) src.length else it + 2 }
                    i = end
                }
                src.startsWith("\"\"\"", i) -> {
                    val end = src.indexOf("\"\"\"", i + 3).let { if (it < 0) src.length else it + 3 }
                    i = end
                }
                src[i] == '"' -> {
                    i++
                    while (i < src.length && src[i] != '"') {
                        i += if (src[i] == '\\') 2 else 1
                    }
                    if (i < src.length) i++
                }
                else -> {
                    out.append(src[i])
                    i++
                }
            }
        }
        return out.toString()
    }
}
