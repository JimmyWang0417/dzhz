package com.xjtu.toolbox.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.ProcessLoginState
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.bus.appBusApi
import com.xjtu.toolbox.calendar.SchoolCalendarApi
import com.xjtu.toolbox.card.CampusCardCache
import com.xjtu.toolbox.card.cardBalance
import com.xjtu.toolbox.card.refreshCampusCardCache
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.degree.DegreeSource
import com.xjtu.toolbox.degree.appDegreeSource
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.emptyroom.EmptyRoomCache
import com.xjtu.toolbox.emptyroom.publicRoomSource
import com.xjtu.toolbox.fitness.FitnessApi
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.hello.HelloProfileStore
import com.xjtu.toolbox.inbox.AppInboxSource
import com.xjtu.toolbox.library.AppLibrarySession
import com.xjtu.toolbox.library.LibraryApi
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.LibrarySeatStore
import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.library.LibraryStatus
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.lms.LmsDueCollector
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NoticeCard
import com.xjtu.toolbox.notification.NoticeWatchStore
import com.xjtu.toolbox.notification.NoticeWatchSync
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.schedule.HolidayApi
import com.xjtu.toolbox.schedule.LocalAgenda
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.termreport.AndroidTermReportEnv
import com.xjtu.toolbox.widget.NoticeWidgetStore
import com.xjtu.toolbox.yellowpage.appYellowPageApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** 首页各格状态在安卓上的入口：规则都在公共的 [HomeStatStore]、[HomeStatsRefresher] 和 [collectHomeStats]，这里只接本端的存储和会话。 */
internal object HomeStats {
    private val snapshots = DataCache.Snapshot(HomeStatStore.SNAPSHOT, HomeStatStore.TTL_MS, HomeStatStore::decodeSnapshot)

    /** 异步取数的调用方要传发起时的账号，见 [DataCache]。 */
    fun store(context: Context, account: String? = AccountContext.activeAccountId) = HomeStatStore(DataCache(context, account))

    /** 上次的整页内容，冷启动首帧直接显示。启动时先在后台读一遍，首页第一次组合就不卡在读盘上。 */
    fun snapshot(context: Context): Map<String, HomeStat> =
        runCatching { snapshots.read(context, AccountContext.activeAccountId) }.getOrNull().orEmpty()

    fun saveSnapshot(context: Context, stats: Map<String, HomeStat>, account: String?) {
        store(context, account).saveSnapshot(stats)
        snapshots.publish(account, stats)
    }

    suspend fun collect(context: Context): Map<String, HomeStat> {
        val account = AccountContext.activeAccountId
        return collectHomeStats(AndroidHomeLocal(context, account), store(context, account))
    }

    suspend fun refreshDue(
        context: Context,
        manager: SessionManager?,
        accountType: AccountType = AccountType.UNDERGRADUATE,
        force: Boolean = false,
        focus: AppRoute? = null,
    ) = HomeStatsRefresher.refreshDue(AndroidHomeStatsHost(context, manager, accountType), force, focus)

    /** 手机当前连着能上网的网络。不要求系统验证通过：校园网没过认证页时也算有网，失败照常计。 */
    fun isOnline(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
}

private class AndroidHomeLocal(private val context: Context, override val accountId: String?) : HomeLocalData {
    private val suffix = AccountContext.suffixFor(accountId)
    override val cache: ScheduleCacheStore = DataCache(context, accountId)

    /** 前台刷新只写独立的余额，流水快照可能还停在上次打开校园卡时。 */
    override fun card(): HomeCardMoney? {
        val snapshot = CampusCardCache.load(context, accountId)
        val balance = CampusCardCache.cardPrefs(context, accountId).getFloat("card_balance_cache", Float.NaN)
        return cardBalance(balance, snapshot)?.let { HomeCardMoney(it, snapshot?.transactions.orEmpty()) }
    }

    override fun seat(): LibrarySeatFact? = LibrarySeatStore.load(context, suffix)

    override fun seatTimer(): LibraryBookingTimer? = LibrarySeatStore.loadTimer(context, suffix)

    override fun notices(): List<NoticeCard.Entry> = NoticeWidgetStore.read(context).entries

    override suspend fun shelf(): HomeShelf? {
        val rows = AppDatabase.getInstance(context).jiaocai1ShelfDao().homePreview()
        val count = rows.firstOrNull()?.bookCount ?: return null
        return HomeShelf(count, rows.map { HomeShelf.Book(it.title, it.lastReadIndex, it.totalPages) })
    }

    override suspend fun agenda(): TermAgenda? = LocalAgenda.load(context)

