package com.xjtu.toolbox.home

import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.card.todayCardFloat
import android.content.Context
import android.util.Log
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.termreport.termReportHomeStat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.nav.AppRoute
import kotlin.time.Clock

/** 学分展示：保留 .5，整数不带 .0；四舍五入到十分位避免浮点累加截断。 */
internal fun formatCredits(value: Double): String {
    val tenths = kotlin.math.round(value * 10.0).toLong()
    return if (tenths % 10L == 0L) (tenths / 10L).toString() else (tenths / 10.0).toString()
}

/** 首页后台刷新：公开源优先，站点串行静默登录；按源缓存，取到一项就更新一项。 */
object HomeStatsRefresher {

    private const val TAG = "HomeStatsRefresh"

    /** 上一个源刚登录过时，下一个源前的间隔。给统一认证留出喘息，避免被判为异常访问。 */
    private const val GAP_MS = 1_500L

    private val publicCards = PublicHomeCards()

    private val runLock = Mutex()

    /**
     * 当前这一轮绑定的账号，各源的 fetch 拿它决定落盘的命名空间和是否更新提醒信号。
     * 一轮里各源串行且整轮受 [runLock] 保护，所以一个字段够用。
     */
    @Volatile
    private var roundAccount: String? = null

    /** 这一轮拉数据期间没有切过账号。 */
    private var roundEpoch = 0L
    private var roundGeneration = 0L
    private var roundRequests: MobileHomeRefresh? = null

    private fun roundIsCurrent() =
        // 切号会先清首页信号，再切会话。清空后上一轮就不能继续发布。
        HomeSignals.refreshes === roundRequests &&
            com.xjtu.toolbox.account.AccountContext.activeAccountId == roundAccount &&
            com.xjtu.toolbox.account.AccountContext.switchEpoch == roundEpoch &&
            com.xjtu.toolbox.dev.DemoOptions.generation == roundGeneration &&
            !com.xjtu.toolbox.dev.DemoOptions.isActive()

    /**
     * 本进程是否还没跑过刷新。冷启动后的第一轮里，**对当前一条内容都没有的源忽略退避**
     * 再试一次。
     *
     * 理由：退避是为了防止反复打挂掉的系统，但代价是"某次取数失败/为空后，用户即使
     * 杀进程重开也要干等几十分钟"——而用户重开 App 恰恰是在期待它重新试。
     * 限定在"当前没有任何内容可显示"的源上，已经有数据的照常按 TTL 走，不会变成每次
     * 冷启动全量重拉。
     */
    @Volatile
    private var firstRunInProcess = true

    private class Source(
        spec: HomeFeedSpec,
        val fetch: suspend (Context, SiteSession?) -> HomeStat?,
    ) : MobileHomeFeed {
        override val route = spec.route
        override val ttlMs = spec.ttlMs
        override val loginType = spec.loginType
        override val ttlNow = spec.dynamicInterval { roundAccount }
    }

    /**
     * 首页各卡片的状态源。`manager` 只在需要「整条会话」的源里用（学业进度要按培养方案取一遍），
     * 所以这张表按轮次构造而不是写成常量表。
     */
    /** 首页有没有一张卡是从 [route] 这一页取数的（回到首页时只让这些卡过期，#951）。 */
    fun hasCardFor(route: AppRoute): Boolean = MobileHomeFeed.hasCardFor(sources(null), route)

