package com.xjtu.toolbox.ios

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.degreeProgress
import com.xjtu.toolbox.campus.fitnessScores
import com.xjtu.toolbox.campus.iosBus
import com.xjtu.toolbox.campus.iosPublicRooms
import com.xjtu.toolbox.campus.iosSchoolCalendar
import com.xjtu.toolbox.campus.iosYellowPages
import com.xjtu.toolbox.campus.silentLibrary
import com.xjtu.toolbox.degree.DegreeSource
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.home.HomeCardMoney
import com.xjtu.toolbox.home.HomeLocalData
import com.xjtu.toolbox.home.HomeSites
import com.xjtu.toolbox.home.HomeStatSource
import com.xjtu.toolbox.home.HomeStatStore
import com.xjtu.toolbox.home.HomeStatsHost
import com.xjtu.toolbox.home.SchoolHomePorts
import com.xjtu.toolbox.home.publicHomeSources
import com.xjtu.toolbox.home.schoolHomeSources
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NoticeCard
import com.xjtu.toolbox.notification.NoticeWatchState
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.TermAgenda
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** 首页要显示的、存在本机的内容。 */
internal class IosHomeLocal(private val workspace: IosWorkspace) : HomeLocalData {
    private val library = IosLibraryStatus(workspace.accountId)

    override val accountId: String get() = workspace.accountId
    override val cache: ScheduleCacheStore get() = workspace.cache

    override fun card(): HomeCardMoney? = IosCardCache(workspace).current()?.let { HomeCardMoney(it.cardInfo.balance, it.transactions) }

    override fun seat(): LibrarySeatFact? = library.fact

    override fun seatTimer(): LibraryBookingTimer? = library.timer

    /** 后台检查通知时存下的。没开通知、后台很久没跑过就没有，不把老通知说成最新的。 */
    override fun notices(): List<NoticeCard.Entry> =
        NoticeWatchState().card().takeIf { iosNowMs() - it.updatedAt in 0..HomeStatStore.TTL_MS }?.entries.orEmpty()

    override suspend fun agenda(): TermAgenda? = TermAgenda.load(cache, iosCustomCourses, accountId, holidays())

    override fun holidays(): Map<LocalDate, String> = workspace.schedule.holidays.peekCached(cache)
}

private const val TRANSACTIONS_MS = 30 * 60_000L

/** 一轮首页刷新用的 iOS 环境。站点都静默打开，撞上短信验证只在卡片上说明。 */
internal class IosHomeStatsHost(
    private val workspace: IosWorkspace,
    private val session: IosCampusSession,
    private val changed: () -> Unit,
) : HomeStatsHost, SchoolHomePorts {
    override val accountId: String get() = session.accountId
    private val cache: ScheduleCacheStore get() = workspace.cache
    override val local: HomeLocalData = IosHomeLocal(workspace)
    override val store = HomeStatStore(workspace.cache)

    /** 研究生评教这一端还没有，不为它取数、留待办。 */
    override val sources: List<HomeStatSource> by lazy {
        val undergraduate = session.accountType == AccountType.UNDERGRADUATE
        publicHomeSources(iosBus, iosYellowPages(cache), iosSchoolCalendar(), iosPublicRooms, IosTermReportEnv(workspace)) +
            schoolHomeSources(this, this, undergraduate).filter { undergraduate || it.route != AppRoute.Judge }
    }

    override val sites = object : HomeSites {
        override val canLogin: Boolean get() = session.canRefreshSilently()

        override fun recentlyValidated(type: LoginType): Boolean = session.recentlyValidated(type)

        override fun loginEpoch(type: LoginType): Long = session.loginEpoch(type)

        override suspend fun open(type: LoginType): SiteChannel = session.silentSite(type)
    }

    override fun isCurrent(): Boolean = session.isCurrent() && !IosSystem.inDemo()

    override fun publishIfCurrent(block: () -> Unit) = session.publishIfCurrent { if (isCurrent()) block() }

    override fun isOnline(): Boolean = IosNetwork.isOnline()

    override suspend fun onChanged() = withContext(Dispatchers.Main) { changed() }

    override suspend fun refreshCard(site: SiteChannel): Boolean {
        val cache = IosCardCache(workspace)
        // 余额查得勤，近 30 天的流水有好几页，半小时拉一次
        val full = iosNowMs() - (cache.current()?.savedAt ?: 0L) !in 0 until TRANSACTIONS_MS
        refreshIosCard(cache, session, withTransactions = full)
        return true
    }

    override fun fitness(site: SiteChannel): FitnessSource = session.fitnessScores(interactive = false)

    override fun library(site: SiteChannel): LibraryService = session.silentLibrary()

    override suspend fun publishBooking(booking: MyBookingInfo?, askedAt: Long) =
        withContext(Dispatchers.Main) { if (isCurrent()) publishIosLibrary(workspace, booking, askedAt) }

    override fun degree(): DegreeSource = session.degreeProgress(cache, interactive = false)

    override suspend fun collectHomework(site: SiteChannel) = refreshIosHomework(session)

    override suspend fun homeworkChanged(open: suspend () -> SiteChannel): Boolean {
        val before = pendingHomework()
        if (before.isEmpty()) return false
        val asked = iosDueRefresh.ifStale(accountId) {
            open()
            refreshIosHomework(session)
        }
        return asked && !before.containsAll(pendingHomework())
    }

    /** 还没交、没过截止的。标题或截止改了就算另一份。 */
    private fun pendingHomework(): Set<List<Any>> {
        val now = Clock.System.now()
        return LmsDeadlineCache.load(accountId).filter { !it.submitted && !LmsDeadlineCache.isPast(it, now) }
            .mapTo(HashSet()) { listOf(it.courseId, it.activityId, it.exam, it.title, it.deadline) }
    }
}
