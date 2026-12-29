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
import com.xjtu.toolbox.schedule.CalendarSyncRecurrence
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
import platform.EventKit.EKEventStatusCanceled
import platform.EventKit.EKEventStore
import platform.EventKit.EKEventStoreChangedNotification
import platform.EventKit.EKRecurrenceEnd
import platform.EventKit.EKRecurrenceFrequency
import platform.EventKit.EKRecurrenceRule
import platform.EventKit.EKSource
import platform.EventKit.EKSourceType
import platform.EventKit.EKSpan
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSTimeZone
import platform.Foundation.NSURL
import platform.Foundation.timeZoneWithName
import platform.UIKit.UIColor
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt
import kotlin.time.Instant
import com.xjtu.toolbox.ios.l10n.IosStrings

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
    override val supportsRecurrence: Boolean get() = true

    override fun hasAuthorization(readOnly: Boolean): Boolean = IosCalendar.hasPermission()

    override suspend fun authorize(readOnly: Boolean): Boolean = IosCalendar.requestPermission()

    // ── 日历 ──

    private fun allCalendars(): List<EKCalendar> =
        store.calendarsForEntityType(EKEntityType.EKEntityTypeEvent).filterIsInstance<EKCalendar>()

    private fun EKCalendar.numericId(): Long = iosStableId(calendarIdentifier)

    private fun EKCalendar.toDestination(owned: Boolean) = CalendarSyncDestination(
        displayName = title.filterNot { it == '\u0000' }.ifBlank { IosStrings.current.commonUnnamedCalendar }.take(64),
        calendarId = numericId(),
        accountName = source?.title.orEmpty().filterNot { it == '\u0000' },
        isAppOwned = owned,
    )

    /** 用户在日历应用里把它删掉之后是 null，下次写入时重建。 */
    private fun ownedCalendar(namespace: String): EKCalendar? =
        IosCalendarOwners.get(namespace)?.let { store.calendarWithIdentifier(it) }

    private fun newDestination(namespace: String): CalendarSyncDestination {
        val accounts = iosAccounts.current().accounts.filter { it.accountId != DEMO_ACCOUNT_ID }
        check(accounts.any { CalendarSyncIds.knownNamespace(it.accountId) == namespace }) { IosStrings.current.calOwnerChanged }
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
        error(reason?.let { IosStrings.current.calCreateDeniedReason(it) } ?: IosStrings.current.calCreateDenied)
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
                    commitOrThrow(IosStrings.current.calColorUpdateFailed) { store.saveCalendar(calendar, commit = true, error = it) }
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
                    check(calendar != null && calendar.toDestination(owned = true) == previous) { IosStrings.current.calChangedPreview }
                    calendar.title = if (alias.isBlank()) newDestination(key.accountNamespace).displayName
                        else calendarSyncDisplayName(key, alias)
                    commitOrThrow(IosStrings.current.calNameUpdateFailed) { store.saveCalendar(calendar, commit = true, error = it) }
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
        val allowSeries = source == CalendarSyncKey.TIMETABLE && destination.isAppOwned &&
            IosCalendarOwners.get(accountNamespace) == calendar.calendarIdentifier
        for ((key, events) in ownedEvents(calendar, accountNamespace, term, source)) {
            val found = if (allowSeries && events.any { it.hasRecurrenceRules }) {
                listOf(seriesSnapshot(events, withReminders))
            } else {
                events.map { snapshotOf(it, withReminders) }
            }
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
            // EventKit 会展开重复日程。同一标识的每个实例都要保留，才能发现单次删除和改期。
            found.getOrPut(key) { mutableListOf() } += event
        }
        found.values.forEach { events -> events.sortBy { it.startDate?.toEpochMs() } }
        return found
    }

    /** 「2026-2027-1」这一学年前后各宽几个月：EventKit 只能按时间段查，一次最长四年。 */
    private fun termWindow(term: String): Pair<Instant, Instant> {
        val year = term.substringBefore('-').toInt()
        return LocalDate(year, 6, 1).atStartOfDayIn(CampusTimeZone) to LocalDate(year + 1, 12, 1).atStartOfDayIn(CampusTimeZone)
    }

    /** 单周入口不识别重复规则。整学期只有整组验证通过后才能将其作为一条日程处理。 */
    private fun snapshotOf(
        event: EKEvent,
        withReminders: Boolean,
        recurrence: CalendarSyncRecurrence? = null,
    ): CalendarSyncSnapshot? {
        if (event.allDay || event.isDetached || event.hasRecurrenceRules != (recurrence != null)) return null
        val start = event.startDate?.toEpochMs() ?: return null
        val end = event.endDate?.toEpochMs() ?: return null
        val fields = runCatching {
            CalendarSyncFields(
                event.title.orEmpty(), event.location.orEmpty(), event.notes.orEmpty(), start, end, recurrence = recurrence,
            )
        }.getOrNull() ?: return null
        return CalendarSyncSnapshot(iosStableId(event.calendarItemIdentifier), fields, if (withReminders) remindersOf(event) else null)
    }

    /** 只接受本应用能写出的有限周规则。系统有时会补上起始日对应的星期，逐次核对日期。 */
    private fun recurrenceOf(event: EKEvent): CalendarSyncRecurrence? {
        val rule = event.recurrenceRules?.singleOrNull() as? EKRecurrenceRule ?: return null
        val end = rule.recurrenceEnd ?: return null
        if (rule.frequency != EKRecurrenceFrequency.EKRecurrenceFrequencyWeekly ||
            rule.interval !in 1L..2L || end.endDate != null || end.occurrenceCount !in 2uL..53uL ||
            rule.daysOfTheWeek.orEmpty().size > 1 || !rule.daysOfTheMonth.isNullOrEmpty() ||
            !rule.daysOfTheYear.isNullOrEmpty() || !rule.monthsOfTheYear.isNullOrEmpty() ||
            !rule.weeksOfTheYear.isNullOrEmpty() || !rule.setPositions.isNullOrEmpty()
        ) return null
        return CalendarSyncRecurrence(rule.interval.toInt(), end.occurrenceCount.toInt())
    }

    /** 从第一节更新或删除整组前，所有实例的归属、时间、正文和提醒都必须一致。 */
    private fun seriesSnapshot(events: List<EKEvent>, withReminders: Boolean): CalendarSyncSnapshot? {
        val first = events.firstOrNull() ?: return null
        val rule = recurrenceOf(first) ?: return null
        if (events.size != rule.count) return null
        val base = snapshotOf(first, withReminders = true, recurrence = rule) ?: return null
        if (base.reminders == null) return null
        for ((index, event) in events.withIndex()) {
            if (event.calendarItemIdentifier != first.calendarItemIdentifier || event.status == EKEventStatusCanceled ||
                event.hasAttendees || event.timeZone?.name != CAMPUS_TIME_ZONE_ID || recurrenceOf(event) != rule
            ) return null
            val shift = index * rule.intervalWeeks * WEEK_MS
            val expected = base.fields.copy(startMs = base.fields.startMs + shift, endMs = base.fields.endMs + shift)
            val original = event.occurrenceDate?.toEpochMs()
            if (original != null && original != expected.startMs) return null
            val actual = snapshotOf(event, withReminders = true, recurrence = rule) ?: return null
            if (actual.fields != expected || actual.reminders != base.reminders) return null
        }
        return if (withReminders) base else base.copy(reminders = null)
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
        checkNotNull(snapshotOf(event, withReminders = false)) { IosStrings.current.calEventOwnerUnknown }
    }

    // ── 写 ──

    override suspend fun write(changes: List<CalendarSyncChange>, isCurrent: () -> Boolean, onCommitted: CalendarSyncCommitted) {
        val first = changes.firstOrNull() ?: return
        val destination = checkNotNull(first.destination)
        require(changes.all { it.destination == destination }) { IosStrings.current.calSyncMixedDestinations }
        require(changes.none { it.fields.recurrence != null || it.previous?.fields?.recurrence != null }) {
            IosStrings.current.calSyncUseFullTerm
        }
        applyTermPlan(
            CalendarSyncBatchPlan(destination, changes, removals = emptyList(), unchangedCount = 0, protectedCount = 0),
            isCurrent, onCommitted,
        )
    }

    override suspend fun applyTermPlan(plan: CalendarSyncBatchPlan, isCurrent: () -> Boolean, onCommitted: CalendarSyncCommitted) {
        if (!plan.hasMutations) return
        val sample = plan.changes.firstOrNull()?.key ?: plan.removals.first().key
        val keys = plan.changes.map { it.key } + plan.removals.map { it.key }
        require(keys.distinct().size == keys.size) { IosStrings.current.calSyncDuplicateKeys }
        require(keys.all { it.accountNamespace == sample.accountNamespace && it.term == sample.term && it.source == sample.source }) {
            IosStrings.current.calSyncMixedScope
        }
        val hasSeries = plan.changes.any { it.fields.recurrence != null || it.previous?.fields?.recurrence != null } ||
            plan.removals.any { it.previous.fields.recurrence != null }
        if (hasSeries) {
            require(plan.destination.isAppOwned && sample.source == CalendarSyncKey.TIMETABLE) { IosStrings.current.calRecurringDedicatedOnly }
            val (from, to) = termWindow(sample.term)
            for (change in plan.changes) {
                val rule = change.fields.recurrence ?: continue
                val previous = change.previous
                require(previous == null || previous.fields.recurrence != null) { IosStrings.current.calSingleToRecurringForbidden }
                val lastShift = (rule.count - 1) * rule.intervalWeeks * WEEK_MS
                require(change.fields.startMs >= from.toEpochMilliseconds() &&
                    change.fields.endMs <= to.toEpochMilliseconds() - lastShift) { IosStrings.current.calRecurringOutOfTerm }
            }
        }
        onIo {
            writeAccess.withLock {
                requireCurrent(isCurrent)
                val calendar = openDestination(plan, sample.accountNamespace, isCurrent, onCommitted)
                val calendarId = calendar.numericId()
                fun currentEvents() = ownedEvents(calendar, sample.accountNamespace, sample.term, sample.source)
                suspend fun submit(batch: CalendarSyncBatchPlan) {
                    commitBatch(isCurrent) {
                        val existing = currentEvents()
                        // 两种同步可能先后通过预览。拿到写锁后双向复核，避免同一课次同时属于单条和系列。
                        check(plan.seriesMembers.none { it in existing }) { IosStrings.current.calRecurringHasSingle }
                        batch.changes.firstOrNull()?.verifyIndependent?.invoke()
                        requireCurrent(isCurrent)
                        batch.changes.forEach { upsert(calendar, it, existing[it.key].orEmpty()) }
                        batch.removals.forEach { remove(calendar, it, existing[it.key].orEmpty()) }
                    }
                    // 提交成功不等于系统接受了全部字段。每一批连提醒一起回读通过，才记为应用写入。
                    verify(batch, currentEvents())
                    onCommitted(calendarId, batch.changes, batch.removals)
                }
                for (changes in plan.changes.chunked(MAX_BATCH)) {
                    submit(plan.copy(changes = changes, removals = emptyList()))
                }
                for (removals in plan.removals.chunked(MAX_BATCH)) {
                    submit(plan.copy(changes = emptyList(), removals = removals))
                }
                requireCurrent(isCurrent)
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
            val target = findCalendar(checkNotNull(destination.calendarId) { IosStrings.current.calTargetInvalid })
            check(target != null && resolve(namespace, destination.calendarId) == destination) { IosStrings.current.calTargetChangedPreview }
            return target
        }
        val own = ownedCalendar(namespace)
        if (own != null) {
            check(own.toDestination(owned = true) == destination) { IosStrings.current.calChangedPreview }
            return own
        }
        check(destination.calendarId == null) { IosStrings.current.calChangedPreview }
        check(plan.changes.all { it.previous == null } && plan.removals.isEmpty()) { IosStrings.current.calOwnerUnconfirmed }
        requireCurrent(isCurrent)
        return createCalendar(namespace, destination.displayName)
            .also { onCommitted(it.numericId(), emptyList(), emptyList()) }
    }

    private class BatchStatus {
        @Volatile var changed = false
    }

    private suspend fun commitBatch(isCurrent: () -> Boolean, edit: suspend () -> Unit) {
        requireCurrent(isCurrent)
        // 写锁只约束本应用。其他日历客户端在查询到提交之间的修改会使这一批的预览失效。
        val status = BatchStatus()
        val center = NSNotificationCenter.defaultCenter
        val token = center.addObserverForName(EKEventStoreChangedNotification, `object` = store, queue = null) {
            status.changed = true
        }
        try {
            edit()
            requireCurrent(isCurrent)
            check(!status.changed) { IosStrings.current.calSystemChangedPreview }
            commitOrThrow(IosStrings.current.calSystemWriteFailed) { store.commit(it) }
        } catch (failure: Throwable) {
            // 这一批只写了一半，丢掉没提交的
            store.reset()
            throw failure
        } finally {
            center.removeObserver(token)
        }
    }

    private fun marker(key: CalendarSyncKey) = IOS_CALENDAR_MARKER + key.identifier + SystemCalendarRules.OWN_UID_SUFFIX

    private fun upsert(calendar: EKCalendar, change: CalendarSyncChange, matches: List<EKEvent>) {
        val event = target(calendar, change.key, change.previous, matches) ?: EKEvent.eventWithEventStore(store).also {
            it.calendar = calendar
            it.URL = NSURL.URLWithString(marker(change.key))
            checkNotNull(it.URL) { IosStrings.current.calMarkerInvalid }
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
        val wasSeries = change.previous?.fields?.recurrence != null
        val recurrence = fields.recurrence
        if (recurrence != null || wasSeries) {
            // 整组缩为单次时清掉规则，仍须从原来的第一节开始修改所有后续实例。
            event.recurrenceRules = recurrence?.let {
                listOf(EKRecurrenceRule(
                    recurrenceWithFrequency = EKRecurrenceFrequency.EKRecurrenceFrequencyWeekly,
                    interval = it.intervalWeeks.toLong(),
                    end = EKRecurrenceEnd.recurrenceEndWithOccurrenceCount(it.count.toULong()),
                ))
            }
        }
        val span = if (wasSeries) EKSpan.EKSpanFutureEvents else EKSpan.EKSpanThisEvent
        commitOrThrow(IosStrings.current.calEventWriteFailed(fields.title)) {
            store.saveEvent(event, span, commit = false, error = it)
        }
    }

    private fun remove(calendar: EKCalendar, removal: CalendarSyncRemoval, matches: List<EKEvent>) {
        val event = checkNotNull(target(calendar, removal.key, removal.previous, matches)) { IosStrings.current.calSystemChangedPreview }
        val span = if (removal.previous.fields.recurrence != null) EKSpan.EKSpanFutureEvents else EKSpan.EKSpanThisEvent
        commitOrThrow(IosStrings.current.calOldEventCleanupFailed) {
            store.removeEvent(event, span, commit = false, error = it)
        }
    }

    /** EventKit 保存已被外部删除的对象时会重建日程。原对象必须仍存在并且仍属于本次预览。 */
    private fun target(
        calendar: EKCalendar,
        key: CalendarSyncKey,
        previous: CalendarSyncSnapshot?,
        matches: List<EKEvent>,
    ): EKEvent? {
        if (previous == null) {
            check(matches.isEmpty()) { IosStrings.current.calSystemChangedPreview }
            return null
        }
        val expectedMarker = marker(key)
        for (event in matches) {
            check(event.refresh() && event.calendar?.calendarIdentifier == calendar.calendarIdentifier &&
                event.URL?.absoluteString == expectedMarker) { IosStrings.current.calEventDeletedPreview }
        }
        val now = groupSnapshot(matches, previous.fields, previous.reminders != null)
        check(now == previous) { IosStrings.current.calSystemChangedPreview }
        return matches.first()
    }

    private fun groupSnapshot(events: List<EKEvent>, fields: CalendarSyncFields, withReminders: Boolean) =
        if (fields.recurrence != null) seriesSnapshot(events, withReminders)
        else events.singleOrNull()?.let { snapshotOf(it, withReminders) }

    private fun verify(plan: CalendarSyncBatchPlan, written: Map<CalendarSyncKey, List<EKEvent>>) {
        for (change in plan.changes) {
            val expected = change.reminders?.sorted()
            val now = groupSnapshot(written[change.key].orEmpty(), change.fields, withReminders = expected != null)
            check(now != null && now.fields == change.fields && (expected == null || now.reminders == expected)) {
                IosStrings.current.calResultUnconfirmed
            }
        }
        for (removal in plan.removals) {
            check(written[removal.key].isNullOrEmpty()) { IosStrings.current.calCleanupUnconfirmed }
        }
    }

    // ── 小工具 ──

    private suspend fun requireCurrent(isCurrent: () -> Boolean) {
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) throw CancellationException(IosStrings.current.calScopeSwitched)
        check(IosCalendar.hasPermission()) { IosStrings.current.calPermissionDenied }
    }

    /** 日历库的查询和提交都会阻塞，不能放在主线程。 */
    private suspend fun <T> onIo(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        check(IosCalendar.hasPermission()) { IosStrings.current.calReadPermissionDenied }
        block()
    }

    /** 成功返回 null，失败返回系统给的原因。 */
    private fun attempt(action: (CPointer<ObjCObjectVar<NSError?>>) -> Boolean): String? = memScoped {
        val failure = alloc<ObjCObjectVar<NSError?>>()
        if (action(failure.ptr)) null else failure.value?.localizedDescription ?: IosStrings.current.commonUnknownReason
    }

    private fun commitOrThrow(what: String, action: (CPointer<ObjCObjectVar<NSError?>>) -> Boolean) {
        attempt(action)?.let { error("$what：$it") }
    }

    private companion object {
        const val MAX_BATCH = 50
        const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L
    }
}
