package com.xjtu.toolbox.home

import com.xjtu.toolbox.card.todayCardFloat
import android.content.Context
import android.util.Log
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.coupon.countByExpiry
import com.xjtu.toolbox.coupon.earliestExpiry
import com.xjtu.toolbox.fitness.hasResults
import com.xjtu.toolbox.fitness.orderedFitnessYears
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.lms.loadLmsHome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.datetime.toLocalDateTime
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.library.hintText
import kotlin.time.Clock
import com.xjtu.toolbox.app.l10n.AppStrings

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

    private const val DAY = 24L * 60 * 60 * 1000L

    /** 卡片明细最多给几条：4×4 的大卡放得下这么多，小卡按高度能放几条就画几条。 */
    private const val TILE_LINES = 8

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
    internal var firstRunInProcess = true

    /**
     * 一个可刷新的首页状态源。
     *
     * @param ttlMs 多久刷一次。
     * @param loginType 需要哪个站点的会话；null 表示无需登录。
     * @param ttlNow 随状态变的 TTL，默认就是 [ttlMs]。
     */
    private class Source(
        val route: AppRoute,
        val ttlMs: Long,
        val loginType: LoginType?,
        val ttlNow: () -> Long = { ttlMs },
        val fetch: suspend (Context, SiteSession?) -> HomeStat?,
    )

    /**
     * 一轮里的先后：整轮串行，排前面的先出结果。
     * 首页最常看的（成绩、课程、图书馆座位、校园卡）在前；不常看或经常连不上的
     * （刷卡记录）靠后；加餐券最后。不在表里的排最末。
     */
    private val runOrder: List<AppRoute> = listOf(
        AppRoute.CampusCard, AppRoute.Attendance, AppRoute.Fitness, AppRoute.JwappScore, AppRoute.Library, AppRoute.Lms(),
        AppRoute.Judge, AppRoute.Notification,
        AppRoute.Iclassface, AppRoute.Coupon, AppRoute.EmptyRoom,
    )

    /**
     * 此刻（当前或下一节）空着的教室，用户在空教室页常看的楼排前面。只认 CDN 的当天表，
     * 和空教室页共用同一份磁盘缓存：页里已经查过今天的表就直接用，不再下一遍；
     * 晚上 22 点后没有节次可看就不出。
     */
    private suspend fun emptyRoomOverview(context: Context): HomeStat? {
        val now = com.xjtu.toolbox.util.nowOnCampus()
        val minute = now.hour * 60 + now.minute
        val section = com.xjtu.toolbox.schedule.XjtuTime.getAllTimes()
            .firstOrNull { (_, t) -> t.end.hour * 60 + t.end.minute > minute }?.first ?: return null
        val prefs = com.xjtu.toolbox.platform.keyValueStore("empty_room")
        val campus = prefs.getString("empty_room_last_campus")?.takeIf { it in com.xjtu.toolbox.emptyroom.CAMPUS_BUILDINGS }
            ?: "兴庆校区" // l10n-ignore
        val buildings = com.xjtu.toolbox.emptyroom.CAMPUS_BUILDINGS[campus].orEmpty()
        val rooms = runCatching {
            val source = com.xjtu.toolbox.emptyroom.publicRoomSource(com.xjtu.toolbox.emptyroom.EmptyRoomCache(context))
            source.rooms(campus, buildings.toSet(), source.availableDates().first(), direct = false, force = false) { _, _ -> }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull() ?: return null
        val free = rooms.filter { it.status.getOrNull(section - 1) == 0 }
        if (free.isEmpty()) return null
        val favorites = prefs.getString("empty_room_last_buildings_$campus").orEmpty().split('|')
        fun freeUntil(room: com.xjtu.toolbox.emptyroom.RoomInfo): Int =
            (section..room.status.size).takeWhile { room.status[it - 1] == 0 }.lastOrNull() ?: section
        val picks = free.sortedWith(compareByDescending<com.xjtu.toolbox.emptyroom.RoomInfo> { r -> favorites.any { r.name.startsWith(it) && it.isNotBlank() } }
            .thenByDescending { freeUntil(it) }.thenBy { it.name }).take(TILE_LINES)
        // 大字是空着的间数，明细列具体教室：卡片多大都有一个一眼能读的数
        return HomeStat(
            AppStrings.current.homeEmptyRoomCount(free.size),
            AppStrings.current.homeEmptyRoomSection(campus.removeSuffix("校区"), section), // l10n-ignore
            picks.map { r -> HomeLine(r.name, "app:${AppRoute.EmptyRoom.id}", AppStrings.current.homeEmptyRoomUntil(freeUntil(r))) },
        )
    }

    /**
     * 首页各卡片的状态源。`manager` 只在需要「整条会话」的源里用（学业进度要按培养方案取一遍），
     * 所以这张表按轮次构造而不是写成常量表。
     */
    /** 首页有没有一张卡是从 [route] 这一页取数的（回到首页时只让这些卡过期，#951）。 */
    fun hasCardFor(route: AppRoute): Boolean = sources(null).any { it.route.id == route.id }

    /** 要登录学校才取得到的那些卡。 */
    internal val loginRoutes: List<AppRoute> by lazy { sources(null).filter { it.loginType != null }.map { it.route } }

    /** 不用登录就能取的那些卡。 */
    internal val publicRoutes: List<AppRoute> by lazy { sources(null).filter { it.loginType == null }.map { it.route } }

    private fun sources(manager: SessionManager?): List<Source> = listOf(
        // 校车：下一班 + 余座。10 分钟一刷够用（班次表本身是按点走的），不登录取公开信息。
        Source(AppRoute.CampusBus, 10 * 60 * 1000L, null) { _, _ ->
            withContext(Dispatchers.IO) {
                val runs = runCatching {
                    com.xjtu.toolbox.bus.appBusApi.runs(com.xjtu.toolbox.util.todayOnCampus())
                }.getOrNull() ?: return@withContext null
                if (runs.isEmpty()) return@withContext null
                // 「现在几点」用校区时区（和校车页同一套），不跟设备时区走
                val nowMinutes = with(Clock.System.now()
                    .toLocalDateTime(com.xjtu.toolbox.util.CampusTimeZone).time) { hour * 60 + minute }
                fun minutes(run: com.xjtu.toolbox.bus.BusRun): Int {
                    val h = run.time.substringBefore(':').toIntOrNull() ?: 0
                    val m = run.time.substringAfter(':', "0").toIntOrNull() ?: 0
                    return h * 60 + m
                }
                val next = runs.filter { minutes(it) >= nowMinutes }.minByOrNull(::minutes)
                    ?: runs.minByOrNull(::minutes)
                    ?: return@withContext null
                HomeStat(next.time, AppStrings.current.homeBusNextDetail(next.from, next.to, next.seatsLeft))
            }
        },
        // 学业进度：已修学分 / 要求学分。按天刷（培养方案不会一天变几次），要登录教务。
        Source(AppRoute.DegreeProgress, 1 * DAY, LoginType.JWXT) { ctx, _ ->
            val m = manager ?: return@Source null
            withContext(Dispatchers.IO) {
                // 没取到就抛出去：留着上次的数，半小时后重试。返回 null 会被当成「没有」，把卡片清空
                val raw = com.xjtu.toolbox.degree.appDegreeSource(ctx, m).fetch()
                if (raw.gradesMissing) throw java.io.IOException("成绩没取到") // l10n-ignore 不显示「0/160」（#1026）
                // 同一门课重修只算一次、只算通过的：这是「已修学分」的通用口径。
                // 字面用「112/160」而不是「112 / 160」：卡片把 ≤8 字的短值排成大字，多两个
                // 空格就掉回正文档，看着像一句话而不是进度
                // 没有课程号的课按课名区分，别全并成一门（#1026）
                val earned = raw.grades.filter { it.passed }.distinctBy { it.code.ifEmpty { "NAME:" + it.name } }.sumOf { it.credit }
                val value = raw.required?.let { "${formatCredits(earned)}/${formatCredits(it)}" }
                    ?: formatCredits(earned)
                HomeStat(value, AppStrings.current.homeCreditEarned(raw.planName))
            }
        },
        Source(AppRoute.YellowPage, 7 * DAY, null) { ctx, _ ->
            val data = com.xjtu.toolbox.yellowpage.appYellowPageApi(ctx, roundAccount).getData()
            HomeStat(AppStrings.current.homeDeptCount(data.departments.size), AppStrings.current.homeCommonPhones)
        },
        Source(AppRoute.SchoolCalendar, 1 * DAY, null) { _, _ ->
            val terms = com.xjtu.toolbox.calendar.SchoolCalendarApi().terms()
            val today = com.xjtu.toolbox.util.todayOnCampus()
            val term = terms.firstOrNull { it.currentWeek(today) > 0 } ?: terms.firstOrNull { it.startDate > today }
                ?: return@Source null
            val events = term.events.filter { it.endDate >= today }.sortedBy { it.startDate }.take(TILE_LINES)
            HomeStat(term.currentWeek(today).takeIf { it > 0 }?.let { AppStrings.current.homeWeekLabel(it) } ?: AppStrings.current.homeTermNotStarted, term.termName,
                events.map { HomeLine("${it.startDate.monthNumber}/${it.startDate.dayOfMonth} · ${it.name}") })
        },
        // 学期总结卡：刚结束的学期还没生成时亮「已就绪」，进入新学期也照样提醒
        Source(AppRoute.TermReport, 1 * DAY, null) { ctx, _ ->
            // 12 月 26 日起，年度总结还没看过就先亮它
            val year = com.xjtu.toolbox.termreport.YearReportSchedule.availableYear()
            if (year >= 2026 && year !in com.xjtu.toolbox.termreport.YearReportStore.years(com.xjtu.toolbox.termreport.AndroidTermReportEnv(ctx))) {
                return@Source HomeStat(AppStrings.current.homeAnnualReport, AppStrings.current.homeYearLabel(year))
            }
            // 揭晓前一个月：倒数年度手账
            val today = com.xjtu.toolbox.util.todayOnCampus()
            val left = (com.xjtu.toolbox.termreport.YearReportSchedule.unlockDate(today.year).toEpochDays() - today.toEpochDays()).toInt()
            if (today.year >= 2026 && left in 1..30) return@Source HomeStat(if (left == 1) AppStrings.current.homeRevealTomorrow else AppStrings.current.homeRevealInDays(left), AppStrings.current.homeAnnualReportYear(today.year))
            val status = com.xjtu.toolbox.termreport.termStatus()
            val ended = status.ended ?: return@Source status.current?.let { (t, week) ->
                HomeStat(AppStrings.current.homeWeekProgress(week, t.weeks), AppStrings.current.homeRevealAfterTerm)
            } ?: HomeStat(AppStrings.current.homeNotReadyYet, AppStrings.current.homeGeneratedAfterTerm)
            val done = ended.code in com.xjtu.toolbox.termreport.TermReportStore.codes(com.xjtu.toolbox.termreport.AndroidTermReportEnv(ctx))
            HomeStat(if (done) AppStrings.current.homeReportReviewable else AppStrings.current.homeReportReady, ended.name)
        },
        Source(AppRoute.Community, 30 * 60 * 1000L, null) { _, _ ->
            val session = com.xjtu.toolbox.community.SecureGithubSession.get()
            if (session.login.value == null) return@Source null
            val page = session.repository.list(com.xjtu.toolbox.community.CommunityRepo.OWNER, com.xjtu.toolbox.community.CommunityRepo.NAME, null,
                com.xjtu.toolbox.community.DiscussionQuery(sort = com.xjtu.toolbox.community.DiscussionSort.CREATED)).getOrThrow()
            val posts = page.items.sortedByDescending { it.createdAt }.take(TILE_LINES)
            posts.firstOrNull()?.let { first -> HomeStat(first.title, AppStrings.current.homeCommunityLatest,
                posts.map { HomeLine(it.title, "app:${AppRoute.CommunityPost(it.number).id}", listOfNotNull(it.author, AppStrings.current.homeCommunityReplies(it.comments)).joinToString(" · "), badge = "${it.comments}") }) }
        },
        // 评教：一周一次。开没开评教窗口在一周内不会反复变。
        Source(AppRoute.Judge, 7 * DAY, LoginType.QMS) { _, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) {
                val (unfinished, finished) = com.xjtu.toolbox.judge.QmsJudgeApi(site).questionnaires()
                Log.d(TAG, "judge: todo=${unfinished.size} done=${finished.size}")
                // 与评教页同一处写（评完当场更新，见 JudgeStatus）
                com.xjtu.toolbox.judge.JudgeStatus.publishTodo(unfinished.size, roundAccount)
                com.xjtu.toolbox.judge.JudgeStatus.stat(unfinished.size, finished.size)
            }
        },

        // 体测：一周一次。成绩一学期才更新一次，一周已经很勤了。
        Source(AppRoute.Fitness, 2 * 60 * 60 * 1000L, LoginType.FITNESS) { ctx, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) {
                val api = com.xjtu.toolbox.fitness.FitnessApi(site)
                val years = api.years()
                val ordered = com.xjtu.toolbox.fitness.orderedFitnessYears(years)

                var picked: Pair<String, com.xjtu.toolbox.fitness.FitnessScore>? = null
                var failure: Throwable? = null
                for ((i, y) in ordered.take(3).withIndex()) {
                    if (i > 0) delay(GAP_MS)
                    val s = runCatching { api.score(y.yearNum) }.onFailure { failure = it }.getOrNull() ?: continue
                    if (s.hasResults()) { picked = y.name to s; break }
                }
                if (picked == null) failure?.let { throw it }
                picked?.let { (name, s) ->
                    fitnessHomeStat(name, s)
                }
            }
        },

        // 思源学堂：一天一次。要逐门课查活动，比别的源贵，别刷太勤。
        Source(AppRoute.Lms(), HomeRefreshPolicy.LMS_MS, LoginType.LMS) { _, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) { lmsLatest(site) }
        },

        // 快速考勤流水：最新一条刷卡记录。用户要求"打开时立即请求"，
        // 所以 TTL 给到 10 分钟——首页每次进来基本都会重取，又不至于同一次浏览里反复打。
        Source(AppRoute.Iclassface, 10 * 60 * 1000L, LoginType.ICLASSFACE) { _, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) {
                val records = com.xjtu.toolbox.iclassface.IclassfaceApi(site).fetchRecords()
                Log.d(TAG, "iclassface: 今日 ${records.size} 条") // l10n-ignore
                records.firstOrNull()?.let { r ->
                    HomeStat(r.time, listOfNotNull(r.location.takeIf { it.isNotBlank() }).joinToString())
                } ?: HomeStat(AppStrings.current.homeIclassNoneToday, AppStrings.current.homeIclassNoRecord)
            }
        },

        // 加餐券：6 小时一次。
        //
        // 两件事有时限、错过就作废：**待领取**（不领就没有）和**即将到期**（不用就浪费）。
        // 这也是为什么它值得主动拉——不像成绩那样"早晚会知道"，这个过期就真没了。
        // 一天多次但不至于太频，6 小时足够在到期前那几天提醒到人。
        Source(AppRoute.Coupon, 6 * 60 * 60 * 1000L, LoginType.COUPON) { ctx, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) { couponStatus(ctx, site) }
        },


        // 考勤：两天一次。本研统一。
        Source(AppRoute.Attendance, 2 * DAY, LoginType.ATTENDANCE) { ctx, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) { attendanceWeeklyRate(ctx, site) }
        },

        // 成绩：一天一次。成绩出分是低频事件，但"出了没出"用户很在意，一天一查是平衡点。
        //
        // 这里除了给首页写摘要，还负责**算出"新出了哪几门"**供屁岱主动提醒使用：
        // 游标记见过的课程（学期 + 课程号），与后台成绩检查共用，同一门只报一次（#428）。
        // 游标只在成功取到数据时前移，否则一次失败会把基线冲掉。
        Source(AppRoute.JwappScore, 1 * DAY, LoginType.JWAPP) { ctx, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) {
                val terms = com.xjtu.toolbox.jwapp.JwappApi(site).getGrade()
                val total = terms.sumOf { it.scoreList.size }
                Log.d(TAG, "score: ${terms.size} 个学期，共 $total 门") // l10n-ignore
                if (total == 0) return@withContext null

                var newCount = 0
                com.xjtu.toolbox.dev.DemoOptions.publishIfCurrent(roundGeneration) {
                    if (!roundIsCurrent()) return@publishIfCurrent
                    val fresh = HomeStats.advanceGradeCursor(terms, roundAccount)
                    newCount = fresh.size
                    // 累加而非覆盖：气泡可能还没冒出来就又刷了一轮，直接覆盖会把待提醒的数吞掉。
                    // 冒过一次后由 MainActivity 清零。
                    if (newCount > 0) {
                        HomeStats.setPendingNewScores(HomeStats.pendingNewScores(roundAccount) + newCount, roundAccount)
                        InboxStore.post(
                            OwnInbox.grade(newCount, total, fresh.map { com.xjtu.toolbox.jwapp.NewGradeCursor.displayName(it.courseName) }),
                            roundAccount,
                        )
                    }
                }
                com.xjtu.toolbox.auth.checkSessionGuard()
                // 只报本学期：教务的学期信息和日程页缓存都是同一套学期号，本学期还没出分就如实说没有，
                // 不拿上学期的顶上。取不到当前学期号时才退回「有成绩的最新学期」。
                val currentTerm = runCatching { com.xjtu.toolbox.jwapp.JwappApi(site).getCurrentTerm() }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: com.xjtu.toolbox.schedule.ScheduleCache.readCurrentTerm(com.xjtu.toolbox.data.DataCache(ctx, roundAccount))
                val shown = if (currentTerm != null) terms.firstOrNull { it.termCode == currentTerm } else terms.maxByOrNull { it.termCode }
                val shownCount = shown?.scoreList?.size ?: 0
                // 小组件明细：最近出分的几门（取不到本学期就用有成绩的最新学期）
                val recent = (shown ?: terms.maxByOrNull { it.termCode })?.scoreList.orEmpty()
                    .take(TILE_LINES).map { com.xjtu.toolbox.home.HomeLine("${it.courseName.take(10)}  ${it.score}") }
                when {
                    newCount > 0 -> HomeStat(AppStrings.current.homeScoreNewCount(newCount), AppStrings.current.homeScoreTotalUpdated(total), recent)
                    shownCount > 0 -> HomeStat(AppStrings.current.homeScoreCount(shownCount), AppStrings.current.homeScoreTerm(shown?.termName.orEmpty()), recent)
                    currentTerm != null -> HomeStat(AppStrings.current.homeNoneShort, AppStrings.current.homeScoreNotOut, recent)
                    else -> HomeStat(AppStrings.current.homeScoreCount(total), AppStrings.current.homeScoreTotal(total), recent)
                }
            }
        },

        // 冷启动可能没有已登录的站点，五分钟后允许静默续期。失败仍沿用统一退避。
        Source(AppRoute.CampusCard, 5 * 60 * 1000L, LoginType.CAMPUS_CARD) { ctx, site ->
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
                    if (spend > 0f) AppStrings.current.homeCardSpentToday("%.2f".format(spend)) else AppStrings.current.homeCardBalanceShort,
                )
            }
        },

        // 图书馆：平时 10 分钟一次，有待签到 / 待返回时 2 分钟一次。
        //
        // 状态**是有时效的**——"待入馆"要在限定时间内签到，"临时离馆"超时会被释放座位；
        // 学校推的座位消息收纳不收，全靠这里及时。切回前台也会触发一轮（见 MainScreen）。
        Source(
            AppRoute.Library, 10 * 60 * 1000L, LoginType.LIBRARY,
            ttlNow = {
                val pending = com.xjtu.toolbox.inbox.InboxStore.load(roundAccount).todos[com.xjtu.toolbox.inbox.InboxCategories.LIBRARY]
                if (pending.isNullOrEmpty()) 10 * 60 * 1000L else 2 * 60 * 1000L
            },
        ) { ctx, site ->
            site ?: return@Source null
            withContext(Dispatchers.IO) {
                // 查失败算这个源失败，不能当成「没有预约」把待办和提醒清掉
                val api = com.xjtu.toolbox.library.LibraryApi(com.xjtu.toolbox.library.AppLibrarySession(site))
                val fetchedAtMs = System.currentTimeMillis()
                val b = api.fetchMyBooking().getOrThrow()
                // 在图书馆自助机上约的座位不会经过本 App 的图书馆页，首页这一轮是唯一能发现它的地方。
                com.xjtu.toolbox.dev.DemoOptions.publishIfCurrent(roundGeneration) {
                    if (roundIsCurrent()) {
                        com.xjtu.toolbox.library.LibraryStatus.publish(ctx, b, roundAccount, fetchedAtMs = fetchedAtMs)
                    }
                }
                com.xjtu.toolbox.auth.checkSessionGuard()
                if (b == null) return@withContext lastSeatStat(api)
                Log.d(
                    TAG,
                    "library: seat=${b.seatId} area=${b.area} status=${b.statusText} " +
                        "actions=${b.actionUrls.keys} urgent=${HomeSignals.libraryUrgentAction}",
                )
                // 首页这两行照搬图书馆页「当前预约」卡片的排版：主行座位号，副行「区域 · 状态」。
                HomeStat(
                    b.seatId?.takeIf { it.isNotBlank() } ?: AppStrings.current.homeLibReserved,
                    listOfNotNull(
                        b.area?.takeIf { it.isNotBlank() },
                        b.statusText?.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifBlank { null },
                )
            }
        },

        // 空教室：读 CDN 的当天占用表（不用登录），算出此刻空着哪些教室。十分钟一算，表本身当天只下一次。
        Source(AppRoute.EmptyRoom, 10 * 60 * 1000L, null) { ctx, _ ->
            withContext(Dispatchers.IO) { emptyRoomOverview(ctx) }
        },

        // 教务通知：来源跟用户在设置里勾的一致，小组件和系统通知共用。
        // 不需要登录，4 小时一次；真正抓取和去重交给 NoticeWatchSync。
        Source(AppRoute.Notification, HomeRefreshPolicy.NOTICES_MS, null) { ctx, _ ->
            if (!com.xjtu.toolbox.notification.NoticeWatchStore.isEnabled()) {
                val cached = com.xjtu.toolbox.notification.NoticeWatchStore.lastTitles(ctx)
                return@Source cached.firstOrNull()?.let { HomeStat(it) }
            }
            val result = com.xjtu.toolbox.notification.NoticeWatchSync.sync(
                ctx,
                notify = true,
                force = false,
            )
            Log.d(TAG, "notice: titles=${result.titles.size} new=${result.newCount} cache=${result.usedCache}")
            val top = result.newestTitle ?: result.titles.firstOrNull() ?: return@Source null
            // 这里存原标题，首页显示的短标题由 HomeStats 读小组件缓存时现算
            HomeStat(top)
        },
    )

    /**
     * 没有预约时说说上次约的座位（#461）：和账号同校区才顺带只读地拉一次那个区域的座位状态，
     * 拉不到就只报座位号；别的校区不查。从没约过返回 null，和以前一样。
     */
    private suspend fun lastSeatStat(api: com.xjtu.toolbox.library.LibraryApi): HomeStat? {
        val account = com.xjtu.toolbox.account.AccountContext.suffixFor(roundAccount)
        val last = com.xjtu.toolbox.library.LibraryLastSeat.load(account) ?: return null
        val campus = com.xjtu.toolbox.library.LibraryLastSeat.accountCampus(account)
        val states = if (campus?.id != last.campusId) null else runCatching {
            api.getSeatLayout(last.areaCode).seats.associate { it.seatId to com.xjtu.toolbox.library.SeatOccupancy.of(it) }
        }.getOrNull()
        val hint = com.xjtu.toolbox.library.suggestSeat(last, campus, states)
        val text = hint.hintText()
        Log.d(TAG, "library: no booking, last=${last.seatId} hint=${hint::class.simpleName}")
        val seats = text.links.map { (label, seatId) ->
            HomeLine(label, com.xjtu.toolbox.library.LibraryLastSeat.link(last, seatId), AppStrings.current.homeLibAdjacentEmpty.takeIf { text.lead.isNotEmpty() })
        }
        return HomeStat(AppStrings.current.homeLibNotReserved, text.summary, seats + listOfNotNull(text.tail.takeIf { it.isNotEmpty() }?.let { HomeLine(it) }))
    }

    /** 最新学期逐门取活动，学校待办单独采集。取数完整性与重试策略由共享层判断。 */
    private suspend fun lmsLatest(site: SiteSession): HomeStat? {
        val api = com.xjtu.toolbox.lms.LmsApi(site)
        return loadLmsHome(api::getMyCourses, api::getCourseActivities, ::roundIsCurrent) {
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
        /** 用户下拉（#950）：各源当作到期（半分钟内刚取过的除外，见 [HomeRefreshPolicy.interval]）；有一轮在跑就等它跑完再来。 */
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
        // 统一认证要这个账号做短信验证。换个站点登一样要验证，所以这一轮不再替用户登录，等用户自己点开
        var awaitingUser = false
        // 思源那张卡一天才取一次。还有没交的作业时，没到期也先查一次学校待办（只一个请求），返回有没有要让卡片重取的变化
        suspend fun homeworkChanged(manager: SessionManager): Boolean {
            val account = roundAccount ?: return false
            if (!isOnline(context)) return false
            val key = LoginType.LMS.siteKey()
            return try {
                com.xjtu.toolbox.auth.withSessionGuard(::roundIsCurrent) {
                    withContext(com.xjtu.toolbox.auth.SilentReAuth()) {
                        com.xjtu.toolbox.lms.LmsDueCollector.requeryPending(
                            account,
                            site = {
                                if (justLoggedIn) delay(GAP_MS)
                                val epochBefore = manager.getSiteOrNull(key)?.loginEpoch
                                justLoggedIn = true
                                manager.ensureSite(key, silent = true).also { justLoggedIn = it.loginEpoch != epochBefore }
                            },
                            isCurrent = ::roundIsCurrent,
                        )
                    }
                }
            } catch (_: com.xjtu.toolbox.auth.StaleSessionOperation) {
                false
            }
        }
        val coldStart = firstRunInProcess
        // 只有冷启动才会根据内容决定是否忽略退避。日常返回不用在 TTL 判断前再汇总一次首页。
        val existing = if (coldStart) {
            HomeStats.collect(context, null, includeFailureNotices = false).keys
        } else emptySet()
        if (accountChanged()) return
        firstRunInProcess = false
        Log.d(TAG, "start; coldStart=$coldStart 已有内容=$existing stamps=${stamps.mapValues { (now - it.value) / 60000 }} (分钟前)") // l10n-ignore
        for (s in sources.sortedWith(compareBy<Source> { it.loginType != null }.thenBy { runOrder.indexOf(it.route).let { i -> if (i < 0) Int.MAX_VALUE else i } })) {
            if (s.loginType != null && !canLogin) continue
            if (s.loginType == LoginType.ICLASSFACE && accountType != AccountType.UNDERGRADUATE) continue
            val last = stamps[s.route.id] ?: 0L
            val hasContent = s.route.id in existing
            // 用户触发的提前刷新（下拉、从那一页回来）：有效期缩到半分钟。
            // 但绝不为它新登录——要登录的源只在会话近期确认有效（取数不会登录）时提前取，
            // 否则照原有效期走，失败退避也原样保留：会话坏了时下拉 / 进出页面不会变成连环登录（统一认证会限流）
            val early = (force || s.route.id == focus?.id) &&
                (s.loginType == null || manager?.getSiteOrNull(s.loginType.siteKey())?.recentlyValidated == true)
            val ttl = HomeRefreshPolicy.interval(s.ttlNow(), early)
            // 上次因为等短信验证没取成、现在用户已经验证过：不等退避，直接补上
            val waited = s.loginType != null && HomeStats.isVerificationPending(context, s.route, roundAccount)
            val verified = waited && !com.xjtu.toolbox.auth.CasGate.needsVerification(roundAccount)
            val due = verified || HomeRefreshPolicy.due(now, last, ttl, coldWithoutContent = coldStart && !hasContent)
            // 离到期不足半小时的不查：要么刚失败过、正在歇，要么马上就整张重取
            val checkHomework = s.loginType == LoginType.LMS && !awaitingUser && now - last < ttl - HomeRefreshPolicy.FAILURE_RETRY_MS
            if (!due && !(checkHomework && manager != null && homeworkChanged(manager))) {
                Log.d(TAG, "${s.route.id}: 未到期，跳过（距上次 ${(now - last) / 60000} 分钟，TTL ${ttl / 60000} 分钟）") // l10n-ignore
                continue
            }
            if (coldStart && !hasContent && now - last < ttl) {
                Log.d(TAG, "${s.route.id}: 冷启动且暂无内容，忽略退避重试") // l10n-ignore
            }
            // 会话近期确认有效的取数不会登录，照常取；其余的说明原因后跳过，不记失败戳
            if (awaitingUser && s.loginType != null && manager?.getSiteOrNull(s.loginType.siteKey())?.recentlyValidated != true) {
                if (!waited) HomeStats.markVerificationPending(context, s.route, roundAccount)
                continue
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
                // 取数途中会话失效也静默重登，和上面取站点时一样
                val stat = com.xjtu.toolbox.auth.withSessionGuard(::roundIsCurrent) {
                    withContext(com.xjtu.toolbox.auth.SilentReAuth()) { s.fetch(context, site) }
                }
                if (accountChanged()) {
                    Log.d(TAG, "abort round: account switched during ${s.route.id}")
                    return
                }
                val saved = HomeStats.push(context, s.route, stat?.value, stat?.detail, roundAccount, stat?.lines.orEmpty(), dueAt = stat?.dueAt)
                if (s.route.id == AppRoute.Lms().id) check(saved) { "思源首页摘要保存失败" } // l10n-ignore
                when {
                    stat == null -> HomeStats.markEmpty(context, s.route, s.ttlMs, roundAccount)
                    stat.needsRetry -> HomeStats.markFailed(context, s.route, s.ttlMs, roundAccount)
                    else -> HomeStats.markFetched(context, s.route, roundAccount)
                }
                // 有了结果才撤标记：冷却、断网、中途取消的，下一轮还要直接补
                if (waited) HomeStats.clearVerificationPending(context, s.route, roundAccount)
                publishStatsChanged()
                Log.d(TAG, "${s.route.id} -> ${stat?.value ?: "无数据（1 小时后重试）"}") // l10n-ignore
            } catch (_: com.xjtu.toolbox.auth.StaleSessionOperation) {
                return
            } catch (e: com.xjtu.toolbox.auth.MfaRequiredException) {
                // 需要短信验证。后台不碰，等用户主动进那个功能页时自然会走完整流程；卡片上说明原因，不报故障。
                // 这一项歇半小时再问统一认证；其余要登录的这一轮都不再登
                awaitingUser = true
                if (accountChanged()) return
                HomeStats.markFailed(context, s.route, s.ttlMs, roundAccount)
                HomeStats.markVerificationPending(context, s.route, roundAccount)
                publishStatsChanged()
                Log.d(TAG, "${s.route.id}: 需短信验证，这一轮不再登录") // l10n-ignore
            } catch (e: Exception) {
                // 协程取消由它原样抛出：发起这轮的页面没了，不是源的问题，别写失败戳
                when (homeRefreshFailure(e)) {
                    HomeRefreshFailure.STOP -> {
                        Log.d(TAG, "abort round: ${e.javaClass.simpleName} (${e.message})")
                        return
                    }
                    // 站点级 60 秒冷却：只是这个源暂时进不去，别的源照跑，也别写失败戳
                    // （60 秒后本来就能重试，写成 30 分钟反而更糟）。
                    HomeRefreshFailure.SKIP -> {
                        Log.d(TAG, "${s.route.id}: 站点冷却中，跳过不计失败") // l10n-ignore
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
                if (!accountChanged()) {
                    HomeStats.markFailed(context, s.route, s.ttlMs, roundAccount)
                    if (waited) HomeStats.clearVerificationPending(context, s.route, roundAccount)
                }
                Log.w(TAG, "${s.route.id} refresh failed (retry in 30min): ${e.message}")
            }
        }
        // 学校消息、事务中心待办、预约：都挂在一网通办上，30 分钟一次
        val inboxSource = com.xjtu.toolbox.inbox.AppInboxSource(manager, silent = true, publishIfCurrent = { publish ->
            com.xjtu.toolbox.dev.DemoOptions.publishIfCurrent(roundGeneration) {
                if (roundIsCurrent()) publish()
            }
        }, online = { isOnline(context) })
        if (awaitingUser) {
            publishStatsChanged()
            return
        }
        if (!accountChanged() && canLogin && inboxSource.isDue(roundAccount, System.currentTimeMillis())) {
            try {
                com.xjtu.toolbox.auth.withSessionGuard(::roundIsCurrent) { inboxSource.refresh(roundAccount) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "inbox: ${e.message}")
            }
        }
        // 学籍档案：缓存新鲜、或刚失败过时不发请求
        if (!accountChanged() && canLogin) {
            val accounts = withContext(Dispatchers.Main.immediate) {
                com.xjtu.toolbox.auth.ProcessLoginState.get(context).accountManager
            }
            if (accountChanged()) return
            val activation = accounts.captureActivation()
            if (manager === accounts.sessionManager && activation != null && activation.accountId == roundAccount) {
                com.xjtu.toolbox.hello.HelloProfileStore.ensure(context, accounts, silent = true, expected = activation, restAfterFailure = true)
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
    /**
     * 加餐券：待领取张数 + 最近到期日。
     *
     * 待领取排在到期前面：没领的券点一下就有，是纯白捡；快到期的券要专门跑一趟去花，
     * 优先级本来就低一档。
     *
     * 到期只在 [COUPON_EXPIRY_WARN_DAYS] 天内才写提醒信号——一个月后到期的券天天念叨，
     * 到真该用的时候人已经免疫了。
     */
    private suspend fun couponStatus(ctx: android.content.Context, site: SiteSession): HomeStat? {
        val api = com.xjtu.toolbox.coupon.CouponApi(site)
        // 两样都拿到才算数：缺的那一半当成 0 张的话，「有券没领」的待办会被当成办完
        val available = api.queryCoupons(com.xjtu.toolbox.coupon.CouponFilter.AVAILABLE, pageSize = 20)
        val usable = api.queryCoupons(com.xjtu.toolbox.coupon.CouponFilter.USABLE, pageSize = 20)

        val pending = available.records.size
        val now = System.currentTimeMillis()
        // 有效期解析不出的不参与到期判断——猜错日期去催用户用券，比不催更糟。
        val soonest = usable.records.earliestExpiry(now)
        val daysLeft = soonest?.let {
            (com.xjtu.toolbox.util.campusDateTimeOf(it).date.toEpochDays() - com.xjtu.toolbox.util.campusDateTimeOf(now).date.toEpochDays()).toInt()
        }
        Log.d(TAG, "coupon: 待领取 $pending 张，可用 ${usable.records.size} 张，最近 $daysLeft 天后到期") // l10n-ignore

        InboxStore.setTodos(
            InboxCategories.COUPON,
            // 没领的券按到期时间各记一条：一批到期后，别的批次还能领，待办要留着
            available.records.countByExpiry(now).map { (at, count) ->
                OwnInbox.todo(
                    InboxCategories.COUPON, if (at == 0L) "coupon:pending" else "coupon:pending:$at", AppStrings.current.homeCouponTitle,
                    AppStrings.current.homeCouponPendingMsg(count), AppRoute.Coupon.id, expiresAt = at,
                )
            } + listOfNotNull(
                soonest?.takeIf { daysLeft != null && daysLeft <= COUPON_EXPIRY_WARN_DAYS }?.let { at ->
                    OwnInbox.todo(
                        InboxCategories.COUPON, "coupon:expiring", AppStrings.current.homeCouponTitle,
                        if (daysLeft == 0) AppStrings.current.homeCouponExpiringToday else AppStrings.current.homeCouponExpiringDays(daysLeft ?: 0), AppRoute.Coupon.id,
                        expiresAt = at,
                    )
                },
            ),
            roundAccount,
        )
        // 拉取期间切了账号：这份结果属于上一个账号，不能写成新账号的提醒
        if (roundIsCurrent()) HomeSignals.couponAlert = when {
            pending > 0 -> AppStrings.current.homeCouponPendingMsg(pending)
            daysLeft != null && daysLeft <= COUPON_EXPIRY_WARN_DAYS ->
                if (daysLeft == 0) AppStrings.current.homeCouponExpiringTodayNote else AppStrings.current.homeCouponExpiringDaysNote(daysLeft)
            else -> null
        }

        val usableCount = usable.records.size
        if (pending == 0 && usableCount == 0) return HomeStat(AppStrings.current.homeNoneShort, AppStrings.current.homeCouponNoneSub, count = 0)
        return HomeStat(
            if (pending > 0) AppStrings.current.homeCouponPendingCount(pending) else AppStrings.current.homeCouponUsableCount(usableCount),
            listOfNotNull(
                if (pending > 0 && usableCount > 0) AppStrings.current.homeCouponAlsoUsable(usableCount) else null,
                daysLeft?.let { if (it == 0) AppStrings.current.homeCouponTodayExpire else AppStrings.current.homeCouponDaysExpire(it) },
            ).joinToString(" · ").ifBlank { null },
            count = pending + usableCount,
        )
    }

    /** 到期提醒的提前量。太早提醒等于没提醒，到真该用的时候人已经免疫了。 */
    private const val COUPON_EXPIRY_WARN_DAYS = 3

    private suspend fun attendanceWeeklyRate(ctx: android.content.Context, site: SiteSession): HomeStat? {
        val stats = com.xjtu.toolbox.attendance.AttendanceApi(site).getKqtjCurrentWeek()
        Log.d(TAG, "attendance: 本周统计 ${stats.size} 门课") // l10n-ignore
        if (stats.isEmpty()) return HomeStat(AppStrings.current.homeAttNoneWeek, AppStrings.current.homeAttNoStats)
        val total = stats.sumOf { it.total }
        Log.d(TAG, "attendance: total=$total normal=${stats.sumOf { it.actualCount }}")
        if (total == 0) return HomeStat(AppStrings.current.homeAttNoneWeek, AppStrings.current.homeAttNoRecords)
        val ok = stats.sumOf { it.actualCount }
        val abnormal = stats.sumOf { it.abnormalCount }
        val rate = ok * 100 / total

        // 异常数**增加**才提醒，不是"有异常"就提醒：一次缺勤会挂在统计里一整周，
        // 每轮刷新都当新事报一遍就成了骚扰。游标只在成功取到数据时前移，
        // 否则一次失败会把基线冲掉，之后永远判不出增量。
        // 按账号分开存，否则切账号后拿别人的异常数当基线
        val prefs = ctx.getSharedPreferences(
            "attendance_watch${com.xjtu.toolbox.account.AccountContext.suffixFor(roundAccount)}",
            android.content.Context.MODE_PRIVATE,
        )
        com.xjtu.toolbox.dev.DemoOptions.publishIfCurrent(roundGeneration) {
            if (!roundIsCurrent()) return@publishIfCurrent
            val seen = prefs.getInt("abnormal_seen", -1)
            if (seen >= 0 && abnormal > seen) {
                val worst = stats.filter { it.abnormalCount > 0 }.maxByOrNull { it.abnormalCount }
                val alert = if (worst != null) {
                    AppStrings.current.homeAttAbnormalSubject(worst.subjectName)
                } else {
                    AppStrings.current.homeAttAbnormalMore(abnormal - seen)
                }
                HomeSignals.attendanceAlert = alert
                InboxStore.post(OwnInbox.attendance(alert), roundAccount)
            }
            prefs.edit().putInt("abnormal_seen", abnormal).apply()
        }

        return HomeStat(
            "$rate%",
            if (abnormal > 0) AppStrings.current.homeAttWeekAbnormal(ok, total, abnormal) else AppStrings.current.homeAttWeekOk(ok, total),
            stats.sortedByDescending { it.abnormalCount }.take(TILE_LINES).map {
                HomeLine("${it.subjectName} · " + if (it.abnormalCount > 0) AppStrings.current.homeAttLateAbsent(it.lateCount, it.absenceCount) else AppStrings.current.homeAttActualNormal(it.actualCount, it.total))
            },
        )
    }
}
