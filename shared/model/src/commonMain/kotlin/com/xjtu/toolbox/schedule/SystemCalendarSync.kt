package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** 只写用户确认的一周教务课表或单次自建日程，支持本应用日历改名。 */
interface SystemCalendarWriter {
    /** 仅支持就地改名的平台开放，保留原日历及其所有事件。 */
    val renameCalendar: (suspend (CalendarSyncKey, CalendarSyncDestination, String, () -> Boolean) -> Unit)?
        get() = null
    suspend fun authorize(readOnly: Boolean): Boolean
    suspend fun read(key: CalendarSyncKey): List<CalendarSyncSnapshot>
    suspend fun preview(key: CalendarSyncKey): CalendarSyncReview =
        CalendarSyncReview(read(key))
    suspend fun write(changes: List<CalendarSyncChange>, isCurrent: () -> Boolean)
}

@Serializable
data class CalendarSyncDestination(val displayName: String, val calendarId: Long? = null) {
    init { require(displayName.isNotBlank() && displayName.length <= 64 && (calendarId == null || calendarId > 0)) }
}

@Serializable
data class CalendarSyncReview(
    val matches: List<CalendarSyncSnapshot>,
    val destination: CalendarSyncDestination? = null,
)

fun calendarSyncDisplayName(key: CalendarSyncKey, alias: String?): String {
    val label = alias.orEmpty().filterNot(Char::isISOControl).trim().take(32)
        .dropLastWhile { it in '\uD800'..'\uDBFF' }.trimEnd()
    val suffix = key.accountNamespace.take(8)
    return if (label.isEmpty()) "岱宗盒子课表（$suffix）" else "岱宗盒子课表（$label · $suffix）"
}

@Serializable
data class CalendarSyncKey(
    val accountNamespace: String,
    val term: String,
    val uid: String,
    val source: String,
) {
    init {
        require(uuid.matches(accountNamespace) && uuid.matches(uid) && termCode.matches(term) &&
            (source == SOURCE || source == TIMETABLE))
    }

    companion object {
        const val SOURCE = "self-created"
        const val TIMETABLE = "timetable"
        const val MARKER_PREFIX = "dzhz/schedule/v2/"
        internal val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
        internal val termCode = Regex("[0-9]{4}-[0-9]{4}-[0-9]{1,2}")
    }

    val identifier: String get() = "$MARKER_PREFIX$source/$accountNamespace/$term/$uid"
}

@Serializable
data class CalendarSyncFields(
    val title: String,
    val location: String,
    val description: String,
    val startMs: Long,
    val endMs: Long,
) {
    init {
        require(title.isNotBlank() && title.length <= 5000 && location.length <= 5000 &&
            description.length <= 5000 && startMs < endMs &&
            listOf(title, location, description).none { '\u0000' in it })
    }
}

/** Each host returns these fields only after checking the exact account, source, term and UID marker. */
@Serializable
data class CalendarSyncSnapshot(val eventId: Long, val fields: CalendarSyncFields) {
    init { require(eventId > 0) }
}

@Serializable
data class CalendarSyncChange(
    val key: CalendarSyncKey,
    val fields: CalendarSyncFields,
    val previous: CalendarSyncSnapshot? = null,
    val destination: CalendarSyncDestination? = null,
)

data class CalendarSyncOccurrence(val course: CustomCourse, val week: Int, val fields: CalendarSyncFields)

/** The per-course key includes creation time because the key-value course store can reuse a deleted row ID. */
@OptIn(ExperimentalUuidApi::class)
object CalendarSyncIds {
    private val lock = Any()
    private const val NAMESPACE = "namespace"

    private fun store(accountId: String) = keyValueStore(
        "calendar_sync_" + base64UrlEncode(accountId.encodeToByteArray()), retainCorruptCopy = false,
    )

    fun hasStoredIdentity(accountId: String): Boolean =
        accountId.isNotEmpty() && synchronizedBlock(lock) { store(accountId).contains(NAMESPACE) }

    fun knownNamespace(accountId: String): String? =
        accountId.takeIf(String::isNotEmpty)?.let { store(it).getString(NAMESPACE) }
            ?.takeIf(CalendarSyncKey.uuid::matches)

    fun clearAccount(accountId: String) {
        require(accountId.isNotEmpty())
        synchronizedBlock(lock) { store(accountId).clear() }
    }

    fun keyFor(occurrence: CalendarSyncOccurrence, isCurrent: () -> Boolean): CalendarSyncKey {
        val course = occurrence.course
        require(course.id > 0 && course.createdAt > 0)
        return keyFor(course.accountId, course.termCode, CalendarSyncKey.SOURCE,
            "event:${course.termCode}:${course.id}:${course.createdAt}:${occurrence.week}", isCurrent)
    }

