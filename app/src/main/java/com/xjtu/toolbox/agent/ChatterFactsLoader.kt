package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.toJavaTime
import com.xjtu.toolbox.util.toKx
import android.content.Context
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.HolidayApi
import java.time.LocalDate

/**
 * 从本地缓存拼出 [ChatterFacts]。学期与周次和桌面小组件同一口径（[com.xjtu.toolbox.schedule.LocalAgenda]），
 * 但只读磁盘、不读 Room：点一下屁岱就在主线程上要出气泡，不能等，所以自建日程不算在内——
 * 闲话说错一句「今天没课」的代价很小。任何一步读不到就返回对应字段为空，绝不抛异常。
 */
internal object ChatterFactsLoader {

    /** [loaded] 给了就用（屁岱首屏在后台线程已读过一份，含自建日程），不再读一遍。 */
    fun load(
        ctx: Context,
        today: LocalDate = LocalDate.now(com.xjtu.toolbox.util.CampusZoneId),
        loaded: com.xjtu.toolbox.schedule.TermAgenda? = null,
    ): ChatterFacts = runCatching {
        // 首屏问候在 :feature:agent 里挑句子、拿不到 Context：展示了生日祝福就经这个钩子落盘
        val app = ctx.applicationContext
        ChatterPool.onBirthdayShown = { recordWishedToDisk(app, it) }
        val holidays = HolidayApi.peekCached(com.xjtu.toolbox.data.DataCache(ctx)).mapKeys { it.key.toJavaTime() }
        val nextHoliday = nextHoliday(holidays, today)

        val agenda = loaded ?: com.xjtu.toolbox.schedule.LocalAgenda.load(ctx, withCustom = false)

        fun coursesOn(date: LocalDate): List<CourseItem> =
            if (agenda?.start == null) emptyList() else agenda.coursesOn(date.toKx())

        ChatterFacts(
            today = coursesOn(today).map { ChatterFacts.Slot(it.courseName, it.startSection, it.endSection) },
            tomorrowFirstSection = coursesOn(today.plusDays(1)).firstOrNull()?.startSection,
            todayHoliday = holidays[today],
            nextHoliday = nextHoliday,
        ).withProfile(ctx, today)
    }.getOrDefault(ChatterFacts())

    /**
     * 两周内下一段假期的名字和距今天数。假期表是逐日展开的，只认每段假期的第一天，
     * 否则放假当中会算出「距中秋节 1 天」。
     */
    internal fun nextHoliday(holidays: Map<LocalDate, String>, today: LocalDate): Pair<String, Int>? =
        (1..14).firstNotNullOfOrNull { d ->
            val date = today.plusDays(d.toLong())
            val name = holidays[date] ?: return@firstNotNullOfOrNull null
            if (holidays[date.minusDays(1)] == name) null else name to d
        }

    /**
     * 生日、星座、年级阶段、入学日期：都从智慧社区档案的本地缓存读（年度报告同一来源）。
     * 档案没有书院的按研究生算（书院是本科生特有的）。任何一项读不到就留空，对应的句子自然落选。
     */
    private fun ChatterFacts.withProfile(ctx: Context, today: LocalDate): ChatterFacts = runCatching {
        val p = com.xjtu.toolbox.hello.HelloProfileStore.cached(ctx) ?: return this
        fun date(raw: String) = raw.take(10).takeIf { it.length == 10 }
            ?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() }
        val birth = date(p.birthdate)
        val stage = if (p.grade in 1990..2100 && p.schoolingLen in 1..10) {
            // 九月换学年：2026 级在 2026 年 12 月是第 1 年，2027 年 9 月起是第 2 年
            val year = today.year - p.grade + if (today.monthValue >= 9) 1 else 0
            ChatterFacts.Stage(year, p.schoolingLen, graduate = p.academyName.isBlank())
        } else null
        copy(
            birthday = birth,
            zodiac = birth?.let { com.xjtu.toolbox.termreport.zodiacOf(it.month.ordinal + 1, it.dayOfMonth) },
            stage = stage,
            enrolledOn = date(p.enterSchoolDate),
            birthdayWished = birthdayWished(ctx),
        )
    }.getOrDefault(this)

    private const val WISHED_PREFS = "pidai_proactive"
    private const val WISHED_KEY = "bday_wished"

    /**
     * 记下「这个账号的这一次生日已经祝过了」：值是「账号|那一次生日的日期」。
     * 自动气泡、点一下回话、首屏问候展示了生日祝福都调这里，三处共用一份，不靠最近说过的句子去重。
     */
    fun recordBirthdayWished(ctx: Context, birthday: kotlinx.datetime.LocalDate) {
        ChatterPool.markBirthdayWished(birthday)
        ctx.getSharedPreferences(WISHED_PREFS, Context.MODE_PRIVATE).edit()
            .putString(wishedKey(), birthday.toString()).apply()
    }

    private fun recordWishedToDisk(ctx: Context, birthday: kotlinx.datetime.LocalDate) {
        ctx.getSharedPreferences(WISHED_PREFS, Context.MODE_PRIVATE).edit()
            .putString(wishedKey(), birthday.toString()).apply()
    }

    /** 每个账号一条：A、B 轮流登录时互不覆盖。 */
    private fun wishedKey() = WISHED_KEY + "_" + com.xjtu.toolbox.account.AccountContext.activeAccountId.orEmpty()

    private fun birthdayWished(ctx: Context): kotlinx.datetime.LocalDate? {
        val raw = ctx.getSharedPreferences(WISHED_PREFS, Context.MODE_PRIVATE).getString(wishedKey(), null) ?: return null
        return runCatching { kotlinx.datetime.LocalDate.parse(raw) }.getOrNull()
    }
}
