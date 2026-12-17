package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.toJavaTime
import com.xjtu.toolbox.util.toKx
import android.content.Context
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.HolidayApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.TermAgenda
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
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
        ChatterPool.onOnceShown = { recordOnceToDisk(app, it) }
        val holidays = HolidayApi.peekCached(com.xjtu.toolbox.data.DataCache(ctx)).mapKeys { it.key.toJavaTime() }
        val nextHoliday = nextHoliday(holidays, today)

        val agenda = loaded ?: com.xjtu.toolbox.schedule.LocalAgenda.load(ctx, withCustom = false)

        fun coursesOn(date: LocalDate): List<CourseItem> =
            if (agenda?.start == null) emptyList() else agenda.coursesOn(date.toKx())

        val term = agenda?.let { termFacts(it, today.toKx()) }
        val examRows = agenda?.let { exams(ctx, it.termCode) }.orEmpty()
        val installedOn = com.xjtu.toolbox.termreport.installDate(ctx)
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        ChatterFacts(
            today = coursesOn(today).map { ChatterFacts.Slot(it.courseName, it.startSection, it.endSection) },
            tomorrowFirstSection = coursesOn(today.plusDays(1)).firstOrNull()?.startSection,
            todayHoliday = holidays[today],
            nextHoliday = nextHoliday,
            exams = examRows.mapNotNull { it.second },
            undatedExams = examRows.any { it.second == null },
            termFinalFrom = agenda?.let(::finalWeeksFrom),
            termFirstCourse = term?.firstCourse,
            lastSessionToday = term?.lastToday.orEmpty(),
            earlyEightsThisWeek = term?.earlyEights ?: 0,
            installedOn = installedOn,
            daysSinceLastOpen = prefs.getInt(GAP_KEY, 0).takeIf { prefs.getString(GAP_ON_KEY, null) == today.toString() },
            // 气泡、点一下回话展示过闲话就会记进「最近说过」并写下时间戳。首屏问候不记这两样，
            // 关了气泡的老用户也会两样都没有，所以还要求是这两天才装上的
            firstChatter = prefs.getString("chatter_recent", null).isNullOrEmpty() &&
                prefs.getLong("shown_chatter_at", 0L) == 0L &&
                installedOn != null && today.toKx().toEpochDays() - installedOn.toEpochDays() in 0L..2L,
            onceShown = prefs.getStringSet(ONCE_KEY, null).orEmpty(),
        ).withProfile(ctx, today)
    }.getOrDefault(ChatterFacts())

    /** 每场考试连同解析结果；日期认不出的第二项为 null（还没排时间的场次，算「后面还有」）。 */
    private fun exams(ctx: Context, termCode: String): List<Pair<com.xjtu.toolbox.schedule.ExamItem, ChatterFacts.Exam?>> {
        val cache = com.xjtu.toolbox.data.DataCache(ctx, com.xjtu.toolbox.account.AccountContext.activeAccountId)
        return ScheduleCache.readExams(cache, termCode).orEmpty().map { e ->
            val date = ExamCountdown.parseDate(e.examDate) ?: return@map e to null
            e to ChatterFacts.Exam(
                name = e.courseName.ifBlank { e.courseCode }.trim(),
                date = date,
                start = ExamCountdown.startTimeOf(e),
                end = ExamCountdown.endTimeOf(e),
                place = e.location.trim(),
            )
        }
    }

    internal data class TermFacts(val firstCourse: String?, val lastToday: List<String>, val earlyEights: Int)

    /**
     * 本学期第一个有课的日子、今天上最后一次的课、本周几天有早八。只看教务课：
     * 自建日程不是「这学期的课」。在学期范围内逐日查 [TermAgenda.coursesOn]，放假停的课不算。
     */
    internal fun termFacts(agenda: TermAgenda, today: kotlinx.datetime.LocalDate): TermFacts {
        fun school(d: kotlinx.datetime.LocalDate) = agenda.coursesOn(d).filter { !it.isUserCreated }
        // 没有开学日期时 coursesOn 不分周次给出整学期的课，这三样都说不准，一句都不说
        val start = agenda.start ?: return TermFacts(null, emptyList(), 0)
        val monday = today.minus(today.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
        val earlyEights = (0..6).count { d -> school(monday.plus(d, DateTimeUnit.DAY)).any { it.startSection == 1 } }
        val first = start.minus(start.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
        val classDays = (0 until agenda.totalWeeks * 7)
            .map { first.plus(it, DateTimeUnit.DAY) }
            .associateWith(::school)
            .filterValues { it.isNotEmpty() }
        val todays = classDays[today].orEmpty()
        val firstCourse = todays.firstOrNull()?.courseName?.takeIf { classDays.keys.first() == today }
        val lastToday = todays.map { it.courseName }.distinct().filter { name ->
            val days = classDays.filterValues { cs -> cs.any { it.courseName == name } }.keys
            days.size >= 2 && days.last() == today
        }
        return TermFacts(firstCourse, lastToday, earlyEights)
    }

    /** 学期最后三周（含排在教学周之后的考试周）的第一天；没有开学日期为 null。 */
    internal fun finalWeeksFrom(agenda: TermAgenda): kotlinx.datetime.LocalDate? {
        val start = agenda.start ?: return null
        val monday = start.minus(start.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
        return monday.plus((agenda.totalWeeks - 3).coerceAtLeast(0) * 7, DateTimeUnit.DAY)
    }

    /**
     * 回到前台时调用：今天第一次打开就记下距上次打开隔了几天（[ChatterFacts.daysSinceLastOpen] 当天读它）。
     * 上次的日期比今天还晚（时钟拨过）就只更新日期，不算间隔。
     */
    fun recordOpen(ctx: Context, today: LocalDate = LocalDate.now(com.xjtu.toolbox.util.CampusZoneId)) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getString(LAST_OPEN_KEY, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (last == today) return
        val e = prefs.edit().putString(LAST_OPEN_KEY, today.toString())
        if (last != null && last < today) {
            e.putInt(GAP_KEY, java.time.temporal.ChronoUnit.DAYS.between(last, today).toInt())
                .putString(GAP_ON_KEY, today.toString())
        }
        e.apply()
    }

    /** 只说一次的句子展示了：本进程记一笔并落盘（自动气泡、点一下回话走这里，首屏问候经 [ChatterPool.onOnceShown]）。 */
    fun recordOnce(ctx: Context, key: String) {
        ChatterPool.markOnceShown(key)
        recordOnceToDisk(ctx, key)
    }

    private fun recordOnceToDisk(ctx: Context, key: String) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next = prefs.getStringSet(ONCE_KEY, null).orEmpty() + key
        prefs.edit().putStringSet(ONCE_KEY, next).apply()
    }

    private const val PREFS = "pidai_proactive"
    private const val LAST_OPEN_KEY = "last_open_day"
    private const val GAP_KEY = "open_gap_days"
    private const val GAP_ON_KEY = "open_gap_on"
    private const val ONCE_KEY = "chatter_once"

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
