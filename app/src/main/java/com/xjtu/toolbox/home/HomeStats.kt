package com.xjtu.toolbox.home

import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.lms.unavailableLmsHome
import com.xjtu.toolbox.lms.withLmsDue
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.GradeCursorStore
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.util.withXianAreaCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.home.HomeLine
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 首页各功能的「当前状态」采集器（`:app` 这一端：读本机缓存）。
 *
 * 原则：**只读本地缓存，一个网络请求都不发**。首页是启动第一屏，为了几行状态去打十几个
 * 校园系统既慢又容易把会话打挂。拿不到就返回 null，对应功能退回纯入口，不显示占位符。
 *
 * 数据来源全是各功能页面自己写下的缓存，所以「用过的功能才有状态」——这符合直觉，
 * 也避免了为首页单独维护一套抓取逻辑。
 */
object HomeStats {

    /** 各功能页写入的摘要缓存前缀，后接 [AppRoute.id]，与首页取值一一对应。 */
    private const val PUSHED_PREFIX = "home_stat_"
    private const val LMS_UNAVAILABLE = "home_lms_unavailable"

    /** 摘要保留 7 天。过期即视为"太旧不可信"，宁可不显示也不显示陈旧数据。 */
    private const val PUSHED_TTL_MS = 7L * 24 * 60 * 60 * 1000L

    /**
     * 功能页在**已经拿到数据**的地方顺手调一次，把一句话摘要留给首页。
     *
     * 这是首页状态的主要来源：首页自己一个请求都不发，谁有数据谁负责写。
     * 传 null 表示"这个功能当前没有值得展示的状态"，会清掉旧摘要，
     * 避免首页长期显示一条早已不成立的信息（比如券已经领完了还写着"3 个待领取"）。
     */
    fun push(
        context: Context,
        route: AppRoute,
        value: String?,
        detail: String? = null,
        /** 这条摘要属于哪个账号。异步拉取的调用方应传发起时的账号，见 [DataCache] 类注释。 */
        accountId: String? = com.xjtu.toolbox.account.AccountContext.activeAccountId,
        /** 小组件里列的明细。 */
        lines: List<HomeLine> = emptyList(),
        /** 待处理件数（入口按钮的数字气泡），见 [HomeStat.count]。 */
        count: Int? = null,
        /** 作业截止时刻，见 [HomeStat.dueAt]。 */
        dueAt: Long? = null,
    ): Boolean = runCatching {
        val cache = DataCache(context, accountId)
        val k = PUSHED_PREFIX + route.id
        val saved = if (value.isNullOrBlank()) cache.invalidate(k)
        else cache.write(k, HomeStat(value, detail, lines, count, dueAt = dueAt))
        // 旧摘要可能仍在盘上，只有替换或清除成功后才撤掉失败提示。
        saved && (route.id != AppRoute.Lms().id || cache.invalidate(LMS_UNAVAILABLE))
    }.getOrDefault(false)

    /** 上次主动拉取的时刻，供 [HomeStatsRefresher] 判断过期。 */
    // v4：空结果退避由 6 小时收到 1 小时，同时作废旧戳立即重拉一轮。
    // （升版号是让设备上已有的退避戳失效的唯一手段——戳存在 DataCache 里，重装不清。）
    private const val STAMP_PREFIX = "home_stat_at4_"
    // 不再沿用旧版可能把活动请求失败误记为成功的 24 小时思源刷新戳。
    private fun stampKey(routeId: String) = STAMP_PREFIX + routeId + if (routeId == AppRoute.Lms().id) "_complete_v1" else ""

    fun stamps(
        context: Context,
        routes: Collection<AppRoute>,
        accountId: String? = com.xjtu.toolbox.account.AccountContext.activeAccountId,
    ): Map<String, Long> {
        val cache = DataCache(context, accountId)
        return routes.map { it.id }.associateWith { k ->
            cache.get(stampKey(k), Long.MAX_VALUE)?.toLongOrNull() ?: 0L
        }
    }

    /** 让这个源在下一轮刷新里过期（戳归零）。 */
    fun invalidate(context: Context, route: AppRoute, accountId: String? = com.xjtu.toolbox.account.AccountContext.activeAccountId) {
        runCatching { DataCache(context, accountId).put(stampKey(route.id), "0") }
    }

    private const val VERIFY_PREFIX = "home_verify_"

    /** 账号在等短信验证，这一项后台没能更新。不是故障：旧摘要留着，卡片上说明要用户点开验证。 */
    fun markVerificationPending(context: Context, route: AppRoute, accountId: String? = AccountContext.activeAccountId) {
        runCatching { DataCache(context, accountId).put(VERIFY_PREFIX + route.id, "1") }
    }

