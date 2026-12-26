package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** 一批日程已写进日历：用来立刻记下「上次由本应用写入」的内容，中途被打断也不会丢。 */
typealias CalendarSyncCommitted =
    (calendarId: Long, changes: List<CalendarSyncChange>, removals: List<CalendarSyncRemoval>) -> Unit

/** 支持整学期教务课表同步、单次自建日程同步、目标日历选择、以及本应用日历改名。 */
interface SystemCalendarWriter {
    /** 仅支持就地改名的平台开放，保留原日历及其所有事件。 */
    val renameCalendar: (suspend (CalendarSyncKey, CalendarSyncDestination, String, () -> Boolean) -> Unit)?
        get() = null
    /** 改应用自建日历的颜色（ARGB）；日历还没建时什么都不做。不支持的平台为空，界面不显示这一项。 */
    val setCalendarColor: (suspend (accountNamespace: String, color: Int) -> Unit)?
        get() = null
    /** 能不能给课表日程设课前提醒。 */
    val supportsReminders: Boolean get() = false
    /** 能不能把整学期教务课表批量同步进系统日历。 */
    val supportsTermSync: Boolean get() = true

    /** 能写入并完整核对专属日历的有限重复系列。 */
    val supportsRecurrence: Boolean get() = false
    suspend fun authorize(readOnly: Boolean): Boolean
    /** 非交互式权限检查（供自动同步使用，不得弹权限框）。 */
    fun hasAuthorization(readOnly: Boolean): Boolean = false
    suspend fun read(key: CalendarSyncKey): List<CalendarSyncSnapshot>
    suspend fun preview(key: CalendarSyncKey): CalendarSyncReview =
        CalendarSyncReview(read(key))
    suspend fun write(
        changes: List<CalendarSyncChange>,
        isCurrent: () -> Boolean,
        onCommitted: CalendarSyncCommitted = { _, _, _ -> },
    )

    /** 列出设备上当前可写入的系统日历（应排除其他账号的应用专属日历）。 */
    suspend fun listWritableCalendars(accountNamespace: String? = null): List<CalendarSyncDestination> = emptyList()

    /** 解析目标日历；[targetCalendarId] 为空时返回或预备当前账号专属本地日历。不存在或不可写时返回 null。 */
    suspend fun resolveDestination(
        accountNamespace: String,
        targetCalendarId: Long? = null,
    ): CalendarSyncDestination? = null

    /** 批量读取目标日历下指定账号与学期、来源由本应用创建的日程。 */
    suspend fun readTerm(
        accountNamespace: String,
        term: String,
        source: String,
        destination: CalendarSyncDestination,
    ): Map<CalendarSyncKey, List<CalendarSyncSnapshot>> = emptyMap()

    /** 批量读取并同时标记用户改成全天/重复等受保护的应用日程；[withReminders] 时连提醒一起读。 */
    suspend fun readTermDetailed(
        accountNamespace: String,
        term: String,
        source: String,
        destination: CalendarSyncDestination,
        withReminders: Boolean = false,
    ): CalendarSyncTermRead = CalendarSyncTermRead(readTerm(accountNamespace, term, source, destination))

    /** 批量应用整学期变更计划（新增、更新、清理）。 */
    suspend fun applyTermPlan(
        plan: CalendarSyncBatchPlan,
        isCurrent: () -> Boolean,
        onCommitted: CalendarSyncCommitted = { _, _, _ -> },
    ) {
        if (plan.changes.isNotEmpty()) write(plan.changes, isCurrent, onCommitted)
    }
}

@Serializable
data class CalendarSyncDestination(
    val displayName: String,
    val calendarId: Long? = null,
    val accountName: String = "",
    val isAppOwned: Boolean = true,
) {
    init {
        require(
            displayName.isNotBlank() && displayName.length <= 64 &&
                (calendarId == null || calendarId > 0) &&
                '\u0000' !in displayName && '\u0000' !in accountName,
        )
    }
}

@Serializable
data class CalendarSyncReview(
    val matches: List<CalendarSyncSnapshot>,
    val destination: CalendarSyncDestination? = null,
)

@Serializable
data class CalendarSyncRemoval(
    val key: CalendarSyncKey,
    val previous: CalendarSyncSnapshot,
    val destination: CalendarSyncDestination,
)

