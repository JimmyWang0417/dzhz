package com.xjtu.toolbox.home

import com.xjtu.toolbox.coupon.CouponPageSummary
import com.xjtu.toolbox.coupon.CouponSummary
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.notification.NoticeCard
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.readStaleAs
import com.xjtu.toolbox.util.withXianAreaCode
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
    /** 跟随本机的游戏记录，访客也能从首页回到刚玩过的游戏。 */
    fun recentGames(): HomeStat? = recentGames(GameStore.recentRoutes(), GameStore::summary)

    internal fun recentGames(ids: List<String>, summary: (String) -> String?): HomeStat? {
        val games = ids.mapNotNull { id ->
            GameStore.titles[id]?.let { HomeLine(it, "app:$id", summary(id)) }
        }
        if (games.isEmpty()) return null
        return HomeStat("继续玩 ${games.first().text}", "最近玩过", games)
    }

    /** 各功能页写入的摘要缓存前缀，后接 [AppRoute.id]，与首页取值一一对应。 */
    private const val PUSHED_PREFIX = "home_stat_"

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
        AppRoute.JwappScore,    // 成绩门数 / 新增门数
        AppRoute.Notification,  // 教务处最新通知
        AppRoute.EmptyRoom,     // 此刻各楼空教室
        AppRoute.Community,
        AppRoute.SchoolCalendar,
    ).map { it.id }

    fun read(cache: ScheduleCacheStore, routeKey: String): HomeStat? =
        cache.readAs(PUSHED_PREFIX + routeKey, if (routeKey == AppRoute.EmptyRoom.id) 10 * 60 * 1000L else PUSHED_TTL_MS)

    fun push(
        cache: ScheduleCacheStore,
        route: AppRoute,
        value: String?,
        detail: String? = null,
        lines: List<HomeLine> = emptyList(),
        count: Int? = null,
    ) {
        val key = PUSHED_PREFIX + route.id
        if (value.isNullOrBlank()) cache.dropJson(key)
        else cache.writeAs(key, HomeStat(value, detail, lines, count))
    }

    fun collect(cache: ScheduleCacheStore): Map<String, HomeStat> = buildMap {
        PUSHED_KEYS.forEach { key -> read(cache, key)?.let { put(key, it) } }
    }

    fun coupons(cache: ScheduleCacheStore) = CouponPageSummary(
        read = { read(cache, AppRoute.Coupon.id)?.let { CouponSummary(it.value, it.detail, it.count) } },
        write = { push(cache, AppRoute.Coupon, it.value, it.detail, count = it.count) },
    )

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
    ): Map<String, HomeStat> = buildMap {
        putAll(collect(cache))
        putAll(publicStats)
        if (snapshot != null) put(AppRoute.CampusCard.id, MobileHomeSummary.cardStat(snapshot))
        putAll(HomeScheduleStats.of(cache, termCode, now.date))
        withDetailLines(cache, this, notices, shelf)
        if (games != null) put(AppRoute.Games.id, games)
        withScheduleLines(agenda, holidays, now, this)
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
    ) {
        runCatching {
            out.lines(AppRoute.Notification.id, notices.firstOrNull()?.title.orEmpty(), null,
                notices.take(4).map { HomeLine(it.title, it.link) })
        }
        runCatching {
            val books = shelf
                .sortedByDescending { maxOf(it.lastReadAt, it.addedAt) }
            out.lines(AppRoute.Jiaocai.id, "${books.size} 本", "书架",
                books.take(4).map { b ->
                    HomeLine(b.title + if (b.totalPages > 0 && b.lastReadIndex > 0) "  ${b.lastReadIndex + 1}/${b.totalPages} 页" else "")
                })
        }
        runCatching {
            val data = cache.readStaleAs<com.xjtu.toolbox.yellowpage.YellowPageData>(com.xjtu.toolbox.yellowpage.YellowPageApi.CACHE_KEY)
                ?: return@runCatching
            val common = listOf("保卫处", "校医院", "教务处", "学生处", "后勤")
            val picks = common.mapNotNull { name ->
                data.departments.firstOrNull { name in it.name && it.phoneItems.isNotEmpty() }
            }.distinct().ifEmpty { data.departments.filter { it.phoneItems.isNotEmpty() }.take(4) }
            out.lines(AppRoute.YellowPage.id, "", null,
                picks.map { d -> HomeLine(d.name, "tel:" + d.dialNumber(d.phoneItems.first()), d.phoneItems.first().withXianAreaCode()) })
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
            if (week != null && week > 0) it.copy(value = "第 $week 周") else it
        } ?: HomeStat(
            week?.takeIf { it > 0 }?.let { "第 $it 周" } ?: "${today.monthNumber}月${today.dayOfMonth}日",
            "${today.monthNumber}月${today.dayOfMonth}日 · ${com.xjtu.toolbox.util.weekdayXingqiZh(today.dayOfWeek.isoDayNumber)}",
        )
        runCatching {
            // 假期表逐日展开，只取每段的第一天
            val starts = holidays.keys.sorted().filter { d ->
                d > today && holidays[d.minus(1, kotlinx.datetime.DateTimeUnit.DAY)] != holidays[d]
            }.take(3)
            val lines = starts.map { d ->
                val days = (d.toEpochDays() - today.toEpochDays()).toInt()
                "${holidays[d]}  ${d.monthNumber}-${d.dayOfMonth} · ${days} 天后"
            }
            if (calendar?.lines.isNullOrEmpty()) out.lines(calendarKey, "", "下一个假期", lines.map { HomeLine(it) })
        }
        runCatching {
            val agenda = agenda ?: return@runCatching
            agenda.start ?: return@runCatching
            val nowMin = now.hour * 60 + now.minute
            val summer = com.xjtu.toolbox.schedule.XjtuTime.isSummerTime(today.monthNumber)
            val left = agenda.coursesOn(today)
                .mapNotNull { c ->
                    val (start, end) = c.clockMinutes(summer)
                    if (end <= nowMin) null
                    else "${com.xjtu.toolbox.util.minuteOfDayText(start)}  ${c.courseName}"
                }
                .sorted()
            val key = AppRoute.Schedule.id
            out[key] = (out[key] ?: HomeStat("今天", null)).copy(
                lines = left.ifEmpty { listOf("今天的课都上完了") }.map { HomeLine(it) },
            )
        }
    }
}
