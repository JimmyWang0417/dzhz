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
    /** Optional system UI. True only after the application has left and regained the foreground. */
    val visitCalendar: (suspend (requestedAtMs: Long, launchBeforeMs: Long) -> Boolean)? get() = null
    /** 仅支持就地改名的平台开放，保留原日历及其所有事件。 */
    val renameCalendar: (suspend (CalendarSyncKey, CalendarSyncDestination, String, () -> Boolean) -> Unit)?
        get() = null
    suspend fun authorize(readOnly: Boolean): Boolean
    suspend fun read(key: CalendarSyncKey): List<CalendarSyncSnapshot>
    suspend fun preview(key: CalendarSyncKey): CalendarSyncReview =
        CalendarSyncReview(read(key))
    suspend fun write(change: CalendarSyncChange, isCurrent: () -> Boolean): Long
}

@Serializable
data class CalendarSyncDestination(val displayName: String, val calendarId: Long? = null) {
    init { require(displayName.isNotBlank() && displayName.length <= 64 && (calendarId == null || calendarId > 0)) }
}

@Serializable
data class CalendarSyncReview(
    val matches: List<CalendarSyncSnapshot>,
    val destination: CalendarSyncDestination? = null,
) {
    fun canVisit(nowMs: Long): Boolean = destination?.calendarId != null &&
        matches.singleOrNull()?.let { it.fields.startMs > nowMs } == true
}

enum class CalendarVisitResult { UNCHANGED, CHANGED, NOT_FOUND, UNKNOWN }

/** Read-only observation. A missing marker may also mean the user moved the event. */
fun calendarVisitResult(before: CalendarSyncReview, after: CalendarSyncReview): CalendarVisitResult {
    val original = before.matches.singleOrNull() ?: return CalendarVisitResult.UNKNOWN
    if (before.destination?.calendarId == null || before.destination != after.destination) {
        return CalendarVisitResult.UNKNOWN
    }
    if (after.matches.isEmpty()) return CalendarVisitResult.NOT_FOUND
    val current = after.matches.singleOrNull() ?: return CalendarVisitResult.UNKNOWN
    return when {
        current.eventId != original.eventId -> CalendarVisitResult.UNKNOWN
        current.fields != original.fields -> CalendarVisitResult.CHANGED
        else -> CalendarVisitResult.UNCHANGED
    }
}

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
    val singleOccurrence: Boolean,
) {
    init { require(calendarId > 0 && instanceToken.isNotBlank() && attributes.isNotBlank() && singleOccurrence) }
}

internal enum class CalendarRemovalResult { NOT_SUBMITTED, CHANGED, PENDING_VERIFICATION, VERIFIED_REMOVED }

internal class CalendarRemovalPreview private constructor(
    val receipt: CalendarRemovalReceipt,
    val accountAlias: String,
    private val epoch: Long,
) {
    private var submitted = false

    companion object {
        fun prepare(
            receipt: CalendarRemovalReceipt?, matches: List<CalendarRemovalReceipt>,
            namespace: String, term: String, alias: String, epoch: Long, now: Long,
        ): CalendarRemovalPreview? {
            if (receipt == null || matches.singleOrNull() != receipt || receipt.key.accountNamespace != namespace ||
                receipt.key.term != term || receipt.event.fields.startMs <= now || alias.isBlank()) return null
            return CalendarRemovalPreview(receipt, alias, epoch)
        }
    }

    /**
     * The platform must compare the complete receipt and remove one event atomically.
     * A null mutation result means the outcome is unknown. Only VERIFIED_REMOVED permits clearing the receipt.
     */
    fun confirm(
        confirmed: Boolean, currentEpoch: Long, namespace: String, term: String, authorized: Boolean,
        now: Long, fresh: List<CalendarRemovalReceipt>?, atomicRemove: ((CalendarRemovalReceipt) -> Boolean?)?,
        verifyAbsent: (CalendarRemovalReceipt) -> Boolean,
    ): CalendarRemovalResult {
        if (!confirmed || currentEpoch != epoch || !authorized || atomicRemove == null || fresh == null ||
            prepare(receipt, fresh, namespace, term, accountAlias, currentEpoch, now) == null) {
            return CalendarRemovalResult.NOT_SUBMITTED
        }
        val alreadySubmitted = synchronizedBlock(this) {
            val previous = submitted
            submitted = true
            previous
        }
        if (alreadySubmitted) return CalendarRemovalResult.NOT_SUBMITTED
        return when (atomicRemove(receipt)) {
            false -> CalendarRemovalResult.CHANGED
            null -> CalendarRemovalResult.PENDING_VERIFICATION
            true -> if (verifyAbsent(receipt)) CalendarRemovalResult.VERIFIED_REMOVED
                else CalendarRemovalResult.PENDING_VERIFICATION
        }
    }
}
