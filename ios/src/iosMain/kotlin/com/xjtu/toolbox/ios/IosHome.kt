package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.homeStats
import com.xjtu.toolbox.demo.nextUp
import com.xjtu.toolbox.home.EXAM_KEY
import com.xjtu.toolbox.home.HomeCard
import com.xjtu.toolbox.home.HomeGlanceItem
import com.xjtu.toolbox.home.HomeHero
import com.xjtu.toolbox.home.HomeHost
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.home.HomeNextUp
import com.xjtu.toolbox.home.HomeQuickRoutes
import com.xjtu.toolbox.home.HomeScreen
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.HomeTone
import com.xjtu.toolbox.home.homeDateLabel
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** iOS 的首页（`AppRoute.Main`）：与其他端同一份屏（`:feature:home` 的 [HomeScreen]），读法与 `DesktopHomeScreen` 一致。 */
@Composable
internal fun IosHomeScreen(demo: DemoScheduleHost, bottomPadding: Dp, onNavigate: (IosTarget) -> Unit) {
    val campusNow = com.xjtu.toolbox.ui.rememberCampusNow()
    val state = remember(demo) { IosHomeState().also { it.pinnedQuick = iosSettings.pinnedQuickRoutes } }

    val booking = demo.library.currentBooking.collectAsState(initial = demo.library.bookingInfo()).value
    LaunchedEffect(demo, demo.scheduleRevision, campusNow, booking) {
        val data = withContext(Dispatchers.Default) {
            val today = todayOnCampus()
            IosHomeData(
                nextUp = demo.nextUp(campusNow),
                weekNumber = demo.schoolCalendar.currentTerm.currentWeek(today),
                stats = demo.homeStats(today),
            )
        }
        state.nextUp = data.nextUp
        state.weekNumber = data.weekNumber
        state.stats = data.stats
        state.isLoaded = true
    }

    HomeScreen(
        host = IosHomeHost(
            greetingName = demo.student.name,
            state = state,
            // 「今天」每次重组现取：跨零点还开着，日期那一行自己就跟上了
            today = { todayOnCampus() },
            onNavigate = onNavigate,
            showQuickActions = iosSettings.showQuickActions,
            onPinQuick = { iosSettings.pinnedQuickRoutes = it },
        ),
        extraBottomPadding = bottomPadding,
    )
}

@Stable
internal class IosHomeState {
    var nextUp by mutableStateOf<HomeNextUp?>(null)
    var isLoaded by mutableStateOf(false)

    /** 教学周；0 = 算不出来。 */
    var weekNumber by mutableIntStateOf(0)
    var stats by mutableStateOf<Map<String, HomeStat>>(emptyMap())

    /** 用户置顶的常用入口（路由 id）；null = 没编辑过。 */
    var pinnedQuick by mutableStateOf<List<String>?>(null)
}

internal class IosHomeHost(
    override val greetingName: String,
    private val state: IosHomeState,
    private val today: () -> LocalDate,
    private val onNavigate: (IosTarget) -> Unit,
    private val showQuickActions: Boolean = true,
    private val onPinQuick: (List<String>) -> Unit = {},
) : HomeHost {

    override val honoredCards: Set<HomeCard> =
        if (showQuickActions) HomeCard.entries.toSet() else HomeCard.entries.toSet() - HomeCard.QUICK_ACTIONS

    override val quickRoutes: List<AppRoute>
        get() = if (!showQuickActions) emptyList() else {
            HomeQuickRoutes.resolve(state.pinnedQuick ?: HomeQuickRoutes.defaults(openableRouteIds), audience)
                .filter { it.id in openableRouteIds }
        }

    override val quickEditable: Boolean get() = showQuickActions

    override fun onQuickRoutesChange(routes: List<AppRoute>) {
        val ids = routes.map { it.id }
        state.pinnedQuick = ids
        onPinQuick(ids)
    }

    override val audience: AccountType = AccountType.UNDERGRADUATE

    override val dateLabel: String get() = homeDateLabel(today())

    override val weekNumber: Int get() = state.weekNumber

    // iOS 目前只有演示账号
    override val studySeatAccount: String? get() = com.xjtu.toolbox.account.DEMO_ACCOUNT_ID

    override val nextUp: HomeNextUp?
        get() = state.nextUp ?: HomeHero.placeholder(loaded = state.isLoaded, scheduleMissing = false)

    override val glances: List<HomeGlanceItem>
        get() = buildList {
            // 考试那一格：表里有才画（读的是缓存里的考试表，与其他端同一个键）
            state.stats[EXAM_KEY]?.let { exam ->
                add(
                    HomeGlanceItem(
                        icon = HomeHero.EXAM_ICON,
                        label = exam.detail?.substringBefore(" · ")?.ifBlank { null } ?: "下一场考试",
                        value = exam.value,
                        caption = exam.detail?.substringAfter(" · ", "")?.ifBlank { null },
                        tone = HomeTone.ACCENT,
                        route = AppRoute.Schedule,
                    )
                )
            }
        }

    override val stats: Map<String, HomeStat> get() = state.stats

    /** 这一端真能打开的路由：打不开的入口不画。 */
    override val openableRouteIds: Set<String> = IOS_OPENABLE_ROUTE_IDS

    override fun onRoute(route: AppRoute) = onNavigate(IosTarget.App(route))

    override fun onProfile() = onNavigate(IosTarget.Profile)

    override fun onOpenLink(link: String) = openInSafari(link)
}

private data class IosHomeData(
    val nextUp: HomeNextUp?,
    val weekNumber: Int,
    val stats: Map<String, HomeStat>,
)
