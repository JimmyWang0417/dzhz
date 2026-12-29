package com.xjtu.toolbox.home

import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.coupon.CouponPageSummary
import com.xjtu.toolbox.coupon.CouponSummary
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.lms.unavailableLmsHome
import com.xjtu.toolbox.lms.withLmsDue
import com.xjtu.toolbox.util.AppJson
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.notification.NoticeCard
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.readStaleAs
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.readAs
import com.xjtu.toolbox.schedule.writeAs

/** 页面把已取得的结果留给首页。缓存由调用方绑定到发起操作的账号。 */
object MobileHomeSummaries {
    /** Complete first-frame snapshot, kept in the account-bound cache like Android's DataCache. */
    const val SNAPSHOT_KEY = com.xjtu.toolbox.schedule.HOME_STATS_SNAPSHOT_KEY
    // v4：空结果退避由 6 小时收到 1 小时，同时作废旧戳立即重拉一轮。
    // （升版号是让设备上已有的退避戳失效的唯一手段——戳存在 DataCache 里，重装不清。）
    private const val STAMP_PREFIX = "home_stat_at4_"
    // 旧戳可能把活动请求失败当作成功，不能继续沿用 24 小时。
    const val LMS_UNAVAILABLE = "home_lms_unavailable"
    fun stampKey(routeId: String) = STAMP_PREFIX + routeId + if (routeId == AppRoute.Lms().id) "_complete_v1" else ""

    /** 跟随本机的游戏记录，访客也能从首页回到刚玩过的游戏。 */
    fun recentGames(): HomeStat? = recentGames(GameStore.recentRoutes(), GameStore::summary)

    internal fun recentGames(ids: List<String>, summary: (String) -> String?): HomeStat? {
        val games = ids.mapNotNull { id ->
            GameStore.titles[id]?.let { HomeLine(it, "app:$id", summary(id)) }
        }
        if (games.isEmpty()) return null
        return HomeStat(CoreStrings.current.homeGamesContinue(games.first().text), CoreStrings.current.homeGamesRecent, games)
    }

    /** 各功能页写入的摘要缓存前缀，后接 [AppRoute.id]，与首页取值一一对应。 */
    private const val PUSHED_PREFIX = "home_stat_"
    internal fun summaryKey(id: String) = PUSHED_PREFIX + id

    /** 摘要保留 7 天。过期即视为"太旧不可信"，宁可不显示也不显示陈旧数据。 */
    const val PUSHED_TTL_MS = 7L * 24 * 60 * 60 * 1000L

    /**
     * 各功能页推送过摘要的路由。加新功能时只要在这里登记，首页即可显示。
     *
     * 列的是路由对象而不是手写字符串：以前手写 "attendance"，考勤路由的 ID 却是
     * "new_attendance"，写进去的摘要首页永远读不到，后台每轮还都当作过期重拉一次。
     */
    private val PUSHED_KEYS = listOf(
        AppRoute.Attendance,    // 本周出勤率
        AppRoute.Iclassface,    // 最新一条刷卡记录
        AppRoute.Lms(),         // 最新作业/资料
        AppRoute.Library,       // 常去区域空座
        AppRoute.Judge,         // 待评教门数
        AppRoute.Coupon,        // 待领取 / 待使用
        AppRoute.Fitness,       // 最近学年体测总分
        AppRoute.DegreeProgress, // 已修学分 / 要求学分
        AppRoute.JwappScore,    // 成绩门数 / 新增门数
        AppRoute.Notification,  // 教务处最新通知
        AppRoute.EmptyRoom,     // 此刻各楼空教室
        AppRoute.CampusBus,     // 下一班校车和余座
        AppRoute.YellowPage,    // 机构总数
        AppRoute.TermReport,    // 学期手账生成状态
        AppRoute.Community,
        AppRoute.SchoolCalendar,
    ).map { it.id }

    internal fun displayTtl(routeKey: String): Long = when (routeKey) {
        AppRoute.EmptyRoom.id -> PublicHomeCards.ROOM_MS
        AppRoute.CampusBus.id -> PublicHomeCards.BUS_MS
        else -> PUSHED_TTL_MS
    }

    internal fun readStored(cache: ScheduleCacheStore, routeKey: String): HomeStat? =
        cache.readAs(summaryKey(routeKey), displayTtl(routeKey))

    fun read(cache: ScheduleCacheStore, routeKey: String, includeFailureNotices: Boolean = true): HomeStat? {
        val stat = readStored(cache, routeKey)
        if (routeKey != AppRoute.Lms().id) return stat
        if (includeFailureNotices && cache.readJson(LMS_UNAVAILABLE, PUSHED_TTL_MS) != null) {
            val lastUpdate = cache.ageMsOfJson(summaryKey(routeKey))?.let {
                Instant.fromEpochMilliseconds(Clock.System.now().toEpochMilliseconds() - it)
            }
            return unavailableLmsHome(stat, lastUpdate)
        }
        return stat?.withLmsDue()
    }

    /** 不回写旧摘要，避免失败提示延长旧数据的展示期。 */
    fun markLmsUnavailable(cache: ScheduleCacheStore) = cache.writeJson(LMS_UNAVAILABLE, "1")

