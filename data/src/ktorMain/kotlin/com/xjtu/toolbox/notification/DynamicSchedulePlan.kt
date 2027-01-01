package com.xjtu.toolbox.notification

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.minuteOfDayText
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** 只算本地日程，不登录、不抓考勤；通知、闹钟与测试共用同一份时间边界。 */
data class DynamicScheduleItem(
    val course: CourseItem,
    val startAt: Long,
    val endAt: Long,
    val startMinute: Int,
    val endMinute: Int,
) {
    val isAgenda: Boolean get() = course.isAgenda
}

data class DynamicSchedulePlan(
    val current: DynamicScheduleItem?,
    val ongoing: Boolean,
    /** 尚未结束的条目，含正在展示的一项；同一门课不同时间段分别计数。 */
    val coursesLeft: Int,
    val agendasLeft: Int,
    val nextRefreshAt: Long,
)

/** 今天全部条目（含已结束的），按开始时间排序；自动勿扰的窗口也从这里算。 */
fun todayScheduleItems(
    courses: List<CourseItem>,
    termStart: LocalDate?,
    now: Instant,
    holidays: Set<LocalDate> = emptySet(),
): List<DynamicScheduleItem> {
    val today = now.toLocalDateTime(CampusTimeZone).date
    val week = termStart?.let { TermWeeks.weekOf(it, today) }
    val dayStart = today.atStartOfDayIn(CampusTimeZone)
    return courses.asSequence()
        .filter { week != null && it.isInWeek(week) && it.dayOfWeek == today.dayOfWeek.isoDayNumber }
        .filter { today !in holidays || it.isUserCreated }
        .filter { it.courseName.isNotBlank() }
        .map { course ->
            val (start, end) = course.clockMinutes(XjtuTime.isSummerTime(today.month.ordinal + 1))
            DynamicScheduleItem(
                course, (dayStart + start.minutes).toEpochMilliseconds(),
                (dayStart + end.minutes).toEpochMilliseconds(), start, end,
            )
        }
        .sortedWith(compareBy<DynamicScheduleItem> { it.startAt }.thenBy { it.endAt }.thenBy { it.course.courseCode })
        .toList()
}

fun planDynamicSchedule(
    courses: List<CourseItem>,
    termStart: LocalDate?,
    now: Instant,
    holidays: Set<LocalDate> = emptySet(),
): DynamicSchedulePlan = planDynamicSchedule(todayScheduleItems(courses, termStart, now, holidays), now)

fun planDynamicSchedule(items: List<DynamicScheduleItem>, now: Instant): DynamicSchedulePlan {
    val today = now.toLocalDateTime(CampusTimeZone).date
    val nowMs = now.toEpochMilliseconds()
    val midnight = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(CampusTimeZone).toEpochMilliseconds()
    val remaining = items.filter { it.endAt > nowMs }
    val ongoing = remaining.filter { it.startAt <= nowMs }.minByOrNull { it.endAt }
    val current = ongoing ?: remaining.minByOrNull { it.startAt }
    val nextBoundary = remaining.flatMap { listOf(it.startAt, it.endAt) }
        .filter { it > nowMs }.minOrNull() ?: midnight
    return DynamicSchedulePlan(
        current = current,
        ongoing = ongoing != null,
        coursesLeft = remaining.count { !it.isAgenda },
        agendasLeft = remaining.count { it.isAgenda },
        nextRefreshAt = minOf(midnight, nextBoundary),
    )
}

const val DYNAMIC_SCHEDULE_NOTIFICATION_ID = 3206

@Serializable
data class DynamicScheduleNotice(
    val title: String,
    val detail: String,
    val expandedText: String,
    val countdownLabel: String,
    val targetAt: Long,
    val expiresAt: Long,
    val courseCountdown: Boolean = false,
    /** Text shown by a native timer capsule when its first countdown reaches zero. */
    val countdownPresetTitle: String? = null,
    val countdownPresetContent: String? = null,
)

fun DynamicSchedulePlan.noticeAt(
    nowMs: Long,
    walkHint: String? = null,
    rainHint: String? = null,
    rainValidUntil: Long = Long.MAX_VALUE,
): DynamicScheduleNotice? {
    val item = current ?: return null
    if (nextRefreshAt <= nowMs) return null
    val s = DataStrings.current
    val kind = if (item.isAgenda) s.ktorDynKindAgenda else s.ktorDynKindCourse
    val state = if (ongoing) s.ktorDynStateOngoing else s.ktorDynStateNext
    val time = "${minuteOfDayText(item.startMinute)}–${minuteOfDayText(item.endMinute)}"
    val placeAndTime = listOfNotNull(time, item.course.location.takeIf { it.isNotBlank() }).joinToString(" · ")
    val rain = rainHint?.takeIf { !ongoing && rainValidUntil > nowMs && it.isNotBlank() }
    val detail = listOfNotNull(walkHint ?: placeAndTime, rain).joinToString(" · ")
    val left = s.ktorDynRemaining(coursesLeft, agendasLeft)
    val courseCountdown = !item.isAgenda
    val hasNextPhase = courseCountdown && !ongoing
    return DynamicScheduleNotice(
        title = s.ktorDynTitle(state, kind, item.course.courseName),
        detail = detail,
        expandedText = "$detail\n$left",
        countdownLabel = if (ongoing) s.ktorDynUntilEnd else s.ktorDynUntilStart,
        targetAt = if (ongoing) item.endAt else item.startAt,
        expiresAt = when {
            rain != null -> minOf(item.startAt, rainValidUntil, nextRefreshAt)
            courseCountdown -> item.endAt
            else -> nextRefreshAt
        },
        courseCountdown = courseCountdown,
        countdownPresetTitle = if (hasNextPhase) s.ktorDynCourseOngoing else null,
        countdownPresetContent = if (hasNextPhase) s.ktorDynUntilEnd else null,
    )
}

class DynamicSchedulePreferences {
    companion object {
        const val STORE_NAME = "dynamic_schedule_notification"
        const val ENABLED_KEY = "enabled"
        const val WALK_HINT_KEY = "walk_hint"
        const val DEFAULT_ENABLED = false
        const val DEFAULT_WALK_HINT = true
    }

    private val store = keyValueStore(STORE_NAME)

    var enabled: Boolean
        get() = store.getBoolean(ENABLED_KEY, DEFAULT_ENABLED)
        set(value) = store.putBoolean(ENABLED_KEY, value)

    var walkHint: Boolean
        get() = store.getBoolean(WALK_HINT_KEY, DEFAULT_WALK_HINT)
        set(value) = store.putBoolean(WALK_HINT_KEY, value)
}

class BulletinQuietPreferences {
    private val store = keyValueStore("bulletin_quiet")

    var enabled: Boolean
        get() = store.withFreshSnapshot { store.getBoolean("enabled", false) }
        set(value) = store.withFreshSnapshot { store.putBoolean("enabled", value) }
}
