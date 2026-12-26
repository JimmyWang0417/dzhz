package com.xjtu.toolbox.widget

import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.util.WEEKDAY_CHARS_ZH
import com.xjtu.toolbox.util.minuteOfDayText
import kotlinx.datetime.*

private fun LocalDate.plusDays(delta: Long) = plus(delta, DateTimeUnit.DAY)

data class WidgetCourse(
    val name: String,
    val location: String,
    /** 真实起止（距 00:00 的分钟），按这一天的作息算，见 [CourseItem.clockMinutes]。 */
    val startMinute: Int,
    val endMinute: Int,
    /** 课程色（ARGB），和课表页、思源学堂同一套，用户改过的也认。 */
    val color: Int,
    /** 已经上完：之前的日子全算，今天看下课时间。 */
    val done: Boolean = false,
    /**
     * 这节课的节次（1 起）。智能卡片靠「日期 + 节次」这一格去考勤流水里取本堂状态，
     * 自建日程没有节次（0），也就不可能有考勤。
     */
    val startSection: Int = 0,
    /** 结束节次；连上多节时学校可能只报起始节，取记录时用它兜一层。 */
    val endSection: Int = 0,
    /**
     * 教务课程号。智能卡片认考勤流水时优先用它 —— 考勤系统和教务是同一套课程号，
     * 比课名可靠（两边对全角括号、班号后缀的写法未必一致）。
     */
    val courseCode: String = "",
    /** 是否为考试条目（小组件展示考试标识与警示色，智能卡片不将其纳入上课考勤）。 */
    val isExam: Boolean = false,
    /** 自定义时间文案（如无具体起止时刻的考试显示「时间待定」或「14:30」）；空串按 startMinute/endMinute 格式化。 */
    val timeText: String = "",
    /** 系统日历的日程（设置里打开才有）；全天的 [timeText] 为「全天」。 */
    val isCalendar: Boolean = false,
)

fun WidgetCourse.labels(compact: Boolean): Pair<String, String> {
    val timeRange = this.timeText.ifBlank {
        "${minuteOfDayText(this.startMinute)}-${minuteOfDayText(this.endMinute)}"
    }
    val displayName = if (this.isExam) "[考试] ${this.name}" else this.name
    val place = this.location.ifBlank {
        if (this.isExam) "考场待定" else if (this.isCalendar) "日历" else "地点待定"
    }
    return if (compact) "$displayName · $place" to timeRange else displayName to "$timeRange $place"
}

/**
 * 4x2「今天 / 明天」两栏要的数据。
 *
 * 和 [WidgetScheduleData] 分开：那个带着周次偏移、选中星期这些**浏览状态**，
 * 是 2x2 的翻页交互要用的；4x2 改版后没有翻页，只认真实的今天和明天，
 * 混用会让"明天"跟着用户在 2x2 上翻到的那一天跑。
 */
data class WidgetTwoDayData(
    val dayNumber: String,
    val monthText: String,
    val dowText: String,
    val weekText: String,
    val today: List<WidgetCourse>,
    val tomorrow: List<WidgetCourse>,
    val todayEmpty: EmptyState,
    val tomorrowEmpty: EmptyState,
)

data class WidgetScheduleData(
    val weekText: String,
    val dayText: String,
    val courses: List<WidgetCourse>,
    val empty: EmptyState,
)

/** 没课（或没缓存）时列表位置显示的：一行醒目的标题，一行有用的提示（下一节课、放假）。 */
data class EmptyState(val title: String, val detail: String = "")

private val NO_CACHE = EmptyState("还没有课表", "打开 App 就会同步")

object ScheduleCards {
    const val PREFERENCES = "schedule_widget_prefs"
    const val SHOW_EXAM_PLACE = "show_exam_place"
    const val DEFAULT_SHOW_EXAM_PLACE = false

    fun showExamPlace(): Boolean = keyValueStore(PREFERENCES).let { prefs ->
        prefs.withFreshSnapshot { prefs.getBoolean(SHOW_EXAM_PLACE, DEFAULT_SHOW_EXAM_PLACE) }
    }