    fun isVerificationPending(context: Context, route: AppRoute, accountId: String? = AccountContext.activeAccountId): Boolean =
        DataCache(context, accountId).get(VERIFY_PREFIX + route.id, PUSHED_TTL_MS) != null

    fun clearVerificationPending(context: Context, route: AppRoute, accountId: String? = AccountContext.activeAccountId) {
        runCatching { DataCache(context, accountId).invalidate(VERIFY_PREFIX + route.id) }
    }

    fun markFetched(context: Context, route: AppRoute, accountId: String? = com.xjtu.toolbox.account.AccountContext.activeAccountId) {
        runCatching { DataCache(context, accountId).put(stampKey(route.id), System.currentTimeMillis().toString()) }
    }

    /**
     * 失败后打一个「[HomeRefreshPolicy.FAILURE_RETRY_MS] 后就到期」的时间戳。
     *
     * 不能直接按成功处理：真机上出现过一次——WebVPN 网关被误判失败连带考勤拉取失败，
     * 结果按 2 天 TTL 打了正常戳，**故障修好后仍要等两天首页才会再试**。
     * 但也不能完全不打戳，否则某个系统长期挂掉时每次进首页都要重试一轮。
     * 折中：失败按半小时重试。
     */
    fun markFailed(context: Context, route: AppRoute, ttlMs: Long, accountId: String? = com.xjtu.toolbox.account.AccountContext.activeAccountId) {
        runCatching {
            val fakeLast = HomeRefreshPolicy.retryStamp(System.currentTimeMillis(), ttlMs, failed = true)
            DataCache(context, accountId).put(stampKey(route.id), fakeLast.toString())
        }
    }

    /**
     * 「请求成功但没拿到内容」按 [HomeRefreshPolicy.EMPTY_RETRY_MS] 重试，**不打满 TTL**。
     *
     * 若空结果也按成功打满 TTL（评教/体测/黄页是 7 天），那么取数逻辑一旦有 bug，
     * 修好后仍要等整个周期才会重试。空结果与软失败在外部无法区分，
     * 几小时后重试的代价远小于一周不显示。
     */
    fun markEmpty(context: Context, route: AppRoute, ttlMs: Long, accountId: String? = com.xjtu.toolbox.account.AccountContext.activeAccountId) {
        runCatching {
            val fakeLast = HomeRefreshPolicy.retryStamp(System.currentTimeMillis(), ttlMs, failed = false)
            DataCache(context, accountId).put(stampKey(route.id), fakeLast.toString())
        }
    }

    private const val SNAPSHOT_KEY = "home_stats_snapshot"

    /** 读过 / 写过的快照留一份在内存，按账号认：首页组合时命中它就不必同步读盘解 JSON。 */
    private class Held(val accountId: String?, val stats: Map<String, HomeStat>)

    @Volatile
    private var held: Held? = null

    /** 上次 [collect] 的完整结果，冷启动首帧直接显示。内存里有当前账号的就不读盘。 */
    fun snapshot(context: Context): Map<String, HomeStat> {
        val account = com.xjtu.toolbox.account.AccountContext.activeAccountId
        held?.takeIf { it.accountId == account }?.let { return it.stats }
        val stats = runCatching { DataCache(context, account).read<Map<String, HomeStat>>(SNAPSHOT_KEY, PUSHED_TTL_MS) }
            .getOrNull().orEmpty()
        held = Held(account, stats)
        return stats
    }

    /** 冷启动时在后台线程先读进内存，首页第一次组合就不卡在读盘上。 */
    fun preloadSnapshot(context: Context) {
        snapshot(context)
    }

    fun saveSnapshot(context: Context, stats: Map<String, HomeStat>, account: String?) {
        runCatching { DataCache(context, account).write(SNAPSHOT_KEY, stats) }
        held = Held(account, stats)
    }

    /** 某个功能推送过的摘要（没有或过期返回 null），给功能页顶部的入口卡显示状态。 */
    fun pushed(context: Context, route: AppRoute, account: String? = AccountContext.activeAccountId): HomeStat? =
        readPushed(DataCache(context, account), route.id)

    /** 失败标记按账号单独保存，不覆盖旧摘要或刷新它的写入时间。 */
    internal fun markLmsUnavailable(context: Context, account: String?, online: Boolean) {
        // 离线中断不计失败退避，但要让恢复联网后的第一轮绕过旧的成功戳。
        if (!online) invalidate(context, AppRoute.Lms(), account)
        runCatching { DataCache(context, account).put(LMS_UNAVAILABLE, "1") }
    }