    /** 用课号、周、星期、起始节次区分同一门课的多次授课。教室、教师和结束节次可原地更新。
     * 教务未提供课号时退到课程名。调到新时段时保留旧事件，避免覆盖其他课次。 */
    fun timetable(
        courses: List<CourseItem>, accountId: String, term: String, startOfTerm: LocalDate,
        week: Int, isCurrent: () -> Boolean,
    ): Map<CalendarSyncKey, CalendarSyncFields> {
        require(week in 1..53)
        val entries = courses.filter { it.isTeachingIn(week) }.distinct().map { course ->
            require(course.dayOfWeek in 1..7 && course.startSection <= course.endSection)
            val date = TermWeeks.dateOf(startOfTerm, week, course.dayOfWeek)
            val summer = XjtuTime.isSummerTime(date.month.ordinal + 1)
            require(XjtuTime.getClassTime(course.startSection, summer) != null &&
                XjtuTime.getClassTime(course.endSection, summer) != null)
            val day = date.atStartOfDayIn(CampusTimeZone)
            val (start, end) = course.clockMinutes(summer)
            val fields = CalendarSyncFields(
                course.courseName.trim(), course.location.trim(), course.teacher.trim(),
                (day + start.minutes).toEpochMilliseconds(), (day + end.minutes).toEpochMilliseconds(),
            )
            val code = course.courseCode.trim().let { if (it.isBlank()) "name:${fields.title}" else "code:$it" }
            val slot = "class:$term:$week:${course.dayOfWeek}:${course.startSection}:" +
                base64UrlEncode(code.encodeToByteArray())
            slot to fields
        }.sortedBy { it.second.startMs }
        check(entries.distinctBy { it.first }.size == entries.size) { "本周有课次无法区分，请核对课表" }
        return entries.associate { (slot, fields) ->
            keyFor(accountId, term, CalendarSyncKey.TIMETABLE, slot, isCurrent) to fields
        }.also { check(it.size == entries.size) { "日历归属记录重复" } }
    }

    private fun keyFor(
        accountId: String, term: String, source: String, event: String, isCurrent: () -> Boolean,
    ): CalendarSyncKey =
        synchronizedBlock(lock) {
            require(accountId.isNotEmpty() && CalendarSyncKey.termCode.matches(term) && isCurrent())
            val store = store(accountId)
            fun savedId(key: String): String {
                val existing = store.getString(key)
                if (existing != null) {
                    check(CalendarSyncKey.uuid.matches(existing)) { "日历归属记录无法读取" }
                    return existing
                }
                check(isCurrent())
                return Uuid.random().toString().also { store.putStringDurably(key, it) }
            }
            CalendarSyncKey(savedId(NAMESPACE), term, savedId(event), source)
        }
}

fun CourseItem.isTeachingIn(week: Int) =
    !isUserCreated && !isExam && !isSystemCalendar && isInWeek(week)

fun calendarSyncOccurrence(
    course: CustomCourse,
    accountId: String,
    term: String,
    startOfTerm: LocalDate,
    week: Int,
): CalendarSyncOccurrence? {
    if (accountId.isEmpty() || course.accountId != accountId || course.termCode != term ||
        !CalendarSyncKey.termCode.matches(term) || course.id <= 0 || course.createdAt <= 0 ||
        course.dayOfWeek !in 1..7 || week !in 1..53 || course.weekBits.getOrNull(week - 1) != '1') return null

    val date = TermWeeks.dateOf(startOfTerm, week, course.dayOfWeek)
    val dayStart = date.atStartOfDayIn(CampusTimeZone)
    val (start, end) = course.toCourseItem().clockMinutes(XjtuTime.isSummerTime(date.month.ordinal + 1))
    val fields = runCatching {
        CalendarSyncFields(
            course.courseName.trim(), course.location.trim(), decodeAgendaNote(course.note),
            (dayStart + start.minutes).toEpochMilliseconds(), (dayStart + end.minutes).toEpochMilliseconds(),
        )
    }.getOrNull() ?: return null
    return CalendarSyncOccurrence(course, week, fields)
}

/** No action exists for events that disappeared from the local schedule. */
fun calendarSyncChange(
    key: CalendarSyncKey,
    fields: CalendarSyncFields,
    matches: List<CalendarSyncSnapshot>,
): CalendarSyncChange? {
    check(matches.size <= 1) { "系统日历中有重复记录，无法确认归属" }
    val previous = matches.singleOrNull()
    return if (previous?.fields == fields) null else CalendarSyncChange(key, fields, previous)
}
