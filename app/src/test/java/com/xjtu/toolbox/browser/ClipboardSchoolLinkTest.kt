package com.xjtu.toolbox.browser

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.xjtu.toolbox.nav.AppRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 「自动识别剪贴板」的判定：剪贴板文本只认整条校园链接（带不带协议头都行）、
 * 同一次复制只提醒一次（重新复制同一条会再提醒）、开关默认关且持久化、
 * 气泡点开直接进内置浏览器（external，带登录态）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
class ClipboardSchoolLinkTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val clipboard: ClipboardManager get() = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    @Before fun reset() {
        ClipboardSchoolLink.setEnabled(app, false)
        ClipboardSchoolLink.clearSuppressed()
        app.getSharedPreferences("school_link_clipboard", Context.MODE_PRIVATE).edit().clear().commit()
        ClipboardSchoolLink.load(app)
        clipboard.setPrimaryClip(ClipData.newPlainText("test", ""))
    }

    private fun copy(text: String) {
        clipboard.setPrimaryClip(ClipData.newPlainText("test", text))
    }

    // ── 剪贴板文本 → 校园链接 ──

    @Test fun onlyAWholeHttpOrHttpsCampusUrlCounts() {
        // 整条就是校园链接：前后空白不算别的话
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=2025-2026-1#top", clipboardSchoolLink("https://jwxt.xjtu.edu.cn/cjcx?xq=2025-2026-1#top"))
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", clipboardSchoolLink("  https://jwxt.xjtu.edu.cn/cjcx?xq=1\n"))
        assertEquals("https://xjtu.edu.cn/", clipboardSchoolLink("https://xjtu.edu.cn/"))
        assertEquals("https://a.b.xjtu.edu.cn/x", clipboardSchoolLink("https://a.b.xjtu.edu.cn/x"))
        // http 也认，统一升级成 https
        assertEquals("https://ywtb.xjtu.edu.cn/main.html", clipboardSchoolLink("http://ywtb.xjtu.edu.cn/main.html"))
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", clipboardSchoolLink("HTTP://JWXT.xjtu.edu.cn/cjcx?xq=1"))
        // 登录中转页还原成原始校务地址（与「校园链接」页输入框、系统默认打开同一套解析）
        val relay = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", "UTF-8")
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", clipboardSchoolLink(relay))
        assertEquals(
            "https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do",
            clipboardSchoolLink("http://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", "UTF-8")),
        )
    }

    @Test fun nonCampusOrNonWholeTextIsIgnored() {
        listOf(
            null, "", "   ",
            // 普通链接、近似域名、带用户信息的链接
            "https://example.com/", "https://xjtu.edu.cn.evil.com/", "https://notxjtu.edu.cn/", "https://github.com/xjtu-dzhz/dzhz",
            "https://user@jwxt.xjtu.edu.cn/", "https://user:pass@jwxt.xjtu.edu.cn/",
            // 非 http(s) 协议
            "ftp://jwxt.xjtu.edu.cn/", "javascript:alert(1)", "file:///sdcard/a.html", "xjtu://schedule",
            // 省了协议的普通网站、没有点的词、像域名的英文词：不是校园链接
            "example.com", "jwxt.example.com/cjcx", "notxjtu.edu.cn", "jwxt.xjtu.edu.cn.evil.com/", "jwxt.xjtu.edu.cn@evil.com",
            "hello", "jwxt", "xjtu", "教务系统",
            // 带别的话、带空白的分享文案不猜
            "快看这个 https://jwxt.xjtu.edu.cn/cjcx", "【教务】https://jwxt.xjtu.edu.cn/", "https://jwxt.xjtu.edu.cn/cjcx 成绩",
            "https://jwxt.xjtu.edu.cn/ https://ywtb.xjtu.edu.cn/",
            "登录 jwxt.xjtu.edu.cn 查成绩",
            // 场馆 IP 不在校园域名白名单里：剪贴板识别只认 xjtu.edu.cn
            "http://202.117.17.144:8080/web/pay/show.html?id=1",
        ).forEach { raw -> assertNull("不应识别：$raw", clipboardSchoolLink(raw)) }
    }

    // ── 省了协议头的校园链接也认（真机反馈：复制出来的常是 jwxt.xjtu.edu.cn/... 这种） ──

    @Test fun schemeLessCampusLinksAreRecognizedAndCompletedWithHttps() {
        // 裸主机名、带路径、带查询串 / 锚点、大写、前后空白
        assertEquals("https://jwxt.xjtu.edu.cn", clipboardSchoolLink("jwxt.xjtu.edu.cn"))
        assertEquals("https://xjtu.edu.cn", clipboardSchoolLink("xjtu.edu.cn"))
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=2025-2026-1#top", clipboardSchoolLink("jwxt.xjtu.edu.cn/cjcx?xq=2025-2026-1#top"))
        assertEquals("https://ywtb.xjtu.edu.cn/main.html", clipboardSchoolLink("  ywtb.xjtu.edu.cn/main.html\n"))
        assertEquals("https://a.b.xjtu.edu.cn/x", clipboardSchoolLink("a.b.xjtu.edu.cn/x"))
        assertEquals("https://JWXT.XJTU.EDU.CN/cjcx", clipboardSchoolLink("JWXT.XJTU.EDU.CN/cjcx"))
        // 省协议的登录中转页同样还原成原始校务地址
        val relay = "login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", "UTF-8")
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", clipboardSchoolLink(relay))
        // 同一条链接带不带协议头，解析后的目标是同一条
        assertEquals(clipboardSchoolLink("https://jwxt.xjtu.edu.cn/cjcx?xq=1"), clipboardSchoolLink("jwxt.xjtu.edu.cn/cjcx?xq=1"))
    }

    // ── 同一次复制只提醒一次；重新复制（哪怕同一条）会再提醒 ──

    @Test fun sameClipIsAnnouncedOnceButRecopyingTheSameLinkAnnouncesAgain() {
        val a = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        val b = "https://ywtb.xjtu.edu.cn/main.html"
        // 第 1 次复制 A：提醒
        val first = announceableClipboardLink(a, stamp = 100L, lastTarget = null, lastStamp = 0L)
        assertEquals(ClipboardLinkHit(a, 100L), first)
        // 同一次复制（时间戳不变）反复回前台：不再提醒；换成 http 写法、省协议写法也一样（剪贴板里还是同一次复制）
        assertNull(announceableClipboardLink(a, stamp = 100L, lastTarget = a, lastStamp = 100L))
        assertNull(announceableClipboardLink("http://jwxt.xjtu.edu.cn/cjcx?xq=1", stamp = 100L, lastTarget = a, lastStamp = 100L))
        assertNull(announceableClipboardLink("jwxt.xjtu.edu.cn/cjcx?xq=1", stamp = 100L, lastTarget = a, lastStamp = 100L))
        // 用户重新复制了同一条 A（时间戳变了）：再提醒一次——这是上一版「永久拉黑」丢掉的场景
        assertEquals(ClipboardLinkHit(a, 200L), announceableClipboardLink(a, stamp = 200L, lastTarget = a, lastStamp = 100L))
        // 复制 B：提醒；同一次复制的 B 不再提醒
        assertEquals(ClipboardLinkHit(b, 300L), announceableClipboardLink(b, stamp = 300L, lastTarget = a, lastStamp = 200L))
        assertNull(announceableClipboardLink(b, stamp = 300L, lastTarget = b, lastStamp = 300L))
        // 非校园链接不提醒
        assertNull(announceableClipboardLink("https://example.com/", stamp = 400L, lastTarget = b, lastStamp = 300L))
        // 时间戳拿不到（恒为 0）的 ROM：退化成「同一条只提醒一次」，同一次复制不会反复弹；换一条照常提醒
        val c = "https://library.xjtu.edu.cn/"
        assertEquals(ClipboardLinkHit(c, 0L), announceableClipboardLink(c, stamp = 0L, lastTarget = b, lastStamp = 300L))
        assertNull(announceableClipboardLink(c, stamp = 0L, lastTarget = c, lastStamp = 0L))
        assertEquals(ClipboardLinkHit(a, 0L), announceableClipboardLink(a, stamp = 0L, lastTarget = c, lastStamp = 0L))
    }

    @Test fun alertedClipStaysQuietAcrossRestartsAndLegacyBlacklistIsCleared() {
        val a = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        val relay = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode(a, "UTF-8")
        ClipboardSchoolLink.setEnabled(app, true)
        // 旧版本留下的永久黑名单：升级后读盘时清掉，不再压着新提醒
        app.getSharedPreferences("school_link_clipboard", Context.MODE_PRIVATE).edit()
            .putString("bubbled_links", "$a\nhttps://ywtb.xjtu.edu.cn/main.html").commit()
        ClipboardSchoolLink.load(app)
        assertNull("旧黑名单已被清掉", ClipboardSchoolLink.lastAlerted(app))
        copy(a)
        val hit = ClipboardSchoolLink.findNew(app)
        assertEquals(a, hit?.target)
        // 还没标记之前再读还是它（只读不写）
        assertEquals(hit, ClipboardSchoolLink.findNew(app))
        ClipboardSchoolLink.markAlerted(app, hit!!)
        // 进程重启：内存里什么都不剩，只靠落盘的那一次记录
        ClipboardSchoolLink.load(app)
        assertEquals(ClipboardSchoolLink.lastAlerted(app)?.target, a)
        // 同一次复制还是那条链接（或它的登录中转写法）：不再提醒
        copy(a)
        assertNull(ClipboardSchoolLink.findNew(app))
        copy(relay)
        assertNull(ClipboardSchoolLink.findNew(app))
        // 换一条新的校园链接：提醒
        val b = "https://ywtb.xjtu.edu.cn/main.html"
        copy(b)
        assertEquals(b, ClipboardSchoolLink.findNew(app)?.target)
        ClipboardSchoolLink.markAlerted(app, ClipboardSchoolLink.findNew(app)!!)
        assertNull(ClipboardSchoolLink.findNew(app))
        // 只记「上一次」那一次复制：偏好文件不会无限长
        val prefs = app.getSharedPreferences("school_link_clipboard", Context.MODE_PRIVATE)
        assertFalse(prefs.contains("bubbled_links"))
        assertEquals(b, prefs.getString("last_alerted_target", null))
    }

    // ── 开关默认关，关着时一次也不读剪贴板 ──

    @Test fun switchIsOffByDefaultAndPersists() {
        // 全新安装：默认关
        assertFalse(ClipboardSchoolLink.isEnabled(app))
        assertFalse(ClipboardSchoolLink.enabled)
        // 默认关时剪贴板里就是校园链接也不提醒
        copy("https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        assertNull(ClipboardSchoolLink.findNew(app))
        assertNull(ClipboardSchoolLink.lastAlerted(app))

        // 打开：落盘，重启后还是开的，并且立刻能识别
        ClipboardSchoolLink.setEnabled(app, true)
        assertTrue(ClipboardSchoolLink.enabled)
        ClipboardSchoolLink.load(app)
        assertTrue(ClipboardSchoolLink.enabled)
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", ClipboardSchoolLink.findNew(app)?.target)

        // 关掉：落盘，重启后还是关的，再读也不提醒
        ClipboardSchoolLink.setEnabled(app, false)
        ClipboardSchoolLink.load(app)
        assertFalse(ClipboardSchoolLink.enabled)
        assertNull(ClipboardSchoolLink.findNew(app))
    }

    @Test fun missingOrEmptyClipboardIsHarmless() {
        ClipboardSchoolLink.setEnabled(app, true)
        // 空文本、空白文本不提醒
        copy("")
        assertNull(ClipboardSchoolLink.findNew(app))
        copy("   \n")
        assertNull(ClipboardSchoolLink.findNew(app))
        // 剪贴板里什么都没有：返回 null，不抛
        clipboard.clearPrimaryClip()
        assertNull(ClipboardSchoolLink.findNew(app))
    }

    @Test fun sensitiveClipboardContentIsNeverRead() {
        ClipboardSchoolLink.setEnabled(app, true)
        val secret = ClipData.newPlainText("密码", "https://jwxt.xjtu.edu.cn/cjcx?token=secret")
        secret.description.extras = android.os.PersistableBundle().apply {
            putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        clipboard.setPrimaryClip(secret)
        assertNull(readClipboardText(app))
        assertNull(ClipboardSchoolLink.findNew(app))
    }

    @Test fun clipboardTextIsReadFromThePrimaryClip() {
        copy("https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", readClipboardText(app))
        // 读出来的是文本 + 剪贴板时间戳；时间戳来自系统，重新复制一次会变（拿不到时为 0，不抛）
        val first = readClipboardSnapshot(app)
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", first?.text)
        // Robolectric 的时钟不走真实时间：显式把系统时钟往前拨一点，模拟用户过一会儿又复制了一次
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(50))
        copy("https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        val second = readClipboardSnapshot(app)
        assertTrue("系统应给出非零的剪贴板时间戳", first != null && first.stamp != 0L)
        assertTrue("重新复制一次时间戳会变", second != null && first != null && first.stamp != second.stamp)
    }

    // ── 气泡点开直接进内置浏览器 ──

    @Test fun bubbleOpensTheCampusLinkDirectlyInTheBuiltInBrowser() {
        val msg = clipboardLinkMessage("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do")
        assertEquals(ClipboardSchoolLink.MESSAGE_ID, msg.id)
        // 气泡内容里包含链接，但只露域名 + …：不露路径、参数、锚点
        assertEquals("剪贴板校园链接：jwxt.xjtu.edu.cn…", msg.text)
        assertTrue(msg.text.startsWith(CLIPBOARD_LINK_PROMPT))
        assertFalse(msg.text.contains("jwapp"))
        assertFalse(msg.text.contains("https://"))
        assertTrue("域名 + … 允许两行完整显示，不截断", msg.fullReveal)
        assertFalse("点气泡不进小岱对话", msg.prompt.isNotBlank())
        assertEquals(
            AppRoute.Browser("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", external = true),
            msg.openRoute,
        )
        // external = true：不走 dzpz 登录门禁，打开方式与系统「默认打开」一致
        val route = msg.openRoute as AppRoute.Browser
        assertTrue(route.external)
        assertNull(AppRoute.Browser("https://dzpz.xjtu.edu.cn/", external = true).loginType)
    }

    @Test fun bubbleShowsOnlyTheHostFollowedByEllipsis() {
        // 只显示域名，后面跟「…」：路径、查询串、锚点、协议都不出现
        assertEquals("jwxt.xjtu.edu.cn…", clipboardLinkDisplay("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do?xq=1#top"))
        assertEquals("jwxt.xjtu.edu.cn…", clipboardLinkDisplay("https://JWXT.XJTU.EDU.CN./cjcx"))
        assertEquals("xjtu.edu.cn…", clipboardLinkDisplay("https://xjtu.edu.cn/"))
        assertEquals("ywtb.xjtu.edu.cn…", clipboardLinkDisplay("https://ywtb.xjtu.edu.cn/main.html"))
        // 气泡文案就是「剪贴板校园链接：域名…」
        assertEquals("剪贴板校园链接：jwxt.xjtu.edu.cn…", clipboardLinkBubbleText("https://jwxt.xjtu.edu.cn/cjcx?xq=1"))
        // 拿不到主机时退回整条地址，仍以 … 结尾，绝不显示空串
        assertEquals("not a url…", clipboardLinkDisplay("not a url"))
    }

    // ── 系统「默认打开」进来时这一趟不冒提醒 ──

    @Test fun suppressNextAlertFlagIsSetOnceConsumedAndNotPersisted() {
        // 默认不抑制
        assertFalse(ClipboardSchoolLink.suppressed)
        // 启动入口带着刚打开的地址置位（http 会按剪贴板识别同一套规则升级成 https）
        ClipboardSchoolLink.suppressNextAlert("http://jwxt.xjtu.edu.cn/cjcx?xq=1")
        assertTrue("置位后监听器能看到", ClipboardSchoolLink.suppressed)
        assertEquals("抑制目标按比较键归一化（协议统一 https、主机小写）", "https://jwxt.xjtu.edu.cn/cjcx?xq=1", ClipboardSchoolLink.suppressedTarget)
        assertTrue(ClipboardSchoolLink.isSuppressedTarget("https://jwxt.xjtu.edu.cn/cjcx?xq=1"))
        assertFalse("别的链接不算被这次默认打开压住", ClipboardSchoolLink.isSuppressedTarget("https://ywtb.xjtu.edu.cn/main.html"))
        // 只是内存标志，不落盘、也不动开关与已提醒记录
        assertFalse(ClipboardSchoolLink.enabled)
        assertNull(ClipboardSchoolLink.lastAlerted(app))
        assertFalse(app.getSharedPreferences("school_link_clipboard", Context.MODE_PRIVATE).contains("suppressed"))
        // 重新读盘也不会把抑制写回：它是内存里的瞬态标志
        ClipboardSchoolLink.load(app)
        assertTrue(ClipboardSchoolLink.suppressed)
        // 监听器消费完就清掉：一次默认打开只压住这一趟
        ClipboardSchoolLink.clearSuppressed()
        assertFalse(ClipboardSchoolLink.suppressed)
        // 清掉之后同一条剪贴板照常能提醒
        copy("https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        ClipboardSchoolLink.setEnabled(app, true)
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", ClipboardSchoolLink.findNew(app)?.target)
    }

    @Test fun defaultOpenSuppressionMarksTheCurrentCopyAsAlreadyReminded() {
        // 场景：用户在别的 App 复制了校园链接，然后系统「默认打开」把它交给盒子。剪贴板里就是那条链接。
        copy("https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        ClipboardSchoolLink.setEnabled(app, true)
        val hit = ClipboardSchoolLink.findNew(app)
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", hit?.target)
        // 监听器在抑制的那一趟不冒提醒、直接记为已提醒（抑制的是同一条）
        ClipboardSchoolLink.suppressNextAlert("https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        assertTrue("剪贴板里正是刚打开的那条", ClipboardSchoolLink.isSuppressedTarget(hit!!.target))
        ClipboardSchoolLink.markAlerted(app, hit)
        // 这一趟之后不再抑制，也再不会为同一次复制弹（回前台、重进盒子、重启进程都不会）
        assertNull("同一次复制已记为已提醒", ClipboardSchoolLink.findNew(app))
        ClipboardSchoolLink.load(app)
        assertNull("落盘了：重启后也安静", ClipboardSchoolLink.findNew(app))
        // 用户重新复制同一条：时间戳变了，恢复「复制几次提醒几次」
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(50))
        copy("https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", ClipboardSchoolLink.findNew(app)?.target)
        ClipboardSchoolLink.clearSuppressed()
    }

    @Test fun defaultOpenSuppressionWithSwitchOffNeverTouchesTheClipboard() {
        // 开关关着时默认打开进来：不读剪贴板、不记已提醒；之后用户自己打开开关，那条剪贴板照常提醒
        copy("https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        ClipboardSchoolLink.setEnabled(app, false)
        ClipboardSchoolLink.suppressNextAlert("https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        assertNull("开关关着 findNew 本来就返回 null", ClipboardSchoolLink.findNew(app))
        assertNull("关着时不会记已提醒", ClipboardSchoolLink.lastAlerted(app))
        ClipboardSchoolLink.clearSuppressed()
        assertFalse(ClipboardSchoolLink.suppressed)
        // 之后用户把开关打开：同一条剪贴板照样提醒（默认打开那趟没把它吃掉）
        ClipboardSchoolLink.setEnabled(app, true)
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", ClipboardSchoolLink.findNew(app)?.target)
    }

    @Test fun unrelatedClipboardCopyIsNotSwallowedByADefaultOpenLaunch() {
        // 系统「默认打开」交来 A；剪贴板里却是另一条校园链接 B：B 不是刚打开的那条，不该被这次启动吞掉
        ClipboardSchoolLink.suppressNextAlert("https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        val b = "https://ywtb.xjtu.edu.cn/main.html"
        assertFalse(ClipboardSchoolLink.isSuppressedTarget(b))
        // 闸门已批准还原时，路由里是还原后的目标地址（schoolLinkTarget 的结果）：抑制按这个路由地址记
        val relay = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/cjcx?xq=1", "UTF-8")
        val unwrapped = (schoolLinkTarget(relay) as AppRoute.Browser).url
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", unwrapped)
        ClipboardSchoolLink.suppressNextAlert(unwrapped)
        assertTrue(ClipboardSchoolLink.isSuppressedTarget("https://jwxt.xjtu.edu.cn/cjcx?xq=1"))
        // 直接给中转地址（闸门没批准还原、路由原样保留的中转页）：抑制只认这条中转地址本身，
        // 不会私自还原成目标地址去吞掉目标地址的提醒（审核 #1131 三轮）
        ClipboardSchoolLink.suppressNextAlert(relay)
        assertTrue("中转地址本身仍是这次打开的地址", ClipboardSchoolLink.isSuppressedTarget(relay))
        assertFalse("中转地址的抑制不能还原成目标地址去吞提醒", ClipboardSchoolLink.isSuppressedTarget("https://jwxt.xjtu.edu.cn/cjcx?xq=1"))
        // 认不出的地址（非学校域名）原样存下，不会把任意链接当学校链接压掉：isSuppressedTarget 只做相等比较
        ClipboardSchoolLink.suppressNextAlert("https://example.com/")
        assertTrue(ClipboardSchoolLink.isSuppressedTarget("https://example.com/"))
        assertFalse(ClipboardSchoolLink.isSuppressedTarget(b))
        ClipboardSchoolLink.clearSuppressed()
    }

    // ── 省略协议的链接里查询串带 service=https://… 不该被当成已带协议头 ──

    @Test fun schemeLessLinkWhoseQueryCarriesAnHttpsUrlIsStillRecognized() {
        val encoded = java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", "UTF-8")
        // 查询串里出现 `://`：只有开头才算协议头
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", clipboardSchoolLink("login.xjtu.edu.cn/cas/login?service=https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do"))
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", clipboardSchoolLink("login.xjtu.edu.cn/cas/login?service=$encoded"))
        // 普通校务页面的查询串里带别的网址也不受影响
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?next=https://ywtb.xjtu.edu.cn/", clipboardSchoolLink("jwxt.xjtu.edu.cn/cjcx?next=https://ywtb.xjtu.edu.cn/"))
        // 开头是别的 scheme 的照旧不认（不能因为正文里有 https:// 就放行）
        assertNull(clipboardSchoolLink("ftp://jwxt.xjtu.edu.cn/cjcx?next=https://ywtb.xjtu.edu.cn/"))
        assertNull(clipboardSchoolLink("xjtu://schedule?next=https://ywtb.xjtu.edu.cn/"))
        assertNull(clipboardSchoolLink("javascript:location='https://jwxt.xjtu.edu.cn/'"))
        // 「校园链接」页输入框同一套解析：省了协议的登录中转地址同样还原
        assertEquals(
            SchoolLinkInput.Open("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do"),
            parseSchoolLinkInput("login.xjtu.edu.cn/cas/login?service=https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do"),
        )
    }

    // ── #1131 二轮审核：大小写不同的主机名是同一条链接；关掉开关后迟到的写入不再落盘 ──

    @Test fun suppressionComparesCanonicalTargetsSoHostCaseDoesNotMatter() {
        // 剪贴板里是大写主机（省略协议），系统默认打开交来的是小写主机的 http 路由：同一条链接，不该重复提醒
        val clipboardUpper = "https://JWXT.XJTU.EDU.CN/cjcx?xq=1"
        val openLowerHttp = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        assertEquals("解析结果保留原写法（浏览器照旧打开原来的地址）", "https://JWXT.XJTU.EDU.CN/cjcx?xq=1", clipboardSchoolLink("JWXT.XJTU.EDU.CN/cjcx?xq=1"))
        ClipboardSchoolLink.suppressNextAlert(openLowerHttp)
        assertTrue("主机大小写不同仍是同一条", ClipboardSchoolLink.isSuppressedTarget(clipboardUpper))
        assertTrue("省协议的原始写法也认", ClipboardSchoolLink.isSuppressedTarget("JWXT.XJTU.EDU.CN/cjcx?xq=1"))
        assertFalse("路径不同不算同一条", ClipboardSchoolLink.isSuppressedTarget("https://jwxt.xjtu.edu.cn/cjcx2?xq=1"))
        assertFalse("参数不同不算同一条", ClipboardSchoolLink.isSuppressedTarget("https://jwxt.xjtu.edu.cn/cjcx?xq=2"))
        assertFalse("子域不同不算同一条", ClipboardSchoolLink.isSuppressedTarget("https://a.jwxt.xjtu.edu.cn/cjcx?xq=1"))
        // 反过来：剪贴板大写 → 以它为抑制目标，再与 http 小写路由比
        ClipboardSchoolLink.suppressNextAlert("https://JWXT.XJTU.EDU.CN/cjcx?xq=1")
        assertTrue(ClipboardSchoolLink.isSuppressedTarget(openLowerHttp))
        assertTrue(ClipboardSchoolLink.isSuppressedTarget("http://JWXT.XJTU.EDU.CN/cjcx?xq=1"))
        ClipboardSchoolLink.clearSuppressed()
    }

    @Test fun disablingRecognitionWinsOverALateAlertWrite() {
        // 关掉开关后，监听器在别的线程（IO）里迟到的 markAlerted 不能把目标地址写回磁盘
        ClipboardSchoolLink.setEnabled(app, true)
        copy("https://jwxt.xjtu.edu.cn/cjcx?token=late")
        val hit = ClipboardSchoolLink.findNew(app)!!
        ClipboardSchoolLink.setEnabled(app, false)
        ClipboardSchoolLink.markAlerted(app, hit)
        val prefs = app.getSharedPreferences("school_link_clipboard", Context.MODE_PRIVATE)
        assertNull("关掉之后不再落盘", ClipboardSchoolLink.lastAlerted(app))
        assertFalse(prefs.contains("last_alerted_target"))
        assertFalse(prefs.contains("last_alerted_stamp"))
        // 打开时照常写
        ClipboardSchoolLink.setEnabled(app, true)
        ClipboardSchoolLink.markAlerted(app, hit)
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?token=late", ClipboardSchoolLink.lastAlerted(app)?.target)
    }

    // ── 敏感剪贴板：先看元数据再取内容，取回后再核一次 ──

    @Test fun sensitiveMetadataIsCheckedBeforeFetchingTheClipboardContent() {
        val secret = ClipData.newPlainText("密码", "https://jwxt.xjtu.edu.cn/cjcx?token=secret")
        secret.description.extras = android.os.PersistableBundle().apply {
            putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        var fetchCalls = 0
        val result = readClipboardSnapshot(
            describe = { secret.description },
            fetch = { fetchCalls++; secret },
        )
        assertNull("标了敏感的剪贴板不认", result)
        assertEquals("描述已经标了敏感，连内容都不该去取", 0, fetchCalls)

        // 描述说没问题、取回来时剪贴板已经被换成敏感内容：对取回的这一份再核一次
        val plain = ClipData.newPlainText("test", "https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        assertNull(
            "取回后变成敏感内容也不认",
            readClipboardSnapshot(describe = { plain.description }, fetch = { fetchCalls++; secret }),
        )
        assertEquals("非敏感时才去取内容", 1, fetchCalls)

        // 正常内容照常读出
        val ok = readClipboardSnapshot(describe = { plain.description }, fetch = { plain })
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", ok?.text)
        // 描述为 null（空剪贴板）直接返回，不取内容
        assertNull(readClipboardSnapshot(describe = { null }, fetch = { fetchCalls++; plain }))
        assertEquals("空剪贴板不去取内容", 1, fetchCalls)
    }

    // ── 关掉开关清掉落盘的上次提醒目标 ──

    @Test fun turningTheSwitchOffClearsThePersistedLastAlertedTarget() {
        ClipboardSchoolLink.setEnabled(app, true)
        copy("https://jwxt.xjtu.edu.cn/cjcx?token=abc")
        val hit = ClipboardSchoolLink.findNew(app)!!
        ClipboardSchoolLink.markAlerted(app, hit)
        val prefs = app.getSharedPreferences("school_link_clipboard", Context.MODE_PRIVATE)
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?token=abc", prefs.getString("last_alerted_target", null))
        ClipboardSchoolLink.setEnabled(app, false)
        assertNull("关掉后目标地址不再留在盘上", ClipboardSchoolLink.lastAlerted(app))
        assertNull(prefs.getString("last_alerted_target", null))
        assertFalse(prefs.contains("last_alerted_stamp"))
        // 开关状态照常落盘：关掉后重启还是关的
        ClipboardSchoolLink.load(app)
        assertFalse(ClipboardSchoolLink.enabled)
        // 再打开：同一条链接重新复制时照常提醒（旧记录已清）
        ClipboardSchoolLink.setEnabled(app, true)
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?token=abc", ClipboardSchoolLink.findNew(app)?.target)
    }

    // ── #1131 三轮审核 ──

    @Test fun disablingRecognitionIsSerializedWithAnInFlightClipboardRead() {
        // 关掉识别不能插在 findNew 的「检查开关」与「读剪贴板」之间：关掉必须等在途读取结束，
        // 关掉之后也不会再发起新的读取。
        ClipboardSchoolLink.setEnabled(app, true)
        val readStarted = java.util.concurrent.CountDownLatch(1)
        val releaseRead = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val found = pool.submit(java.util.concurrent.Callable<ClipboardLinkHit?> {
                ClipboardSchoolLink.findNew(app) {
                    readStarted.countDown()
                    releaseRead.await()
                    ClipboardSnapshot("https://jwxt.xjtu.edu.cn/cjcx?token=in-flight", 4242L)
                }
            })
            assertTrue("后台读取应已经开始", readStarted.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val disabled = pool.submit(java.util.concurrent.Callable {
                ClipboardSchoolLink.setEnabled(app, false)
            })
            // 读取还卡在剪贴板里：关掉识别必须被同一把锁挡在外面，不能先完成
            assertFalse(
                "读取进行中时 setEnabled(false) 不能抢先完成",
                runCatching { disabled.get(250, java.util.concurrent.TimeUnit.MILLISECONDS) }.isSuccess,
            )
            releaseRead.countDown()
            assertEquals("https://jwxt.xjtu.edu.cn/cjcx?token=in-flight", found.get(5, java.util.concurrent.TimeUnit.SECONDS)?.target)
            disabled.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertFalse(ClipboardSchoolLink.enabled)
            // 关掉之后：盘上的目标已清，且 findNew 一次也不碰剪贴板
            assertNull(ClipboardSchoolLink.lastAlerted(app))
            var readerCalls = 0
            val after = ClipboardSchoolLink.findNew(app) {
                readerCalls++
                ClipboardSnapshot("https://jwxt.xjtu.edu.cn/cjcx?token=in-flight", 4242L)
            }
            assertNull(after)
            assertEquals("关掉后不再读剪贴板", 0, readerCalls)
        } finally {
            releaseRead.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun multiItemClipIsNotRecognizedEvenWhenOneItemIsACampusLink() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?token=private"
        val multi = ClipData.newPlainText("first", link).apply {
            addItem(ClipData.Item("第二条：别的内容"))
        }
        assertEquals(2, multi.itemCount)
        // 读取器直接看元数据与取回的内容：多条目整条不认，不挑第一条
        assertNull(readClipboardSnapshot(describe = { multi.description }, fetch = { multi }))
        // 多条目里第一条是空串、第二条是链接：同样不认
        val secondOnly = ClipData.newPlainText("first", "   ").apply { addItem(ClipData.Item(link)) }
        assertNull(readClipboardSnapshot(describe = { secondOnly.description }, fetch = { secondOnly }))
        // 写进系统剪贴板也一样：findNew 不提醒、不落盘
        clipboard.setPrimaryClip(multi)
        ClipboardSchoolLink.setEnabled(app, true)
        assertNull(ClipboardSchoolLink.findNew(app))
        assertNull(ClipboardSchoolLink.lastAlerted(app))
        // 单条目照常
        copy(link)
        assertEquals(link, ClipboardSchoolLink.findNew(app)?.target)
    }

    @Test fun suppressedLaunchDoesNotAcknowledgeADifferentDestinationWhenTheGateKeptTheRelay() {
        // 系统只批了 login 子域、没批根域：中转页指向根域，闸门拒绝还原 → 路由原样保留中转页地址
        val relay = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://xjtu.edu.cn/portal", "UTF-8")
        val gate = { host: String? ->
            if (host == SCHOOL_ROOT) SchoolLinkGate.NOT_APPROVED else SchoolLinkGate.APPROVED
        }
        val route = schoolLinkTarget(relay, gate) as AppRoute.Browser
        assertEquals("闸门拒绝改写时路由保留中转页", relay, route.url)
        val destination = "https://xjtu.edu.cn/portal"
        // 剪贴板里是目的地地址，识别会把它当成可提醒的目标
        copy(destination)
        ClipboardSchoolLink.setEnabled(app, true)
        val hit = ClipboardSchoolLink.findNew(app)
        assertEquals(destination, hit?.target)
        // 启动抑制按闸门选定的路由地址置位：不得还原成被拒绝的目的地
        ClipboardSchoolLink.suppressNextAlert(route.url)
        assertTrue("中转地址本身仍被这次启动压住", ClipboardSchoolLink.isSuppressedTarget(route.url))
        assertFalse("目的地不是这次打开的地址，不能被抑制吞掉", ClipboardSchoolLink.isSuppressedTarget(destination))
        assertFalse("剪贴板里的目的地不属于这次抑制", ClipboardSchoolLink.isSuppressedTarget(hit!!.target))
        // 即便走到「导航落地」，也只解除中转地址的抑制，不把目的地那次复制记成已提醒
        val hold = ClipboardSchoolLink.pendingLaunchFor(route.url)!!
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.commitSuppressedLaunch(app, route.url, hold))
        assertNull("目的地没有被记为已提醒", ClipboardSchoolLink.lastAlerted(app))
        assertFalse(ClipboardSchoolLink.suppressed)
        // 监听器复核：这次复制仍可正常提醒
        assertEquals(PendingRecheck.Current, ClipboardSchoolLink.recheckPending(app, hit))
    }

    @Test fun navigationLandingAcknowledgesOnlyAfterItOpensAndFailureCancelsTheSuppression() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        copy(link)
        ClipboardSchoolLink.setEnabled(app, true)
        val hit = ClipboardSchoolLink.findNew(app)!!
        // 只置位抑制、导航还没落地：不记已提醒，复核说「先等着」
        val first = ClipboardSchoolLink.suppressNextAlert(link)!!
        assertNull("导航落地前不写盘", ClipboardSchoolLink.lastAlerted(app))
        assertEquals(PendingRecheck.Deferred, ClipboardSchoolLink.recheckPending(app, hit))

        // 导航失败（离线 / 维护 / 被后来的启动替换）：撤销抑制，不写盘，复核恢复为可显示
        assertTrue(ClipboardSchoolLink.cancelSuppressedLaunch(first))
        assertFalse(ClipboardSchoolLink.suppressed)
        assertNull(ClipboardSchoolLink.lastAlerted(app))
        assertEquals(PendingRecheck.Current, ClipboardSchoolLink.recheckPending(app, hit))

        // 再来一次并真的落地：此刻才记为已提醒并解除抑制；之后复核返回「不用再显示」
        val second = ClipboardSchoolLink.suppressNextAlert("http://JWXT.XJTU.EDU.CN/cjcx?xq=1")!!
        assertEquals(PendingRecheck.Deferred, ClipboardSchoolLink.recheckPending(app, hit))
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.commitSuppressedLaunch(app, link, second))
        assertFalse(ClipboardSchoolLink.suppressed)
        assertEquals(link, ClipboardSchoolLink.lastAlerted(app)?.target)
        assertEquals(PendingRecheck.Done, ClipboardSchoolLink.recheckPending(app, hit))
    }

    @Test fun committingALaunchIgnoresACopyThatIsNoLongerTheLaunchedDestination() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        ClipboardSchoolLink.setEnabled(app, true)
        val otherCopy = ClipboardSchoolLink.suppressNextAlert(link)!!
        // 剪贴板已经换成别的校园链接：落地只解除抑制，不把新的那条记成已提醒
        copy("https://ywtb.xjtu.edu.cn/main.html")
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.commitSuppressedLaunch(app, link, otherCopy))
        assertNull(ClipboardSchoolLink.lastAlerted(app))
        assertFalse(ClipboardSchoolLink.suppressed)
        // 开关关着时落地：不读剪贴板、不写盘，只解除抑制
        ClipboardSchoolLink.setEnabled(app, false)
        copy(link)
        val disabled = ClipboardSchoolLink.suppressNextAlert(link)!!
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.commitSuppressedLaunch(app, link, disabled))
        assertNull(ClipboardSchoolLink.lastAlerted(app))
        assertFalse(ClipboardSchoolLink.suppressed)
    }

    @Test fun canonicalComparisonKeyNeverUnwrapsARelayAndCompletesSchemeLessInput() {
        val relay = "https://login.xjtu.edu.cn/cas/login?service=" + java.net.URLEncoder.encode("https://jwxt.xjtu.edu.cn/cjcx?xq=1", "UTF-8")
        assertEquals("比较键不还原中转页", clipboardTargetKey(relay), clipboardTargetKey(relay).also { assertTrue(it.startsWith("https://login.xjtu.edu.cn/cas/login")) })
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", clipboardTargetKey("JWXT.XJTU.EDU.CN/cjcx?xq=1"))
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", clipboardTargetKey("http://jwxt.xjtu.edu.cn/cjcx?xq=1"))
    }

    // ── 审核 #1131 四轮：抑制按凭据对象认领；结清只在前台有焦点时读剪贴板；读不成保留抑制等补结清 ──

    @Test fun settlementWaitsForForegroundFocusWithoutTouchingTheClipboard() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        copy(link)
        ClipboardSchoolLink.setEnabled(app, true)
        val hold = ClipboardSchoolLink.suppressNextAlert(link)!!
        var probes = 0
        // 导航已落地，但结清时窗口不在前台有焦点：一次也不读剪贴板，抑制保留并记为已落地
        val result = ClipboardSchoolLink.commitSuppressedLaunch(app, link, hold, canRead = { false }) {
            probes++
            ClipboardProbe.Unreadable
        }
        assertEquals(LaunchSettlement.Deferred, result)
        assertEquals("没焦点时一次也不读剪贴板", 0, probes)
        assertTrue("抑制还在", ClipboardSchoolLink.suppressed)
        assertNull("还没结清：不写盘", ClipboardSchoolLink.lastAlerted(app))
        // 之后前台有焦点的扫描补结清：这次才读剪贴板，把已打开的那次复制记为已提醒并解除抑制
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.settleLandedLaunch(app))
        assertFalse(ClipboardSchoolLink.suppressed)
        assertEquals(link, ClipboardSchoolLink.lastAlerted(app)?.target)
        // 结清后不再有可补结清的抑制
        assertNull(ClipboardSchoolLink.settleLandedLaunch(app))
    }

    @Test fun unreadableSettlementKeepsTheSuppressionUntilAFocusedScanCanRecordTheCopy() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        copy(link)
        ClipboardSchoolLink.setEnabled(app, true)
        val hold = ClipboardSchoolLink.suppressNextAlert(link)!!
        // 读取抛异常（剪贴板服务不可用）：不能当成「剪贴板里没有那条链接」而无记录清掉抑制
        val failed = ClipboardSchoolLink.commitSuppressedLaunch(app, link, hold) { ClipboardProbe.Unreadable }
        assertEquals(LaunchSettlement.Deferred, failed)
        assertTrue("读不成时抑制保留", ClipboardSchoolLink.suppressed)
        assertNull("读不成时不写盘", ClipboardSchoolLink.lastAlerted(app))
        // 前台扫描还是读不成：继续保留
        assertEquals(LaunchSettlement.Deferred, ClipboardSchoolLink.settleLandedLaunch(app) { ClipboardProbe.Unreadable })
        assertTrue(ClipboardSchoolLink.suppressed)
        // 下一次前台有焦点、能读了：补记为已提醒并解除抑制，之后不会把同一次复制当成新的再提醒
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.settleLandedLaunch(app))
        assertFalse(ClipboardSchoolLink.suppressed)
        assertEquals(link, ClipboardSchoolLink.lastAlerted(app)?.target)
        assertNull("同一次复制不再提醒", ClipboardSchoolLink.findNew(app))
    }

    @Test fun definitiveAbsenceAtSettlementClearsSuppressionWithoutPersistingAnything() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        copy(link)
        ClipboardSchoolLink.setEnabled(app, true)
        // 剪贴板空（确定没有可用文本）：解除抑制、不写盘，之后也没有待补结清的
        val hold = ClipboardSchoolLink.suppressNextAlert(link)!!
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.commitSuppressedLaunch(app, link, hold) { ClipboardProbe.Absent })
        assertFalse("确定不在剪贴板里：解除抑制", ClipboardSchoolLink.suppressed)
        assertNull(ClipboardSchoolLink.lastAlerted(app))
        assertNull(ClipboardSchoolLink.settleLandedLaunch(app))
        // 敏感 / 多条目同理：确定不是那条链接，解除抑制而不是卡死
        val secret = ClipData.newPlainText("密码", link).apply {
            description.extras = android.os.PersistableBundle().apply {
                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        assertEquals(ClipboardProbe.Absent, probeClipboard(describe = { secret.description }, fetch = { secret }))
        val multi = ClipData.newPlainText("test", link).apply { addItem(ClipData.Item("https://ywtb.xjtu.edu.cn/main.html")) }
        assertEquals(ClipboardProbe.Absent, probeClipboard(describe = { multi.description }, fetch = { multi }))
        val second = ClipboardSchoolLink.suppressNextAlert(link)!!
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.commitSuppressedLaunch(app, link, second) { ClipboardProbe.Absent })
        assertFalse(ClipboardSchoolLink.suppressed)
        assertNull(ClipboardSchoolLink.lastAlerted(app))
    }

    @Test fun probeSeparatesDefinitiveAbsenceFromReadFailure() {
        val plain = ClipData.newPlainText("test", "https://jwxt.xjtu.edu.cn/cjcx?xq=1")
        // 读到了可用文本
        val text = probeClipboard(describe = { plain.description }, fetch = { plain })
        assertTrue(text is ClipboardProbe.Text)
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", (text as ClipboardProbe.Text).snapshot.text)
        // 确定没有：空剪贴板 / 取回 null / 空白文本
        assertEquals(ClipboardProbe.Absent, probeClipboard(describe = { null }, fetch = { plain }))
        assertEquals(ClipboardProbe.Absent, probeClipboard(describe = { plain.description }, fetch = { null }))
        assertEquals(ClipboardProbe.Absent, probeClipboard(describe = { plain.description }, fetch = { ClipData.newPlainText("test", "   ") }))
        // 读取本身失败：描述抛 / 取内容抛，都不能当成「确定没有」
        assertEquals(
            ClipboardProbe.Unreadable,
            probeClipboard(describe = { throw SecurityException("denied") }, fetch = { plain }),
        )
        assertEquals(
            ClipboardProbe.Unreadable,
            probeClipboard(describe = { plain.description }, fetch = { throw IllegalStateException("service unavailable") }),
        )
        // 旧读法保持兼容：读失败与确定没有都给 null
        assertNull(readClipboardSnapshot(describe = { throw SecurityException("denied") }, fetch = { plain }))
        assertNull(readClipboardSnapshot(describe = { null }, fetch = { plain }))
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", readClipboardSnapshot(describe = { plain.description }, fetch = { plain })?.text)
    }

    @Test fun staleHoldCanNeitherCommitNorCancelNorAbandonANewerLaunchOfTheSameUrl() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        copy(link)
        ClipboardSchoolLink.setEnabled(app, true)
        val first = ClipboardSchoolLink.suppressNextAlert(link)!!
        val second = ClipboardSchoolLink.suppressNextAlert(link)!!
        assertFalse("同地址两次启动是不同的凭据", first === second)
        // 旧启动迟到的结清 / 撤销 / 交还 / 标记落地都动不了新启动的抑制
        assertEquals(LaunchSettlement.NotOwner, ClipboardSchoolLink.commitSuppressedLaunch(app, link, first))
        assertFalse(ClipboardSchoolLink.cancelSuppressedLaunch(first))
        assertFalse(ClipboardSchoolLink.markLaunchLanded(first))
        ClipboardSchoolLink.abandonUnlandedLaunch(first)
        assertTrue("新启动的抑制还在", ClipboardSchoolLink.suppressed)
        assertNull("旧启动的结清没有把这次复制记成已提醒", ClipboardSchoolLink.lastAlerted(app))
        // 新启动自己结清才生效
        assertTrue(ClipboardSchoolLink.markLaunchLanded(second))
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.settleLandedLaunch(app))
        assertEquals(link, ClipboardSchoolLink.lastAlerted(app)?.target)
    }

    @Test fun landedLaunchSurvivesOwnerDestructionButUnlandedIsAbandoned() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        copy(link)
        ClipboardSchoolLink.setEnabled(app, true)
        // 还没落地就销毁：撤销抑制，同一次复制照常提醒
        val unlanded = ClipboardSchoolLink.suppressNextAlert(link)!!
        ClipboardSchoolLink.abandonUnlandedLaunch(unlanded)
        assertFalse("没落地的抑制随 Activity 一起交还", ClipboardSchoolLink.suppressed)
        assertNull(ClipboardSchoolLink.settleLandedLaunch(app))
        assertEquals(link, ClipboardSchoolLink.findNew(app)?.target)
        // 已经落地、只差前台扫描补结清：销毁 Activity 不撤销，留给监听器补结清
        val landed = ClipboardSchoolLink.suppressNextAlert(link)!!
        assertTrue(ClipboardSchoolLink.markLaunchLanded(landed))
        assertFalse("已落地的不能按导航失败撤销", ClipboardSchoolLink.cancelSuppressedLaunch(landed))
        ClipboardSchoolLink.abandonUnlandedLaunch(landed)
        assertTrue("已落地的抑制留给监听器补结清", ClipboardSchoolLink.suppressed)
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.settleLandedLaunch(app))
        assertFalse(ClipboardSchoolLink.suppressed)
        assertEquals(link, ClipboardSchoolLink.lastAlerted(app)?.target)
    }

    // ── 审核 #1131 五轮（#1145）：启动边界、待结清队列、补结清守住焦点、发布前同一把锁里复查已提醒 ──

    @Test fun settlementOnlyAcknowledgesTheCopyThatExistedWhenTheLaunchStarted() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        copy(link)
        ClipboardSchoolLink.setEnabled(app, true)
        val hold = ClipboardSchoolLink.suppressNextAlert(link)!!
        // 时基守卫：剪贴板时间戳是 System.currentTimeMillis()（AOSP ClipDescription.setTimestamp），不是 uptimeMillis。
        // 用 uptimeMillis 当边界时，真实设备上所有复制（墙钟毫秒，远大于开机毫秒）都会被判成「晚于边界」而不补记，
        // 默认打开落地后回到前台又弹一遍提醒。Robolectric 的剪贴板时钟恰好和 uptimeMillis 同量级，单测测不出这个差异，
        // 所以这里直接对着墙钟断言启动边界的量级。
        val wallNow = System.currentTimeMillis()
        assertTrue(
            "启动边界必须是墙钟毫秒（currentTimeMillis）：hold=${hold.launchStamp} wall=$wallNow",
            hold.launchStamp in (wallNow - 60_000L)..(wallNow + 60_000L),
        )
        // 推迟结清期间用户又复制了一次同一条链接：新快照的时间戳晚于启动边界
        val recopied = ClipboardSnapshot(link, hold.launchStamp + 50L)
        assertEquals(
            "只承认启动边界内（原始那次）的复制，之后重新复制的同一条不补记",
            LaunchSettlement.Settled,
            ClipboardSchoolLink.commitSuppressedLaunch(
                app, link, hold,
                probe = { ClipboardProbe.Text(recopied) },
            ),
        )
        assertNull("启动后重新复制的那次还没提醒过，不补记为已提醒", ClipboardSchoolLink.lastAlerted(app))
        assertFalse("抑制已解除", ClipboardSchoolLink.suppressed)
        // 下一次前台扫描照常为这次新复制提醒
        assertEquals(recopied.stamp, ClipboardSchoolLink.findNew(app) { recopied }?.stamp)
        // 对照组：启动边界内的原始复制照常补记为已提醒
        val inBoundary = ClipboardSnapshot(link, hold.launchStamp - 50L)
        val second = ClipboardSchoolLink.suppressNextAlert(link)!!
        assertEquals(
            LaunchSettlement.Settled,
            ClipboardSchoolLink.commitSuppressedLaunch(app, link, second, probe = { ClipboardProbe.Text(inBoundary) }),
        )
        assertEquals(inBoundary.stamp, ClipboardSchoolLink.lastAlerted(app)?.stamp)
        assertNull("同一次复制不再提醒", ClipboardSchoolLink.findNew(app) { inBoundary })
    }

    @Test fun deferredLandedLaunchIsNotLostWhenANewerCampusLaunchReplacesTheSuppression() {
        val a = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        val b = "https://ywtb.xjtu.edu.cn/main.html"
        copy(a)
        ClipboardSchoolLink.setEnabled(app, true)
        val originalA = readClipboardSnapshot(app)!!
        val holdA = ClipboardSchoolLink.suppressNextAlert(a)!!
        assertTrue(ClipboardSchoolLink.markLaunchLanded(holdA))
        // A 落地但此刻没焦点：结清推迟，A 记为已落地待补结清
        assertEquals(LaunchSettlement.Deferred, ClipboardSchoolLink.commitSuppressedLaunch(app, a, holdA, canRead = { false }) { ClipboardProbe.Unreadable })
        // 补结清前又来了校园启动 B：B 的抑制替换当前抑制，但 A 的待结清项不丢
        val holdB = ClipboardSchoolLink.suppressNextAlert(b)!!
        assertTrue("A 仍待补结清", ClipboardSchoolLink.suppressed)
        assertEquals("当前抑制是 B", b, ClipboardSchoolLink.suppressedTarget)
        assertTrue("剪贴板里仍是 A 时被 A 的待结清压着，不会被当成没提醒过再弹", ClipboardSchoolLink.isSuppressedTarget(a))
        assertFalse("B 还没落地，不压住别的链接的提醒", ClipboardSchoolLink.isSuppressedTarget("https://library.xjtu.edu.cn/"))
        // B 还没落地（例如登录恢复中）：B 的抑制随新启动到来被撤销也不该带走 A 的待结清
        assertTrue(ClipboardSchoolLink.cancelSuppressedLaunch(holdB))
        assertTrue("B 撤销后 A 仍待补结清", ClipboardSchoolLink.suppressed)
        // 前台有焦点的扫描补结清：把 A 那次复制记为已提醒
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.settleLandedLaunch(app))
        assertFalse("补结清后没有待结清项", ClipboardSchoolLink.suppressed)
        assertEquals(a, ClipboardSchoolLink.lastAlerted(app)?.target)
        assertEquals(originalA.stamp, ClipboardSchoolLink.lastAlerted(app)?.stamp)
        assertNull("A 不再被提醒", ClipboardSchoolLink.findNew(app))
        assertNull("没有待补结清时再调返回 null", ClipboardSchoolLink.settleLandedLaunch(app))
    }

    @Test fun deferredSettlementChecksLiveFocusBeforeAndAfterReadingTheClipboard() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        copy(link)
        ClipboardSchoolLink.setEnabled(app, true)
        val hold = ClipboardSchoolLink.suppressNextAlert(link)!!
        assertTrue(ClipboardSchoolLink.markLaunchLanded(hold))
        // 补结清传入的实时谓词此刻为假（等帧期间已经失焦）：一次也不读剪贴板，保留待结清
        var probes = 0
        assertEquals(
            LaunchSettlement.Deferred,
            ClipboardSchoolLink.settleLandedLaunch(app, canRead = { false }) { probes++; ClipboardProbe.Text(readClipboardSnapshot(app)!!) },
        )
        assertEquals("没焦点时一次也不读剪贴板", 0, probes)
        assertTrue(ClipboardSchoolLink.suppressed)
        assertNull(ClipboardSchoolLink.lastAlerted(app))
        // 读之前有焦点、读的过程中失焦（平台此时可能返回 null → Absent）：清抑制前再核一次焦点，失焦则保留待结清
        var focusCalls = 0
        var focused = true
        val absentAfterLosingFocus = ClipboardSchoolLink.settleLandedLaunch(app, canRead = { focused }) {
            focused = false
            ClipboardProbe.Absent
        }
        assertEquals(LaunchSettlement.Deferred, absentAfterLosingFocus)
        assertTrue("失焦时读到 Absent 不清抑制", ClipboardSchoolLink.suppressed)
        // 焦点回来再补结清：这次确实为空，才解除抑制且不写盘
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.settleLandedLaunch(app, canRead = { focusCalls++; true }) { ClipboardProbe.Absent })
        assertTrue("Absent 分支清抑制前核过一次实时焦点", focusCalls >= 1)
        assertFalse(ClipboardSchoolLink.suppressed)
        assertNull(ClipboardSchoolLink.lastAlerted(app))
    }

    @Test fun claimingBeforePublishRechecksTheAlertRecordInTheSameLock() {
        val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        copy(link)
        ClipboardSchoolLink.setEnabled(app, true)
        val hit = ClipboardSchoolLink.findNew(app)!!
        // 复核已返回 Current，但真正发布前别的组件（匹配的默认打开落地）已把同一次复制记为已提醒并清掉抑制
        ClipboardSchoolLink.markAlerted(app, hit)
        assertEquals("已提醒过的不再发布", AlertClaim.AlreadyDone, ClipboardSchoolLink.claimAlerted(app, hit))
        // 新的一次复制还没提醒过，但正被默认打开抑制着：先不发布、不写盘
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(50))
        copy(link)
        val next = ClipboardSchoolLink.findNew(app)!!
        assertTrue("重新复制的时间戳应不同于上次提醒", next.stamp != hit.stamp)
        val hold = ClipboardSchoolLink.suppressNextAlert(link)!!
        assertEquals(AlertClaim.Suppressed, ClipboardSchoolLink.claimAlerted(app, next))
        assertEquals("被抑制时不写盘", hit.stamp, ClipboardSchoolLink.lastAlerted(app)?.stamp)
        // 落地结清后：这次复制已记为已提醒 → 不发布
        assertEquals(LaunchSettlement.Settled, ClipboardSchoolLink.commitSuppressedLaunch(app, link, hold))
        assertEquals(next.stamp, ClipboardSchoolLink.lastAlerted(app)?.stamp)
        assertEquals(AlertClaim.AlreadyDone, ClipboardSchoolLink.claimAlerted(app, next))
        // 新的一次复制（时间戳不同）：同一把锁里认领成功并写下已提醒
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(50))
        copy(link)
        val newer = ClipboardSchoolLink.findNew(app)!!
        assertTrue("重新复制的时间戳应晚于上次提醒", newer.stamp != next.stamp)
        assertEquals(AlertClaim.Granted, ClipboardSchoolLink.claimAlerted(app, newer))
        assertEquals(newer.stamp, ClipboardSchoolLink.lastAlerted(app)?.stamp)
        // 认领之后同一次复制再认领：AlreadyDone
        assertEquals(AlertClaim.AlreadyDone, ClipboardSchoolLink.claimAlerted(app, newer))
        // 关掉开关：不认领、不写盘
        ClipboardSchoolLink.setEnabled(app, false)
        assertEquals(AlertClaim.AlreadyDone, ClipboardSchoolLink.claimAlerted(app, ClipboardLinkHit(link, newer.stamp + 1)))
        assertNull(ClipboardSchoolLink.lastAlerted(app))
    }

    // ── 审核 #1147（#1145 五轮遗留）：启动边界同样管提醒抑制；已落地待结清的旧启动不能一直压着同一条链接的新复制 ──

    @Test fun aRecopiedCopyIsNotSuppressedByAnEarlierLaunchWhoseSettlementWasDeferred() {
        val a = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        val b = "https://ywtb.xjtu.edu.cn/main.html"
        copy(a)
        ClipboardSchoolLink.setEnabled(app, true)
        val original = readClipboardSnapshot(app)!!
        val holdA = ClipboardSchoolLink.suppressNextAlert(a)!!
        assertTrue(ClipboardSchoolLink.markLaunchLanded(holdA))
        // A 落地但此刻没焦点：结清推迟，A 记为已落地待补结清
        assertEquals(LaunchSettlement.Deferred, ClipboardSchoolLink.commitSuppressedLaunch(app, a, holdA, canRead = { false }) { ClipboardProbe.Unreadable })
        // 补结清前又来了校园启动 B：A 进待结清队列，B 是当前抑制
        ClipboardSchoolLink.suppressNextAlert(b)
        // 剪贴板里仍是 A 启动时那份复制：按 A 的边界压着，不会被当成没提醒过再弹
        assertTrue("启动时那份复制仍被 A 的待结清压着", ClipboardSchoolLink.isSuppressedCopy(a, original.stamp))
        // 读不到时间戳（0）的 ROM：分不出前后，退化成按同一条压住
        assertTrue(ClipboardSchoolLink.isSuppressedCopy(a, 0L))
        // 用户重新复制了同一条链接（时间戳晚于 A 的启动边界）：这是新的一份复制，不属于 A 打开的那份
        val recopied = ClipboardSnapshot(a, holdA.launchStamp + 50L)
        val fresh = ClipboardLinkHit(a, recopied.stamp)
        assertFalse("启动后重新复制的同一条不被旧启动按地址压着", ClipboardSchoolLink.isSuppressedCopy(a, recopied.stamp))
        assertEquals(AlertClaim.Granted, ClipboardSchoolLink.claimAlerted(app, fresh))
        assertEquals(recopied.stamp, ClipboardSchoolLink.lastAlerted(app)?.stamp)
        // B 还没落地，它的抑制仍在等它自己
        assertTrue(ClipboardSchoolLink.isSuppressedCopy(b, 0L))
    }

    @Test fun recheckingWithAFreshCopyDrainsLandedPendingWithoutWaitingForTheNextForegroundScan() {
        val a = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        val b = "https://ywtb.xjtu.edu.cn/main.html"
        copy(a)
        ClipboardSchoolLink.setEnabled(app, true)
        val original = readClipboardSnapshot(app)!!
        val holdA = ClipboardSchoolLink.suppressNextAlert(a)!!
        assertTrue(ClipboardSchoolLink.markLaunchLanded(holdA))
        // 扫描时探测失败（Unreadable）→ 推迟结清，A 待补结清
        assertEquals(LaunchSettlement.Deferred, ClipboardSchoolLink.commitSuppressedLaunch(app, a, holdA) { ClipboardProbe.Unreadable })
        ClipboardSchoolLink.suppressNextAlert(b)
        assertTrue("A 待补结清", ClipboardSchoolLink.suppressed)
        // 复核在实时焦点下读到了新复制：顺手把 A 的待结清结清（不补记这份新复制），新复制照常可显示
        val recopied = ClipboardSnapshot(a, holdA.launchStamp + 50L)
        val fresh = ClipboardLinkHit(a, recopied.stamp)
        assertEquals(
            PendingRecheck.Current,
            ClipboardSchoolLink.recheckPending(app, fresh) { recopied },
        )
        assertNull("新复制没被补记成已提醒", ClipboardSchoolLink.lastAlerted(app))
        assertFalse("A 的待结清已顺手结清：不再压着新复制", ClipboardSchoolLink.isSuppressedCopy(a, recopied.stamp))
        assertEquals(AlertClaim.Granted, ClipboardSchoolLink.claimAlerted(app, fresh))
        assertEquals(recopied.stamp, ClipboardSchoolLink.lastAlerted(app)?.stamp)
    }

    @Test fun recheckingWithTheCopyFromLaunchTimeAcknowledgesTheLandedPendingLaunchInsteadOfAlertingAgain() {
        val a = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        copy(a)
        ClipboardSchoolLink.setEnabled(app, true)
        val original = readClipboardSnapshot(app)!!
        val hold = ClipboardSchoolLink.suppressNextAlert(a)!!
        assertTrue(ClipboardSchoolLink.markLaunchLanded(hold))
        // 扫描时探测失败（Unreadable）→ 推迟结清，A 待补结清
        assertEquals(LaunchSettlement.Deferred, ClipboardSchoolLink.commitSuppressedLaunch(app, a, hold) { ClipboardProbe.Unreadable })
        assertTrue(ClipboardSchoolLink.suppressed)
        // 复核在实时焦点下读到的仍是 A 启动时那份复制：顺手补记为已提醒，这次不再提醒
        assertEquals(
            PendingRecheck.Done,
            ClipboardSchoolLink.recheckPending(app, ClipboardLinkHit(a, original.stamp)) { original },
        )
        assertEquals(original.stamp, ClipboardSchoolLink.lastAlerted(app)?.stamp)
        assertFalse("待结清已顺手结清", ClipboardSchoolLink.suppressed)
    }
}
