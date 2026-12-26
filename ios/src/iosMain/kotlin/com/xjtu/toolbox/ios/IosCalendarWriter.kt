package com.xjtu.toolbox.ios

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.CalendarSyncBatchPlan
import com.xjtu.toolbox.schedule.CalendarSyncChange
import com.xjtu.toolbox.schedule.CalendarSyncCommitted
import com.xjtu.toolbox.schedule.CalendarSyncDestination
import com.xjtu.toolbox.schedule.CalendarSyncFields
import com.xjtu.toolbox.schedule.CalendarSyncIds
import com.xjtu.toolbox.schedule.CalendarSyncKey
import com.xjtu.toolbox.schedule.CalendarSyncRemoval
import com.xjtu.toolbox.schedule.CalendarSyncReview
import com.xjtu.toolbox.schedule.CalendarSyncSnapshot
import com.xjtu.toolbox.schedule.CalendarSyncTermRead
import com.xjtu.toolbox.schedule.DEFAULT_SYNC_CALENDAR_COLOR
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.SystemCalendarWriter
import com.xjtu.toolbox.schedule.calendarSyncDisplayName
import com.xjtu.toolbox.schedule.defaultCalendarDisplayName
import com.xjtu.toolbox.util.CAMPUS_TIME_ZONE_ID
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import platform.EventKit.EKAlarm
import platform.EventKit.EKCalendar
import platform.EventKit.EKEntityType
import platform.EventKit.EKEvent
import platform.EventKit.EKEventStore
import platform.EventKit.EKSource
import platform.EventKit.EKSourceType
import platform.EventKit.EKSpan
import platform.Foundation.NSError
import platform.Foundation.NSTimeZone
import platform.Foundation.NSURL
import platform.Foundation.timeZoneWithName
import platform.UIKit.UIColor
import kotlin.math.roundToInt
import kotlin.time.Instant

/**
 * 本应用写的日程靠网址认：EventKit 不让应用自己定 UID，网址是唯一能原样存回来的自定义字段，
 * 点开它正好回到本应用的日程页。后面接公共层的归属标识。
 */
internal const val IOS_CALENDAR_MARKER = "xjtu://schedule?sync="

/** 每个学校账号的课表日历是哪一个。日历上没有能写归属的字段，记在本机。 */
internal object IosCalendarOwners {
    private const val PREFIX = "calendar:"
    private val store by lazy { keyValueStore("ios_calendar_owners") }

    fun get(namespace: String): String? = store.getString(PREFIX + namespace)
    fun set(namespace: String, identifier: String) = store.putStringDurably(PREFIX + namespace, identifier)
    fun remove(namespace: String) = store.putStringDurably(PREFIX + namespace, null)

    /** 别的学校账号的课表日历，不能当普通日历写。 */
    fun others(namespace: String?): Set<String> =
        store.keys().filter { it.startsWith(PREFIX) && it != PREFIX + namespace.orEmpty() }.mapNotNull(store::getString).toSet()
}

/**
 * 把课表、自建日程写进系统日历。默认写进单独建的一个日历，用户也可以选自己的日历；
 * 只动带本应用标记、且内容和上次读到的一致的日程，用户改过的一律不碰。
 */
internal class IosCalendarWriter(private val store: EKEventStore) : SystemCalendarWriter {
    private val writeAccess = Mutex()

    override val supportsReminders: Boolean get() = true

    override fun hasAuthorization(readOnly: Boolean): Boolean = IosCalendar.hasPermission()

    override suspend fun authorize(readOnly: Boolean): Boolean = IosCalendar.requestPermission()

    // ── 日历 ──

    private fun allCalendars(): List<EKCalendar> =
        store.calendarsForEntityType(EKEntityType.EKEntityTypeEvent).filterIsInstance<EKCalendar>()

    private fun EKCalendar.numericId(): Long = iosStableId(calendarIdentifier)

    private fun EKCalendar.toDestination(owned: Boolean) = CalendarSyncDestination(
        displayName = title.filterNot { it == '\u0000' }.ifBlank { "未命名日历" }.take(64),
        calendarId = numericId(),
        accountName = source?.title.orEmpty().filterNot { it == '\u0000' },
        isAppOwned = owned,
    )