@Serializable
data class CalendarSyncTermRead(
    val snapshots: Map<CalendarSyncKey, List<CalendarSyncSnapshot>>,
    val protectedKeys: Set<CalendarSyncKey> = emptySet(),
)

@Serializable
data class CalendarSyncBatchPlan(
    val destination: CalendarSyncDestination,
    val changes: List<CalendarSyncChange>,
    val removals: List<CalendarSyncRemoval>,
    val unchangedCount: Int,
    val protectedCount: Int,
    /** 日历现有内容已与课表完全一致的键，与被保护的键区分开，供 [CalendarSyncStateStore.prepareSnapshots] 补快照。 */
    val unchangedUids: Set<String> = emptySet(),
    val unchangedSeries: Map<String, CalendarSyncFields> = emptyMap(),
    /** 本次写入的重复日程所覆盖的后续课次，平台需在写锁内检查没有并发写入的单周记录。 */
    val seriesMembers: Set<CalendarSyncKey> = emptySet(),
    val recoveredReminders: Map<String, List<Int>> = emptyMap(),
    /** 和所选提醒不一致，又不能确认由本应用写入的日程数，不抢回用户的提醒。 */
    val preservedReminderCount: Int = 0,
) {
    val insertCount: Int get() = changes.count { it.previous == null }
    val updateCount: Int get() = changes.count { it.previous != null }
    val removeCount: Int get() = removals.size
    val hasMutations: Boolean get() = changes.isNotEmpty() || removals.isNotEmpty()
}

@Serializable
data class TermTimetableSummary(
    val term: String,
    val startWeek: Int,
    val endWeek: Int,
    val totalWeeks: Int,
    val courseCount: Int,
    val sessionCount: Int,
)

@Serializable
enum class CalendarSyncRunStatus {
    IDLE,
    SUCCESS,
    NO_PERMISSION,
    TARGET_MISSING,
    FAILED,
}

@Serializable
data class CalendarSyncPreferences(
    val autoSyncEnabled: Boolean = false,
    val targetCalendarId: Long? = null,
    val targetCalendarName: String? = null,
    val targetCalendarAccount: String? = null,
    val lastSyncTerm: String? = null,
    val lastSyncAtMs: Long? = null,
    val lastSyncTargetName: String? = null,
    val lastSyncTargetId: Long? = null,
    val lastSyncStatus: CalendarSyncRunStatus = CalendarSyncRunStatus.IDLE,
    val lastSyncSummary: String = "",
    val lastSyncError: String? = null,
    val lastSyncedFingerprint: String? = null,
    /** 课前几分钟提醒，可多个；空列表是不提醒，null 是不管（不动日程上已有的提醒）。 */
    val reminderMinutes: List<Int>? = null,
    /** 自建日历的颜色（ARGB）；null 是默认色。 */
    val calendarColor: Int? = null,
)

/** 没选过颜色时，新建的自建日历用这个颜色。 */
const val DEFAULT_SYNC_CALENDAR_COLOR: Int = 0xFF3482FF.toInt()

/** 一节课最多设几个提醒。 */
const val MAX_CALENDAR_REMINDERS = 3

/** 提醒规则：[desired] 是要设成的提醒，[written] 是本应用上次写的（按 uid，没记过就是没写过提醒）。 */
class CalendarReminderPolicy(val desired: List<Int>, val written: Map<String, List<Int>>) {
    /** 这条日程的提醒要改成什么；null 表示不用动：已经一致，或用户自己改过。 */
    internal fun changeFor(uid: String, previous: CalendarSyncSnapshot?): List<Int>? {
        if (previous == null) return desired.takeIf { it.isNotEmpty() }
        val actual = previous.reminders ?: return null
        return desired.takeIf { actual != it && actual == written[uid].orEmpty() }
    }
}

fun calendarSyncDisplayName(key: CalendarSyncKey, alias: String?): String {
    val label = alias.orEmpty().filterNot(Char::isISOControl).trim().take(32)
        .dropLastWhile { it in '\uD800'..'\uDBFF' }.trimEnd()
    // 用户自己起的备注已经够区分，不再拼内部编号；归属靠日历的 OWNER_ACCOUNT 认，不靠名字
    return "岱宗盒子课表（${label.ifEmpty { key.accountNamespace.take(8) }}）"
}

