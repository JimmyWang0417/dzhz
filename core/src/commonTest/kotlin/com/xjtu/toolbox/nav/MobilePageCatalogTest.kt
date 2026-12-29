package com.xjtu.toolbox.nav

import androidx.compose.runtime.*
import com.xjtu.toolbox.game.MobileGame
import com.xjtu.toolbox.main.*
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import top.yukonga.miuix.kmp.nav.core.navBackStackOf

class MobilePageCatalogTest {
    private class Tree : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    @Test fun allDetailPagesKeepTheirOriginalArgumentsAndDestination() = runBlocking {
        val recomposer = Recomposer(coroutineContext)
        val composition = Composition(Tree(), recomposer)
        val visits = mutableListOf<Pair<String, AppRoute>>()
        fun accept(group: String, route: AppRoute) { visits += group to route }
        val pages = MobilePages(
            schedule = { accept("schedule", AppRoute.Schedule) },
            agent = { accept("agent", AppRoute.Agent) },
            study = { accept("study", AppRoute.Zyxf) },
            campus = { accept("campus", it) },
            campusMap = { accept("map", it) },
            faceCheckIn = { accept("face", AppRoute.FaceCheckIn) },
            downloads = { accept("downloads", it) },
            lms = { accept("lms", it) },
            textbooks = { accept("textbooks", it) },
            reader = { accept("reader", it) },
            fitness = { accept("fitness", AppRoute.Fitness) },
            plugins = { accept("plugins", it) },
            webPlugin = { accept("webPlugin", it) },
            pluginTools = { accept("tools", it) },
            plugin = { accept("plugin", it) },
            browser = { accept("browser", it) },
            official = { accept("official", AppRoute.OfficialServices) },
            settings = { accept("settings", AppRoute.Settings) },
            scan = { accept("scan", AppRoute.QrScan) },
            bulletin = { accept("bulletin", it) },
            community = { accept("community", it) },
            game = { accept("game", it.route) },
            report = { accept("report", AppRoute.TermReport) },
            accounts = { accept("accounts", AppRoute.Accounts) },
        )
        val fixtures = listOf(
            "schedule" to AppRoute.Schedule, "agent" to AppRoute.Agent, "study" to AppRoute.Zyxf,
            "downloads" to AppRoute.DownloadManager("file://docs/one"), "lms" to AppRoute.Lms(7, 8),
            "textbooks" to AppRoute.Jiaocai, "textbooks" to AppRoute.Jiaocai1,
            "reader" to AppRoute.Jiaocai1Reader("local:book", "册 +/2"), "fitness" to AppRoute.Fitness,
            "plugins" to AppRoute.Plugins, "plugins" to AppRoute.PluginDetail("id"),
            "webPlugin" to AppRoute.PluginWeb("web"), "tools" to AppRoute.PluginTools("tools"),
            "plugin" to AppRoute.Plugin("id", "page"), "browser" to AppRoute.Browser("start", "end"),
            "official" to AppRoute.OfficialServices, "settings" to AppRoute.Settings, "scan" to AppRoute.QrScan,
            "bulletin" to AppRoute.NoticeDetail("id", body = "body"), "community" to AppRoute.Community,
            "community" to AppRoute.CommunityPost(123), "community" to AppRoute.Feedback,
            "map" to AppRoute.CampusMap("图书馆"), "face" to AppRoute.FaceCheckIn,
            "report" to AppRoute.TermReport, "accounts" to AppRoute.Accounts,
        ) + MobileGame.pages.keys.map { "game" to it } + listOf(
            AppRoute.Attendance, AppRoute.JwappScore, AppRoute.Judge, AppRoute.SsActivity,
            AppRoute.EmptyRoom, AppRoute.Notification, AppRoute.CampusBus, AppRoute.YellowPage,
            AppRoute.Faculty, AppRoute.SchoolCourse, AppRoute.SchoolCalendar, AppRoute.Certificates,
            AppRoute.Tips, AppRoute.WebVpnConverter, AppRoute.Library, AppRoute.CampusCard,
            AppRoute.Coupon, AppRoute.Transcript, AppRoute.StudentInfo, AppRoute.Venue,
            AppRoute.DegreeProgress, AppRoute.Iclassface, AppRoute.Inbox, AppRoute.Match,
        ).map { "campus" to it }
        try {
            assertEquals(58, fixtures.size)
            assertEquals(fixtures.map { it.second::class }.toSet(), MobilePageCatalog.types)
            composition.setContent { fixtures.forEach { (_, route) -> pages.Content(route) } }
            assertEquals(fixtures, visits)
        } finally {
            composition.dispose()
            recomposer.cancel()
        }
    }

    @Test fun platformInterceptionDoesNotPutPrivateUrlsOrUnsupportedPluginsInHistory() {
        val navigator = AppNavigator(navBackStackOf(AppRoute.Main))
        val tabs = MainTabState(BottomTab.HOME.name)
        val browser = AppRoute.Browser("sensitive", "next")
        val events = mutableListOf<String>()
        fun open(route: AppRoute) {
            navigator.openMobileRoute(
                tabs, route, demo = false, demoActive = false, isOnline = { true },
                hasCredentials = { true }, recordSiteUse = {}, notify = { error(it) },
                showPayment = { events += "payment" },
                browser = { page, _ -> assertSame(browser, page); events += "browser" },
                dexUnavailable = { events += "unsupported" },
                onLanding = { events += "land" },
            )
        }
        open(browser)
        val web = AppRoute.PluginWeb("web")
        open(web)
        assertEquals(web, navigator.current)
        assertTrue(navigator.isVisibleRoute(tabs, web, null, visible = true))
        navigator.selectBarTab(tabs, BottomTab.COURSES.name)
        assertFalse(navigator.isVisibleRoute(tabs, web, null, visible = true))
        val pinned = checkNotNull(BarTab.of(web.id))
        tabs.bar = tabs.bar + pinned
        navigator.selectBarTab(tabs, pinned.id)
        assertEquals(AppRoute.Main, navigator.current)
        assertTrue(navigator.isVisibleRoute(tabs, web, pinned.id, visible = true))
        navigator.selectBarTab(tabs, BottomTab.HOME.name)
        assertFalse(navigator.isVisibleRoute(tabs, web, pinned.id, visible = true))
        open(AppRoute.PluginTools("tools"))
        open(AppRoute.Plugin("test"))
        open(AppRoute.PaymentCode)
        assertEquals(AppRoute.Main, navigator.current)
        assertEquals(listOf("browser", "land", "unsupported", "unsupported", "land", "payment"), events)
        open(AppRoute.Jiaocai1Reader("local:one"))
        assertTrue(navigator.popBackStack())
        assertFalse(navigator.popBackStack())
    }
}