    fun setShowExamPlace(show: Boolean) = keyValueStore(PREFERENCES).let { prefs ->
        prefs.withFreshSnapshot { prefs.putBoolean(SHOW_EXAM_PLACE, show) }
    }

    const val MIN_WEEK_OFFSET = -30
    const val MAX_WEEK_OFFSET = 30
    const val EXAM_PLACE_HIDDEN = "考场在 App 内查看"

    /** 今天没有还没上的课时怎么说：放假写假期名，本来没课和已经上完分开写。课表没落过盘时别调用，那时说不准有没有课。 */
    fun idleToday(holiday: String?, hadCourses: Boolean): String =
        holiday ?: if (hadCourses) "今天的课都上完了" else "今天没课"

    fun nextForSmartCard(term: TermSchedule?, today: LocalDate, courses: List<WidgetCourse>): Pair<String, String>? {
        // 「下一节」只在今天没事时用得上
        return if (courses.any { !it.done }) null else term?.nextClass(from = today.plusDays(1), today)?.let { (day, course) ->
            val clock = if (course.startMinute < CourseItem.MINUTES_PER_DAY) minuteOfDayText(course.startMinute) else course.timeText
            val name = when {
                course.isExam -> "考试 · ${course.name}"
                course.isCalendar -> "日程 · ${course.name}"
                else -> course.name
            }
            "$day $clock".trim() to name
        }
    }

    fun nextRefreshAt(now: LocalDateTime, courses: List<WidgetCourse>): Long {
        val minute = now.hour * 60 + now.minute
        val next = courses.flatMap { listOf(it.startMinute, it.endMinute) }
            .filter { it in (minute + 1) until CourseItem.MINUTES_PER_DAY }
            .minOrNull() ?: CourseItem.MINUTES_PER_DAY
        return now.date.atStartOfDayIn(com.xjtu.toolbox.util.CampusTimeZone).toEpochMilliseconds() + next * 60_000L
    }

    /** 小课表只恢复今天的翻页记录。跨日后的第一次点击以今天为起点，再应用方向。 */
    fun browse(
        today: LocalDate,
        savedEpochDay: Long?,
        delta: Int,
        readSelection: (todayDay: Int) -> Pair<Int, Int>,
    ): Pair<Int, Int> {
        val weekday = today.dayOfWeek.isoDayNumber
        val (day, offset) = if (savedEpochDay == today.toEpochDays().toLong()) readSelection(weekday)
            else weekday to 0
        return shift(day.coerceIn(1, 7), offset.coerceIn(MIN_WEEK_OFFSET, MAX_WEEK_OFFSET), delta)
    }

    fun shift(currentDay: Int, currentOffset: Int, delta: Int): Pair<Int, Int> {
        require(delta in -7..7)
        var nextDay = currentDay + delta
        var nextOffset = currentOffset

        while (nextDay < 1) {
            nextDay += 7
            nextOffset = (nextOffset - 1).coerceIn(MIN_WEEK_OFFSET, MAX_WEEK_OFFSET)
        }
        while (nextDay > 7) {
            nextDay -= 7
            nextOffset = (nextOffset + 1).coerceIn(MIN_WEEK_OFFSET, MAX_WEEK_OFFSET)
        }
        return nextDay to nextOffset
    }

    fun twoDayData(today: LocalDate, term: TermSchedule?): WidgetTwoDayData {
        val tomorrow = today.plusDays(1)
        val header = { d: LocalDate ->
            Triple(
                d.day.toString(),
                "${d.month.number}月",
                "周${weekdayLabel(d.dayOfWeek.isoDayNumber)}",
            )
        }
        val (dayNumber, monthText, dowText) = header(today)

        if (term == null) return WidgetTwoDayData(
                dayNumber, monthText, dowText, "",
                today = emptyList(), tomorrow = emptyList(),
                todayEmpty = NO_CACHE, tomorrowEmpty = EmptyState(""),
            )

        val weekText = term.weekLabel(today)
        val todayCourses = term.coursesOn(today)
        val tomorrowCourses = term.coursesOn(tomorrow)
        val todayEmpty = EmptyState(
            title = idleToday(term.holidays[today], hadCourses = false),
            detail = todayEmptyDetail(term, today, tomorrowCourses),
        )
        // 明天没课：今天那栏已经报过下一节就不重复
        val tomorrowEmpty = EmptyState(
            title = term.holidays[tomorrow] ?: "明天没课",
            detail = tomorrowEmptyDetail(term, tomorrow, todayCourses.isEmpty()),
        )

        return WidgetTwoDayData(
            dayNumber = dayNumber,
            monthText = monthText,
            dowText = dowText,
            weekText = weekText,
            today = todayCourses,
            tomorrow = tomorrowCourses,
            todayEmpty = todayEmpty,
            tomorrowEmpty = tomorrowEmpty,
        )
    }