fun defaultCalendarDisplayName(accountNamespace: String, singleAccount: Boolean): String {
    if (singleAccount) return "岱宗盒子课表"
    return "岱宗盒子课表（${accountNamespace.take(8)}）"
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

        fun isValidTermCode(term: String): Boolean = termCode.matches(term)

        /** 从去掉 `@xjtu-toolbox` 后缀的 UID 标识严格解析；不符合格式或命名空间/学期/来源则返回 null。 */
        fun parseIdentifier(
            identifier: String,
            expectedNamespace: String? = null,
            expectedTerm: String? = null,
            expectedSource: String? = null,
        ): CalendarSyncKey? {
            if (!identifier.startsWith(MARKER_PREFIX)) return null
            val parts = identifier.removePrefix(MARKER_PREFIX).split('/')
            if (parts.size != 4) return null
            val (source, namespace, term, uid) = parts
            if (expectedSource != null && source != expectedSource) return null
            if (expectedNamespace != null && namespace != expectedNamespace) return null
            if (expectedTerm != null && term != expectedTerm) return null
            return runCatching { CalendarSyncKey(namespace, term, uid, source) }.getOrNull()
        }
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
    val recurrence: CalendarSyncRecurrence? = null,
    /** 只用于兼容旧版的逐课次快照，系统日历中没有这条独立日程。 */
    val seriesAnchorUid: String? = null,
) {
    init {
        require(title.isNotBlank() && title.length <= 5000 && location.length <= 5000 &&
            description.length <= 5000 && startMs < endMs &&
            listOf(title, location, description).none { '\u0000' in it })
    }
}

/** Each host returns these fields only after checking the exact account, source, term and UID marker. */
@Serializable
data class CalendarSyncSnapshot(
    val eventId: Long,
    val fields: CalendarSyncFields,
    /** 日程上现有的提醒（分钟，升序）；没读，或有本应用不会写的样式（邮件、短信、重复的）时为 null，不去动它。 */
    val reminders: List<Int>? = null,
) {
    init { require(eventId > 0) }
}

@Serializable
data class CalendarSyncChange(
    val key: CalendarSyncKey,
    val fields: CalendarSyncFields,
    val previous: CalendarSyncSnapshot? = null,
    val destination: CalendarSyncDestination? = null,
    /** 要写成的提醒；null 表示不动。 */
    val reminders: List<Int>? = null,
    /** 单周同步在平台写锁内再次检查系列归属。 */
    @kotlinx.serialization.Transient val verifyIndependent: (suspend () -> Unit)? = null,
)

data class CalendarSyncOccurrence(val course: CustomCourse, val week: Int, val fields: CalendarSyncFields)

/** 同步状态与上次写入快照（用于识别用户在系统日历里手动改过的日程，避免覆盖或误删）。 */
object CalendarSyncStateStore {
    private val lock = Any()
    private const val KEY_PREFS = "prefs"

    private fun store(accountId: String) = keyValueStore(
        "calendar_sync_state_" + base64UrlEncode(accountId.encodeToByteArray()),
        retainCorruptCopy = false,
    )

    private fun snapshotKey(term: String, calendarId: Long) = "snapshots:$term:$calendarId"
    private fun reminderKey(term: String, calendarId: Long) = "reminders:$term:$calendarId"

    /** 当前设置对应的提醒规则；没设置过提醒时为 null。 */
    fun reminderPolicy(
        accountId: String, term: String, calendarId: Long?, preferences: CalendarSyncPreferences,
    ): CalendarReminderPolicy? = preferences.reminderMinutes?.let { minutes ->
        CalendarReminderPolicy(minutes, calendarId?.let { readReminders(accountId, term, it) }.orEmpty())
    }

    private fun readReminders(accountId: String, term: String, calendarId: Long): Map<String, List<Int>> =
        synchronizedBlock(lock) {
            store(accountId).getString(reminderKey(term, calendarId))
                ?.let { raw -> runCatching { AppJson.decodeFromString<Map<String, List<Int>>>(raw) }.getOrNull() }
                .orEmpty()
        }

