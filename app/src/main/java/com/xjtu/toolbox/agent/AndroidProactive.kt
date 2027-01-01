package com.xjtu.toolbox.agent

import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.card.CampusCardCache
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.home.HomeSignals
import com.xjtu.toolbox.notification.GradeCursorStore
import com.xjtu.toolbox.notification.UnseenNotice
import com.xjtu.toolbox.schedule.HolidayApi
import com.xjtu.toolbox.schedule.LocalAgenda
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleDiff
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.cachedExams
import com.xjtu.toolbox.schedule.scheduleDiffStore
import com.xjtu.toolbox.util.CampusZoneId
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import java.time.Duration
import java.time.LocalDateTime

/** 安卓上小岱知道的事：校园卡、成绩、通知、图书馆、考勤、加餐券、课表都有。 */
internal class AndroidProactiveSource(private val context: Context) : ProactiveSource {

    override val tellsAppFeatures get() = true

    override suspend fun signals(): ProactiveSignals {
        val focus = HomeSignals.scheduleReminder
        val now = nowOnCampus()
        val exams = withContext(Dispatchers.IO) { cachedExams(DataCache(context)) }
        return ProactiveSignals(
            balance = CampusCardCache.cardPrefs(context).getFloat("card_balance_cache", -1f).takeIf { it >= 0f }?.toDouble(),
            nextCourseName = focus?.name,
            minutesToClass = focus?.let { Duration.between(LocalDateTime.now(CampusZoneId), it.startAt).toMinutes() },
            newGradeCount = GradeCursorStore.pending(),
            latestNotice = UnseenNotice.title(context),
            latestNoticeLink = UnseenNotice.link(context),
            latestNoticeSource = UnseenNotice.source(context),
            libraryPendingAction = HomeSignals.libraryUrgentAction,
            examCountdown = ExamCountdown.next(exams, now),
            scheduleChange = ScheduleDiff.pending(scheduleDiffStore()),
            attendanceAlert = HomeSignals.attendanceAlert,
            couponAlert = HomeSignals.couponAlert,
            inClass = withContext(Dispatchers.IO) {
                AgentNowFacts.classNow(now, LocalAgenda.load(context, withCustom = false, rememberCourseNames = false)) != null
            },
            examToday = ExamCountdown.anyOn(exams, now.date),
        )
    }

    override fun facts(): ChatterFacts = AndroidChatterFacts.load(context)

    override fun consumed(id: String) {
        when (id) {
            "grade" -> GradeCursorStore.setPending(0)
            "notice" -> UnseenNotice.clear(context)
            "schedule_change" -> ScheduleDiff.setPending(scheduleDiffStore(), null)
            "attendance" -> HomeSignals.attendanceAlert = null
            "coupon" -> HomeSignals.couponAlert = null
            // 清空即可，下一轮刷新会按服务端状态重填
            "library" -> HomeSignals.libraryUrgentAction = null
        }
    }
}

/**
 * 从本地缓存读出 [ChatterFacts] 要的东西。学期与周次和桌面小组件同一口径（[LocalAgenda]），
 * 但只读磁盘、不读 Room：点一下小岱就在主线程上要出气泡，不能等，所以自建日程不算在内——
 * 闲话说错一句「今天没课」的代价很小。绝不抛异常。
 */
internal object AndroidChatterFacts {

    /** [loaded] 给了就用（小岱首屏在后台线程已读过一份，含自建日程），不再读一遍。 */
    fun load(ctx: Context, today: LocalDate = todayOnCampus(), loaded: TermAgenda? = null): ChatterFacts = runCatching {
        val agenda = loaded ?: LocalAgenda.load(ctx, withCustom = false)
        ChatterFactsLoader.of(
            agenda = agenda,
            exams = agenda?.let { ScheduleCache.readExams(DataCache(ctx, AccountContext.activeAccountId), it.termCode) }.orEmpty(),
            holidays = HolidayApi.peekCached(DataCache(ctx)),
            today = today,
            installedOn = com.xjtu.toolbox.termreport.installDate(ctx),
            profile = runCatching { profile(ctx, today) }.getOrNull(),
        )
    }.getOrDefault(ChatterFacts())

    /**
     * 生日、星座、年级阶段、入学日期：都从智慧社区档案的本地缓存读（年度报告同一来源）。
     * 档案没有书院的按研究生算（书院是本科生特有的）。
     */
    private fun profile(ctx: Context, today: LocalDate): ChatterFactsLoader.Profile? {
        val p = com.xjtu.toolbox.hello.HelloProfileStore.cached(ctx) ?: return null
        fun date(raw: String) = raw.take(10).takeIf { it.length == 10 }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val birth = date(p.birthdate)
        val stage = if (p.grade in 1990..2100 && p.schoolingLen in 1..10) {
            // 九月换学年：2026 级在 2026 年 12 月是第 1 年，2027 年 9 月起是第 2 年
            val year = today.year - p.grade + if (today.month.ordinal + 1 >= 9) 1 else 0
            ChatterFacts.Stage(year, p.schoolingLen, graduate = p.academyName.isBlank())
        } else null
        return ChatterFactsLoader.Profile(
            birthday = birth,
            zodiac = birth?.let { com.xjtu.toolbox.termreport.zodiacOf(it.month.ordinal + 1, it.dayOfMonth) },
            stage = stage,
            enrolledOn = date(p.enterSchoolDate),
        )
    }
}