    /** 用户在日历应用里把它删掉之后是 null，下次写入时重建。 */
    private fun ownedCalendar(namespace: String): EKCalendar? =
        IosCalendarOwners.get(namespace)?.let { store.calendarWithIdentifier(it) }

    private fun newDestination(namespace: String): CalendarSyncDestination {
        val accounts = iosAccounts.current().accounts.filter { it.accountId != DEMO_ACCOUNT_ID }
        check(accounts.any { CalendarSyncIds.knownNamespace(it.accountId) == namespace }) { "日历账号归属已变化" }
        return CalendarSyncDestination(defaultCalendarDisplayName(namespace, singleAccount = accounts.size == 1))
    }

    private fun findCalendar(id: Long): EKCalendar? = allCalendars().firstOrNull { it.numericId() == id }

    override suspend fun listWritableCalendars(accountNamespace: String?): List<CalendarSyncDestination> = onIo {
        val own = accountNamespace?.let(IosCalendarOwners::get)
        val others = IosCalendarOwners.others(accountNamespace)
        allCalendars().filter { it.allowsContentModifications && it.calendarIdentifier !in others }
            .map { it.toDestination(owned = it.calendarIdentifier == own) }
    }

    override suspend fun resolveDestination(accountNamespace: String, targetCalendarId: Long?): CalendarSyncDestination? = onIo {
        resolve(accountNamespace, targetCalendarId)
    }

    private fun resolve(namespace: String, targetCalendarId: Long?): CalendarSyncDestination? {
        val own = ownedCalendar(namespace)
        if (targetCalendarId == null) return own?.toDestination(owned = true) ?: newDestination(namespace)
        val target = findCalendar(targetCalendarId)?.takeIf { it.allowsContentModifications } ?: return null
        if (target.calendarIdentifier in IosCalendarOwners.others(namespace)) return null
        return target.toDestination(owned = target.calendarIdentifier == own?.calendarIdentifier)
    }

    /** 新建课表日历。放在哪个账户由系统说了算：有的账户（如 Exchange）不让第三方建日历，挨个试。 */
    private fun createCalendar(namespace: String, name: String): EKCalendar {
        val sources = store.sources.filterIsInstance<EKSource>()
        val candidates = (
            listOfNotNull(store.defaultCalendarForNewEvents?.source) +
                sources.filter { it.sourceType == EKSourceType.EKSourceTypeLocal } +
                sources.filter { it.sourceType == EKSourceType.EKSourceTypeCalDAV }
            ).distinctBy { it.sourceIdentifier }
        var reason: String? = null
        for (candidate in candidates) {
            val calendar = EKCalendar.calendarForEntityType(EKEntityType.EKEntityTypeEvent, eventStore = store)
            calendar.source = candidate
            calendar.title = name
            calendar.paint(DEFAULT_SYNC_CALENDAR_COLOR)
            reason = attempt { store.saveCalendar(calendar, commit = true, error = it) }
            if (reason == null) {
                IosCalendarOwners.set(namespace, calendar.calendarIdentifier)
                return calendar
            }
        }
        error("系统没有允许新建日历" + reason?.let { "：$it" }.orEmpty())
    }

    private fun EKCalendar.paint(argb: Int) {
        fun channel(shift: Int) = ((argb shr shift) and 0xFF) / 255.0
        CGColor = UIColor(red = channel(16), green = channel(8), blue = channel(0), alpha = 1.0).CGColor
    }

    override val setCalendarColor: suspend (String, Int) -> Unit = { accountNamespace, color ->
        onIo {
            writeAccess.withLock {
                ownedCalendar(accountNamespace)?.let { calendar ->
                    calendar.paint(color)
                    commitOrThrow("日历颜色没有改成") { store.saveCalendar(calendar, commit = true, error = it) }
                }
            }
        }
    }

    override val renameCalendar: suspend (CalendarSyncKey, CalendarSyncDestination, String, () -> Boolean) -> Unit =
        { key, previous, alias, current ->
            onIo {
                writeAccess.withLock {
                    requireCurrent(current)
                    val calendar = ownedCalendar(key.accountNamespace)
                    check(calendar != null && calendar.toDestination(owned = true) == previous) { "日历已变化，请重新预览" }
                    calendar.title = if (alias.isBlank()) newDestination(key.accountNamespace).displayName
                        else calendarSyncDisplayName(key, alias)
                    commitOrThrow("日历名称没有改成") { store.saveCalendar(calendar, commit = true, error = it) }
                }
            }
        }