    fun readPreferences(accountId: String): CalendarSyncPreferences {
        if (accountId.isEmpty()) return CalendarSyncPreferences()
        return synchronizedBlock(lock) {
            val raw = store(accountId).getString(KEY_PREFS) ?: return@synchronizedBlock CalendarSyncPreferences()
            runCatching { AppJson.decodeFromString<CalendarSyncPreferences>(raw) }
                .getOrElse { CalendarSyncPreferences() }
        }
    }

    fun updatePreferences(
        accountId: String,
        transform: (CalendarSyncPreferences) -> CalendarSyncPreferences,
    ): CalendarSyncPreferences {
        require(accountId.isNotEmpty())
        return synchronizedBlock(lock) {
            val kv = store(accountId)
            val current = kv.getString(KEY_PREFS)
                ?.let { raw -> runCatching { AppJson.decodeFromString<CalendarSyncPreferences>(raw) }.getOrNull() }
                ?: CalendarSyncPreferences()
            val updated = transform(current)
            kv.putStringDurably(KEY_PREFS, AppJson.encodeToString(CalendarSyncPreferences.serializer(), updated))
            updated
        }
    }

    fun readManagedSnapshots(accountId: String, term: String, calendarId: Long): Map<String, CalendarSyncFields> {
        if (accountId.isEmpty() || calendarId <= 0) return emptyMap()
        return synchronizedBlock(lock) {
            val raw = store(accountId).getString(snapshotKey(term, calendarId)) ?: return@synchronizedBlock emptyMap()
            runCatching { AppJson.decodeFromString<Map<String, CalendarSyncFields>>(raw) }
                .map { rows -> rows.filterValues { it.seriesAnchorUid == null } }
                .getOrElse { emptyMap() }
        }
    }

    /**
     * 一次写日历用的记录回调。日历是这次新建的（[destination] 还没有编号）时，先作废这个编号下各学期的旧快照：
     * 系统会复用删掉的日历编号，留着旧的会把没写到的课当成用户删过。平台层建好日历就先回调一次空的。
     */
    fun recorder(accountId: String, destination: CalendarSyncDestination?): CalendarSyncCommitted {
        var created = destination != null && destination.calendarId == null
        return { calendarId, changes, removals ->
            if (created) forgetCalendar(accountId, calendarId)
            created = false
            recordCommitted(accountId, calendarId, changes, removals)
        }
    }

    private fun forgetCalendar(accountId: String, calendarId: Long) = synchronizedBlock(lock) {
        val kv = store(accountId)
        kv.keys().filter { key ->
            (key.startsWith("snapshots:") || key.startsWith("reminders:")) && key.endsWith(":$calendarId")
        }.forEach { kv.putStringDurably(it, null) }
    }

    /**
     * 记下刚写进日历的一批课表日程。在锁内与已有快照合并，前台和后台同时同步也不会互相盖掉。
     * 账号数据已被清除时不再写回。
     */
    fun recordCommitted(
        accountId: String,
        calendarId: Long,
        changes: List<CalendarSyncChange>,
        removals: List<CalendarSyncRemoval> = emptyList(),
    ) {
        val written = changes.filter { it.key.source == CalendarSyncKey.TIMETABLE }
        val removed = removals.filter { it.key.source == CalendarSyncKey.TIMETABLE }
        val key = (written.firstOrNull()?.key ?: removed.firstOrNull()?.key) ?: return
        val removedUids = removed.map { it.key.uid }.toSet()
        merge(accountId, key.accountNamespace, key.term, calendarId, { reminders ->
            val fresh = written.filter { it.previous == null }.map { it.key.uid }.toSet()
            reminders - removedUids - fresh +
                written.mapNotNull { change -> change.reminders?.let { change.key.uid to it } }
        }) { snapshots ->
            snapshots - removedUids + written.associate { it.key.uid to it.fields }
        }
    }