    private fun sources(manager: SessionManager?): List<Source> = listOf(
        // 校车：下一班 + 余座。10 分钟一刷够用（班次表本身是按点走的），不登录取公开信息。
        Source(HomeFeedSpec.BUS) { _, _ ->
            withContext(Dispatchers.IO) { publicCards.bus(com.xjtu.toolbox.bus.appBusApi) }
        },
        // 学业进度：已修学分 / 要求学分。按天刷（培养方案不会一天变几次），要登录教务。
        Source(HomeFeedSpec.DEGREE) { _, _ ->
            val m = manager ?: return@Source null
            homeStatOrEmpty {
                val raw = com.xjtu.toolbox.degree.AppDegreeSource(m).fetchHome()
                val earned = raw.grades.filter { it.passed }.distinctBy { it.code.ifEmpty { "NAME:" + it.name } }.sumOf { it.credit }
                val value = raw.required?.let { "${formatCredits(earned)}/${formatCredits(it)}" } ?: formatCredits(earned)
                degreeHomeStat(raw).copy(value = value)
            }
        },
        Source(HomeFeedSpec.YELLOW_PAGE) { ctx, _ ->
            publicCards.yellowPage(com.xjtu.toolbox.yellowpage.appYellowPageApi(ctx, roundAccount))
        },
        Source(HomeFeedSpec.CALENDAR) { _, _ ->
            publicCards.calendar(com.xjtu.toolbox.calendar.SchoolCalendarApi())
        },
        // 学期总结卡：刚结束的学期还没生成时亮「已就绪」，进入新学期也照样提醒
        Source(HomeFeedSpec.TERM_REPORT) { ctx, _ ->
            val env = com.xjtu.toolbox.termreport.AndroidTermReportEnv(ctx)
            termReportHomeStat(
                status = { com.xjtu.toolbox.termreport.termStatus(it) },
                hasYear = { it in com.xjtu.toolbox.termreport.YearReportStore.years(env) },
                hasTerm = { it in com.xjtu.toolbox.termreport.TermReportStore.codes(env) },
            )
        },
        Source(HomeFeedSpec.COMMUNITY) { _, _ ->
            CommunityHome.load(com.xjtu.toolbox.community.SecureGithubSession.get())
        },
        // 评教：一周一次。开没开评教窗口在一周内不会反复变。
        Source(HomeFeedSpec.JUDGE) { _, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) {
                val counts = com.xjtu.toolbox.judge.JudgeStatus.counts(com.xjtu.toolbox.judge.QmsJudgeSource(site))
                com.xjtu.toolbox.judge.JudgeStatus.publishTodo(counts.todo, roundAccount)
                counts.summary
            }
        },