    private fun todayEmptyDetail(
        term: TermSchedule,
        today: LocalDate,
        tomorrowCourses: List<WidgetCourse>,
    ): String {
        val first = tomorrowCourses.firstOrNull()
            ?: return term.nextClassText(from = today.plusDays(2), today)
        val countLabel = tomorrowCountLabel(tomorrowCourses)
        val startHint = first.takeIf { it.startMinute < CourseItem.MINUTES_PER_DAY && it.timeText != ALL_DAY }
            ?.let { "，${minuteOfDayText(it.startMinute)} 开始" }
            .orEmpty()
        return "明天 $countLabel$startHint"
    }

    private fun tomorrowCountLabel(courses: List<WidgetCourse>): String =
        if (courses.all { it.isExam }) "${courses.size} 场考试"
        else "${courses.size} ${if (courses.any { it.isCalendar }) "项" else "节"}"

    private fun tomorrowEmptyDetail(
        term: TermSchedule,
        tomorrow: LocalDate,
        todayEmpty: Boolean,
    ): String = when {
        todayEmpty -> if (tomorrow in term.holidays) "放假" else ""
        else -> term.nextClassText(from = tomorrow.plusDays(1), tomorrow.plusDays(-1))
    }

    /** 往后最多找几天的下一节课。 */
    const val LOOKAHEAD_DAYS = 14L

    /** 考试条目在桌面小组件里的警示色（与全 App 考试红一致）。 */
    const val EXAM_WIDGET_COLOR = 0xFFE5484D.toInt()

    /** 将落在 [date] 的考试转成桌面小组件条目（去重、容错、按开考时间排序）。 */
    fun examsToWidgetCourses(
        exams: List<ExamItem>,
        date: LocalDate,
        now: LocalDateTime,
        showPlace: Boolean = false,
    ): List<WidgetCourse> = ExamSchedule.onDate(exams, date).map { entry ->
        val start = entry.startMinute ?: CourseItem.MINUTES_PER_DAY
        val end = entry.endMinute ?: start
        WidgetCourse(
            name = entry.exam.courseName.ifBlank { "考试" },
            location = if (showPlace) entry.placeLabel else EXAM_PLACE_HIDDEN,
            startMinute = start,
            endMinute = end,
            color = EXAM_WIDGET_COLOR,
            done = entry.isDoneAt(now),
            courseCode = ExamSchedule.examCourseCode(entry.exam, date),
            isExam = true,
            timeText = entry.timeDisplayText(),
        )
    }

    private const val ALL_DAY = "全天"

    /** 系统日历落在 [date] 的日程转成小组件条目。 */
    fun calendarToWidgetCourses(
        events: List<SystemCalendarEvent>,
        date: LocalDate,
        now: LocalDateTime,
    ): List<WidgetCourse> {
        val nowMinute = now.hour * 60 + now.minute
        return calendarSlicesOn(date, events).map { slice ->
            WidgetCourse(
                name = slice.event.title,
                location = slice.event.location,
                startMinute = slice.startMinute,
                endMinute = if (slice.allDay) CourseItem.MINUTES_PER_DAY else slice.drawnEndMinute,
                color = SYSTEM_CALENDAR_COLOR.toInt(),
                done = date < now.date || date == now.date && !slice.allDay && slice.drawnEndMinute <= nowMinute,
                timeText = if (slice.allDay) ALL_DAY else "",
                isCalendar = true,
            )
        }
    }