    /**
     * 动手写日历前先理好快照：内容已和课表一致的补上（旧版没存过、或上次写完没来得及存的，从此能识别）。
     */
    fun prepareSnapshots(
        accountId: String,
        calendarId: Long?,
        desired: Map<CalendarSyncKey, CalendarSyncFields>,
        plan: CalendarSyncBatchPlan,
    ) {
        val key = desired.keys.firstOrNull() ?: return
        val same = desired.filterKeys { it.uid in plan.unchangedUids }.mapKeys { it.key.uid }
        merge(accountId, key.accountNamespace, key.term, calendarId ?: return, { it + plan.recoveredReminders }) {
            it + same + plan.unchangedSeries
        }
    }

    private fun merge(
        accountId: String,
        accountNamespace: String,
        term: String,
        calendarId: Long,
        reminders: (Map<String, List<Int>>) -> Map<String, List<Int>>,
        transform: (Map<String, CalendarSyncFields>) -> Map<String, CalendarSyncFields>,
    ) {
        require(accountId.isNotEmpty() && calendarId > 0)
        // 先取课次索引，避免持有状态锁时再获取身份锁。
        val slots = CalendarSyncIds.timetableSlots(accountId, term)
        synchronizedBlock(lock) {
            if (CalendarSyncIds.knownNamespace(accountId) != accountNamespace) return@synchronizedBlock
            val previous = readManagedSnapshots(accountId, term, calendarId)
            val updated = transform(previous)
            if (updated != previous) {
                val compatible = snapshotsForOlderReaders(updated, slots, term)
                store(accountId).putStringDurably(snapshotKey(term, calendarId), AppJson.encodeToString(compatible))
            }
            val previousReminders = readReminders(accountId, term, calendarId)
            val updatedReminders = reminders(previousReminders)
            if (updatedReminders != previousReminders) {
                store(accountId).putStringDurably(reminderKey(term, calendarId), AppJson.encodeToString(updatedReminders))
            }
        }
    }

    fun clearAccount(accountId: String) {
        require(accountId.isNotEmpty())
        synchronizedBlock(lock) { store(accountId).clear() }
    }
}

/** The per-course key includes creation time because the key-value course store can reuse a deleted row ID. */
@OptIn(ExperimentalUuidApi::class)
object CalendarSyncIds {
    private val lock = Any()
    private const val NAMESPACE = "namespace"
    private fun termSlotsKey(term: String) = "term_slots:$term"

    private fun store(accountId: String) = keyValueStore(
        "calendar_sync_" + base64UrlEncode(accountId.encodeToByteArray()), retainCorruptCopy = false,
    )

    internal fun timetableSlots(accountId: String, term: String): Map<String, String> = synchronizedBlock(lock) {
        store(accountId).getString(termSlotsKey(term))?.let { AppJson.decodeFromString<Map<String, String>>(it) }.orEmpty()
    }

    fun hasStoredIdentity(accountId: String): Boolean =
        accountId.isNotEmpty() && synchronizedBlock(lock) { store(accountId).contains(NAMESPACE) }

    fun knownNamespace(accountId: String): String? =
        accountId.takeIf(String::isNotEmpty)?.let { store(it).getString(NAMESPACE) }
            ?.takeIf(CalendarSyncKey.uuid::matches)

    fun ensureNamespace(accountId: String, isCurrent: () -> Boolean): String =
        synchronizedBlock(lock) {
            require(accountId.isNotEmpty() && isCurrent())
            val kv = store(accountId)
            val existing = kv.getString(NAMESPACE)
            if (existing != null) {
                check(CalendarSyncKey.uuid.matches(existing)) { "日历归属记录无法读取" }
                return@synchronizedBlock existing
            }
            check(isCurrent())
            Uuid.random().toString().also { kv.putStringDurably(NAMESPACE, it) }
        }

    fun clearAccount(accountId: String) {
        require(accountId.isNotEmpty())
        synchronizedBlock(lock) {
            store(accountId).clear()
            CalendarSyncStateStore.clearAccount(accountId)
        }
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
        val entries = timetableSlotsForWeek(courses, term, startOfTerm, week)
        return persistSlots(accountId, term, CalendarSyncKey.TIMETABLE, entries, isCurrent)
    }

