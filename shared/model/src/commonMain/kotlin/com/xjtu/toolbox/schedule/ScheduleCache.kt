package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.sync.Mutex
import kotlinx.datetime.LocalDate

/**
 * 课表 / 考试 / 教材 / 学期的本地缓存，键名集中在这里。
 * 学期内的数据按 90 天过期：永不过期会让上学期的课表在开学后一直留着。
 * 存进 `start_date_<学期>` 的是 ISO 文本，序列化走 `AppJson` ⇒ 老缓存逐字节可读。
 */
object ScheduleCache {
    /** 日程页和首页后台补课表共用，避免原始课表和过滤结果交错写入。 */
    val courseWriteMutex = Mutex()

    // 首页只补缺项。和日程页的刷新写入串行，避免检查缺项后覆盖刚刷新的结果。
    private val supplementLock = Any()

    /** 学期内数据的 TTL（90 天），足以覆盖最长学期；过期后自然重新拉新学期数据。 */
    const val TERM_TTL_MS = 90L * 24 * 60 * 60 * 1000L
    private const val FOREVER = Long.MAX_VALUE

    /**
     * 「当前学期」：教务给的本学期。「上次看的学期」在翻历史学期时会被改写，
     * 要「本学期」的地方一律读这个键。
     */
    private const val CURRENT_TERM_KEY = "schedule_current_term"
    private const val CONFIRMED_TERM_KEY = "schedule_confirmed_term"
    private const val LAST_TERM_KEY = "schedule_last_term"
    private const val TERM_LIST_KEY = "schedule_term_list"
    const val HOLIDAY_KEY = "holiday_dates"

    fun optimizedScheduleKey(termCode: String): String = "schedule_optimized_$termCode"
    fun textbookKey(termCode: String): String = "schedule_textbooks_$termCode"

    /** 未剔除节假日的课表键。`:app` 的桌面小组件按它直接读原始 JSON（`cache.get("schedule_$term")`），改名等于让小组件读不到。 */
    fun rawKey(termCode: String) = "schedule_$termCode"

    fun examsKey(termCode: String) = "exams_$termCode"
    private fun startKey(termCode: String) = "start_date_$termCode"
    private fun weeksKey(termCode: String) = "term_weeks_$termCode"

    private val fixedTimetableKeys = setOf(HOLIDAY_KEY, CURRENT_TERM_KEY, LAST_TERM_KEY, TERM_LIST_KEY, ScheduleTermStore.CACHE_KEY)
    private val termSuffix = Regex("""[0-9]{4}-[0-9]{4}-[0-9]{1,2}$""")

    /** Only the timetable family may go into the portable offline schedule file. */
    fun isTimetableKey(key: String): Boolean {
        if (key in fixedTimetableKeys) return true
        val term = termSuffix.find(key)?.value ?: return false
        return key == rawKey(term) || key == optimizedScheduleKey(term) ||
            key == startKey(term) || key == weeksKey(term) || key == examsKey(term) ||
            key == textbookKey(term) || key == creditsKey(term) || key == unscheduledKey(term) ||
            key == dismissedNudgeKey(term)
    }

    private fun creditsKey(termCode: String) = "credits_$termCode"
    private fun unscheduledKey(termCode: String) = "unscheduled_$termCode"
    fun dismissedNudgeKey(termCode: String) = "dismissed_$termCode"

    /** 按类型读一个键；过期、不存在、或读不回来（旧格式损坏）都返回 null。 */
    private inline fun <reified T> ScheduleCacheStore.read(key: String, ttlMs: Long): T? = readAs(key, ttlMs)

    private inline fun <reified T> ScheduleCacheStore.write(key: String, value: T) =
        writeJson(key, AppJson.encodeToString(value))

    /** [confirmed]：教务明确返回的，不是按日期推的。 */
    fun writeCurrentTerm(cache: ScheduleCacheStore, termCode: String, confirmed: Boolean = false) {
        if (termCode.isBlank()) return
        // Invalidate at the change, keeping the first frame a single cache read.
        runCatching {
            if (storedCurrentTerm(cache) != termCode) cache.dropJson(HOME_STATS_SNAPSHOT_KEY)
        }
        runCatching { cache.write(CURRENT_TERM_KEY, termCode) }
        if (confirmed) runCatching { cache.write(CONFIRMED_TERM_KEY, termCode) }
    }

    private fun storedCurrentTerm(cache: ScheduleCacheStore): String? =
        cache.read<String>(CURRENT_TERM_KEY, FOREVER)?.takeIf { it.isNotBlank() }

    /** 老版本升级上来还没打开过日程页时这个键是空的，依次退回上次看的学期、学期列表第一个。 */
    fun readCurrentTerm(cache: ScheduleCacheStore): String? =
        storedCurrentTerm(cache)
            ?: readLastTerm(cache)
            ?: readTermList(cache).firstOrNull()

    /**
     * 教务确认过、且现在仍是当前学期的那个；没有就是 null，不拿上次看的或按日期推的学期顶替。
     * 会改用户数据的地方（写系统日历）用这个。
     */
    fun readConfirmedCurrentTerm(cache: ScheduleCacheStore): String? =
        storedCurrentTerm(cache)?.takeIf { it == cache.read<String>(CONFIRMED_TERM_KEY, FOREVER) }

