@file:OptIn(ExperimentalUuidApi::class)

package com.xjtu.toolbox.ios

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.emptyroom.StudySeatRules
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.notification.LibraryReminderDeadline
import com.xjtu.toolbox.notification.LibraryReminderPlan
import com.xjtu.toolbox.notification.LibraryReminderWork
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.ReminderRules
import com.xjtu.toolbox.notification.ReminderState
import com.xjtu.toolbox.notification.SelfTodoReminderPlan
import com.xjtu.toolbox.notification.TimedReminders
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.weather.CampusWeather
import com.xjtu.toolbox.weather.CampusWeatherStore
import com.xjtu.toolbox.weather.ReservationRainHint
import com.xjtu.toolbox.weather.cachedReservationRainHint
import com.xjtu.toolbox.weather.classRainHint
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.widget.ScheduleCards
import com.xjtu.toolbox.widget.WidgetCourse
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import com.xjtu.toolbox.ios.l10n.IosStrings

internal fun iosNowMs(): Long = Clock.System.now().toEpochMilliseconds()

/** 本机时刻：某天第 [minute] 分钟（北京时间）的毫秒数；1440 是次日 0 点。 */
internal fun campusMinuteMs(date: LocalDate, minute: Int): Long =
    campusEpochMsOf(LocalDateTime(date, LocalTime(0, 0))) + minute * 60_000L

/** 只有 iOS 有的提醒设置，整机一份，换账号不变。 */
internal object IosReminderOptions {
    private val store: KeyValueStore by lazy { keyValueStore("ios_reminder_options") }

    /** 课前几分钟提醒的可选项；0 是关闭。 */
    val CLASS_AHEAD_CHOICES = listOf(0, 5, 10, 15, 20, 30)

    /** 默认关：每节课都响一次，由用户自己打开。 */
    var classAheadMinutes: Int
        get() = store.getInt("class_ahead_minutes", 0).takeIf { it in CLASS_AHEAD_CHOICES } ?: 0
        set(value) = store.putInt("class_ahead_minutes", value)
}

/**
 * 能提前算出时刻的提醒：课前、考试、自建待办、自习座位、图书馆。
 * iOS 不让 App 在后台按点醒来，所以趁打开时把后面两周的一次交给系统，到点由系统弹。
 */
internal data class IosScheduledNotices(
    val notices: List<IosNotice> = emptyList(),
    val reservationRain: ReservationRainHint? = null,
)

internal object IosReminderPlan {
    /** 往后排几天。超过系统上限时留最近的，之后每次打开都会补上。 */
    private const val DAYS = 14
    private const val EVENING_MINUTE = 20 * 60
    private const val MORNING_MINUTE = 9 * 60
    private const val BEFORE_EXAM_MS = 60 * 60_000L

    /** [term] 是本学期的课表和考试，还没同步过是 null。 */
    suspend fun build(accountId: String, term: ScheduleCards.TermSchedule?, cache: ScheduleCacheStore): IosScheduledNotices {
        if (accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) return IosScheduledNotices()
        val now = iosNowMs()
        val instant = Instant.fromEpochMilliseconds(now)
        val weather = CampusWeatherStore.cached(instant)
        val reservation = weather?.cachedReservationRainHint(cache, accountId, instant)
        val notices = buildList {
            if (term != null) {
                addAll(classes(term, now, IosReminderOptions.classAheadMinutes, weather))
                if (ReminderState().isEnabled(ReminderKind.SCHEDULE)) addAll(exams(term, now))
            }
            addAll(IosTodoReminders.plan(accountId, now))
            addAll(studySeat(accountId, now))
            addAll(timed(accountId, now))
            addAll(IosLibraryReminders.plan(accountId))
        }
        return IosScheduledNotices(notices, reservation)
    }

    /** 课表、考试还没取回来时照旧保留的那几类；用户关掉的不留。 */
    fun missingKinds(noCourses: Boolean, noExams: Boolean): List<String> = buildList {
        if (noCourses && IosReminderOptions.classAheadMinutes > 0) add("class:")
        if (noExams && ReminderState().isEnabled(ReminderKind.SCHEDULE)) add("exam:")
    }