    /** 计算整学期课表的预览摘要（不创建或写入任何 UUID）。 */
    fun summarizeTermTimetable(
        courses: List<CourseItem>,
        term: String,
        totalWeeks: Int,
    ): TermTimetableSummary {
        val upperWeek = totalWeeks.coerceIn(1, 53)
        val teaching = courses.filter { !it.isUserCreated && !it.isExam && !it.isSystemCalendar }
        var minWeek = Int.MAX_VALUE
        var maxWeek = 0
        val courseKeys = mutableSetOf<String>()
        var sessionCount = 0
        for (week in 1..upperWeek) {
            // 同一门课同一时段的几行，日历里是一条（见 mergeSlot），这里也只数一次
            val weekCourses = teaching.filter { it.isInWeek(week) }
                .distinctBy { Triple(it.dayOfWeek, it.startSection, it.courseCode.trim().ifBlank { it.courseName.trim() }) }
            if (weekCourses.isEmpty()) continue
            if (week < minWeek) minWeek = week
            if (week > maxWeek) maxWeek = week
            weekCourses.forEach { course ->
                val title = course.courseName.trim()
                if (title.isEmpty()) return@forEach
                val id = course.courseCode.trim().ifBlank { title }
                courseKeys += id
                sessionCount++
            }
        }
        return if (sessionCount == 0) {
            TermTimetableSummary(term, 0, 0, upperWeek, 0, 0)
        } else {
            TermTimetableSummary(term, minWeek, maxWeek, upperWeek, courseKeys.size, sessionCount)
        }
    }

    /**
     * 展开整学期所有教学周的课表并分配稳定的 [CalendarSyncKey]。
     * 优先复用旧版单周同步写下的独立键，避免整学期同步时产生重复日程；
     * 新分配的槽位映射合并进 `"term_slots:$term"`，一次持久化提交完成。
     */
    fun termTimetable(
        courses: List<CourseItem>,
        accountId: String,
        term: String,
        startOfTerm: LocalDate,
        totalWeeks: Int,
        isCurrent: () -> Boolean,
    ): Map<CalendarSyncKey, CalendarSyncFields> {
        val upperWeek = totalWeeks.coerceIn(1, 53)
        val entries = (1..upperWeek).flatMap { timetableSlotsForWeek(courses, term, startOfTerm, it) }
            .sortedBy { it.second.startMs }
        return persistSlots(accountId, term, CalendarSyncKey.TIMETABLE, entries, isCurrent)
    }

    /** 这一周的课次。同一门课同一时段分在几间教室、几位老师名下的（分组实验），合成一次，地点和老师都写上。 */
    private fun timetableSlotsForWeek(
        courses: List<CourseItem>,
        term: String,
        startOfTerm: LocalDate,
        week: Int,
    ): List<Pair<String, CalendarSyncFields>> = courses.filter { it.isTeachingIn(week) }.distinct().map { course ->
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
    }.groupBy({ it.first }, { it.second }).map { (slot, rows) -> slot to rows.reduce(::mergeSlot) }.sortedBy { it.second.startMs }

    private fun mergeSlot(a: CalendarSyncFields, b: CalendarSyncFields): CalendarSyncFields {
        fun join(x: String, y: String) = (x.split("；") + y.split("；")).filter { it.isNotBlank() }.distinct().joinToString("；")
        return a.copy(
            location = join(a.location, b.location), description = join(a.description, b.description),
            startMs = minOf(a.startMs, b.startMs), endMs = maxOf(a.endMs, b.endMs),
        )
    }