    fun readLastTerm(cache: ScheduleCacheStore): String? = cache.read<String>(LAST_TERM_KEY, FOREVER)?.takeIf { it.isNotBlank() }
    fun writeLastTerm(cache: ScheduleCacheStore, termCode: String) { runCatching { cache.write(LAST_TERM_KEY, termCode) } }

    fun readTermList(cache: ScheduleCacheStore): List<String> = cache.read<List<String>>(TERM_LIST_KEY, FOREVER).orEmpty()
    fun writeTermList(cache: ScheduleCacheStore, terms: List<String>) { runCatching { cache.write(TERM_LIST_KEY, terms) } }

    fun readStartDate(cache: ScheduleCacheStore, termCode: String): LocalDate? =
        cache.read<String>(startKey(termCode), FOREVER)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** [weeks] 是教务给的学期总周数，和开学日期一起查到，一起存。 */
    fun writeStartDate(cache: ScheduleCacheStore, termCode: String, date: LocalDate, weeks: Int? = null) {
        runCatching { cache.write(startKey(termCode), date.toString()) }
        if (weeks != null && weeks > 0) runCatching { cache.write(weeksKey(termCode), weeks) }
    }

    /** 当前学期今天的教学周，不在教学周内为 0；没有学期或开学日缓存时 null。总周数见 [totalWeeks]，也算不出时只看是否已开学。 */
    fun currentWeek(cache: ScheduleCacheStore, today: LocalDate = todayOnCampus()): Int? {
        val term = readCurrentTerm(cache) ?: return null
        val start = readStartDate(cache, term) ?: return null
        val week = TermWeeks.weekOf(start, today)
        val total = totalWeeks(cache, term, readCourses(cache, term, rememberCourseNames = false).orEmpty())
        return if (week >= 1 && (total <= 0 || week <= total)) week else 0
    }

    /** 见 [TermWeeks.total]。 */
    fun totalWeeks(cache: ScheduleCacheStore, termCode: String, courses: List<CourseItem>): Int =
        TermWeeks.total(cache.read<Int>(weeksKey(termCode), FOREVER) ?: 0, courses)

    fun readExams(cache: ScheduleCacheStore, termCode: String, ttlMs: Long = FOREVER): List<ExamItem>? =
        cache.read<List<ExamItem>>(examsKey(termCode), ttlMs)

    fun writeExams(cache: ScheduleCacheStore, termCode: String, exams: List<ExamItem>, onlyIfMissing: Boolean = false) {
        synchronizedBlock(supplementLock) {
            if (!onlyIfMissing || readExams(cache, termCode) == null) {
                runCatching { cache.write(examsKey(termCode), exams) }
            }
        }
    }

    /** 课程号 → 学分（课表接口不给，另外查来的，见 [JwxtScheduleSource.courseCredits]）；学分不会变，长期有效。 */
    fun readCredits(cache: ScheduleCacheStore, termCode: String): Map<String, Double> =
        cache.read<Map<String, Double>>(creditsKey(termCode), FOREVER).orEmpty()

    fun writeCredits(cache: ScheduleCacheStore, termCode: String, credits: Map<String, Double>) {
        runCatching { cache.write(creditsKey(termCode), credits) }
    }

    fun readUnscheduled(cache: ScheduleCacheStore, termCode: String): List<UnscheduledCourse> =
        cache.read<List<UnscheduledCourse>>(unscheduledKey(termCode), FOREVER).orEmpty()

    fun writeUnscheduled(cache: ScheduleCacheStore, termCode: String, courses: List<UnscheduledCourse>) {
        runCatching { cache.write(unscheduledKey(termCode), courses) }
    }

    fun readOptimizedCourses(cache: ScheduleCacheStore, termCode: String, ttlMs: Long = TERM_TTL_MS): List<CourseItem>? =
        if (termCode.isBlank()) null
        else cache.read<List<CourseItem>>(optimizedScheduleKey(termCode), ttlMs)

    fun writeOptimizedCourses(cache: ScheduleCacheStore, termCode: String, courses: List<CourseItem>) {
        if (termCode.isNotBlank()) runCatching { cache.write(optimizedScheduleKey(termCode), courses) }
    }

    /** 来源给的课表（未剔除节假日），变更检测、封存判断用。 */
    fun readRawCourses(cache: ScheduleCacheStore, termCode: String, ttlMs: Long = TERM_TTL_MS): List<CourseItem>? =
        if (termCode.isBlank()) null
        else cache.read<List<CourseItem>>(rawKey(termCode), ttlMs)

    fun writeRawCourses(cache: ScheduleCacheStore, termCode: String, courses: List<CourseItem>) {
        if (termCode.isNotBlank()) runCatching { cache.write(rawKey(termCode), courses) }
    }

