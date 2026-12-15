package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.browser.shareableUrl
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.webvpn.WebVpnUtil
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 内置浏览器（`AppRoute.Browser`）在桌面端的装配验收。 */
class DesktopBrowserJvmTest {

    @Test
    fun `中转页不进索引页（空地址点进去只有「链接为空」）`() {
        assertNull(
            DESKTOP_SUPPORTED_ROUTES.firstOrNull { (it.first as? AppRoute.Browser)?.url?.isBlank() == true },
            "不带地址的 AppRoute.Browser 只由别的页带着地址跳进来，索引页只列带固定地址的（如「网站导航」）",
        )
    }

    @Test
    fun `WebVPN 网关地址换回原始地址 —— 与 app 侧的「在外部浏览器打开」同一条规则`() {
        val original = "https://notice.example.invalid/2026/summer-camp"
        val gateway = WebVpnUtil.toVpnUrl(original)
        assertNotEquals(original, gateway, "夹具网址应当编得出网关地址（否则这一支什么都没测到）")
        assertTrue(gateway.startsWith("https://webvpn.xjtu.edu.cn/"), "网关地址形状不对：$gateway")

        assertEquals(
            original.trimEnd('/'),
            shareableUrl(gateway, WebVpnUtil).trimEnd('/'),
            "网关地址要还原成原始地址：$gateway",
        )
    }

    /** 四处 `is AppRoute.Browser ->` 用的是同一个判据（纯源码断言：这一条不渲染、不弹浏览器）。 */
    @Test
    fun `四处都用同一个判据 —— 没有哪一处又写回 r_url_isNotBlank`() {
        val sites = Regex("""is AppRoute\.Browser ->[^\n]*""")
            .findAll(desktopAppSource())
            .map { it.value.trim() }
            .toList()

        assertEquals(
            4,
            sites.size,
            "`ToolboxDesktopApp.kt` 里 `is AppRoute.Browser ->` 应当是四处" +
                "（日程 / 消息收纳 / 通知公告那三处 onNavigate + 顶层那条挂 `DesktopBrowserScreen` 的分支），" +
                "现在是 ${sites.size} 处：$sites",
        )
        val offenders = sites.filterNot { it.contains("desktopBrowserTarget(") || it.contains("DesktopBrowserScreen(") }
        assertTrue(
            offenders.isEmpty(),
            "这些 `is AppRoute.Browser ->` 分支没有走 `desktopBrowserTarget(...)`（或 `DesktopBrowserScreen(...)`），" +
                "也就是把路由带的 `then` 丢掉了：$offenders",
        )
    }

    /** 仓库根目录：从工作目录往上找 `settings.gradle.kts`（Gradle 的 Test 任务以模块目录为工作目录）。 */
    private fun repoRoot(): File {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        error("找不到仓库根目录（settings.gradle.kts）：工作目录是 ${File(".").absolutePath}")
    }

    /** 外壳的源码 —— `is AppRoute.Browser ->` 那四处的判据从它读（与渲染无关，纯文本断言）。 */
    private fun desktopAppSource(): String = File(
        repoRoot(),
        "desktop/src/main/kotlin/com/xjtu/toolbox/desktop/ToolboxDesktopApp.kt",
    ).readText()
}
