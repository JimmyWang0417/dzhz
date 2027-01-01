package com.xjtu.toolbox.ios

import androidx.compose.ui.graphics.toArgb
import com.xjtu.toolbox.card.TodaySpendSummary
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.colorOf
import com.xjtu.toolbox.schedule.courseColorMap
import com.xjtu.toolbox.schedule.termCourseColorNames
import com.xjtu.toolbox.schedule.withoutSaved
import com.xjtu.toolbox.ui.PrivateThings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.util.weekdayZh
import com.xjtu.toolbox.widget.BalanceCard
import com.xjtu.toolbox.widget.BalanceCardStore
import com.xjtu.toolbox.widget.ScheduleCards
import com.xjtu.toolbox.widget.WidgetCourse
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import com.xjtu.toolbox.ios.l10n.IosStrings

/*
 * 主屏小组件读的两份 JSON。字段名与 iosApp/Widget/WidgetData.swift 一一对应，两边要一起改。
 * 时刻一律是毫秒时间戳，小组件不自己算节次、周次和节假日。
 */

@Serializable
internal data class IosWidgetItem(
    val name: String,
    val place: String,
    val start: Long,
    /** 没写明钟点的考试、全天日程到当天 24 点才算过去。 */
    val end: Long,
    /** 「08:00–09:50」「全天」「时间待定」。 */
    val time: String,
    /** `#RRGGBB`，和课表页同色。 */
    val color: String,
    val exam: Boolean = false,
)

@Serializable
internal data class IosWidgetDay(
    /** 当天 0 点。 */
    val start: Long,
    /** 「12月25日 周五」。 */
    val title: String,
    /** 「第15周」「假期中」；算不出是空串。 */
    val week: String,
    /** 节假日名；平时是空串。 */
    val holiday: String,
    val items: List<IosWidgetItem>,
)

@Serializable
internal data class IosWidgetExam(
    val name: String,
    /** 当天 0 点。 */
    val day: Long,
    /** 考完的时刻，过了就换下一场。 */
    val end: Long,
    val time: String,
)

@Serializable
internal data class IosWidgetSchedule(
    val savedAt: Long,
    /** 本学期课表同步过没有；没有时小组件提示打开应用，而不是说没课。 */
    val synced: Boolean,
    val days: List<IosWidgetDay>,
    val exams: List<IosWidgetExam>,
) {
    /** 考试沿用 [old] 里的。 */
    fun withExamsOf(old: IosWidgetSchedule): IosWidgetSchedule = copy(
        exams = old.exams,
        days = days.map { day ->
            val kept = old.days.firstOrNull { it.start == day.start }?.items.orEmpty().filter { it.exam }
            day.copy(items = (day.items + kept).sortedBy { it.start })
        },
    )
}

@Serializable
internal data class IosWidgetCard(
    val savedAt: Long,
    /** 遮住时是 null，金额不写进共享目录。 */
    val balance: Double?,
    /** 今天花了多少；没查到流水、或遮住时是 null。 */
    val todaySpend: Double? = null,
    /** 「隐藏余额和成绩」开着时代替金额显示的字；没开是 null。 */
    val mask: String? = null,
    /** 遮住时读屏念的字；没遮是 null。 */
    val maskLabel: String? = null,
)

/** 余额卡写给小组件的内容；没查过余额是 null。 */
internal fun BalanceCard.toIosWidget(hidden: Boolean): IosWidgetCard? = when {
    cacheTime == 0L -> null
    hidden -> IosWidgetCard(savedAt = cacheTime, balance = null, mask = BalanceCard.HIDDEN, maskLabel = CommonStrings.current.amountHidden)
    else -> IosWidgetCard(cacheTime, balance.toDouble(), todaySpend.takeIf { it >= 0f }?.toDouble())
}

/**
 * 给主屏小组件准备数据：写进 App Group 的共享目录，再请系统重画。
 * 侧载时签名不带 App Group，拿不到共享目录，这时什么也不做，App 本身不受影响。
 */
internal object IosWidgets {
    private const val TAG = "IosWidgets"
    private const val APP_GROUP = "group.com.xjtu.toolbox"
    private const val SCHEDULE_FILE = "schedule.json"
    private const val CARD_FILE = "card.json"
    private const val DAYS = 14

    private val json = Json { encodeDefaults = true }

    private val directory: String? by lazy {
        NSFileManager.defaultManager.containerURLForSecurityApplicationGroupIdentifier(APP_GROUP)?.path
    }

    /** 本学期的课表、考试与（用户选了的话）系统日历；没同步过课表返回 null。 */
    suspend fun loadTerm(workspace: IosWorkspace): ScheduleCards.TermSchedule? {
        val host = workspace.schedule
        val cache = workspace.cache
        val account = host.login.accountId
        val agenda = TermAgenda.load(
            cache, host.customCourses, account, host.holidays.peekCached(cache), rememberCourseNames = false,
        )?.takeIf { it.synced } ?: return null
        val colors = courseColorMap(termCourseColorNames(agenda.courses), useSavedColors = workspace.demo == null)
        return ScheduleCards.TermSchedule(
            clock = nowOnCampus(),
            colors = { name -> colors.colorOf(name).toArgb() },
            all = agenda.courses,
            startDate = agenda.start,
            holidays = agenda.holidays,
            exams = ScheduleCache.readExams(cache, agenda.termCode).orEmpty(),
            showExamPlace = ScheduleCards.showExamPlace(),
            calendar = if (workspace.demo != null) emptyList() else calendarEvents(workspace, account, agenda),
            totalWeeks = agenda.totalWeeks,
        )
    }