    /**
     * 一份刚从网络取到的整学期课表落盘：原样一份（变更检测用）+ 剔除节假日的一份（展示用）。
     * 日程页、后台补缓存、后台课表变更检查都走这一处，首页、小组件、提醒读到的永远是同一份。
     * 调用方持有 [courseWriteMutex]，并在里面确认过还是同一个账号。返回剔除节假日后的那份。
     */
    fun storeFreshCourses(
        cache: ScheduleCacheStore,
        termCode: String,
        fresh: List<CourseItem>,
        holidays: Map<LocalDate, String>,
        startOfTerm: LocalDate? = readStartDate(cache, termCode),
    ): List<CourseItem> {
        val optimized = filterByHolidays(fresh, startOfTerm, holidays)
        writeRawCourses(cache, termCode, fresh)
        writeOptimizedCourses(cache, termCode, optimized)
        return optimized
    }

    /** 优先剔除过节假日的版本，没有再用原样的。 */
    fun readCourses(cache: ScheduleCacheStore, termCode: String, rememberCourseNames: Boolean = true): List<CourseItem>? {
        val colors = if (rememberCourseNames) cache.courseColorOwner else null
        val courses = readOptimizedCourses(cache, termCode, FOREVER) ?: readRawCourses(cache, termCode, FOREVER)
        if (courses != null) colors?.note(courses.map { it.courseName })
        return courses
    }

    /** 本学期的课表和开学日期：首页、屁岱、桌面小组件共用。 */
    data class TermSchedule(
        val code: String,
        val courses: List<CourseItem>,
        val start: LocalDate?,
        /** 读到了教务课表（含空表），仅有学期和开学日期不算。 */
        val synced: Boolean = true,
    )

    fun readCurrentTermSchedule(cache: ScheduleCacheStore, rememberCourseNames: Boolean = true): TermSchedule? {
        val code = readCurrentTerm(cache) ?: return null
        val courses = readCourses(cache, code, rememberCourseNames)
        return TermSchedule(code, courses.orEmpty(), readStartDate(cache, code), synced = courses != null)
    }

    /** [term]（默认本学期）的课表和开学日期都在，首页才算得出下一项安排。 */
    fun isReady(cache: ScheduleCacheStore, term: String? = null): Boolean {
        val code = term ?: readCurrentTerm(cache) ?: return false
        return readCourses(cache, code) != null && readStartDate(cache, code) != null
    }

    /** 在 [isReady] 之上，本学期的考试表和教材也在（`ScheduleSourceRouter.ensureCached` 补的全套）。 */
    fun isComplete(cache: ScheduleCacheStore): Boolean {
        val code = readCurrentTerm(cache) ?: return false
        return isReady(cache, code) && readExams(cache, code) != null &&
            readTextbooks(cache, code, FOREVER) != null
    }

    fun readTextbooks(cache: ScheduleCacheStore, termCode: String, ttlMs: Long = TERM_TTL_MS): List<TextbookItem>? =
        if (termCode.isBlank()) null else cache.read<List<TextbookItem>>(textbookKey(termCode), ttlMs)

    fun writeTextbooks(cache: ScheduleCacheStore, termCode: String, textbooks: List<TextbookItem>, onlyIfMissing: Boolean = false) {
        if (termCode.isBlank()) return
        synchronizedBlock(supplementLock) {
            if (!onlyIfMissing || readTextbooks(cache, termCode, FOREVER) == null) {
                runCatching { cache.write(textbookKey(termCode), textbooks) }
            }
        }
    }

    fun filterByHolidays(
        courses: List<CourseItem>,
        startOfTerm: LocalDate?,
        holidayDates: Map<LocalDate, String>
    ): List<CourseItem> {
        if (startOfTerm == null || holidayDates.isEmpty()) return courses
        return courses.mapNotNull { course ->
            if (course.isUserCreated) return@mapNotNull course
            var changed = false
            val newBits = StringBuilder(course.weekBits)
            for (i in newBits.indices) {
                if (newBits[i] == '1') {
                    val courseDate = TermWeeks.dateOf(startOfTerm, i + 1, course.dayOfWeek)
                    if (holidayDates.containsKey(courseDate)) {
                        newBits[i] = '0'
                        changed = true
                    }
                }
            }
            if (changed) {
                if (newBits.contains('1')) course.copy(weekBits = newBits.toString()) else null
            } else {
                course
            }
        }
    }

    /**
     * 按学期自己的起止判断有没有结束（多留一周缓冲：最后一周还可能补录考勤、传回放）。
     * 不依赖「当前学期是哪个」：冷启动时它会被正在画的学期覆盖。
     */
    fun isFinishedByDate(startOfTerm: LocalDate?, weeks: Int, today: LocalDate = todayOnCampus()): Boolean {
        if (startOfTerm == null || weeks <= 0) return false
        return TermWeeks.weekOf(startOfTerm, today) > weeks + 1
    }

    /** 已结束且本地该有的都有：封存后不再为它发请求。 */
    fun isSealed(cache: ScheduleCacheStore, term: String, rememberCourseNames: Boolean = true): Boolean {
        if (term.isBlank()) return false
        val start = readStartDate(cache, term) ?: return false
        val courses = readCourses(cache, term, rememberCourseNames) ?: return false
        return isFinishedByDate(start, totalWeeks(cache, term, courses))
    }
}
