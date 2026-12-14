package com.xjtu.toolbox.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 「`AppRoute` 的每一条声明在 `DesktopPage` 的顶层 `when` 里都有分支」这件事的机器可验版本。 */
class DesktopRouteCoverageJvmTest {

    /** 见文件头：每条断言都带上它。 */
    private val criterion = "桌面路由全覆盖" +
        "（59 条 AppRoute 声明 ↔ 59 条 DesktopPage 顶层分支，兜底的 NotPortedScreen 不可命中）"

    // ── 读源码 ──

    /** 仓库根目录：从工作目录往上找 `settings.gradle.kts`。 */
    private fun repoRoot(): File {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        error("找不到仓库根目录（settings.gradle.kts）：工作目录是 ${File(".").absolutePath}")
    }

    private val routeSource: String by lazy {
        File(repoRoot(), "shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/nav/AppRoute.kt").readText()
    }

    private val desktopAppSource: String by lazy {
        File(repoRoot(), "desktop/src/main/kotlin/com/xjtu/toolbox/desktop/ToolboxDesktopApp.kt").readText()
    }

    /** `AppRoute` 的一级声明（`@Serializable data object|class Xxx`），按源码顺序。 */
    private fun declaredRoutes(): List<String> =
        Regex("""@Serializable\s+data\s+(?:object|class)\s+(\w+)""")
            .findAll(routeSource)
            .map { it.groupValues[1] }
            .toList()

    /**
     * `DesktopPage(...)` 里 `when (route) {` 的顶层分支，按源码顺序（只认分支名，不认 `else`）。
     * 路由按业务域分了几组，认不得的由 `else -> DesktopXxxPage(...)` 交给下一组，这里顺着收齐。
     */
    private fun desktopPageBranches(): List<String> {
        val branches = mutableListOf<String>()
        var function: String? = "DesktopPage"
        while (function != null) function = collectBranches(function, branches)
        return branches
    }

    /** 收 [function] 里那个 `when` 的顶层分支；`else` 交给下一组时返回那一组的函数名。 */
    private fun collectBranches(function: String, into: MutableList<String>): String? {
        val start = desktopAppSource.indexOf("private fun $function(")
        require(start >= 0) { "找不到 $function —— 这段解析要跟着改：$criterion" }
        val lines = desktopAppSource.substring(start).lines()
        val whenLine = lines.indexOfFirst { it.trimEnd().endsWith("when (route) {") }
        require(whenLine >= 0) { "$function 里找不到 `when (route) {` —— 这段解析要跟着改：$criterion" }
        val whenIndent = lines[whenLine].takeWhile { it == ' ' }.length
        val branchIndent = whenIndent + 4
        val branchPrefix = " ".repeat(branchIndent)
        var next: String? = null
        for (line in lines.drop(whenLine + 1)) {
            if (line.isBlank()) continue
            val indent = line.takeWhile { it == ' ' }.length
            if (indent <= whenIndent) break // when 块结束
            if (indent != branchIndent) continue // 分支体内部（含嵌在里面的 when）
            val branch = line.removePrefix(branchPrefix)
            Regex("""^(?:is\s+)?AppRoute\.(\w+)""").find(branch)?.let { into += it.groupValues[1] }
            Regex("""^else\s*->\s*(\w+Page)\(""").find(branch)?.let { next = it.groupValues[1] }
        }
        return next
    }

    /** 兜底那一支的原文（`else -> NotPortedScreen(onNavigate)`）。 */
    private fun hasNotPortedElse(): Boolean =
        Regex("""^\s*else\s*->\s*NotPortedScreen\(""", RegexOption.MULTILINE).containsMatchIn(desktopAppSource)

    // ── 断言 ──

    @Test
    fun `59 条声明在 DesktopPage 的顶层 when 里各有分支`() {
        val declared = declaredRoutes()
        val branches = desktopPageBranches()

        assertEquals(59, declared.size, "AppRoute 的声明数不是 59 了（现在 ${declared.size}）：$criterion")
        assertEquals(59, branches.size,
            "DesktopPage 的顶层分支数不是 58 了（现在 ${branches.size}）：$criterion；" +
                "分支是这些：$branches",
        )
        assertEquals(branches.size, branches.toSet().size, "有重复的顶层分支：$branches —— $criterion")

        val missing = declared.filterNot { it in branches.toSet() }
        assertTrue(
            missing.isEmpty(),
            "这些 AppRoute 声明没有顶层分支（会落回 NotPortedScreen）：$missing —— $criterion；" +
                "加一条声明就要加一条分支（`when (route)` 里与其余分支同级那一行）",
        )
        val unknown = branches.filterNot { it in declared.toSet() }
        assertTrue(
            unknown.isEmpty(),
            "这些顶层分支不是 AppRoute 的声明（改过名字？还是声明被误删了？）：$unknown —— $criterion",
        )
    }

    @Test
    fun `兜底的 NotPortedScreen 不可命中`() {
        // 两个方向都为空（上面那条已经断言过），所以 `else` 这一支今天一条都接不到 ——
        // 留着它是因为它是「加一条路由忘了加分支」的最后一道可见退路（比白屏好）。
        assertTrue(
            hasNotPortedElse(),
            "DesktopPage 的 when 里没有 `else -> NotPortedScreen(...)` 了：它是「新路由忘了加分支」" +
                "那一条的最后退路，删掉它会让漏掉的分支变成编译错误（或者更糟：白屏）—— $criterion",
        )
        val declared = declaredRoutes()
        val branches = desktopPageBranches().toSet()
        val uncovered = declared.filterNot { it in branches }
        assertTrue(
            uncovered.isEmpty(),
            "还有声明没有自己的分支（⇒ else 仍可命中）：$uncovered —— $criterion",
        )
    }

    @Test
    fun `索引页上列的每一条都有真分支（DESKTOP_SUPPORTED_ROUTES 不许挂空）`() {
        val branches = desktopPageBranches().toSet()
        DESKTOP_SUPPORTED_ROUTES.forEach { (route, label) ->
            val name = route::class.simpleName
            assertTrue(
                name != null && name in branches,
                "索引页里的「$label」（${route.id}）在 DesktopPage 的分支里没有 $name —— " +
                    "「真能用」那一栏只放得下真能画的：$criterion",
            )
        }
    }
}
