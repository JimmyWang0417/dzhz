package com.xjtu.toolbox.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.LibraryLastSeat
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.util.formatFixed
import kotlinx.datetime.LocalDate

/** 两端共用首页点击规则。日程格子优先切到底栏，普通深链仍按路由声明检查登录。 */
abstract class MobileHomeEntry(
    today: () -> LocalDate,
    private val demo: Boolean,
    private val navigate: (AppRoute) -> Unit,
    private val courses: () -> Unit,
    private val profile: () -> Unit,
    private val settings: () -> Unit,
    private val dial: (String) -> Unit,
) : MobileHomeHost(today) {
    final override val hasHomeSettings get() = true
    final override fun onOpenHomeSettings() = settings()
    final override fun onProfile() = profile()

    final override fun onRoute(route: AppRoute) {
        if (route == AppRoute.Schedule) courses() else navigate(route)
    }

    final override fun onOpenLink(link: String) {
        when {
            demo && !link.startsWith("app:") -> showBriefMessage(DEMO_UNAVAILABLE)
            link.startsWith("app:") -> appRouteOf(link.removePrefix("app:"))?.let(::onRoute)
            link.startsWith(LibraryLastSeat.LINK_PREFIX) -> {
                LibraryLastSeat.parseLink(link)?.let(LibraryFocus::request)
                onRoute(AppRoute.Library)
            }
            link.startsWith("agent:") -> {
                AgentPendingPrompt.set(link.removePrefix("agent:"), draftOnly = true)
                onRoute(AppRoute.Agent)
            }
            link.startsWith("tel:") -> dial(link.removePrefix("tel:"))
            else -> navigate(AppRoute.Browser(link))
        }
    }
}

/** 两端首页共用的宿主。调用方提交已有数据并接入导航和公告动作。 */
@Composable
fun rememberMobileHome(
    today: LocalDate,
    audience: AccountType,
    nickname: String?,
    fullName: String?,
    fallbackName: String?,
    inboxAccountId: String?,
    loggedIn: Boolean,
    schedule: MobileHomeSchedule,
    stats: Map<String, HomeStat>,
    card: MobileHomeCardCache,
    bulletins: List<Bulletin>,
    navigate: (AppRoute) -> Unit,
    courses: () -> Unit,
    profile: () -> Unit,
    settings: () -> Unit,
    dial: (String) -> Unit,
    onBulletinDismiss: (Bulletin) -> Unit,
    onBulletinTap: (Bulletin) -> Unit,
    showGlances: Boolean = loggedIn,
    quickActionsEnabled: Boolean? = null,
    quickSuggestions: List<String>? = null,
    demo: Boolean = false,
    demoName: String? = null,
    refresh: MobileHomeRefresh? = null,
    paymentCode: suspend () -> String? = { null },
    mealHint: String? = null,
    classDndEnabled: () -> Boolean = { false },
    formatBalance: (Float) -> String = { formatFixed(it, 2) },
): HomeHost {
    val todayNow = rememberUpdatedState(today)
    val audienceNow = rememberUpdatedState(audience)
    val greetingNow = rememberUpdatedState(demoName ?: HomeHero.mobileGreetingName(nickname, fullName, fallbackName))
    val weekNow = rememberUpdatedState(schedule.weekNumber)
    val nextNow = rememberUpdatedState(
        schedule.next ?: HomeHero.mobilePlaceholder(loggedIn, schedule.loaded, schedule.missing),
    )
    val mealNow = rememberUpdatedState(mealHint)
    val gapNow = rememberUpdatedState(schedule.freeGap)
    val dndNow = rememberUpdatedState(classDndEnabled)
    val inboxNow = rememberUpdatedState(if (demo) null else rememberMobileInboxSummary(inboxAccountId))
    val statsNow = rememberUpdatedState(stats)
    val glancesNow = rememberUpdatedState(remember(showGlances, card, stats, formatBalance) {
        MobileHomeSummary.glances(showGlances, card.balance, card.dailyRate, stats, formatBalance)
    })
    val bulletinsNow = rememberUpdatedState(bulletins)
    val quickActionsNow = rememberUpdatedState(quickActionsEnabled)
    val quickSuggestionsNow = rememberUpdatedState(quickSuggestions)
    val navigateNow = rememberUpdatedState(navigate)
    val coursesNow = rememberUpdatedState(courses)
    val profileNow = rememberUpdatedState(profile)
    val settingsNow = rememberUpdatedState(settings)
    val dialNow = rememberUpdatedState(dial)
    val paymentNow = rememberUpdatedState(paymentCode)
    val dismissNow = rememberUpdatedState(onBulletinDismiss)
    val tapNow = rememberUpdatedState(onBulletinTap)

    return remember(demo, refresh) {
        object : MobileHomeEntry(
            today = { todayNow.value },
            demo = demo,
            navigate = { navigateNow.value(it) },
            courses = { coursesNow.value() },
            profile = { profileNow.value() },
            settings = { settingsNow.value() },
            dial = { dialNow.value(it) },
        ) {
            override suspend fun paymentCode(): String? = if (demo) null else paymentNow.value()
            override val canPullRefresh get() = !demo && refresh != null
            override val pullRefreshing get() = refresh?.refreshing == true
            override fun onPullRefresh() { if (canPullRefresh) refresh?.request(force = true) }
            override val audience get() = audienceNow.value
            override val greetingName get() = greetingNow.value
            override val weekNumber get() = weekNow.value
            override val nextUp get() = if (demo) nextNow.value else
                withHomeHints(nextNow.value, mealNow.value, gapNow.value, dndNow.value())
            override val inbox get() = inboxNow.value
            override val stats get() = statsNow.value
            override val glances get() = glancesNow.value
            override val bulletins get() = bulletinsNow.value
            override val quickEditable get() = quickActionsNow.value ?: super.quickEditable
            override val suggestedQuickRoutes: List<String>
                get() = if (demo) HomeQuickRoutes.FALLBACK_KEYS
                else quickSuggestionsNow.value ?: super.suggestedQuickRoutes

            override fun onBulletinTap(bulletin: Bulletin) = tapNow.value(bulletin)

            override fun onBulletinDetail(bulletin: Bulletin, source: SeamlessCardSource?) =
                onRoute(AppRoute.NoticeDetail.of(bulletin))

            override fun onBulletinDismiss(bulletin: Bulletin) = dismissNow.value(bulletin)
        }
    }
}

/**
 * 「下一项」的副行：饭点时换成食堂推荐（[meal]）；上课自动勿扰开着时末尾带一句状态。
 * 只改有路由的项（即日程、饭点相关），登录、加载等占位不动。
 */
internal fun withHomeHints(up: HomeNextUp?, meal: String?, gap: String?, dnd: Boolean): HomeNextUp? {
    if (up?.route == null || (meal == null && gap == null && !dnd)) return up
    val detail = listOfNotNull(meal ?: gap ?: up.detail, "上课勿扰已开".takeIf { dnd }).joinToString(" · ")
    return up.copy(detail = detail)
}

fun mobileMealHint(snapshot: CampusCardSnapshot?, now: kotlinx.datetime.LocalDateTime): String? =
    snapshot?.let {
        runCatching { com.xjtu.toolbox.card.mealHomeHint(it.transactions, now.date, now.hour) }.getOrNull()
    }