        // 体测：沿用两小时有效期。
        Source(HomeFeedSpec.FITNESS) { _, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) {
                homeStatOrEmpty { loadFitnessHome(com.xjtu.toolbox.fitness.FitnessApi(site)) }
            }
        },

        // 思源学堂：一天一次。要逐门课查活动，比别的源贵，别刷太勤。
        Source(HomeFeedSpec.LMS) { _, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) { lmsLatest(site) }
        },

        // 快速考勤流水：最新一条刷卡记录。用户要求"打开时立即请求"，
        // 所以 TTL 给到 10 分钟——首页每次进来基本都会重取，又不至于同一次浏览里反复打。
        Source(HomeFeedSpec.CHECKINS) { _, site ->
            site ?: return@Source null
            CheckinHome.load(com.xjtu.toolbox.iclassface.AppIclassfaceSource(site))
        },

        // 加餐券：6 小时一次。
        //
        // 两件事有时限、错过就作废：**待领取**（不领就没有）和**即将到期**（不用就浪费）。
        // 这也是为什么它值得主动拉——不像成绩那样"早晚会知道"，这个过期就真没了。
        // 一天多次但不至于太频，6 小时足够在到期前那几天提醒到人。
        Source(HomeFeedSpec.COUPON) { _, site ->
            site ?: return@Source null
            val account = roundAccount ?: return@Source null
            val result = CouponHome.load(com.xjtu.toolbox.coupon.AppCouponSource(site), ::roundIsCurrent)
                ?: return@Source null
            if (!roundIsCurrent()) return@Source null
            result.publishTodos(account)
            if (roundIsCurrent()) HomeSignals.couponAlert = result.alert
            result.stat
        },


        // 考勤：两天一次。本研统一。
        Source(HomeFeedSpec.ATTENDANCE) { _, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) { attendanceWeeklyRate(site) }
        },

        // 成绩：一天一次。成绩出分是低频事件，但"出了没出"用户很在意，一天一查是平衡点。
        //
        // 这里除了给首页写摘要，还负责**算出"新出了哪几门"**供屁岱主动提醒使用：
        // 游标记见过的课程（学期 + 课程号），与后台成绩检查共用，同一门只报一次（#428）。
        // 游标只在成功取到数据时前移，否则一次失败会把基线冲掉。
        Source(HomeFeedSpec.SCORES) { ctx, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) {
                val api = com.xjtu.toolbox.jwapp.JwappApi(site)
                val reading = loadScoreHome(
                    grades = { api.getGrade() },
                    currentTerm = api::getCurrentTerm,
                    cachedTerm = {
                        com.xjtu.toolbox.schedule.ScheduleCache.readCurrentTerm(com.xjtu.toolbox.data.DataCache(ctx, roundAccount))
                    },
                    onGradeFailure = { Log.w(TAG, "score: getGrade 失败 ${it.message}") }, // l10n-ignore — 内部诊断
                )
                com.xjtu.toolbox.auth.checkSessionGuard()
                var summary: HomeStat? = null
                com.xjtu.toolbox.dev.DemoOptions.publishIfCurrent(roundGeneration) {
                    if (!roundIsCurrent()) return@publishIfCurrent
                    summary = reading.publish(roundAccount) { count ->
                        HomeStats.setPendingNewScores(HomeStats.pendingNewScores(roundAccount) + count, roundAccount)
                    }
                }
                summary
            }
        },

        // 校园卡：30 分钟一次。会主动登录，余额缓存才不会因没进过校园卡页而一直为空。
        Source(HomeFeedSpec.CAMPUS_CARD) { ctx, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) {
                val ok = com.xjtu.toolbox.card.refreshCampusCardCache(ctx, site, ::roundIsCurrent)
                if (!ok) return@withContext null
                val prefs = com.xjtu.toolbox.card.CampusCardCache.cardPrefs(ctx, roundAccount)
                val balance = prefs.getFloat("card_balance_cache", -1f)
                if (balance < 0f) return@withContext null
                val spend = prefs.todayCardFloat("card_today_spend_cache")
                Log.d(TAG, "campus_card: balance=$balance todaySpend=$spend")
                HomeStat(
                    "¥%.2f".format(balance),
                    if (spend > 0f) AppStrings.current.homeStatsRefresherSpentTodayF.format(spend) else AppStrings.current.homeCardBalanceShort,
                )
            }
        },

        // 图书馆：平时 10 分钟一次，有待签到 / 待返回时 2 分钟一次。
        //
        // 状态**是有时效的**——"待入馆"要在限定时间内签到，"临时离馆"超时会被释放座位；
        // 学校推的座位消息收纳不收，全靠这里及时。切回前台也会触发一轮（见 MainScreen）。
        Source(HomeFeedSpec.LIBRARY) { ctx, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) {
                // 查失败算这个源失败，不能当成「没有预约」把待办和提醒清掉
                val api = com.xjtu.toolbox.library.LibraryApi(com.xjtu.toolbox.library.AppLibrarySession(site))
                loadLibraryHome(
                    accountSuffix = com.xjtu.toolbox.account.AccountContext.suffixFor(roundAccount),
                    booking = {
                        val fetchedAtMs = System.currentTimeMillis()
                        val booking = api.fetchMyBooking()
                        val value = booking.getOrThrow()
                        // 成功读取后立即同步预约待办，即使接下来的座位布局查询失败。
                        com.xjtu.toolbox.dev.DemoOptions.publishIfCurrent(roundGeneration) {
                            if (roundIsCurrent()) {
                                com.xjtu.toolbox.library.LibraryStatus.publish(ctx, value, roundAccount, fetchedAtMs = fetchedAtMs)
                            }
                        }
                        com.xjtu.toolbox.auth.checkSessionGuard()
                        booking
                    },
                    layout = api::getSeatLayout,
                ).stat
            }
        },

        // 空教室：读 CDN 的当天占用表（不用登录），算出此刻空着哪些教室。十分钟一算，表本身当天只下一次。
        Source(HomeFeedSpec.EMPTY_ROOM) { ctx, _ ->
            val source = com.xjtu.toolbox.emptyroom.AppEmptyRoomSource(
                null, com.xjtu.toolbox.emptyroom.EmptyRoomCache(ctx),
            )
            withContext(Dispatchers.IO) { publicCards.emptyRoom(source) }
        },

        // 教务通知：来源跟用户在设置里勾的一致，小组件和系统通知共用。
        // 不需要登录，4 小时一次；真正抓取和去重交给 NoticeWatchSync。
        Source(HomeFeedSpec.NOTICES) { ctx, _ ->
            publicCards.notices(
                com.xjtu.toolbox.notification.NoticeWatchStore.isEnabled(),
                { com.xjtu.toolbox.notification.NoticeWatchStore.lastTitles() },
            ) {
                com.xjtu.toolbox.notification.NoticeWatchSync.sync(ctx, notify = true, force = false)
            }
        },
    )

    private suspend fun lmsLatest(site: SiteSession): HomeStat? {
        val api = com.xjtu.toolbox.lms.LmsApi(site)
        return com.xjtu.toolbox.lms.loadLmsHome(
            api::getMyCourses, api::getCourseActivities, ::roundIsCurrent,
        ) {
            com.xjtu.toolbox.lms.LmsDueCollector.collect(api, roundAccount.orEmpty(), isCurrent = ::roundIsCurrent)
        }
    }

    /** 手机当前连着能上网的网络。不要求系统验证通过：校园网没过认证页时也算有网，失败照常计。 */
    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * 跑一轮刷新。只处理已过期的源，逐个串行；上一个源发生了登录才留 [GAP_MS]。
     * 同一时刻只允许一轮（[runLock]），防止反复进出首页把请求叠起来。
     */
    suspend fun refreshDue(
        context: Context,
        manager: SessionManager?,
        accountType: AccountType = AccountType.UNDERGRADUATE,
        /** 用户下拉（#950）：各源当作到期（共享最短间隔 内刚取过的除外）；有一轮在跑就等它跑完再来。 */
        force: Boolean = false,
        /** 刚从这一页回到首页（#951）：只有这一个源当作到期。 */
        focus: AppRoute? = null,
    ) {
        // 等锁和切到 IO 的过程中都可能切换账号。始终使用请求发起时的身份。
        val requests = HomeSignals.refreshes
        val owner = com.xjtu.toolbox.account.AccountContext.activeAccountId
        val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
        val generation = com.xjtu.toolbox.dev.DemoOptions.generation
        // 返回事件已经被消费，不能让同时到达的前台自动刷新吞掉它。等待后仍按各源的 TTL 判断。
        if (force || focus != null) {
            runLock.lock()
        } else if (!runLock.tryLock()) {
            Log.d(TAG, "skip: another refresh in flight")
            return
        }
        try {
            roundRequests = requests
            roundAccount = owner
            roundEpoch = epoch
            roundGeneration = generation
            // 从 Compose 返回事件和网络回调进入时，首个挂起点前就会逐个打开缓存文件。
            // 整轮在 IO 上跑，覆盖 TTL 判断、摘要、退避时间戳及各源的本机缓存。
            withContext(Dispatchers.IO) {
                if (roundIsCurrent()) refreshLocked(context, manager, accountType, force, focus)
            }
        } finally {
            roundRequests = null
            runLock.unlock()
        }
    }

    private suspend fun refreshLocked(
        context: Context,
        manager: SessionManager?,
        accountType: AccountType,
        force: Boolean,
        focus: AppRoute?,
    ) {
        // 认证退避只影响需登录的源，公开信息照常刷新。
        val canLogin = manager?.credentials != null && manager.passwordInvalidated.value.not() &&
            com.xjtu.toolbox.auth.CasGate.blockedReason(manager.credentials) == null
        fun accountChanged() = !roundIsCurrent()
        val sources = sources(manager)
        val stamps = HomeStats.stamps(context, sources.map { it.route }, roundAccount)
        val now = System.currentTimeMillis()
        // 上一个源是否可能刚和统一认证打过交道（登录成功算；取站点出异常时保守地也算），是的话下一个源前留间隔
        var justLoggedIn = false
        val coldStart = firstRunInProcess
        // 只有冷启动才会根据内容决定是否忽略退避。日常返回不用在 TTL 判断前再汇总一次首页。
        val existing = if (coldStart) {
            HomeStats.collect(context, null, includeFailureNotices = false).keys
        } else emptySet()
        if (accountChanged()) return
        firstRunInProcess = false
        Log.d(TAG, "start; coldStart=$coldStart 已有内容=$existing stamps=${stamps.mapValues { (now - it.value) / 60000 }} (分钟前)") // l10n-ignore
        for (s in MobileHomeFeed.ordered(sources)) {
                if (s.loginType != null && !canLogin) continue
                if (!s.appliesTo(accountType)) continue
                val last = stamps[s.route.id] ?: 0L
                val hasContent = s.route.id in existing
                // 用户触发的提前刷新（下拉、从那一页回来）：有效期缩到共享下限。
                // 但绝不为它新登录——要登录的源只在会话近期确认有效（取数不会登录）时提前取，
                // 否则照原有效期走，失败退避也原样保留：会话坏了时下拉 / 进出页面不会变成连环登录（统一认证会限流）
                val ttl = s.interval(force, focus) { type ->
                    manager?.getSiteOrNull(type.siteKey())?.recentlyValidated == true
                }
                if (!HomeRefreshPolicy.due(now, last, ttl, coldStart && !hasContent)) {
                    Log.d(TAG, "${s.route.id}: 未到期，跳过（距上次 ${(now - last) / 60000} 分钟，TTL ${ttl / 60000} 分钟）") // l10n-ignore — 内部诊断
                    continue
                }
                if (coldStart && !hasContent && now - last < ttl) {
                    Log.d(TAG, "${s.route.id}: 冷启动且暂无内容，忽略退避重试") // l10n-ignore — 内部诊断
                }
                if (justLoggedIn) delay(GAP_MS)
                if (accountChanged()) {
                    Log.d(TAG, "abort round: account switched")
                    return
                }
                val siteKey = s.loginType?.siteKey()
                val epochBefore = siteKey?.let { manager?.getSiteOrNull(it)?.loginEpoch }
                justLoggedIn = siteKey != null
                try {
                    // silent = true：后台绝不弹 MFA、不发短信，撞上就抛 MfaRequiredException。
                    val site = siteKey?.let { key ->
                        com.xjtu.toolbox.auth.withSessionGuard(::roundIsCurrent) { manager?.ensureSite(key, silent = true) }
                    }
                    justLoggedIn = site != null && site.loginEpoch != epochBefore
                    val stat = com.xjtu.toolbox.auth.withSessionGuard(::roundIsCurrent) { s.fetch(context, site) }
                    if (accountChanged()) {
                        Log.d(TAG, "abort round: account switched during ${s.route.id}")
                        return
                    }
                    val saved = HomeStats.publish(context, s.route, stat, roundAccount)
                    if (s.route.id == AppRoute.Lms().id) check(saved) { "思源首页摘要保存失败" } // l10n-ignore — 内部诊断
                    when {
                        stat == null -> HomeStats.markEmpty(context, s.route, s.ttlMs, roundAccount)
                        stat.needsRetry -> HomeStats.markFailed(context, s.route, s.ttlMs, roundAccount)
                        else -> HomeStats.markFetched(context, s.route, roundAccount)
                    }
                    publishStatsChanged()
                    Log.d(TAG, "${s.route.id} -> ${stat?.value ?: "无数据（1 小时后重试）"}") // l10n-ignore — 内部诊断
                } catch (_: com.xjtu.toolbox.auth.StaleSessionOperation) {
                    return
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // 发起这轮的页面没了，不是源的问题，别写失败戳
                    throw e
                } catch (e: Exception) {
                    when (homeRefreshFailure(e)) {
                        HomeRefreshFailure.STOP -> {
                            Log.d(TAG, "abort round: ${e::class.simpleName}")
                            return
                        }
                        HomeRefreshFailure.SKIP -> {
                            Log.d(TAG, "${s.route.id} skip: ${e::class.simpleName}")
                            continue
                        }
                        HomeRefreshFailure.RETRY -> Unit
                    }
                    val online = isOnline(context)
                    if (s.route.id == AppRoute.Lms().id && !accountChanged()) {
                        HomeStats.markLmsUnavailable(context, roundAccount, online)
                        publishStatsChanged()
                    }
                    // 手机这会儿没网（切网、进电梯）不是源的问题：不写失败戳、整轮停下，网络回来时再跑
                    if (!online) {
                        Log.d(TAG, "abort round: offline (${s.route.id}: ${e.message})")
                        return
                    }
                    // 半小时后重试，不按正常 TTL 锁死——故障多是暂时的（网关抖动、系统维护），
                    // 按 2 天/7 天锁住会让"修好了却还是不显示"。
                    if (!accountChanged()) HomeStats.markFailed(context, s.route, s.ttlMs, roundAccount)
                    Log.w(TAG, "${s.route.id} refresh failed (retry in 30min): ${e.message}")
                }
            }
            // 学校消息、事务中心待办、预约：都挂在一网通办上，30 分钟一次
            val inboxSource = com.xjtu.toolbox.inbox.AppInboxSource(manager, silent = true, publishIfCurrent = { publish ->
            com.xjtu.toolbox.dev.DemoOptions.publishIfCurrent(roundGeneration) {
                if (roundIsCurrent()) publish()
            }
        })
        if (!accountChanged() && canLogin && inboxSource.isDue(roundAccount, System.currentTimeMillis())) {
            try {
                com.xjtu.toolbox.auth.withSessionGuard(::roundIsCurrent) { inboxSource.refresh(roundAccount) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "inbox: ${e.message}")
            }
        }
        // 学籍档案：缓存新鲜时不发请求
        if (!accountChanged() && canLogin) {
            val accounts = withContext(Dispatchers.Main.immediate) {
                com.xjtu.toolbox.auth.ProcessLoginState.get(context).accountManager
            }
            if (accountChanged()) return
            val activation = accounts.captureActivation()
            if (manager === accounts.sessionManager && activation != null && activation.accountId == roundAccount) {
                com.xjtu.toolbox.hello.HelloProfileStore.ensure(context, accounts, silent = true, expected = activation)
            }
        }
    }

    // Compose 信号是读改写，和页面及网络回调的更新在主线程串行。
    private suspend fun publishStatsChanged() = withContext(Dispatchers.Main.immediate) {
        if (roundIsCurrent()) HomeSignals.bumpStatsVersion()
    }


    /**
     * 本周出勤率。直接用考勤系统自己的「本周考勤统计」接口，不自己按日期聚合——
     * 学校对"本周"的定义（教学周、跨周考试等）以它为准。
     */
    private suspend fun attendanceWeeklyRate(site: SiteSession): HomeStat? {
        val stats = com.xjtu.toolbox.attendance.AttendanceApi(site).getKqtjCurrentWeek()
        Log.d(TAG, "attendance: 本周统计 ${stats.size} 门课") // l10n-ignore — 内部诊断
        val summary = attendanceHomeStat(stats)
        com.xjtu.toolbox.dev.DemoOptions.publishIfCurrent(roundGeneration) {
            if (!roundIsCurrent()) return@publishIfCurrent
            publishAttendanceChange(stats, roundAccount)?.let { HomeSignals.attendanceAlert = it }
        }
        return summary
    }
}
