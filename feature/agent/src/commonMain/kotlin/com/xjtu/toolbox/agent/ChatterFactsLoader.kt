package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** 把各端从本机缓存读出来的课表、考试、假期、档案拼成 [ChatterFacts]，并记着哪些话说过。读不到的留空，对应的句子自然落选。 */
object ChatterFactsLoader {

    /** 智慧社区档案里用得上的几项。 */
    class Profile(val birthday: LocalDate?, val zodiac: String?, val stage: ChatterFacts.Stage?, val enrolledOn: LocalDate?)

    fun of(
        agenda: TermAgenda?,
        exams: List<ExamItem>,
        holidays: Map<LocalDate, String>,
        today: LocalDate = todayOnCampus(),
        installedOn: LocalDate? = null,
        profile: Profile? = null,
    ): ChatterFacts {
        // 首屏问候自己挑句子：展示了生日祝福、只说一次的话，经这两个钩子落盘
        ChatterPool.onBirthdayShown = ::saveWished
        ChatterPool.onOnceShown = ::saveOnce

        fun coursesOn(date: LocalDate) = if (agenda?.start == null) emptyList() else agenda.coursesOn(date)

        val term = agenda?.let { termFacts(it, today) }
        val examRows = exams.map(::examOf)
        return ChatterFacts(
            today = coursesOn(today).map { ChatterFacts.Slot(it.courseName, it.startSection, it.endSection) },
            tomorrowFirstSection = coursesOn(today.plus(1, DateTimeUnit.DAY)).firstOrNull()?.startSection,
            todayHoliday = holidays[today],
            nextHoliday = nextHoliday(holidays, today),
            exams = examRows.filterNotNull(),
            undatedExams = examRows.any { it == null },
            termFinalFrom = agenda?.let(::finalWeeksFrom),
            termFirstCourse = term?.firstCourse,
            lastSessionToday = term?.lastToday.orEmpty(),
            earlyEightsThisWeek = term?.earlyEights ?: 0,
            installedOn = installedOn,
            daysSinceLastOpen = prefs.getInt(GAP_KEY, 0).takeIf { prefs.getString(GAP_ON_KEY) == today.toString() },
            // 气泡、点一下回话展示过闲话就会记进「最近说过」并写下时间戳。首屏问候不记这两样，
            // 关了气泡的老用户也会两样都没有，所以还要求是这两天才装上的
            firstChatter = prefs.getString("chatter_recent").isNullOrEmpty() &&
                prefs.getLong("shown_chatter_at", 0L) == 0L &&
                installedOn != null && installedOn.daysUntil(today) in 0..2,
            onceShown = prefs.getStringSet(ONCE_KEY).orEmpty(),
            birthday = profile?.birthday,
            zodiac = profile?.zodiac,
            stage = profile?.stage,
            enrolledOn = profile?.enrolledOn,
            birthdayWished = if (profile == null) null else birthdayWished(),
        )
    }

    /** 日期认不出为 null（还没排时间的场次，算「后面还有」）。 */
    private fun examOf(e: ExamItem): ChatterFacts.Exam? = ExamCountdown.parseDate(e.examDate)?.let { date ->
        ChatterFacts.Exam(
            name = e.courseName.ifBlank { e.courseCode }.trim(),
            date = date,
            start = ExamCountdown.startTimeOf(e),
            end = ExamCountdown.endTimeOf(e),
            place = e.location.trim(),
        )
    }

    internal data class TermFacts(val firstCourse: String?, val lastToday: List<String>, val earlyEights: Int)

    /**
     * 本学期第一个有课的日子、今天上最后一次的课、本周几天有早八。只看教务课：
     * 自建日程不是「这学期的课」。在学期范围内逐日查 [TermAgenda.coursesOn]，放假停的课不算。
     */
    internal fun termFacts(agenda: TermAgenda, today: LocalDate): TermFacts {
        fun school(d: LocalDate) = agenda.coursesOn(d).filter { !it.isUserCreated }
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
    internal fun finalWeeksFrom(agenda: TermAgenda): LocalDate? {
        val start = agenda.start ?: return null
        val monday = start.minus(start.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
        return monday.plus((agenda.totalWeeks - 3).coerceAtLeast(0) * 7, DateTimeUnit.DAY)
    }

    /**
     * 回到前台时调用：今天第一次打开就记下距上次打开隔了几天（[ChatterFacts.daysSinceLastOpen] 当天读它）。
     * 上次的日期比今天还晚（时钟拨过）就只更新日期，不算间隔。
     */
    fun recordOpen(today: LocalDate = todayOnCampus()) {
        val last = prefs.getString(LAST_OPEN_KEY)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (last == today) return
        prefs.putString(LAST_OPEN_KEY, today.toString())
        if (last != null && last < today) {
            prefs.putInt(GAP_KEY, last.daysUntil(today))
            prefs.putString(GAP_ON_KEY, today.toString())
        }
    }

    /** 只说一次的句子展示了：本进程记一笔并落盘（自动气泡、点一下回话走这里，首屏问候经 [ChatterPool.onOnceShown]）。 */
    fun recordOnce(key: String) {
        ChatterPool.markOnceShown(key)
        saveOnce(key)
    }

    private fun saveOnce(key: String) = prefs.putStringSet(ONCE_KEY, prefs.getStringSet(ONCE_KEY).orEmpty() + key)

    /**
     * 两周内下一段假期的名字和距今天数。假期表是逐日展开的，只认每段假期的第一天，
     * 否则放假当中会算出「距中秋节 1 天」。
     */
    internal fun nextHoliday(holidays: Map<LocalDate, String>, today: LocalDate): Pair<String, Int>? =
        (1..14).firstNotNullOfOrNull { d ->
            val date = today.plus(d, DateTimeUnit.DAY)
            val name = holidays[date] ?: return@firstNotNullOfOrNull null
            if (holidays[date.minus(1, DateTimeUnit.DAY)] == name) null else name to d
        }

    /**
     * 记下「这个账号的这一次生日已经祝过了」：值是那一次生日的日期，每个账号一条，轮流登录时互不覆盖。
     * 自动气泡、点一下回话、首屏问候展示了生日祝福都调这里，三处共用一份，不靠最近说过的句子去重。
     */
    fun recordBirthdayWished(birthday: LocalDate) {
        ChatterPool.markBirthdayWished(birthday)
        saveWished(birthday)
    }

    private fun saveWished(birthday: LocalDate) = prefs.putString(wishedKey(), birthday.toString())

    private fun wishedKey() = "bday_wished_" + AccountContext.activeAccountId.orEmpty()

    private fun birthdayWished(): LocalDate? =
        prefs.getString(wishedKey())?.let { raw -> runCatching { LocalDate.parse(raw) }.getOrNull() }

    /** 和 [ProactiveRules] 用同一份存储。 */
    private val prefs get() = keyValueStore("pidai_proactive")
    private const val LAST_OPEN_KEY = "last_open_day"
    private const val GAP_KEY = "open_gap_days"
    private const val GAP_ON_KEY = "open_gap_on"
    private const val ONCE_KEY = "chatter_once"
}