    /** 合并同一天的课程与考试条目：按开始时刻排序，同时刻考试排在前。 */
    fun mergeDayItems(
        courses: List<WidgetCourse>,
        exams: List<WidgetCourse>,
    ): List<WidgetCourse> = (courses + exams).sortedWith(
        compareBy<WidgetCourse>({ it.startMinute }, { it.endMinute }, { !it.isExam }),
    )

    /**
     * 一次读好的本学期课表（教务课 + 自建日程）、考试、开学日期和节假日，按日期取课。
     * 以前每取一天都要查一次 Room，往后找下一节课时就是十几次。
     */
    data class TermSchedule(
        val clock: LocalDateTime,
        val colors: (String) -> Int,
        val all: List<CourseItem>,
        val startDate: LocalDate?,
        val holidays: Map<LocalDate, String>,
        val exams: List<ExamItem> = emptyList(),
        val showExamPlace: Boolean = DEFAULT_SHOW_EXAM_PLACE,
        val calendar: List<SystemCalendarEvent> = emptyList(),
        val demoWeeks: Int? = null,
        val totalWeeks: Int = com.xjtu.toolbox.schedule.TermWeeks.DEFAULT_TOTAL_WEEKS,
    ) {
        /** 周次那一格：学期内「第 N 周」，开学前「未开学」，结束后「假期中」（不再数出「第 41 周」）。 */
        fun weekLabel(date: LocalDate): String = startDate?.let {
            com.xjtu.toolbox.schedule.TermAgenda("", emptyList(), it, demoWeeks ?: totalWeeks).weekLabel(date)
        }.orEmpty()

        // 按整学期的课分配颜色，和课表页一样，避开撞色的顺延结果才对得上

        /** 某一天的课与考试，按开始时间排。节假日只滤掉教务的课，自建日程与考试照常显示。 */
        fun coursesOn(
            date: LocalDate,
            now: LocalDateTime = clock,
            includeExams: Boolean = true,
        ): List<WidgetCourse> {
            val isHoliday = date in holidays
            // 没有开学日期就算不出周次；这时按星期给出全部同星期的课，总好过一片空白
            val week = startDate?.let { com.xjtu.toolbox.schedule.TermWeeks.weekOf(it, date) }
            val classItems = all
                .filter { it.dayOfWeek == date.dayOfWeek.isoDayNumber }
                .filter { !isHoliday || it.isUserCreated }
                .filter { week == null || it.isInWeek(week) }
                .toWidgetCourses(date, colors, now)
            if (!includeExams || exams.isEmpty() && calendar.isEmpty()) return classItems
            return mergeDayItems(
                classItems + calendarToWidgetCourses(calendar, date, now),
                examsToWidgetCourses(exams, date, now, showExamPlace),
            )
        }

        /** 从 [from]（含）起两周内最近一项还没结束的课或考试：「今天 / 明天 / 12/9 周三」与那一项。 */
        fun nextClass(from: LocalDate, today: LocalDate): Pair<String, WidgetCourse>? {
            val (date, course) = (0 until LOOKAHEAD_DAYS)
                .map { from.plusDays(it) }
                .firstNotNullOfOrNull { d -> coursesOn(d).firstOrNull { !it.done && it.timeText != ALL_DAY }?.let { d to it } }
                ?: return null
            val day = when (date) {
                today -> "今天"
                today.plusDays(1) -> "明天"
                else -> "${date.month.number}/${date.day} 周${weekdayLabel(date.dayOfWeek.isoDayNumber)}"
            }
            return day to course
        }

        fun nextClassText(from: LocalDate, today: LocalDate): String {
            val (day, course) = nextClass(from, today) ?: return "近两周都没有课"
            return if (course.isExam) {
                val whenText = if (course.startMinute < CourseItem.MINUTES_PER_DAY) {
                    minuteOfDayText(course.startMinute)
                } else {
                    course.timeText.ifBlank { "时间待定" }
                }
                "下一场考试 $day $whenText ${course.name}"
            } else {
                "${if (course.isCalendar) "下一项" else "下一节"} $day ${minuteOfDayText(course.startMinute)} ${course.name}"
            }
        }
    }
    /**
     * [date] 那天的条目转成卡片条目：按那天的作息算真实起止（自建日程用它自己的钟点），按开始时间排。
     * 之前的日子全算上完，今天看下课时刻。
     */
    private fun List<CourseItem>.toWidgetCourses(
        date: LocalDate,
        colors: (String) -> Int,
        now: LocalDateTime,
    ): List<WidgetCourse> {
        val summer = XjtuTime.isSummerTime(date.month.number)
        val today = now.date
        val nowMinute = now.hour * 60 + now.minute
        return map { c ->
            val (start, end) = c.clockMinutes(summer)
            WidgetCourse(
                name = c.courseName,
                location = c.location,
                startMinute = start,
                endMinute = end,
                color = colors(c.courseName),
                done = date < today || date == today && end <= nowMinute,
                // 自建日程存的节次是按钟点折算的，不是上课节次：留 0，别拿去对考勤
                startSection = if (c.isUserCreated) 0 else c.startSection,
                endSection = if (c.isUserCreated) 0 else c.endSection,
                courseCode = c.courseCode,
            )
        }.sortedWith(compareBy({ it.startMinute }, { it.endMinute }))
    }
    private fun weekdayLabel(dayOfWeek: Int): String = WEEKDAY_CHARS_ZH.getOrElse(dayOfWeek - 1) { "?" }