    internal fun readPushed(cache: DataCache, routeKey: String, includeFailureNotices: Boolean = true): HomeStat? {
        val key = PUSHED_PREFIX + routeKey
        val stat = cache.read<HomeStat>(key, if (routeKey == AppRoute.EmptyRoom.id) 10 * 60 * 1000L else PUSHED_TTL_MS)
        if (includeFailureNotices && routeKey == AppRoute.Lms().id && cache.get(LMS_UNAVAILABLE, PUSHED_TTL_MS) != null) {
            val lastUpdate = cache.ageMs(key)?.let { kotlin.time.Instant.fromEpochMilliseconds(System.currentTimeMillis() - it) }
            return unavailableLmsHome(stat, lastUpdate)
        }
        return stat?.withLmsDue()
    }

    /**
     * 各功能页推送过摘要的路由。加新功能时只要在这里登记，首页即可显示。
     *
     * 列的是路由对象而不是手写字符串：以前手写 "attendance"，考勤路由的 ID 却是
     * "new_attendance"，写进去的摘要首页永远读不到，后台每轮还都当作过期重拉一次。
     */
    internal val PUSHED_KEYS = listOf(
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
        AppRoute.DegreeProgress, // 已修 / 要求学分
    ).map { it.id }

    // ── 屁岱主动提醒用的两个游标 ────────────────────────────────────────
    // ── 屁岱主动提醒用的游标 ────────────────────────────────────────────
    //
    // 与首页摘要分开存：摘要是"现在是什么状态"，游标是"跟上次比变了没有"。
    // 混在一起会出错——摘要 7 天过期，而基线不能过期，否则过完期就又报一次"新成绩"。
    // 成绩游标在共享的 [GradeCursorStore]（后台提醒与首页刷新共用，按账号分开存）。
    private const val KEY_LATEST_NOTICE = "proactive_latest_notice"

    /** 推进成绩游标，返回这次新出分的几门；见 [GradeCursorStore.advance]。 */
    fun advanceGradeCursor(
        terms: List<com.xjtu.toolbox.jwapp.TermScore>,
        accountId: String? = AccountContext.activeAccountId,
    ): List<com.xjtu.toolbox.jwapp.ScoreItem> = GradeCursorStore.advance(terms, accountId)

    /** 当前的成绩新增数（供屁岱读取，不改变游标）。 */
    fun pendingNewScores(accountId: String? = AccountContext.activeAccountId): Int =
        GradeCursorStore.pending(accountId)

    fun setPendingNewScores(n: Int, accountId: String? = AccountContext.activeAccountId) =
        GradeCursorStore.setPending(n, accountId)


    /**
     * 记下教务处最新一条通知的标题。
     *
     * 返回值表示**是不是没见过的新通知**——屁岱只在标题变化时才提醒，
     * 否则每隔 4 小时抓一次就会把同一条通知反复推给用户。
     */
    fun putLatestNoticeTitle(
        context: Context,
        title: String,
        markUnseen: Boolean = true,
        unseenLink: String? = null,
        unseenSource: NotificationSource? = null,
    ): Boolean = runCatching {
        val prefs = context.getSharedPreferences("home_stats_cursor", Context.MODE_PRIVATE)
        val prev = prefs.getString(KEY_LATEST_NOTICE, null)
        if (prev == title) return@runCatching false
        val editor = prefs.edit().putString(KEY_LATEST_NOTICE, title)
        if (markUnseen) {
            editor.putString("proactive_notice_unseen", title)
            val link = unseenLink
            if (link.isNullOrBlank()) editor.remove("proactive_notice_unseen_link")
            else editor.putString("proactive_notice_unseen_link", link)
            editor.putString("proactive_notice_unseen_source", unseenSource?.name)
        }
        editor.apply()
        // 首次记录不算"新通知"：这是基线，报出来等于把一条老通知当新的推一次
        prev != null
    }.getOrDefault(false)

    /** 尚未提醒过的新通知标题；没有就返回 null。 */
    fun unseenNoticeTitle(context: Context): String? = runCatching {
        context.getSharedPreferences("home_stats_cursor", Context.MODE_PRIVATE)
            .getString("proactive_notice_unseen", null)
    }.getOrNull()

