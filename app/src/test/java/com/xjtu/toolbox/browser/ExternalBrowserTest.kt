package com.xjtu.toolbox.browser

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 「在外部浏览器打开」（#1123）的选路：域名被本应用接管后，系统对 VIEW+http(s) 的解析只返回本应用，
 * 系统选择器查不到浏览器；这里验证我们改为显式拉起外部浏览器、多个时由应用内选择单来挑。
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
class ExternalBrowserTest {
    private val own = "com.xjtu.toolbox.debug"
    private val ownMain = ComponentName(own, "$own.MainActivity")
    private val ownAlias = ComponentName(own, "$own.agent.ReadWithPidai")
    private val chrome = ComponentName("com.android.chrome", "com.android.chrome.ChromeTabbedActivity")
    private val chromeMain = ComponentName("com.android.chrome", "com.android.chrome.Main")
    private val firefox = ComponentName("org.mozilla.firefox", "org.mozilla.firefox.App")
    private val resolver = ComponentName("android", "com.android.internal.app.ResolverActivity")

    // ── 纯选路 ──

    @Test fun defaultResolvingToOwnAppFallsBackToTheOnlyExternalBrowser() {
        // 学校域名被本应用接管：系统默认解析回自己，只剩 Chrome 一个外部候选 → 显式拉起 Chrome
        assertEquals(ExternalBrowserPlan.Launch(chrome), planExternalBrowser(ownMain, own, listOf(ownMain, ownAlias, chrome)))
    }

    @Test fun defaultResolvingToOwnAppWithSeveralBrowsersAsksInApp() {
        assertEquals(
            ExternalBrowserPlan.Pick(listOf(chrome, firefox)),
            planExternalBrowser(ownMain, own, listOf(ownMain, ownAlias, chrome, firefox)),
        )
    }

    @Test fun systemResolverAndNoDefaultAlsoExcludeOwnApp() {
        // 系统选择器本身（包名 android）不是浏览器：同样按外部候选来挑
        assertEquals(ExternalBrowserPlan.Launch(chrome), planExternalBrowser(resolver, own, listOf(ownMain, chrome)))
        assertEquals(ExternalBrowserPlan.Pick(listOf(chrome, firefox)), planExternalBrowser(resolver, own, listOf(ownMain, chrome, firefox)))
        assertEquals(ExternalBrowserPlan.Launch(chrome), planExternalBrowser(null, own, listOf(ownMain, chrome)))
        assertEquals(ExternalBrowserPlan.Pick(listOf(chrome, firefox)), planExternalBrowser(null, own, listOf(ownMain, chrome, firefox)))
    }

    @Test fun romResolverUnderAnotherPackageIsNotMistakenForABrowser() {
        // 个别 ROM 的系统选择器不在 android 包下：它不在外部候选里，不能被当成默认浏览器显式拉起（那会再次落到空选择器）
        val romResolver = ComponentName("com.miui.resolver", "com.miui.resolver.ResolverActivity")
        assertEquals(ExternalBrowserPlan.Pick(listOf(chrome, firefox)), planExternalBrowser(romResolver, own, listOf(ownMain, chrome, firefox)))
        assertEquals(ExternalBrowserPlan.Launch(chrome), planExternalBrowser(romResolver, own, listOf(ownMain, chrome)))
    }

    @Test fun defaultExternalBrowserIsHonoured() {
        // 用户把 Chrome 设为默认浏览器：显式交给系统给出的那个组件，即使还有别的浏览器可选
        assertEquals(ExternalBrowserPlan.Launch(chrome), planExternalBrowser(chrome, own, listOf(ownMain, chrome, firefox)))
        // 默认浏览器有多个活动能接 VIEW（主界面 / 独立标签页）：交给系统解析出的那个组件
        assertEquals(ExternalBrowserPlan.Launch(chromeMain), planExternalBrowser(chromeMain, own, listOf(ownMain, chrome, chromeMain, firefox)))
    }

    @Test fun severalActivitiesOfOneBrowserCollapseToOneRow() {
        // 同一个浏览器有两个活动都能打开网页：选择单里只出现一行，不会冒出两个 Chrome
        assertEquals(ExternalBrowserPlan.Pick(listOf(chrome, firefox)), planExternalBrowser(ownMain, own, listOf(ownMain, chrome, chromeMain, firefox)))
        // 只有一个浏览器但有两个活动：仍然直接拉起第一个，不弹只有一行的选择单
        assertEquals(ExternalBrowserPlan.Launch(chrome), planExternalBrowser(ownMain, own, listOf(ownMain, chrome, chromeMain)))
    }