    fun selectedDay(
        term: TermSchedule?, nowAt: LocalDateTime, weekOffset: Int, selectedDayOfWeek: Int,
        calendarForRange: (LocalDate, Int) -> List<SystemCalendarEvent> = { _, _ -> term?.calendar.orEmpty() },
    ): WidgetScheduleData {
        val nowDate = nowAt.date
        val todayDow = nowDate.dayOfWeek.isoDayNumber
        if (term == null) return WidgetScheduleData("", "周${weekdayLabel(todayDow)}", emptyList(), NO_CACHE)

        val window = resolveWeekWindow(term, nowDate, weekOffset)
        val selectedDate = resolveSelectedDate(term.startDate, nowDate, todayDow, window, selectedDayOfWeek)
        val dayText = "周${weekdayLabel(selectedDayOfWeek)}"
        val calendar = readSelectedCalendar(selectedDate, nowDate, calendarForRange)
        val todayCourses = selectedDayItems(term, selectedDate, nowAt, window, selectedDayOfWeek, calendar)

        // 学期过完了还停在本周：不硬拿最后一周的课充数，顶栏和列表都说「假期中」
        val afterTerm = window.baseWeek != null && weekOffset == 0 && window.baseWeek > window.maxWeek
        val weekText = formatWeekText(window.baseWeek, window.effectiveWeek, weekOffset, afterTerm)
        val range = term.copy(calendar = calendar)
        return WidgetScheduleData(
            weekText = weekText,
            dayText = dayText,
            courses = if (afterTerm) emptyList() else todayCourses,
            empty = EmptyState(
                title = if (afterTerm) "假期中" else term.holidays[selectedDate] ?: "${dayText}没课",
                detail = range.nextClassText(from = maxOf(selectedDate.plusDays(1), nowDate), nowDate),
            ),
        )
    }

    private data class WeekWindow(
        val baseWeek: Int?,
        val displayBaseWeek: Int?,
        val effectiveWeek: Int,
        val maxWeek: Int,
        val shouldFilterByWeek: Boolean,
    )

    private fun resolveWeekWindow(term: TermSchedule, nowDate: LocalDate, weekOffset: Int): WeekWindow {
        val startDate = term.startDate
        val baseWeek = startDate?.let { com.xjtu.toolbox.schedule.TermWeeks.weekOf(it, nowDate) }
        // 考试周常排在最后一个教学周之后：上限要算上考试周，不然当天会被截到前面某一周、考试看不到
        val maxWeek = maxOf(
            term.demoWeeks ?: term.totalWeeks,
            ExamSchedule.maxWeekOf(term.exams, startDate),
        ).takeIf { it > 0 } ?: com.xjtu.toolbox.schedule.TermWeeks.DEFAULT_TOTAL_WEEKS
        val firstTeachWeek = firstTeachingWeek(term.all)
        val displayBaseWeek = computeDisplayBaseWeek(baseWeek, maxWeek, firstTeachWeek, term.exams, startDate)
        val effectiveWeek = ((displayBaseWeek ?: 1) + weekOffset).coerceIn(1, maxWeek)
        return WeekWindow(baseWeek, displayBaseWeek, effectiveWeek, maxWeek, baseWeek != null || weekOffset != 0)
    }