    // ── 读 ──

    override suspend fun read(key: CalendarSyncKey): List<CalendarSyncSnapshot> = preview(key).matches

    override suspend fun preview(key: CalendarSyncKey): CalendarSyncReview = onIo {
        val calendar = ownedCalendar(key.accountNamespace)
        if (calendar == null) CalendarSyncReview(emptyList(), newDestination(key.accountNamespace))
        else CalendarSyncReview(
            // 预览不带提醒：公共层按「内容一样就不用改」比较
            strictSnapshots(ownedEvents(calendar, key.accountNamespace, key.term, key.source)[key].orEmpty()),
            calendar.toDestination(owned = true),
        )
    }

    override suspend fun readTerm(
        accountNamespace: String,
        term: String,
        source: String,
        destination: CalendarSyncDestination,
    ): Map<CalendarSyncKey, List<CalendarSyncSnapshot>> =
        readTermDetailed(accountNamespace, term, source, destination).snapshots

    override suspend fun readTermDetailed(
        accountNamespace: String,
        term: String,
        source: String,
        destination: CalendarSyncDestination,
        withReminders: Boolean,
    ): CalendarSyncTermRead = onIo {
        val calendar = destination.calendarId?.let(::findCalendar) ?: return@onIo CalendarSyncTermRead(emptyMap())
        val snapshots = linkedMapOf<CalendarSyncKey, List<CalendarSyncSnapshot>>()
        val protectedKeys = linkedSetOf<CalendarSyncKey>()
        for ((key, events) in ownedEvents(calendar, accountNamespace, term, source)) {
            val found = events.map { snapshotOf(it, withReminders) }
            // 用户改成全天、重复，或改成本应用不会写的样子：整条保护起来
            if (found.any { it == null }) protectedKeys += key else snapshots[key] = found.filterNotNull()
        }
        CalendarSyncTermRead(snapshots, protectedKeys)
    }

    /** 这个日历里带本应用标记、属于这个账号这个学期的日程。 */
    private fun ownedEvents(
        calendar: EKCalendar,
        namespace: String,
        term: String,
        source: String,
    ): Map<CalendarSyncKey, List<EKEvent>> {
        val (from, to) = termWindow(term)
        val predicate = store.predicateForEventsWithStartDate(from.toNSDate(), endDate = to.toNSDate(), calendars = listOf(calendar))
        val found = linkedMapOf<CalendarSyncKey, MutableList<EKEvent>>()
        for (event in store.eventsMatchingPredicate(predicate).filterIsInstance<EKEvent>()) {
            val marker = event.URL?.absoluteString?.takeIf { it.startsWith(IOS_CALENDAR_MARKER) } ?: continue
            val uid = marker.removePrefix(IOS_CALENDAR_MARKER)
            if (!uid.endsWith(SystemCalendarRules.OWN_UID_SUFFIX)) continue
            val key = CalendarSyncKey.parseIdentifier(
                uid.removeSuffix(SystemCalendarRules.OWN_UID_SUFFIX), namespace, term, source,
            ) ?: continue
            val same = found.getOrPut(key) { mutableListOf() }
            // 用户改成重复日程后，系统会把每一次都列出来，它们是同一条
            if (same.none { it.calendarItemIdentifier == event.calendarItemIdentifier }) same += event
        }
        return found
    }

    /** 「2026-2027-1」这一学年前后各宽几个月：EventKit 只能按时间段查，一次最长四年。 */
    private fun termWindow(term: String): Pair<Instant, Instant> {
        val year = term.substringBefore('-').toInt()
        return LocalDate(year, 6, 1).atStartOfDayIn(CampusTimeZone) to LocalDate(year + 1, 12, 1).atStartOfDayIn(CampusTimeZone)
    }

    /** 全天、重复的，以及字段不合规的返回 null。 */
    private fun snapshotOf(event: EKEvent, withReminders: Boolean): CalendarSyncSnapshot? {
        if (event.allDay || event.hasRecurrenceRules) return null
        val start = event.startDate?.toEpochMs() ?: return null
        val end = event.endDate?.toEpochMs() ?: return null
        val fields = runCatching {
            CalendarSyncFields(event.title.orEmpty(), event.location.orEmpty(), event.notes.orEmpty(), start, end)
        }.getOrNull() ?: return null
        return CalendarSyncSnapshot(iosStableId(event.calendarItemIdentifier), fields, if (withReminders) remindersOf(event) else null)
    }