    private fun persistSlots(
        accountId: String,
        term: String,
        source: String,
        entries: List<Pair<String, CalendarSyncFields>>,
        isCurrent: () -> Boolean,
    ): Map<CalendarSyncKey, CalendarSyncFields> = synchronizedBlock(lock) {
        require(accountId.isNotEmpty() && CalendarSyncKey.termCode.matches(term) && isCurrent())
        if (entries.isEmpty()) return@synchronizedBlock emptyMap()
        val kv = store(accountId)
        val ns = kv.getString(NAMESPACE)?.also {
            check(CalendarSyncKey.uuid.matches(it)) { "日历归属记录无法读取" }
        } ?: run {
            check(isCurrent())
            Uuid.random().toString().also { kv.putStringDurably(NAMESPACE, it) }
        }
        val batchKey = termSlotsKey(term)
        val savedBatch = kv.getString(batchKey)
            ?.let { raw -> runCatching { AppJson.decodeFromString<Map<String, String>>(raw) }.getOrNull() }
            .orEmpty()
            .toMutableMap()
        var batchDirty = false
        val result = entries.associate { (slot, fields) ->
            // 优先兼容旧版逐条存储的 UUID，再查本学期批量表，都没有才生成新 UUID
            val uid = kv.getString(slot)?.also {
                check(CalendarSyncKey.uuid.matches(it)) { "日历归属记录无法读取" }
            } ?: savedBatch[slot]?.also {
                check(CalendarSyncKey.uuid.matches(it)) { "日历归属记录无法读取" }
            } ?: run {
                check(isCurrent())
                Uuid.random().toString().also {
                    savedBatch[slot] = it
                    batchDirty = true
                }
            }
            CalendarSyncKey(ns, term, uid, source) to fields
        }
        if (batchDirty) {
            check(isCurrent())
            kv.putStringDurably(batchKey, AppJson.encodeToString(savedBatch))
        }
        check(result.size == entries.size) { "日历归属记录重复" }
        result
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

/** 单次预览变更判定：仅支持新增或更新唯一匹配的本应用日程。 */
fun calendarSyncChange(
    key: CalendarSyncKey,
    fields: CalendarSyncFields,
    matches: List<CalendarSyncSnapshot>,
): CalendarSyncChange? {
    check(matches.size <= 1) { "系统日历中有重复记录，无法确认归属" }
    val previous = matches.singleOrNull()
    return if (previous?.fields == fields) null else CalendarSyncChange(key, fields, previous)
}

/** 生成可复现的整学期同步指纹（纯 Kotlin 64 位 FNV-1a，跨端一致）。 */
fun termSyncFingerprint(
    term: String,
    targetCalendarId: Long?,
    entries: Map<CalendarSyncKey, CalendarSyncFields>,
): String {
    var hash = -3750763034362895579L // 0xcbf29ce484222325
    val prime = 1099511628211L
    fun feed(text: String) {
        for (ch in text) {
            hash = hash xor ch.code.toLong()
            hash *= prime
        }
        hash = hash xor 0x1fL
        hash *= prime
    }
    feed(term)
    feed(targetCalendarId?.toString() ?: "app-owned")
    entries.entries.sortedBy { it.key.uid }.forEach { (key, fields) ->
        feed(key.uid)
        feed(fields.title)
        feed(fields.location)
        feed(fields.description)
        feed(fields.startMs.toString())
        feed(fields.endMs.toString())
        fields.recurrence?.let { feed(it.rule) }
    }
    return hash.toULong().toString(16).padStart(16, '0')
}

/**
 * 整学期同步差量规划：
 * - 新增本地有、日历无的课次；写过又被用户在日历里删掉的不再加回（整个日历删掉重建时记录随之作废，会全部重写）；
 * - 仅更新内容与上次写入快照一致的未改写应用日程；
 * - 仅清理本地已消失且未被用户手动改写的应用日程；
 * - 若日历中某应用日程与上次写入快照不一致、没有快照可对（旧版单周同步没存过），或在 [protectedKeys] 中，
 *   则视为用户手动修改，跳过更新和删除；
 * - 只改过提醒的不算改过内容：课表照常更新，提醒保持用户改的（见 [CalendarReminderPolicy]）。
 */
fun buildTermSyncPlan(
    destination: CalendarSyncDestination,
    desired: Map<CalendarSyncKey, CalendarSyncFields>,
    existing: Map<CalendarSyncKey, List<CalendarSyncSnapshot>>,
    managedSnapshots: Map<String, CalendarSyncFields>,
    protectedKeys: Set<CalendarSyncKey> = emptySet(),
    reminders: CalendarReminderPolicy? = null,
    recurrenceAccountId: String? = null,
): CalendarSyncBatchPlan {
    val series = if (recurrenceAccountId != null && destination.isAppOwned && desired.isNotEmpty()) {
        prepareTimetableSeries(recurrenceAccountId, desired, existing, managedSnapshots, protectedKeys, reminders)
    } else null
    val plan = planTermChanges(
        destination, series?.entries ?: desired, existing, managedSnapshots, series?.protectedKeys ?: protectedKeys, reminders,
    )
    if (series == null) return plan
    val covered = plan.changes.flatMapTo(mutableSetOf()) { series.members[it.key].orEmpty() }
    return plan.copy(seriesMembers = covered, recoveredReminders = series.recoveredReminders)
}

private fun planTermChanges(
    destination: CalendarSyncDestination,
    desired: Map<CalendarSyncKey, CalendarSyncFields>,
    existing: Map<CalendarSyncKey, List<CalendarSyncSnapshot>>,
    managedSnapshots: Map<String, CalendarSyncFields>,
    protectedKeys: Set<CalendarSyncKey>,
    reminders: CalendarReminderPolicy?,
): CalendarSyncBatchPlan {
    val changes = mutableListOf<CalendarSyncChange>()
    val removals = mutableListOf<CalendarSyncRemoval>()
    val unchangedUids = mutableSetOf<String>()
    var protectedCount = 0
    var preservedReminderCount = 0

    for ((key, fields) in desired.entries.sortedBy { it.value.startMs }) {
        if (key in protectedKeys) {
            protectedCount++
            continue
        }
        val matches = existing[key].orEmpty()
        check(matches.size <= 1) { "系统日历中有重复记录，无法确认归属" }
        val previous = matches.singleOrNull()
        val reminder = reminders?.changeFor(key.uid, previous)
        // 例如系统写入了别的提醒值，重试时没有可核对的回执。保留实际值，但不能把它报成同步成功。
        if (previous != null && reminders != null && reminder == null && previous.reminders != reminders.desired) {
            preservedReminderCount++
        }
        when {
            // 写过、现在没了：用户自己删的，不再加回来
            previous == null && destination.calendarId != null && key.uid in managedSnapshots -> protectedCount++
            previous == null -> changes += CalendarSyncChange(key, fields, null, destination, reminder)
            previous.fields == fields && reminder == null -> unchangedUids += key.uid
            previous.fields != fields && previous.fields != managedSnapshots[key.uid] -> protectedCount++
            else -> changes += CalendarSyncChange(key, fields, previous, destination, reminder)
        }
    }

    for ((key, matches) in existing.entries.sortedBy { it.key.uid }) {
        if (key in desired) continue
        if (key in protectedKeys) {
            protectedCount++
            continue
        }
        check(matches.size <= 1) { "系统日历中有重复记录，无法确认归属" }
        val previous = matches.singleOrNull() ?: continue
        if (previous.fields != managedSnapshots[key.uid]) {
            protectedCount++
        } else {
            removals += CalendarSyncRemoval(key, previous, destination)
        }
    }

    return CalendarSyncBatchPlan(
        destination = destination,
        changes = changes,
        removals = removals,
        unchangedCount = unchangedUids.size,
        protectedCount = protectedCount,
        unchangedUids = unchangedUids,
        preservedReminderCount = preservedReminderCount,
        unchangedSeries = desired.filter { (key, fields) -> key.uid in unchangedUids && fields.recurrence != null }
            .mapKeys { it.key.uid },
    )
}

/**
 * 按用户的选择找目标日历。选的是别的日历时名字和账户也要对得上：系统会复用删掉的日历编号，
 * 只认编号可能写进另一个日历。对不上返回 null，让用户重新选。
 */
suspend fun SystemCalendarWriter.resolveTarget(
    accountNamespace: String,
    preferences: CalendarSyncPreferences,
): CalendarSyncDestination? = resolveDestination(accountNamespace, preferences.targetCalendarId)?.takeIf {
    preferences.targetCalendarId == null ||
        (it.displayName == preferences.targetCalendarName && it.accountName == preferences.targetCalendarAccount)
}

/** 刚新建的自建日历涂上用户选的颜色；涂不上不影响同步。 */
suspend fun SystemCalendarWriter.colorNewCalendar(accountId: String, destination: CalendarSyncDestination) {
    if (!destination.isAppOwned || destination.calendarId != null) return
    val color = CalendarSyncStateStore.readPreferences(accountId).calendarColor ?: return
    val namespace = CalendarSyncIds.knownNamespace(accountId) ?: return
    try {
        setCalendarColor?.invoke(namespace, color)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
    }
}
