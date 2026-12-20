package com.xjtu.toolbox.nav

import android.app.Application
import android.content.Intent
import android.net.Uri
import com.xjtu.toolbox.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
class ExternalEntrySecurityTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `仅不导出的内部入口别名才被信任为内部启动 Intent`() {
        val internal = MainActivity.internalLaunchIntent(context, AppRoute.Schedule.id)
        assertTrue(MainActivity.isInternalLaunchIntent(internal))
        assertEquals(MainActivity.INTERNAL_LAUNCH_ALIAS, internal.component?.className)
        assertEquals(AppRoute.Schedule.id, internal.getStringExtra(MainActivity.EXTRA_LAUNCH_ROUTE))

        // 第三方应用发往 exported MainActivity 的伪造 EXTRA_LAUNCH_ROUTE 必须被拒绝
        val spoofedMain = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_LAUNCH_ROUTE, AppRoute.Browser("https://evil.example").id)
        }
        assertFalse(MainActivity.isInternalLaunchIntent(spoofedMain))

        // 从最近任务历史重放的 Intent 不应再次消费内部路由
        val fromHistory = MainActivity.internalLaunchIntent(context, AppRoute.Schedule.id).apply {
            addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        }
        assertFalse(MainActivity.isInternalLaunchIntent(fromHistory))

        // 带 data 的外部深链不应走内部 extra 通道
        val withData = MainActivity.internalLaunchIntent(context, AppRoute.Schedule.id).apply {
            data = Uri.parse("xjtu://schedule")
        }
        assertFalse(MainActivity.isInternalLaunchIntent(withData))
    }

    @Test
    fun `notice_detail 深链只接受 id，忽略外部伪造的标题正文与外链`() {
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse(
                "xjtu://notice_detail?id=bulletin-2026&level=critical&title=%E4%BC%AA%E9%80%A0%E9%80%9A%E7%9F%A5" +
                    "&body=%E7%82%B9%E5%87%BB%E9%A2%86%E5%8F%96&url=https://evil.example",
            ),
        )
        val target = DeepLinkRouter.resolve(intent, schoolLinksApproved = true)!!
        assertEquals(AppRoute.NoticeDetail(noticeId = "bulletin-2026"), target.route)

        // 缺少或空白 id 的深链直接拒绝
        assertNull(DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, Uri.parse("xjtu://notice_detail?title=fake")), schoolLinksApproved = true))
        assertNull(DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, Uri.parse("xjtu://notice_detail?id=%20%20")), schoolLinksApproved = true))
    }

    @Test
    fun `系统交来的 https 学校链接原样进内置浏览器，其它一律拒绝`() {
        // 系统「默认打开」把学校链接交给本应用：整条原样交给内置浏览器（external），不解析路径
        listOf(
            "https://jwxt.xjtu.edu.cn/cjcx?xqdm=2025-2026-1&wd=%E6%88%90%E7%BB%A9#top",
            "https://xjtu.edu.cn/",
            "https://ywtb.xjtu.edu.cn/dataService/H5/pc/index.html?code=a%2Fb#/home",
            "https://unknown-sub.xjtu.edu.cn/whatever/path",
        ).forEach { url ->
            val target = DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, Uri.parse(url)), schoolLinksApproved = true)
            assertEquals(url, (target?.route as? AppRoute.Browser)?.url)
            assertTrue(url, (target?.route as AppRoute.Browser).external)
            assertNull(target?.prompt)
        }
        // http 学校链接也接（系统选中文字点「打开」按 http:// 派发），并升级成 https 再打开
        listOf(
            "http://jwxt.xjtu.edu.cn/cjcx?xqdm=2025-2026-1&wd=%E6%88%90%E7%BB%A9#top" to "https://jwxt.xjtu.edu.cn/cjcx?xqdm=2025-2026-1&wd=%E6%88%90%E7%BB%A9#top",
            "http://jwxt.xjtu.edu.cn/" to "https://jwxt.xjtu.edu.cn/",
            "http://ywtb.xjtu.edu.cn/main.html" to "https://ywtb.xjtu.edu.cn/main.html",
            "http://unknown-sub.xjtu.edu.cn/x" to "https://unknown-sub.xjtu.edu.cn/x",
        ).forEach { (url, expected) ->
            val target = DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, Uri.parse(url)), schoolLinksApproved = true)
            assertEquals(url, expected, (target?.route as? AppRoute.Browser)?.url)
            assertTrue(url, (target?.route as AppRoute.Browser).external)
        }
        // 非学校域、近似域名、带用户信息、非 http(s) scheme 都不走这个入口
        listOf(
            "http://example.com/",
            "http://notxjtu.edu.cn/",
            "http://xjtu.edu.cn.evil.com/",
            "http://user@jwxt.xjtu.edu.cn/",
            "https://example.com/",
            "https://xjtu.edu.cn.evil.com/",
            "https://notxjtu.edu.cn/",
            "https://user@jwxt.xjtu.edu.cn/",
            "https://user:pass@jwxt.xjtu.edu.cn/",
            "https://example.com/?next=https://jwxt.xjtu.edu.cn/",
            "javascript:alert(1)",
            "file:///etc/hosts",
        ).forEach { url ->
            assertNull(url, DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, Uri.parse(url)), schoolLinksApproved = true))
        }
        // xjtu:// 深链照常
        assertEquals(AppRoute.Schedule, DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, Uri.parse("xjtu://schedule")), schoolLinksApproved = true)?.route)
    }

    @Test
    fun `https 学校链接只认 ACTION_VIEW 且必须未被系统明确拒绝授权`() {
        val school = Uri.parse("https://jwxt.xjtu.edu.cn/cjcx?xqdm=1")
        // 系统「默认打开」派发的是 VIEW；其它 action 带 https 数据（显式拉起 MainActivity 伪造）一律不接
        listOf(Intent.ACTION_SEND, Intent.ACTION_MAIN, Intent.ACTION_PROCESS_TEXT, "com.example.ACTION_CUSTOM").forEach { action ->
            val intent = Intent(action).apply { data = school; addCategory(Intent.CATEGORY_BROWSABLE) }
            // 即使系统授权闸门放行（true），非 VIEW 的 https Intent 也不接
            assertNull(action, DeepLinkRouter.resolve(intent, schoolLinksApproved = true))
        }
        // 未获用户批准（或后来关掉了「打开支持的链接」）：哪怕 action 是 VIEW 也不接
        val view = Intent(Intent.ACTION_VIEW, school)
        assertNull(DeepLinkRouter.resolve(view, schoolLinksApproved = false))
        // 已批准 / 读不到状态时放行
        assertNotNull(DeepLinkRouter.resolve(view, schoolLinksApproved = true))
        // Robolectric 里读不到系统授权状态（UNKNOWN）→ 不拦，与 MainActivity 的闸门口径一致
        assertEquals(AppRoute.Browser("https://jwxt.xjtu.edu.cn/cjcx?xqdm=1", external = true), DeepLinkRouter.resolve(view, schoolLinksApproved = true)?.route)
        // 闸门只针对 https 学校链接：xjtu:// 与选中文字入口不受影响
        assertEquals(AppRoute.Schedule, DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, Uri.parse("xjtu://schedule")), schoolLinksApproved = false)?.route)
        val processText = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            component = android.content.ComponentName("com.xjtu.toolbox", DeepLinkRouter.PIDAI_LINK_ALIAS)
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, "明天开会")
        }
        assertEquals("明天开会", DeepLinkRouter.resolve(processText, schoolLinksApproved = false)?.prompt)
    }

    @Test
    fun `登录中转链接还原后的目标域名也走同一个授权闸门`() {
        val relay = Uri.parse("https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", "UTF-8"))
        val view = Intent(Intent.ACTION_VIEW, relay)
        // 只批了通配子域、根域被明确拒绝：原始 login 子域放行，还原目标 jwxt 仍是通配批准的子域 → 还原后打开
        val wildcardOnly = mapOf("xjtu.edu.cn" to 0, "*.xjtu.edu.cn" to 1)
        val subGate = { host: String? -> com.xjtu.toolbox.browser.schoolLinkGate(host, true, wildcardOnly) }
        val opened = DeepLinkRouter.resolve(view, subGate)!!.route as AppRoute.Browser
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", opened.url)
        assertTrue(opened.external)
        // 原始链接所在子域已获准、但还原目标是根域且根域被明确拒绝：不还原，按原 URL 打开（不借还原换到未批准的根域）
        val toRoot = Uri.parse("https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://xjtu.edu.cn/portal", "UTF-8"))
        val kept = DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, toRoot), subGate)!!.route as AppRoute.Browser
        assertEquals(toRoot.toString(), kept.url)
        // 原始链接所在域名本身被明确拒绝：整个不接（连还原都不做）
        assertNull(DeepLinkRouter.resolve(view) { _: String? -> com.xjtu.toolbox.browser.SchoolLinkGate.NOT_APPROVED })
        // 读不到状态：不拦，照常还原
        val unknown = DeepLinkRouter.resolve(view) { _: String? -> com.xjtu.toolbox.browser.SchoolLinkGate.UNKNOWN }!!.route as AppRoute.Browser
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", unknown.url)
        // #1056 审查：原始主机必须按规范化后的形式查闸门。只批根域、没批通配时，ACTION_VIEW 进来的 ASCII 与
        // 全角句点（U+3002）写法都要被拒——以前拿 Uri.host 原始串查，全角写法对不上系统里的键会得到 UNKNOWN 放行
        val rootOnly = mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 0)
        val rootGate = { host: String? -> com.xjtu.toolbox.browser.schoolLinkGate(host, true, rootOnly) }
        val ascii = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://xjtu.edu.cn/portal", "UTF-8")
        assertNull(DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, Uri.parse(ascii)), rootGate))
        val fullwidth = ascii.replaceFirst("login.xjtu.edu.cn", "login\u3002xjtu.edu.cn")
        assertNull(DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, Uri.parse(fullwidth)), rootGate))
        // 通配已批时全角写法照常还原并打开（闸门按规范化后的主机放行；还原结果取自原始字符串，不含一次性票据）。
        // 注意：Android 的 Uri.parse 对全角句点不做 IDN 规范化，而 okhttp 的 HttpUrl 会把 login。xjtu.edu.cn 规范成
        // login.xjtu.edu.cn 并保留全角原貌输出——所以这里只断言「不是原始登录页、指向原校务地址」，不锁死主机拼写。
        val wildcardGate = { host: String? -> com.xjtu.toolbox.browser.schoolLinkGate(host, true, wildcardOnly) }
        val fwOpened = DeepLinkRouter.resolve(Intent(Intent.ACTION_VIEW, Uri.parse(fullwidth)), wildcardGate)!!.route as AppRoute.Browser
        assertTrue(fwOpened.external)
        assertTrue(fwOpened.url, fwOpened.url.contains("xjtu.edu.cn"))
    }

    @Test
    fun `选中文字点小岱走 PROCESS_TEXT 入口，只准备草稿不自动发送`() {
        fun processText(text: String) = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            component = android.content.ComponentName("com.xjtu.toolbox", DeepLinkRouter.PIDAI_LINK_ALIAS)
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, text)
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        }
        // 选中的是带链接的文字：按「读这篇文章」准备草稿
        val link = DeepLinkRouter.resolve(processText("推荐看看 https://mp.weixin.qq.com/s/abc 这篇文章"), schoolLinksApproved = true)!!
        assertEquals(AppRoute.Agent, link.route)
        assertFalse(link.autoSend)
        assertTrue(link.prompt!!.endsWith("https://mp.weixin.qq.com/s/abc"))
        // 选中的是普通文字：原样填进输入框，等用户自己补问题
        val plain = DeepLinkRouter.resolve(processText("明天下午三点开组会"), schoolLinksApproved = true)!!
        assertEquals(AppRoute.Agent, plain.route)
        assertFalse(plain.autoSend)
        assertEquals("明天下午三点开组会", plain.prompt)
        // 空选中内容不产生草稿
        assertNull(DeepLinkRouter.resolve(processText("   "), schoolLinksApproved = true))
    }
}
