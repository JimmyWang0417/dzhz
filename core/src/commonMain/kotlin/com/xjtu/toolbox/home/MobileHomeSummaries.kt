package com.xjtu.toolbox.home

import com.xjtu.toolbox.coupon.CouponPageSummary
import com.xjtu.toolbox.coupon.CouponSummary
import com.xjtu.toolbox.game.GameStore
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
}
