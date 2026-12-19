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

/** The only calendar writes are a confirmed addition or revision of one saved occurrence. */
interface SystemCalendarWriter {
    suspend fun authorize(readOnly: Boolean): Boolean
    suspend fun read(key: CalendarSyncKey): List<CalendarSyncSnapshot>
    suspend fun write(change: CalendarSyncChange, isCurrent: () -> Boolean): Long
}

@Serializable
data class CalendarSyncKey(
    val accountNamespace: String,
    val term: String,
    val uid: String,
    val source: String,
) {
    init {
        require(uuid.matches(accountNamespace) && uuid.matches(uid) && termCode.matches(term) && source == SOURCE)
    }

    companion object {
        const val SOURCE = "self-created"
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

    fun knownNamespace(accountId: String): String? =
        accountId.takeIf(String::isNotEmpty)?.let { store(it).getString(NAMESPACE) }
            ?.takeIf(CalendarSyncKey.uuid::matches)

    fun clearAccount(accountId: String) {
        require(accountId.isNotEmpty())
        synchronizedBlock(lock) { store(accountId).clear() }
    }

    fun keyFor(occurrence: CalendarSyncOccurrence, isCurrent: () -> Boolean): CalendarSyncKey =
        synchronizedBlock(lock) {
            val course = occurrence.course
            require(course.accountId.isNotEmpty() && course.id > 0 && course.createdAt > 0 &&
                CalendarSyncKey.termCode.matches(course.termCode) && isCurrent())
            val store = store(course.accountId)
            fun savedId(key: String): String {
                val existing = store.getString(key)
                if (existing != null) {
                    check(CalendarSyncKey.uuid.matches(existing)) { "日历归属记录无法读取" }
                    return existing
                }
                check(isCurrent())
                return Uuid.random().toString().also { store.putStringDurably(key, it) }
            }
            CalendarSyncKey(
                savedId(NAMESPACE),
                course.termCode,
                savedId("event:${course.termCode}:${course.id}:${course.createdAt}:${occurrence.week}"),
                CalendarSyncKey.SOURCE,
            )
        }
}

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
    val (start, end) = course.toCourseItem().clockMinutes(XjtuTime.isSummerTime(date.monthNumber))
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

/** Only mint after the writer verified a unique non-recurring event by reading it back.
 * A legacy five-field snapshot cannot establish ownership or capture user edits. */
internal data class CalendarRemovalReceipt(
    val key: CalendarSyncKey,
    val calendarId: Long,
    val event: CalendarSyncSnapshot,
    val instanceToken: String,
    val attributes: String,
) {
    init { require(calendarId > 0 && instanceToken.isNotBlank() && attributes.isNotBlank()) }
}

internal class CalendarRemovalPreview private constructor(
    val receipt: CalendarRemovalReceipt,
    val accountAlias: String,
    private val epoch: Long,
) {
    companion object {
        fun prepare(
            receipt: CalendarRemovalReceipt?, matches: List<CalendarRemovalReceipt>,
            namespace: String, alias: String, epoch: Long, now: Long,
        ): CalendarRemovalPreview? {
            if (receipt == null || matches.singleOrNull() != receipt || receipt.key.accountNamespace != namespace ||
                receipt.event.fields.startMs <= now || alias.isBlank()) return null
            return CalendarRemovalPreview(receipt, alias, epoch)
        }
    }

    /** The platform must compare the complete receipt and remove exactly one event atomically.
     * An ID-only calendar API cannot supply this capability. No fallback to unconditional deletion. */
    fun confirm(
        confirmed: Boolean, currentEpoch: Long, namespace: String, authorized: Boolean,
        now: Long, fresh: List<CalendarRemovalReceipt>, atomicRemove: ((CalendarRemovalReceipt) -> Boolean)?,
    ): Boolean {
        if (!confirmed || currentEpoch != epoch || !authorized || atomicRemove == null ||
            prepare(receipt, fresh, namespace, accountAlias, currentEpoch, now) == null) return false
        return atomicRemove(receipt)
    }
}