    private fun firstTeachingWeek(courses: List<CourseItem>): Int? = courses
        .asSequence()
        .flatMap { course ->
            course.weekBits.asSequence().mapIndexedNotNull { index, bit ->
                if (bit == '1') index + 1 else null
            }
        }
        .minOrNull()

    private fun computeDisplayBaseWeek(
        baseWeek: Int?,
        maxWeek: Int,
        firstTeachWeek: Int?,
        exams: List<ExamItem>,
        startDate: LocalDate?,
    ): Int? {
        if (baseWeek == null) return null
        if (baseWeek <= 0) return 1
        // 开学头几周没课时默认跳到第一个教学周；但本周有考试就留在本周，不然今天的考试看不到
        val skipToFirst = firstTeachWeek != null && baseWeek in 1..maxWeek &&
            baseWeek < firstTeachWeek && !ExamSchedule.hasExamInWeek(exams, startDate, baseWeek)
        // 学期过完了停在最后一周的后面一格：往前翻一次正好是最后一周
        return if (skipToFirst) firstTeachWeek else baseWeek.coerceIn(1, maxWeek + 1)
    }

    private fun resolveSelectedDate(
        startDate: LocalDate?,
        nowDate: LocalDate,
        todayDow: Int,
        window: WeekWindow,
        selectedDayOfWeek: Int,
    ): LocalDate {
        if (startDate != null) {
            return com.xjtu.toolbox.schedule.TermWeeks.dateOf(startDate, window.effectiveWeek, selectedDayOfWeek)
        }
        val relativeWeekDelta = window.effectiveWeek - (window.displayBaseWeek ?: 1)
        return nowDate.plusDays(relativeWeekDelta * 7L + (selectedDayOfWeek - todayDow).toLong())
    }

    private fun readSelectedCalendar(
        selectedDate: LocalDate,
        nowDate: LocalDate,
        calendarForRange: (LocalDate, Int) -> List<SystemCalendarEvent>,
    ): List<SystemCalendarEvent> {
        val from = minOf(selectedDate, nowDate)
        val spanDays = (from.daysUntil(maxOf(selectedDate, nowDate)) + LOOKAHEAD_DAYS + 2).toInt()
        return calendarForRange(from, spanDays)
    }

    private fun selectedDayItems(
        term: TermSchedule,
        selectedDate: LocalDate,
        nowAt: LocalDateTime,
        window: WeekWindow,
        selectedDayOfWeek: Int,
        calendar: List<SystemCalendarEvent>,
    ): List<WidgetCourse> {
        val isHoliday = term.holidays.containsKey(selectedDate)
        val classCourses = term.all
            .filter { !isHoliday || it.isUserCreated }
            .filter { it.dayOfWeek == selectedDayOfWeek }
            .filter { !window.shouldFilterByWeek || it.isInWeek(window.effectiveWeek) }
            .toWidgetCourses(selectedDate, term.colors, nowAt)
        if (term.exams.isEmpty() && calendar.isEmpty()) return classCourses
        return mergeDayItems(
            classCourses + calendarToWidgetCourses(calendar, selectedDate, nowAt),
            examsToWidgetCourses(term.exams, selectedDate, nowAt, term.showExamPlace),
        )
    }

    private fun formatWeekText(baseWeek: Int?, effectiveWeek: Int, weekOffset: Int, afterTerm: Boolean): String = when {
        baseWeek == null -> if (weekOffset == 0) "周次未同步" else "第${effectiveWeek}周"
        baseWeek <= 0 -> "未开学"
        afterTerm -> "假期中"
        else -> "第${effectiveWeek}周"
    }
}