    @Test fun onlyOwnAppOrNothingMeansUnavailable() {
        assertEquals(ExternalBrowserPlan.Unavailable, planExternalBrowser(ownMain, own, listOf(ownMain, ownAlias)))
        assertEquals(ExternalBrowserPlan.Unavailable, planExternalBrowser(resolver, own, listOf(ownMain)))
        assertEquals(ExternalBrowserPlan.Unavailable, planExternalBrowser(null, own, emptyList()))
        // 默认处理者是本包另一个入口（别名）也算本应用
        assertEquals(ExternalBrowserPlan.Unavailable, planExternalBrowser(ownAlias, own, listOf(ownMain, ownAlias)))
    }

    // ── 接系统包管理器（Robolectric） ──

    private fun app(): Application = RuntimeEnvironment.getApplication()

    /** 把 [component] 登记成能接 [schemes] 网页的浏览器活动（Robolectric 的包管理器只认带 DEFAULT 的过滤器）。 */
    private fun registerBrowser(component: ComponentName, schemes: List<String> = listOf("http", "https")) {
        val pm = shadowOf(app().packageManager)
        val info = pm.addActivityIfNotPresent(component)
        info.exported = true
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addCategory(Intent.CATEGORY_BROWSABLE)
            schemes.forEach { addDataScheme(it) }
        }
        pm.addIntentFilterForActivity(component, filter)
    }

    @Test fun candidatesIncludeOwnAndExternalBrowsers() {
        val context = app()
        val ownMain = ComponentName(context.packageName, "${context.packageName}.MainActivity")
        registerBrowser(ownMain, listOf("https"))
        registerBrowser(chrome)
        registerBrowser(firefox)
        val candidates = externalBrowserCandidates(context, "https://jwxt.xjtu.edu.cn/cjcx")
        assertTrue("候选应含本应用入口：$candidates", ownMain in candidates)
        assertTrue("候选应含 Chrome：$candidates", chrome in candidates)
        assertTrue("候选应含 Firefox：$candidates", firefox in candidates)
    }

    @Test fun planExcludesOwnPackageEvenWhenSystemDefaultIsOwnApp() {
        val context = app()
        val ownMain = ComponentName(context.packageName, "${context.packageName}.MainActivity")
        registerBrowser(ownMain, listOf("https"))
        registerBrowser(chrome)
        registerBrowser(firefox)
        val candidates = externalBrowserCandidates(context, "https://jwxt.xjtu.edu.cn/cjcx")
        // 真机上域名被本应用接管时系统解析回本应用；Robolectric 不做域名筛选，直接把「默认处理者是本应用」交给纯选路
        assertEquals(ExternalBrowserPlan.Pick(listOf(chrome, firefox)), planExternalBrowser(ownMain, context.packageName, candidates))
        assertEquals(ExternalBrowserPlan.Launch(chrome), planExternalBrowser(ownMain, context.packageName, candidates - firefox))
    }

    @Test fun planWithSystemDefaultChromeLaunchesChromeDirectly() {
        val context = app()
        val ownMain = ComponentName(context.packageName, "${context.packageName}.MainActivity")
        registerBrowser(ownMain, listOf("https"))
        registerBrowser(chrome)
        registerBrowser(firefox)
        val candidates = externalBrowserCandidates(context, "https://jwxt.xjtu.edu.cn/cjcx")
        // 用户把 Chrome 设成了默认浏览器：系统给出的默认处理者是 Chrome 的组件 → 显式交给它
        assertEquals(ExternalBrowserPlan.Launch(chrome), planExternalBrowser(chrome, context.packageName, candidates))
    }

    @Test fun attendanceOpensOutsideThisAppAndReportsLaunchOnce() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ownMain = ComponentName(activity.packageName, "${activity.packageName}.MainActivity")
        registerBrowser(ownMain, listOf("https"))
        registerBrowser(chrome)
        val launcher = ExternalBrowserLauncher(activity)
        val url = "https://bk-kq.xjtu.edu.cn/studenth5/student/home"
        var launched = 0
        launcher.open(url) { launched++ }
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(chrome, started.component)
        assertEquals(url, started.dataString)
        assertEquals(1, launched)
        assertNull(launcher.picker)
        assertNull(shadowOf(activity).peekNextStartedActivity())
    }

    @Test fun launchExplicitlyTargetsChosenExternalBrowser() {
        // 真机上调用方是 Activity（Compose 的 LocalContext）；非 Activity 上下文直接 startActivity 会被系统要求带 NEW_TASK
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val url = "https://jwxt.xjtu.edu.cn/cjcx"
        val ownMain = ComponentName(activity.packageName, "${activity.packageName}.MainActivity")
        registerBrowser(ownMain, listOf("https"))
        registerBrowser(chrome)
        registerBrowser(firefox)
        assertTrue(launchExternalBrowser(activity, url, chrome))
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("应真的发出 startActivity", started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(url, started.dataString)
        assertEquals(chrome, started.component)
        // 显式 Intent 不带 CATEGORY_DEFAULT / BROWSABLE，不再经过系统对隐式网页链接的域名验证解析
        assertNull(started.categories)
        // 没被选中的浏览器不会收到任何 Intent
        assertNull(shadowOf(activity).peekNextStartedActivity())
    }
}