    /** Read the last complete home result without introducing a platform-specific store. */
    fun readSnapshot(cache: ScheduleCacheStore): Map<String, HomeStat> =
        cache.readAs<Map<String, HomeStat>>(SNAPSHOT_KEY, PUSHED_TTL_MS).orEmpty()

    /** Persist a complete result after the bound account has produced it. */
    fun writeSnapshot(cache: ScheduleCacheStore, stats: Map<String, HomeStat>) =
        cache.writeAs(SNAPSHOT_KEY, stats)

    /** 先替换或清除旧摘要，确认成功后才允许撤下失败提示。 */
    fun publishChecked(route: AppRoute, stat: HomeStat?, write: (String, HomeStat?) -> Boolean): Boolean =
        write(summaryKey(route.id), stat?.takeIf { it.value.isNotBlank() }) &&
            (route.id != AppRoute.Lms().id || write(LMS_UNAVAILABLE, null))

    internal fun publishChecked(cache: ScheduleCacheStore, route: AppRoute, stat: HomeStat?): Boolean =
        publishChecked(route, stat) { key, value ->
            val json = value?.let { AppJson.encodeToString(it) }
            if (json == null) cache.dropJson(key) else cache.writeJson(key, json)
            // ScheduleCacheStore 不返回写入结果，思源必须确认写入才可以推进成功戳。
            route.id != AppRoute.Lms().id || cache.readJsonStale(key) == json
        }

    fun publish(cache: ScheduleCacheStore, route: AppRoute, stat: HomeStat?) {
        try {
            publishChecked(cache, route, stat)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // 详情页推送只是预览缓存，不能阻断详情页本身。
        }
    }

    fun push(
        cache: ScheduleCacheStore,
        route: AppRoute,
        value: String?,
        detail: String? = null,
        lines: List<HomeLine> = emptyList(),
        count: Int? = null,
        dueAt: Long? = null,
    ) = publish(cache, route, value?.let { HomeStat(it, detail, lines, count, dueAt = dueAt) })

    fun collect(cache: ScheduleCacheStore, includeFailureNotices: Boolean = true): Map<String, HomeStat> = buildMap {
        PUSHED_KEYS.forEach { key -> read(cache, key, includeFailureNotices)?.let { put(key, it) } }
    }

    fun coupons(cache: ScheduleCacheStore) = CouponPageSummary(
        read = { read(cache, AppRoute.Coupon.id)?.let { CouponSummary(it.value, it.detail, it.count) } },
        write = { push(cache, AppRoute.Coupon, it.value, it.detail, count = it.count) },
    )

    /** 游客没有账号缓存，仍显示公共卡片、最近游戏和校历日期。 */
    internal fun publicDashboard(
        now: LocalDateTime,
        publicStats: Map<String, HomeStat>,
        games: HomeStat?,
    ): Map<String, HomeStat> = buildMap {
        putAll(publicStats)
        if (games != null) put(AppRoute.Games.id, games)
        withScheduleLines(null, emptyMap(), now, this)
    }

    /** 仅组合已绑定本次会话的本地数据。调用方提供平台缓存快照，不自行决定卡片规则。 */
    fun dashboard(
        cache: ScheduleCacheStore,
        termCode: String?,
        snapshot: CampusCardSnapshot?,
        notices: List<NoticeCard.Entry>,
        shelf: List<Jiaocai1ShelfRecord>,
        agenda: TermAgenda?,
        holidays: Map<LocalDate, String>,
        now: LocalDateTime,
        publicStats: Map<String, HomeStat> = emptyMap(),
        games: HomeStat? = recentGames(),
        includeFailureNotices: Boolean = true,
    ): Map<String, HomeStat> = buildMap {
        putAll(collect(cache, includeFailureNotices))
        // 本地预览只补缺。实时摘要可能在预读完成后、刷新回调前已由功能页推送。
        publicStats.forEach { (key, value) ->
            if (key !in HomeRefreshState.previewKeys || key !in this) put(key, value)
        }
        if (snapshot != null) put(AppRoute.CampusCard.id, MobileHomeSummary.cardStat(snapshot))
        mergeScheduleStats(this, HomeScheduleStats.of(cache, termCode, now.date))
        withDetailLines(cache, this, notices, shelf, now.date)
        if (games != null) put(AppRoute.Games.id, games)
        withScheduleLines(agenda, holidays, now, this)
    }

    /** 课表给出本地教学周和学期，校历提供活动明细。仅合并本轮可见的校历，不另存副本。 */
    internal fun mergeScheduleStats(out: MutableMap<String, HomeStat>, schedule: Map<String, HomeStat>) {
        val calendar = AppRoute.SchoolCalendar.id
        for ((key, stat) in schedule) {
            val events = if (key == calendar && stat.lines.isEmpty()) out[key]?.lines else null
            out[key] = if (events.isNullOrEmpty()) stat else stat.copy(lines = events)
        }
    }