    private suspend fun calendarEvents(workspace: IosWorkspace, account: String, agenda: TermAgenda): List<SystemCalendarEvent> {
        if (!IosCalendar.preferences.showInWidget) return emptyList()
        val (from, to) = SystemCalendarRules.queryWindow(todayOnCampus(), DAYS)
        val saved = workspace.schedule.customCourses.getByTerm(account, agenda.termCode)
        return IosCalendar.events(from, to).withoutSaved(saved, agenda.start)
    }

    /** 主屏上现有的课表；没同步过是 null。 */
    fun saved(): IosWidgetSchedule? {
        val text = directory?.let { readIosText("$it/$SCHEDULE_FILE") } ?: return null
        return runCatching { json.decodeFromString<IosWidgetSchedule>(text) }.getOrNull()?.takeIf { it.synced }
    }

    fun schedule(term: ScheduleCards.TermSchedule?): IosWidgetSchedule {
        val now = nowOnCampus()
        if (term == null) return IosWidgetSchedule(iosNowMs(), synced = false, days = emptyList(), exams = emptyList())
        val days = (0 until DAYS).map { offset ->
            val date = now.date.plus(offset, DateTimeUnit.DAY)
            IosWidgetDay(
                start = campusMinuteMs(date, 0),
                title = IosStrings.current.widgetDateTitle(date.month.number, date.day, weekdayZh(date.dayOfWeek.isoDayNumber)),
                week = term.weekLabel(date),
                holiday = term.holidays[date].orEmpty(),
                items = term.coursesOn(date, now).map { itemOf(date, it) },
            )
        }
        return IosWidgetSchedule(iosNowMs(), synced = true, days = days, exams = examsOf(term, now))
    }

    private fun itemOf(date: LocalDate, course: WidgetCourse): IosWidgetItem {
        // 时间待定的考试起点记成 24 点，全天日程的终点也是 24 点
        val start = course.startMinute.coerceIn(0, CourseItem.MINUTES_PER_DAY)
        val end = course.endMinute.coerceIn(start, CourseItem.MINUTES_PER_DAY)
        return IosWidgetItem(
            name = course.name,
            place = course.location,
            start = campusMinuteMs(date, start),
            end = campusMinuteMs(date, end),
            time = course.timeText.ifBlank { "${minuteOfDayText(course.startMinute)}–${minuteOfDayText(course.endMinute)}" },
            color = "#" + (course.color and 0xFFFFFF).toString(16).padStart(6, '0'),
            exam = course.isExam,
        )
    }

    private fun examsOf(term: ScheduleCards.TermSchedule, now: LocalDateTime): List<IosWidgetExam> =
        ExamCountdown.upcoming(term.exams, now).take(5).map { next ->
            val end = ExamCountdown.endTimeOf(next.exam)
            IosWidgetExam(
                name = next.exam.courseName.ifBlank { IosStrings.current.widgetExamFallback },
                day = campusMinuteMs(next.date, 0),
                end = if (end != null) campusEpochMsOf(LocalDateTime(next.date, end))
                    else campusMinuteMs(next.date, CourseItem.MINUTES_PER_DAY),
                time = next.exam.examTime,
            )
        }

    /** 余额卡：只有查到过才写，没查过的让小组件提示打开应用。 */
    fun card(accountId: String): IosWidgetCard? =
        BalanceCardStore(accountId).current().toIosWidget(PrivateThings.hidesAmounts)

    /** 记下刚查到的余额，[summary] 是今天的消费（没查流水传 null）。 */
    fun saveBalance(workspace: IosWorkspace, balance: Double, summary: TodaySpendSummary?) {
        if (workspace.demo != null) return
        workspace.publishIfCurrent {
            BalanceCardStore(workspace.accountId)
                .update(balance.toFloat(), iosNowMs(), todayOnCampus(), summary) { true }
            // 正停在演示账号上：余额照记，但不往主屏上放
            if (IosSystem.inDemo()) return@publishIfCurrent
            if (write(CARD_FILE, card(workspace.accountId)?.let { json.encodeToString(it) })) reload()
        }
    }

    /** 两份一起换掉。调用方保证账号没变。 */
    fun publish(schedule: IosWidgetSchedule, card: IosWidgetCard?) {
        val wroteSchedule = write(SCHEDULE_FILE, json.encodeToString(schedule))
        val wroteCard = write(CARD_FILE, card?.let { json.encodeToString(it) })
        if (wroteSchedule || wroteCard) reload()
    }

    /** 换账号、退出：主屏上不能留着上一个人的课表和余额。 */
    fun clear() {
        val removedSchedule = write(SCHEDULE_FILE, null)
        val removedCard = write(CARD_FILE, null)
        if (removedSchedule || removedCard) reload()
    }

    /** [text] 为 null 时删掉文件。没有共享目录返回 false。 */
    private fun write(name: String, text: String?): Boolean {
        val path = (directory ?: return false) + "/" + name
        if (text == null) {
            val files = NSFileManager.defaultManager
            return !files.fileExistsAtPath(path) || files.removeItemAtPath(path, null)
        }
        // 原子写：小组件进程随时可能来读
        val ok = NSString.create(string = text).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
        if (!ok) Log.w(TAG, "$name 没有写进共享目录") // l10n-ignore
        return ok
    }

    /** WidgetCenter 只有 Swift 能调，由 iOSApp.swift 在启动时把它交进来。 */
    private fun reload() = dispatch_async(dispatch_get_main_queue()) { IosEntry.reloadWidgets?.invoke() }
}