    /** 课前提醒。节假日的教务课 [ScheduleCards.TermSchedule.coursesOn] 已经滤掉，自建日程照常。 */
    private fun classes(term: ScheduleCards.TermSchedule, now: Long, ahead: Int, weather: CampusWeather?): List<IosNotice> {
        // 没有开学日期算不出是第几周，宁可不提醒，也不把别的周的课报出来
        if (ahead <= 0 || term.startDate == null) return emptyList()
        val today = campusDateTimeOf(now).date
        return (0 until DAYS).flatMap { offset ->
            val date = today.plus(offset, DateTimeUnit.DAY)
            term.coursesOn(date, includeExams = false)
                .filter { it.startMinute in 0 until CourseItem.MINUTES_PER_DAY }
                .mapIndexed { index, course -> classNotice(date, index, course, ahead, weather) }
        }
    }

    private fun classNotice(date: LocalDate, index: Int, course: WidgetCourse, ahead: Int, weather: CampusWeather?): IosNotice {
        val at = campusMinuteMs(date, course.startMinute) - ahead * 60_000L
        val rain = weather?.classRainHint(
            date, course.name, course.location, course.startSection, course.endSection, course.startMinute, course.endMinute,
            Instant.fromEpochMilliseconds(at),
        )
        return IosNotice(
            id = "class:$date:$index",
            // 自建日程没有节次，不一定是课
            title = if (course.startSection > 0) IosStrings.current.reminderClassTitle(ahead, course.name) else IosStrings.current.reminderEventTitle(ahead, course.name),
            body = listOfNotNull("${minuteOfDayText(course.startMinute)}–${minuteOfDayText(course.endMinute)}", course.location, rain)
                .filter { it.isNotBlank() }.joinToString(" · "),
            link = SCHEDULE_LINK,
            at = at,
            thread = "class",
        )
    }

    /** 考试：前 3 天早上、前一天晚上各一次，写明时刻的开考前 1 小时再一次。 */
    private fun exams(term: ScheduleCards.TermSchedule, now: Long): List<IosNotice> {
        val upcoming = ExamCountdown.upcoming(term.exams, campusDateTimeOf(now))
        val early = upcoming.groupBy { it.date }.flatMap { (date, sameDay) ->
            listOf(ReminderRules.EXAM_AHEAD_DAYS to MORNING_MINUTE, 1 to EVENING_MINUTE).mapNotNull { (days, minute) ->
                // 文案按弹出那天说「还有几天」，不是按排的这一刻
                val message = ReminderRules.examMessage(sameDay.map { it.copy(daysLeft = days) }) ?: return@mapNotNull null
                IosNotice(
                    id = "exam:$date:$days",
                    title = message.title,
                    body = message.lines.ifEmpty { listOf(message.text) }.joinToString("\n"),
                    link = SCHEDULE_LINK,
                    at = campusMinuteMs(date.minus(days, DateTimeUnit.DAY), minute),
                    thread = "exam",
                )
            }
        }
        val soon = upcoming.mapIndexedNotNull { index, next ->
            val start = ExamCountdown.startTimeOf(next.exam) ?: return@mapIndexedNotNull null
            IosNotice(
                id = "exam:${next.date}:soon:$index",
                title = IosStrings.current.reminderExamTitle(next.exam.courseName),
                body = ReminderRules.examDetail(next.exam),
                link = SCHEDULE_LINK,
                at = campusEpochMsOf(LocalDateTime(next.date, start)) - BEFORE_EXAM_MS,
                thread = "exam",
            )
        }
        return early + soon
    }

    /** 「我坐这儿」：这间教室下一节有课之前提醒。 */
    private fun studySeat(accountId: String, now: Long): List<IosNotice> {
        // 已经过点的那次系统弹过了，记成提醒过，免得页面上还显示「到点提醒」
        StudySeatStore.claimReminder(accountId)
        val time = campusDateTimeOf(now)
        val seat = StudySeatStore.current(accountId, time) ?: return emptyList()
        val at = StudySeatRules.remindAt(seat, time) ?: return emptyList()
        val (title, text) = StudySeatRules.reminderText(seat, campusDateTimeOf(at))
        return listOf(IosNotice("seat", title, text, "xjtu://empty_room", at, "seat"))
    }

    /** 场馆快开始、校车快发车。过了点的系统已经弹过，不再排。 */
    private fun timed(accountId: String, now: Long): List<IosNotice> = TimedReminders.all(accountId, now).filter { it.at > now }.map {
        IosNotice("timed:${it.id}", it.title, it.text, "xjtu://${it.route}", it.at, it.route)
    }

    const val SCHEDULE_LINK = "xjtu://schedule"
}

/**
 * 自建待办的截止提醒。什么时候提醒由公共规则算（截止前 48 小时，避开半夜）；
 * 这里只记下排过哪些、排在几点：过了那一刻就算提醒过，不再重复。
 */
private object IosTodoReminders {
    private const val PLANNED = "planned"