    /** 已有状态就补上明细，没有就新建一条（[value] 当大字，空串时小组件只列明细）。 */
    private fun MutableMap<String, HomeStat>.lines(key: String, value: String, detail: String?, lines: List<HomeLine>) {
        if (lines.isEmpty()) return
        this[key] = (this[key] ?: HomeStat(value, detail)).copy(lines = lines)
    }

    /**
     * 给小组件补明细，全部只读缓存：校历列最近的假期，日程列今天还没上的课，
     * 通知列最近几条（带原文链接），教材列书架上最近读的书，黄页列常用电话。
     */
    private fun withDetailLines(
        cache: ScheduleCacheStore,
        out: MutableMap<String, HomeStat>,
        notices: List<NoticeCard.Entry>,
        shelf: List<Jiaocai1ShelfRecord>,
        today: LocalDate,
    ) {
        withNoticeLines(out, notices, today)
        withShelfLines(out, shelf)
        runCatching {
            val data = cache.readStaleAs<com.xjtu.toolbox.yellowpage.YellowPageData>(com.xjtu.toolbox.yellowpage.YellowPageApi.CACHE_KEY)
                ?: return@runCatching
            out.lines(AppRoute.YellowPage.id, "", null, PublicHomeCards.yellowPageLines(data))
        }
    }

    private fun withNoticeLines(out: MutableMap<String, HomeStat>, notices: List<NoticeCard.Entry>, today: LocalDate) {
        val lines = notices.take(4).map { HomeLine(it.shortLabel(today), it.link) }
        val headline = lines.firstOrNull()?.text ?: return
        val key = AppRoute.Notification.id
        val current = out[key]
        out[key] = (current ?: HomeStat()).copy(value = current?.value?.takeIf { it.isNotBlank() } ?: headline, lines = lines)
    }

    /** 完整课表与订阅到齐之前，先用已到达的本地记录补上明细。 */
    internal fun firstFrame(
        initial: Map<String, HomeStat>,
        games: HomeStat?,
        shelf: List<Jiaocai1ShelfRecord>?,
        notices: List<NoticeCard.Entry>? = null,
        now: LocalDateTime? = null,
        holidays: Map<LocalDate, String> = emptyMap(),
    ): Map<String, HomeStat> = buildMap {
        putAll(initial)
        if (now != null) withScheduleLines(null, holidays, now, this)
        if (notices != null) withNoticeLines(this, notices, now?.date ?: com.xjtu.toolbox.util.todayOnCampus())
        if (games != null) put(AppRoute.Games.id, games) else remove(AppRoute.Games.id)
        if (shelf != null) withShelfLines(this, shelf)
    }

    private fun withShelfLines(out: MutableMap<String, HomeStat>, shelf: List<Jiaocai1ShelfRecord>) {
        runCatching {
            val books = shelf
                .sortedByDescending { maxOf(it.lastReadAt, it.addedAt) }
            out.lines(AppRoute.Jiaocai.id, CoreStrings.current.homeBookshelfCount(books.size), CoreStrings.current.homeBookshelfLabel,
                books.take(4).map { b ->
                    HomeLine(b.title + if (b.totalPages > 0 && b.lastReadIndex > 0) CoreStrings.current.homeBookshelfProgress(b.lastReadIndex + 1, b.totalPages) else "")
                })
        }
    }

    private fun withScheduleLines(
        agenda: TermAgenda?,
        holidays: Map<LocalDate, String>,
        now: LocalDateTime,
        out: MutableMap<String, HomeStat>,
    ) {
        val today = now.date
        val week = agenda?.weekOf(today)
        val calendarKey = AppRoute.SchoolCalendar.id
        val calendar = out[calendarKey]
        out[calendarKey] = calendar?.let {
            if (week != null && week > 0) it.copy(value = CoreStrings.current.demoWeekLabel(week)) else it
        } ?: HomeStat(
            week?.takeIf { it > 0 }?.let { CoreStrings.current.demoWeekLabel(it) } ?: CoreStrings.current.homeMonthDay(today.monthNumber, today.dayOfMonth),
            CoreStrings.current.mobileHomeSummariesDateLabel(today.monthNumber, today.dayOfMonth, com.xjtu.toolbox.util.weekdayXingqiZh(today.dayOfWeek.isoDayNumber)),
        )
        runCatching {
            // 假期表逐日展开，只取每段的第一天
            val starts = holidays.keys.sorted().filter { d ->
                d > today && holidays[d.minus(1, kotlinx.datetime.DateTimeUnit.DAY)] != holidays[d]
            }.take(3)
            val lines = starts.map { d ->
                val days = (d.toEpochDays() - today.toEpochDays()).toInt()
                CoreStrings.current.homeHolidayCountdown(holidays.getValue(d), d.monthNumber, d.dayOfMonth, days)
            }
            if (calendar?.lines.isNullOrEmpty()) out.lines(calendarKey, "", CoreStrings.current.homeNextHoliday, lines.map { HomeLine(it) })
        }
        runCatching {
            val agenda = agenda ?: return@runCatching
            val key = AppRoute.Schedule.id
            HomeScheduleStats.withToday(out[key], agenda, now)?.let { out[key] = it }
        }
    }
}