    /** 按地点、按绝对时刻、开始以后才响的提醒不是本应用写的，返回 null 表示别动。 */
    private fun remindersOf(event: EKEvent): List<Int>? {
        val alarms = event.alarms.orEmpty().filterIsInstance<EKAlarm>()
        val minutes = alarms.map { alarm ->
            val before = -alarm.relativeOffset
            if (alarm.absoluteDate != null || alarm.structuredLocation != null || before < 0 || before % 60.0 != 0.0) return null
            (before / 60.0).roundToInt()
        }
        return minutes.distinct().sorted().takeIf { it.size == alarms.size }
    }

    private fun strictSnapshots(events: List<EKEvent>): List<CalendarSyncSnapshot> = events.map { event ->
        checkNotNull(snapshotOf(event, withReminders = false)) { "系统日历事件归属无法确认" }
    }

    // ── 写 ──

    override suspend fun write(changes: List<CalendarSyncChange>, isCurrent: () -> Boolean, onCommitted: CalendarSyncCommitted) {
        val first = changes.firstOrNull() ?: return
        val destination = checkNotNull(first.destination)
        require(changes.all { it.destination == destination }) { "同步变更写往不同的日历" }
        applyTermPlan(
            CalendarSyncBatchPlan(destination, changes, removals = emptyList(), unchangedCount = 0, protectedCount = 0),
            isCurrent, onCommitted,
        )
    }

    override suspend fun applyTermPlan(plan: CalendarSyncBatchPlan, isCurrent: () -> Boolean, onCommitted: CalendarSyncCommitted) {
        if (!plan.hasMutations) return
        val sample = plan.changes.firstOrNull()?.key ?: plan.removals.first().key
        val keys = plan.changes.map { it.key } + plan.removals.map { it.key }
        require(keys.distinct().size == keys.size) { "同步变更存在重复键" }
        require(keys.all { it.accountNamespace == sample.accountNamespace && it.term == sample.term && it.source == sample.source }) {
            "同步变更跨账号或跨学期"
        }
        onIo {
            writeAccess.withLock {
                requireCurrent(isCurrent)
                val calendar = openDestination(plan, sample.accountNamespace, isCurrent, onCommitted)
                val calendarId = calendar.numericId()
                val existing = ownedEvents(calendar, sample.accountNamespace, sample.term, sample.source)
                // 一批一提交、一批一记：中途被打断时，已写进去的仍认得出是本应用写的
                for (batch in plan.changes.chunked(MAX_BATCH)) {
                    commitBatch(isCurrent) { batch.forEach { upsert(calendar, it, existing[it.key].orEmpty()) } }
                    onCommitted(calendarId, batch, emptyList())
                }
                for (batch in plan.removals.chunked(MAX_BATCH)) {
                    commitBatch(isCurrent) { batch.forEach { remove(it, existing[it.key].orEmpty()) } }
                    onCommitted(calendarId, emptyList(), batch)
                }
                requireCurrent(isCurrent)
                verify(plan, ownedEvents(calendar, sample.accountNamespace, sample.term, sample.source))
            }
        }
    }

    /** 找到预览时说好的那个日历；还没有就新建。对不上就停，让用户重新预览。 */
    private suspend fun openDestination(
        plan: CalendarSyncBatchPlan,
        namespace: String,
        isCurrent: () -> Boolean,
        onCommitted: CalendarSyncCommitted,
    ): EKCalendar {
        val destination = plan.destination
        if (!destination.isAppOwned) {
            val target = findCalendar(checkNotNull(destination.calendarId) { "目标日历无效" })
            check(target != null && resolve(namespace, destination.calendarId) == destination) { "目标日历已变化，请重新预览" }
            return target
        }
        val own = ownedCalendar(namespace)
        if (own != null) {
            check(own.toDestination(owned = true) == destination) { "日历已变化，请重新预览" }
            return own
        }
        check(destination.calendarId == null) { "日历已变化，请重新预览" }
        check(plan.changes.all { it.previous == null } && plan.removals.isEmpty()) { "日历归属无法确认" }
        requireCurrent(isCurrent)
        return createCalendar(namespace, destination.displayName)
            .also { onCommitted(it.numericId(), emptyList(), emptyList()) }
    }