    /** 待办建得晚、该提醒的时刻已经过了时，过这么久再弹，免得刚按下保存就响。 */
    private const val SOON_MS = 60_000L

    private fun store(accountId: String) = keyValueStore("todo_reminders" + AccountContext.suffixFor(accountId))

    fun plan(accountId: String, now: Long): List<IosNotice> {
        val store = store(accountId)
        val planned = store.getString(PLANNED).orEmpty().lines().mapNotNull { line ->
            val at = line.substringAfterLast('\t', "").toLongOrNull() ?: return@mapNotNull null
            line.substringBeforeLast('\t') to at
        }.toMap()
        val entries = SelfTodoReminderPlan.entries(accountId, SelfTodoStore.reminderSnapshot(accountId), now)
        // 改了截止就是新的一次，所以键里带上截止时间
        val next = LinkedHashMap<String, Long>()
        val notices = entries.mapNotNull { entry ->
            val key = "${entry.todoId}@${entry.dueMs}"
            val before = planned[key]
            val at = if (before != null && (before <= now || entry.deadlineMs <= now + SOON_MS)) before
                else maxOf(entry.deadlineMs, now + SOON_MS)
            next[key] = at
            if (at <= now) null else IosNotice("todo:${entry.todoId}", entry.title, entry.text, "xjtu://inbox", at, "todo")
        }
        if (next != planned) store.putString(PLANNED, next.entries.joinToString("\n") { "${it.key}\t${it.value}" })
        return notices
    }

    fun clear(accountId: String) = store(accountId).clear()
}

/**
 * 图书馆签到、返座提醒。安卓到点会先问一次学校「签了没有」再决定弹不弹，iOS 做不到：
 * 从看到预约那一刻起推算，提前交给系统；之后每次读到新的预约状态都重算，签过了就撤掉。
 */
internal object IosLibraryReminders {
    private val ids = listOf("library:in:1", "library:in:2", "library:back")

    /** 公共层用它判断「账号有没有重新激活过」；iOS 换账号时提醒已经整批撤掉，不需要这一层。 */
    private const val ACTIVATED_AT = 0L

    private fun work(accountId: String) = LibraryReminderWork(
        keyValueStore("library_reminders" + AccountContext.suffixFor(accountId)),
        clock = ::iosNowMs,
        revision = { Uuid.random().toString() },
    )

    private fun generation(): Int? = ReminderState().let { state ->
        state.generation(ReminderKind.LIBRARY).takeIf { state.isEnabled(ReminderKind.LIBRARY) }
    }

    /** 记下刚读到的预约；开关关着也记，之后打开开关能接上。 */
    fun observe(accountId: String, booking: MyBookingInfo?) {
        work(accountId).observe(booking, expected = null, generation = generation(), activatedAt = ACTIVATED_AT)
        if (LibraryReminderPlan.initial(booking).isEmpty()) IosNotify.removeDelivered(ids)
    }

    fun plan(accountId: String): List<IosNotice> =
        work(accountId).restore(generation(), ACTIVATED_AT).items.filterNot { it.complete }.flatMap(::noticesOf)

    /** 还有没等到的提醒；后台检查时值得顺便查一次预约。 */
    fun waiting(accountId: String): Boolean = plan(accountId).any { (it.at ?: 0L) > iosNowMs() }

    private fun noticesOf(item: LibraryReminderDeadline): List<IosNotice> {
        val title = LibraryReminderPlan.title(item.action)
        val done = if (item.action == LibraryReminderPlan.CHECK_IN) IosStrings.current.reminderLibCheckedIn else IosStrings.current.reminderLibReturned
        val text = LibraryReminderPlan.text(item.action, item.seat) + "。$done"
        fun notice(id: String, at: Long) = IosNotice(id, title, text, "xjtu://library", at, "library")
        return if (item.action == LibraryReminderPlan.CHECK_IN) {
            listOf(notice(ids[0], item.dueAt), notice(ids[1], item.dueAt + LAST_CHECK_IN_MS))
        } else {
            listOf(notice(ids[2], item.dueAt))
        }
    }

    /** 第一次之后再过这么久叫最后一次，合起来是看到预约后的 25 分钟，学校给 30 分钟签到。 */
    private const val LAST_CHECK_IN_MS = 10 * 60_000L

    fun clear(accountId: String) = keyValueStore("library_reminders" + AccountContext.suffixFor(accountId)).clear()
}

/** 删除账号时清掉它在这里留下的记录。 */
internal fun clearIosReminderPlan(accountId: String) {
    IosTodoReminders.clear(accountId)
    IosLibraryReminders.clear(accountId)
}