    override fun holidays(): Map<LocalDate, String> = HolidayApi.peekCached(cache)
}

/** 一轮刷新用的安卓环境，绑定要求刷新那一刻的账号和演示状态；排队、取数途中账号换了就作废。 */
private class AndroidHomeStatsHost(
    private val context: Context,
    private val manager: SessionManager?,
    accountType: AccountType,
) : HomeStatsHost {
    private val owner = AccountContext.activeAccountId
    private val epoch = AccountContext.switchEpoch
    private val generation = DemoOptions.generation
    private val requests = HomeSignals.refreshes

    override val accountId: String? get() = owner
    override val local: HomeLocalData by lazy { AndroidHomeLocal(context, owner) }
    override val store: HomeStatStore by lazy { HomeStats.store(context, owner) }

    // 切号会先清首页信号、再切会话，清过之后上一轮就不能再写
    override fun isCurrent(): Boolean =
        HomeSignals.refreshes === requests && AccountContext.activeAccountId == owner && AccountContext.switchEpoch == epoch &&
            DemoOptions.generation == generation && !DemoOptions.isActive()

    private fun publish(block: () -> Unit) = DemoOptions.publishIfCurrent(generation) { if (isCurrent()) block() }

    override fun isOnline(): Boolean = HomeStats.isOnline(context)

    /** 信号是读改写，和页面、网络回调的更新都排在主线程。 */
    override suspend fun onChanged() = withContext(Dispatchers.Main.immediate) {
        if (isCurrent()) HomeSignals.bumpStatsVersion()
    }

    override val sites: HomeSites? = manager?.let { manager ->
        object : HomeSites {
            override val canLogin: Boolean
                get() = manager.credentials != null && !manager.passwordInvalidated.value && CasGate.blockedReason(manager.credentials) == null

            override fun recentlyValidated(type: LoginType) = manager.getSiteOrNull(type.siteKey())?.recentlyValidated == true

            override fun loginEpoch(type: LoginType): Long? = manager.getSiteOrNull(type.siteKey())?.loginEpoch

            override suspend fun open(type: LoginType): SiteChannel = manager.ensureSite(type.siteKey(), silent = true)
        }
    }

    override val sources: List<HomeStatSource> by lazy {
        publicHomeSources(
            bus = appBusApi,
            yellowPages = appYellowPageApi(context, owner),
            calendar = SchoolCalendarApi(),
            rooms = publicRoomSource(EmptyRoomCache(context)),
            reports = AndroidTermReportEnv(context),
        ) + HomeStatSource(AppRoute.Notification, HomeRefreshPolicy.NOTICES_MS) { latestNotice() } +
            if (manager == null || owner == null) emptyList()
            else schoolHomeSources(this, AndroidSchoolPorts(manager, owner), undergraduate)
    }

    private val undergraduate = accountType == AccountType.UNDERGRADUATE

    /** 抓取、去重、系统通知和小组件都在 [NoticeWatchSync]，卡片读小组件那份缓存。 */
    private suspend fun latestNotice(): HomeStat? {
        if (!NoticeWatchStore.isEnabled()) return NoticeWatchStore.lastTitles(context).firstOrNull()?.let { HomeStat(it) }
        val result = NoticeWatchSync.sync(context, notify = true)
        return (result.newestTitle ?: result.titles.firstOrNull())?.let { HomeStat(it) }
    }

    /** 学校消息、事务中心待办、预约都挂在一网通办上，半小时一次；再补学籍档案。 */
    override suspend fun afterRound() {
        if (sites?.canLogin != true) return
        val inbox = AppInboxSource(manager, silent = true, publishIfCurrent = ::publish, online = ::isOnline)
        if (inbox.isDue(owner, System.currentTimeMillis())) try {
            withSessionGuard(::isCurrent) { inbox.refresh(owner) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d("HomeStats", "inbox: ${e.message}")
        }
        if (!isCurrent()) return
        val accounts = withContext(Dispatchers.Main.immediate) { ProcessLoginState.get(context).accountManager }
        if (!isCurrent()) return
        val activation = accounts.captureActivation() ?: return
        // 缓存新鲜、或刚失败过时不发请求
        if (manager === accounts.sessionManager && activation.accountId == owner) {
            HelloProfileStore.ensure(context, accounts, silent = true, expected = activation, restAfterFailure = true)
        }
    }

    private inner class AndroidSchoolPorts(private val manager: SessionManager, override val accountId: String) : SchoolHomePorts {
        override fun publishIfCurrent(block: () -> Unit) = publish(block)

        override suspend fun refreshCard(site: SiteChannel): Boolean = refreshCampusCardCache(context, site as SiteSession, this@AndroidHomeStatsHost::isCurrent)

        override fun fitness(site: SiteChannel): FitnessSource = FitnessApi(site as SiteSession)

        override fun library(site: SiteChannel): LibraryService = LibraryApi(AppLibrarySession(site as SiteSession)).service

        override suspend fun publishBooking(booking: MyBookingInfo?, askedAt: Long) =
            publish { LibraryStatus.publish(context, booking, accountId, fetchedAtMs = askedAt) }

        override fun degree(): DegreeSource = appDegreeSource(context, manager)

        override suspend fun collectHomework(site: SiteChannel) {
            LmsDueCollector.collect({ LmsApi(site).getTodos() }, accountId, isCurrent = this@AndroidHomeStatsHost::isCurrent)
        }

        override suspend fun homeworkChanged(open: suspend () -> SiteChannel): Boolean =
            LmsDueCollector.requeryPending(accountId, todos = { LmsApi(open()).getTodos() }, isCurrent = this@AndroidHomeStatsHost::isCurrent)

        override fun onCouponAlert(text: String?) {
            HomeSignals.couponAlert = text
        }

        override fun onAttendanceAlert(text: String) {
            HomeSignals.attendanceAlert = text
        }
    }
}