    /** 未读通知的原文链接；没有就返回 null，气泡退回打开通知列表。 */
    fun unseenNoticeLink(context: Context): String? = runCatching {
        context.getSharedPreferences("home_stats_cursor", Context.MODE_PRIVATE)
            .getString("proactive_notice_unseen_link", null)
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** 未读通知是哪个来源发的；旧版本没存，返回 null。 */
    fun unseenNoticeSource(context: Context): NotificationSource? = runCatching {
        val name = context.getSharedPreferences("home_stats_cursor", Context.MODE_PRIVATE)
            .getString("proactive_notice_unseen_source", null)
        NotificationSource.entries.firstOrNull { it.name == name }
    }.getOrNull()

    /** 提醒已经冒过，清掉待提醒标记，避免重复推同一条。 */
    fun clearUnseenNotice(context: Context) {
        runCatching {
            context.getSharedPreferences("home_stats_cursor", Context.MODE_PRIVATE)
                .edit()
                .remove("proactive_notice_unseen")
                .remove("proactive_notice_unseen_link")
                .remove("proactive_notice_unseen_source")
                .apply()
        }
    }

    suspend fun collect(context: Context, termCode: String?, includeFailureNotices: Boolean = true): Map<String, HomeStat> =
        withContext(Dispatchers.IO) {
            val cache = DataCache(context)
            val out = LinkedHashMap<String, HomeStat>()

            // 各功能页推送的摘要（主要来源）
            PUSHED_KEYS.forEach { k -> readPushed(cache, k, includeFailureNotices)?.let { out[k] = it } }

            // ── 图书馆：用本机真实锚点实时计算待签到 / 暂离倒计时，外部操作仅显示「上次查到 HH:mm」 ──
            runCatching {
                val fact = com.xjtu.toolbox.library.LibrarySeatStore.load(context)?.takeIf { it.active }
                    ?: return@runCatching
                val timer = com.xjtu.toolbox.library.LibrarySeatStore.loadTimer(context)
                    ?.takeIf { it.seatId == fact.seat }
                val detail = when {
                    timer != null -> {
                        val countdown = com.xjtu.toolbox.library.LibraryCountdownRules.summaryText(
                            timer,
                            System.currentTimeMillis(),
                        )
                        listOfNotNull(fact.area.takeIf { it.isNotBlank() }, countdown).joinToString(" · ")
                    }
                    else -> listOfNotNull(
                        fact.area.takeIf { it.isNotBlank() },
                        fact.status.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifBlank { null }
                }
                out[AppRoute.Library.id] = HomeStat(fact.seat, detail)
            }

            // 前台刷新只写独立余额；按月保存的流水快照可能还停在上次打开校园卡时。
            val account = AccountContext.activeAccountId
            val snap = runCatching { com.xjtu.toolbox.card.CampusCardCache.load(context, account) }.getOrNull()
            val prefs = com.xjtu.toolbox.card.CampusCardCache.cardPrefs(context, account)
            com.xjtu.toolbox.card.cardBalance(prefs.getFloat("card_balance_cache", Float.NaN), snap)?.let { balance ->
                val transactions = snap?.transactions.orEmpty()
                val last = transactions.firstOrNull()
                out[AppRoute.CampusCard.id] = HomeStat(
                    "¥%.2f".format(balance),
                    when {
                        balance < 20.0 -> AppStrings.current.homeCardLowBalance
                        last != null -> AppStrings.current.homeCardLastTx(last.merchant.take(8), "%+.2f".format(last.amount))
                        else -> AppStrings.current.homeCardBalance
                    },
                    lines = transactions.take(4).map { t -> HomeLine("${t.merchant.take(10)}  ${"%+.2f".format(t.amount)}") },
                )
            }

            if (!termCode.isNullOrBlank()) out.putAll(HomeScheduleStats.of(cache, termCode))
            withDetailLines(context, cache, out)
            if (includeFailureNotices) withVerificationNotices(context, account, out)

            out
        }

    /** 用户一完成验证提示就撤掉，不等下一轮刷新。 */
    private fun withVerificationNotices(context: Context, account: String?, out: MutableMap<String, HomeStat>) {
        val pending = HomeStatsRefresher.loginRoutes.filter { isVerificationPending(context, it, account) }
        if (pending.isEmpty() || !com.xjtu.toolbox.auth.CasGate.needsVerification(account)) return
        pending.forEach { out[it.id] = verificationHomeStat(out[it.id]) }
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
    private suspend fun withDetailLines(context: Context, cache: DataCache, out: MutableMap<String, HomeStat>) {
        runCatching {
            val notices = com.xjtu.toolbox.widget.NoticeWidgetStore.read(context).entries.take(4)
            val newest = notices.firstOrNull() ?: return@runCatching
            val today = com.xjtu.toolbox.util.todayOnCampus()
            // 来源单独放在说明里，不占标题的宽度；窄卡（badge）不写
            val lines = notices.map { HomeLine(it.shortTitle(today), it.link, it.labelledSource?.displayName, badge = "") }
            // 大字和第一条明细是同一句，大卡据此只画一遍
            out[AppRoute.Notification.id] = HomeStat(
                lines.first().text,
                newest.source?.takeIf { newest.labelledSource == null }?.displayName ?: AppStrings.current.homeNoticeLatestSelected,
                lines,
            )
        }
        runCatching {
            val books = com.xjtu.toolbox.data.AppDatabase.getInstance(context).jiaocai1ShelfDao().homePreview()
            val count = books.firstOrNull()?.bookCount ?: return@runCatching
            out.lines(AppRoute.Jiaocai.id, AppStrings.current.homeBookshelfCount(count), AppStrings.current.homeBookshelfLabel,
                books.map { b ->
                    HomeLine(b.title + if (b.totalPages > 0 && b.lastReadIndex > 0) AppStrings.current.homeBookshelfProgress(b.lastReadIndex + 1, b.totalPages) else "")
                })
        }
        runCatching {
            val data = cache.readStale<com.xjtu.toolbox.yellowpage.YellowPageData>(com.xjtu.toolbox.yellowpage.YellowPageApi.CACHE_KEY)
                ?: return@runCatching
            val common = listOf("保卫处", "校医院", "教务处", "学生处", "后勤") // l10n-ignore
            val picks = common.mapNotNull { name ->
                data.departments.firstOrNull { name in it.name && it.phoneItems.isNotEmpty() }
            }.distinct().ifEmpty { data.departments.filter { it.phoneItems.isNotEmpty() }.take(4) }
            out.lines(AppRoute.YellowPage.id, "", null,
                picks.map { d -> HomeLine(d.name, "tel:" + d.dialNumber(d.phoneItems.first()), d.phoneItems.first().withXianAreaCode()) })
        }
        val games = com.xjtu.toolbox.game.GameStore.recentRoutes().mapNotNull { id ->
            com.xjtu.toolbox.game.GameStore.titles[id]?.let { HomeLine(it, "app:$id", com.xjtu.toolbox.game.GameStore.summary(id)) }
        }
        if (games.isNotEmpty()) out[AppRoute.Games.id] = HomeStat(AppStrings.current.homeGamesContinue(games.first().text), AppStrings.current.homeGamesRecent, games)
        withScheduleLines(context, cache, out)
    }

    private fun withScheduleLines(context: Context, cache: DataCache, out: MutableMap<String, HomeStat>) {
        val today = com.xjtu.toolbox.util.todayOnCampus()
        // 和桌面小组件同一口径：教务课 + 自建日程，周次只在学期内给数字
        val agenda = com.xjtu.toolbox.schedule.LocalAgenda.load(context)
        val week = agenda?.weekOf(today)
        val calendarKey = AppRoute.SchoolCalendar.id
        val calendar = out[calendarKey]
        out[calendarKey] = calendar?.let {
            if (week != null && week > 0) it.copy(value = AppStrings.current.homeWeekLabel(week)) else it
        } ?: HomeStat(
            week?.takeIf { it > 0 }?.let { AppStrings.current.homeWeekLabel(it) } ?: AppStrings.current.homeMonthDay(today.monthNumber, today.dayOfMonth),
            AppStrings.current.homeMonthDay(today.monthNumber, today.dayOfMonth) + " · " + com.xjtu.toolbox.util.weekdayXingqiZh(today.dayOfWeek.isoDayNumber),
        )
        runCatching {
            val holidays = com.xjtu.toolbox.schedule.HolidayApi.peekCached(DataCache(context))
            // 假期表逐日展开，只取每段的第一天
            val starts = holidays.keys.sorted().filter { d ->
                d > today && holidays[d.minus(1, kotlinx.datetime.DateTimeUnit.DAY)] != holidays[d]
            }.take(3)
            val lines = starts.map { d ->
                val days = (d.toEpochDays() - today.toEpochDays()).toInt()
                AppStrings.current.homeHolidayCountdown(holidays[d].orEmpty(), d.monthNumber, d.dayOfMonth, days)
            }
            if (calendar?.lines.isNullOrEmpty()) out.lines(calendarKey, "", AppStrings.current.homeNextHoliday, lines.map { HomeLine(it) })
        }
        runCatching {
            val agenda = agenda ?: return@runCatching
            agenda.start ?: return@runCatching
            val key = AppRoute.Schedule.id
            HomeScheduleStats.withToday(out[key], agenda, com.xjtu.toolbox.util.nowOnCampus())?.let { out[key] = it }
        }
    }
}
