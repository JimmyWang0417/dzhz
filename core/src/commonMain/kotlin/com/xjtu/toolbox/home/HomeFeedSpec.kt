package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.judge.JudgeStatus
import com.xjtu.toolbox.nav.AppRoute

private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE

/** 两端只绑定各自的数据源。站点、默认有效期和动态有效期随卡片一起定义。 */
enum class HomeFeedSpec(
    val route: AppRoute,
    val ttlMs: Long,
    val loginType: LoginType? = null,
) {
    NOTICES(AppRoute.Notification, HomeRefreshPolicy.NOTICES_MS),
    EMPTY_ROOM(AppRoute.EmptyRoom, PublicHomeCards.ROOM_MS),
    BUS(AppRoute.CampusBus, PublicHomeCards.BUS_MS),
    YELLOW_PAGE(AppRoute.YellowPage, PublicHomeCards.YELLOW_PAGE_MS),
    CALENDAR(AppRoute.SchoolCalendar, PublicHomeCards.CALENDAR_MS),
    TERM_REPORT(AppRoute.TermReport, DAY),
    COMMUNITY(AppRoute.Community, CommunityHome.TTL_MS),
    CAMPUS_CARD(AppRoute.CampusCard, 30 * MINUTE, LoginType.CAMPUS_CARD),
    ATTENDANCE(AppRoute.Attendance, 2 * DAY, LoginType.ATTENDANCE),
    FITNESS(AppRoute.Fitness, 120 * MINUTE, LoginType.FITNESS),
    SCORES(AppRoute.JwappScore, DAY, LoginType.JWAPP),
    LIBRARY(AppRoute.Library, LIBRARY_REFRESH_MS, LoginType.LIBRARY),
    LMS(AppRoute.Lms(), HomeRefreshPolicy.LMS_MS, LoginType.LMS),
    JUDGE(AppRoute.Judge, JudgeStatus.TTL_MS, LoginType.QMS),
    CHECKINS(AppRoute.Iclassface, CheckinHome.TTL_MS, LoginType.ICLASSFACE),
    COUPON(AppRoute.Coupon, CouponHome.TTL_MS, LoginType.COUPON),
    DEGREE(AppRoute.DegreeProgress, DAY, LoginType.JWXT);

    fun dynamicInterval(account: () -> String?): (() -> Long)? =
        if (this == LIBRARY) ({ libraryRefreshInterval(account()) }) else null
}
