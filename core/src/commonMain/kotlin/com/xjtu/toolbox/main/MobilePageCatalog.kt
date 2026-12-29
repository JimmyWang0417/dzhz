package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.game.MobileGame
import com.xjtu.toolbox.nav.AppRoute
import kotlin.reflect.KClass
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavTransition

/** 只绑定内容。页面类型、参数、分组和手势由同一张登记表决定。首页是栈底，付款码是覆盖层。 */
class MobilePages(
    val schedule: @Composable () -> Unit,
    val agent: @Composable () -> Unit,
    val study: @Composable () -> Unit,
    val campus: @Composable (AppRoute) -> Unit,
    val campusMap: @Composable (AppRoute.CampusMap) -> Unit,
    val faceCheckIn: @Composable () -> Unit,
    val downloads: @Composable (AppRoute.DownloadManager) -> Unit,
    val lms: @Composable (AppRoute.Lms) -> Unit,
    val textbooks: @Composable (AppRoute) -> Unit,
    val reader: @Composable (AppRoute.Jiaocai1Reader) -> Unit,
    val fitness: @Composable () -> Unit,
    val plugins: @Composable (AppRoute) -> Unit,
    val webPlugin: @Composable (AppRoute.PluginWeb) -> Unit,
    val pluginTools: @Composable (AppRoute.PluginTools) -> Unit,
    val plugin: @Composable (AppRoute.Plugin) -> Unit,
    val browser: @Composable (AppRoute.Browser) -> Unit,
    val official: @Composable () -> Unit,
    val settings: @Composable () -> Unit,
    val scan: @Composable () -> Unit,
    val bulletin: @Composable (AppRoute.NoticeDetail) -> Unit,
    val community: @Composable (AppRoute) -> Unit,
    val game: @Composable (MobileGame) -> Unit,
    val report: @Composable () -> Unit,
    val accounts: @Composable () -> Unit,
) {
    @Composable
    fun Content(route: AppRoute) {
        MobilePageCatalog.render(this, route)
    }
}

private typealias Wrapper = @Composable (AppRoute, @Composable () -> Unit) -> Unit

/** MIUIX 的返回栈和直接挂载的页面使用同一份类型安全的渲染函数，登记表不持有账号或窗口。 */
object MobilePageCatalog {
    private class Entry(
        val render: @Composable MobilePages.(AppRoute) -> Unit,
        val install: NavEntryBuilder.(NavTransition, @Composable (AppRoute) -> Unit) -> Unit,
    )

    private val entries = mutableMapOf<KClass<out AppRoute>, Entry>()
    val types: Set<KClass<out AppRoute>>

    private inline fun <reified T : AppRoute> page(
        disableSwipe: Boolean = false,
        noinline draw: @Composable MobilePages.(T) -> Unit,
    ) {
        check(T::class !in entries)
        entries[T::class] = Entry(
            render = { draw(it as T) },
            install = { transition, content ->
                entry<T>(transition = transition, swipeDismiss = if (disableSwipe) NavSwipeDirection.None else null) { key ->
                    content(key)
                }
            },
        )
    }

    private inline fun <reified T : AppRoute> game(route: T) {
        val destination = MobileGame.pages.getValue(route)
        page<T>(destination.disableSwipe) { game(destination) }
    }

    init {
        page<AppRoute.Schedule> { schedule() }
        page<AppRoute.Agent> { agent() }
        page<AppRoute.Zyxf> { study() }
        page<AppRoute.CampusMap> { campusMap(it) }
        page<AppRoute.FaceCheckIn>(disableSwipe = true) { faceCheckIn() }
        page<AppRoute.Attendance> { campus(it) }
        page<AppRoute.JwappScore> { campus(it) }
        page<AppRoute.Judge> { campus(it) }
        page<AppRoute.SsActivity> { campus(it) }
        page<AppRoute.EmptyRoom> { campus(it) }
        page<AppRoute.Notification> { campus(it) }
        page<AppRoute.CampusBus> { campus(it) }
        page<AppRoute.YellowPage> { campus(it) }
        page<AppRoute.Faculty> { campus(it) }
        page<AppRoute.SchoolCourse> { campus(it) }
        page<AppRoute.SchoolCalendar> { campus(it) }
        page<AppRoute.Certificates> { campus(it) }
        page<AppRoute.Tips> { campus(it) }
        page<AppRoute.WebVpnConverter> { campus(it) }
        page<AppRoute.Library> { campus(it) }
        page<AppRoute.CampusCard> { campus(it) }
        page<AppRoute.Coupon> { campus(it) }
        page<AppRoute.Transcript> { campus(it) }
        page<AppRoute.StudentInfo> { campus(it) }
        page<AppRoute.Venue> { campus(it) }
        page<AppRoute.DegreeProgress> { campus(it) }
        page<AppRoute.Iclassface> { campus(it) }
        page<AppRoute.Inbox> { campus(it) }
        page<AppRoute.Match> { campus(it) }
        page<AppRoute.DownloadManager> { downloads(it) }
        page<AppRoute.Lms> { lms(it) }
        page<AppRoute.Jiaocai> { textbooks(it) }
        page<AppRoute.Jiaocai1> { textbooks(it) }
        page<AppRoute.Jiaocai1Reader>(disableSwipe = true) { reader(it) }
        page<AppRoute.Fitness> { fitness() }
        page<AppRoute.Plugins> { plugins(it) }
        page<AppRoute.PluginDetail> { plugins(it) }
        page<AppRoute.PluginWeb> { webPlugin(it) }
        page<AppRoute.PluginTools> { pluginTools(it) }
        page<AppRoute.Plugin> { plugin(it) }
        page<AppRoute.Browser>(disableSwipe = true) { browser(it) }
        page<AppRoute.OfficialServices> { official() }
        page<AppRoute.Settings> { settings() }
        page<AppRoute.QrScan> { scan() }
        page<AppRoute.NoticeDetail> { bulletin(it) }
        page<AppRoute.Community> { community(it) }
        page<AppRoute.Feedback> { community(it) }
        page<AppRoute.CommunityPost> { community(it) }
        game(AppRoute.Games)
        game(AppRoute.Game2048)
        game(AppRoute.GameMerge)
        game(AppRoute.GameBlocks)
        game(AppRoute.GameHop)
        game(AppRoute.GameGomoku)
        game(AppRoute.GameGo)
        game(AppRoute.GameXiangqi)
        page<AppRoute.TermReport>(disableSwipe = true) { report() }
        page<AppRoute.Accounts> { accounts() }
        types = entries.keys.toSet()
    }

    @Composable
    internal fun render(pages: MobilePages, route: AppRoute) {
        entries.getValue(route::class).render(pages, route)
    }

    fun install(
        builder: NavEntryBuilder,
        pages: MobilePages,
        transition: (KClass<out AppRoute>) -> NavTransition,
        wrap: @Composable (AppRoute, @Composable () -> Unit) -> Unit,
    ) {
        installRoutes(builder, transition) { route -> wrap(route) { pages.Content(route) } }
    }

    internal fun installRoutes(
        builder: NavEntryBuilder,
        transition: (KClass<out AppRoute>) -> NavTransition,
        content: @Composable (AppRoute) -> Unit,
    ) {
        entries.forEach { (type, entry) -> entry.install(builder, transition(type), content) }
    }
}