    private suspend fun commitBatch(isCurrent: () -> Boolean, edit: () -> Unit) {
        requireCurrent(isCurrent)
        try {
            edit()
            requireCurrent(isCurrent)
            commitOrThrow("系统日历写入失败") { store.commit(it) }
        } catch (failure: Throwable) {
            // 这一批只写了一半，丢掉没提交的
            store.reset()
            throw failure
        }
    }

    private fun upsert(calendar: EKCalendar, change: CalendarSyncChange, matches: List<EKEvent>) {
        val event = target(change.previous, matches) ?: EKEvent.eventWithEventStore(store).also {
            it.calendar = calendar
            it.URL = NSURL.URLWithString(IOS_CALENDAR_MARKER + change.key.identifier + SystemCalendarRules.OWN_UID_SUFFIX)
            checkNotNull(it.URL) { "日程标记无效" }
        }
        val fields = change.fields
        event.title = fields.title
        event.location = fields.location.ifEmpty { null }
        event.notes = fields.description.ifEmpty { null }
        event.timeZone = NSTimeZone.timeZoneWithName(CAMPUS_TIME_ZONE_ID)
        event.startDate = Instant.fromEpochMilliseconds(fields.startMs).toNSDate()
        event.endDate = Instant.fromEpochMilliseconds(fields.endMs).toNSDate()
        change.reminders?.let { minutes ->
            event.alarms = minutes.map { EKAlarm.alarmWithRelativeOffset(it * -60.0) }.ifEmpty { null }
        }
        commitOrThrow("日程「${fields.title}」没有写进系统日历") {
            store.saveEvent(event, EKSpan.EKSpanThisEvent, commit = false, error = it)
        }
    }

    private fun remove(removal: CalendarSyncRemoval, matches: List<EKEvent>) {
        val event = checkNotNull(target(removal.previous, matches)) { "系统日历已变化，请重新预览" }
        commitOrThrow("旧日程没有清理掉") {
            store.removeEvent(event, EKSpan.EKSpanThisEvent, commit = false, error = it)
        }
    }

    /** 核对日历里的还是规划时读到的那条；新增时要求原来没有。 */
    private fun target(previous: CalendarSyncSnapshot?, matches: List<EKEvent>): EKEvent? {
        if (previous == null) {
            check(matches.isEmpty()) { "系统日历已变化，请重新预览" }
            return null
        }
        val event = matches.singleOrNull()
        val now = event?.let { snapshotOf(it, withReminders = previous.reminders != null) }
        check(event != null && now == previous) { "系统日历已变化，请重新预览" }
        return event
    }

    private fun verify(plan: CalendarSyncBatchPlan, written: Map<CalendarSyncKey, List<EKEvent>>) {
        for (change in plan.changes) {
            val event = written[change.key].orEmpty().singleOrNull()
            check(event != null && snapshotOf(event, withReminders = false)?.fields == change.fields) {
                "系统日历结果无法确认，请重新同步"
            }
        }
        for (removal in plan.removals) {
            check(written[removal.key].isNullOrEmpty()) { "旧日程清理结果无法确认，请重新同步" }
        }
    }

    // ── 小工具 ──

    private suspend fun requireCurrent(isCurrent: () -> Boolean) {
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) throw CancellationException("账号或学期已切换")
        check(IosCalendar.hasPermission()) { "日历权限未授予" }
    }

    /** 日历库的查询和提交都会阻塞，不能放在主线程。 */
    private suspend fun <T> onIo(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        check(IosCalendar.hasPermission()) { "日历读取权限未授予" }
        block()
    }

    /** 成功返回 null，失败返回系统给的原因。 */
    private fun attempt(action: (CPointer<ObjCObjectVar<NSError?>>) -> Boolean): String? = memScoped {
        val failure = alloc<ObjCObjectVar<NSError?>>()
        if (action(failure.ptr)) null else failure.value?.localizedDescription ?: "未知原因"
    }

    private fun commitOrThrow(what: String, action: (CPointer<ObjCObjectVar<NSError?>>) -> Boolean) {
        attempt(action)?.let { error("$what：$it") }
    }

    private companion object {
        const val MAX_BATCH = 50
    }
}
