package com.xjtu.toolbox.calendar

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.dev.DemoOptions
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
import com.xjtu.toolbox.schedule.CalendarSyncRunStatus
import com.xjtu.toolbox.schedule.CalendarSyncSnapshot
import com.xjtu.toolbox.schedule.CalendarSyncStateStore
import com.xjtu.toolbox.schedule.CalendarSyncTermRead
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.SystemCalendarWriter
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.schedule.DEFAULT_SYNC_CALENDAR_COLOR
import com.xjtu.toolbox.schedule.buildTermSyncPlan
import com.xjtu.toolbox.schedule.colorNewCalendar
import com.xjtu.toolbox.schedule.resolveTarget
import com.xjtu.toolbox.schedule.calendarSyncDisplayName
import com.xjtu.toolbox.schedule.defaultCalendarDisplayName
import com.xjtu.toolbox.schedule.isSystemCalendar
import com.xjtu.toolbox.schedule.termSyncFingerprint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.app.l10n.AppStrings

@Composable
internal fun rememberAndroidCalendarWriter(): SystemCalendarWriter {
    val context = LocalContext.current.applicationContext
    val result = remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val pending = result.value
        result.value = null
        val allGranted = grants.isNotEmpty() && grants.values.all { it }
        pending?.complete(allGranted)
    }
    return remember(context, launcher) {
        AndroidCalendarWriter(context) { permissions ->
            withContext(Dispatchers.Main.immediate) {
                if (result.value != null) return@withContext false
                val pending = CompletableDeferred<Boolean>()
                result.value = pending
                try {
                    launcher.launch(permissions)
                } catch (error: Exception) {
                    result.value = null
                    throw error
                }
                pending.await()
            }
        }
    }
}

/** 供后台自动同步使用：只检查权限，绝不弹权限请求弹窗。 */
internal fun headlessAndroidCalendarWriter(context: Context): SystemCalendarWriter =
    AndroidCalendarWriter(context.applicationContext) { false }

internal class AndroidCalendarWriter(
    private val context: Context,
    private val requestPermissions: suspend (Array<String>) -> Boolean,
) : SystemCalendarWriter {
    private val resolver = context.contentResolver

    override fun hasAuthorization(readOnly: Boolean): Boolean =
        if (readOnly) granted(Manifest.permission.READ_CALENDAR)
        else granted(Manifest.permission.READ_CALENDAR) && granted(Manifest.permission.WRITE_CALENDAR)

    override suspend fun authorize(readOnly: Boolean): Boolean {
        val required = if (readOnly) {
            arrayOf(Manifest.permission.READ_CALENDAR)
        } else {
            arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        }
        val missing = required.filterNot(::granted).toTypedArray()
        return missing.isEmpty() || requestPermissions(missing)
    }

    override suspend fun read(key: CalendarSyncKey): List<CalendarSyncSnapshot> = withContext(Dispatchers.IO) {
        check(granted(Manifest.permission.READ_CALENDAR)) { AppStrings.current.calendarPermMissing }
        ownedCalendar(key.accountNamespace)?.let { matchingEvents(it, key) }.orEmpty()
    }

    private fun displayName(accountNamespace: String): String {
        val accounts = AccountStore().list()
        accounts.singleOrNull { CalendarSyncIds.knownNamespace(it.accountId) == accountNamespace }
            ?: error(AppStrings.current.calendarOwnerChanged)
        return defaultCalendarDisplayName(accountNamespace, singleAccount = accounts.size == 1)
    }

    override suspend fun preview(key: CalendarSyncKey): CalendarSyncReview = withContext(Dispatchers.IO) {
        check(granted(Manifest.permission.READ_CALENDAR)) { AppStrings.current.calendarPermMissing }
        val destination = ownedDestination(key.accountNamespace)
            ?: CalendarSyncDestination(
                displayName = displayName(key.accountNamespace),
                accountName = accountLabel,
                isAppOwned = true,
            )
        CalendarSyncReview(destination.calendarId?.let { matchingEvents(it, key) }.orEmpty(), destination)
    }

    override suspend fun listWritableCalendars(accountNamespace: String?): List<CalendarSyncDestination> =
        withContext(Dispatchers.IO) {
            check(granted(Manifest.permission.READ_CALENDAR)) { AppStrings.current.calendarPermMissing }
            val ownOwner = accountNamespace?.let(::ownerId)
            val projection = arrayOf(
                Calendars._ID,
                Calendars.CALENDAR_DISPLAY_NAME,
                Calendars.ACCOUNT_NAME,
                Calendars.ACCOUNT_TYPE,
                Calendars.OWNER_ACCOUNT,
            )
            val selectionWithDeleted =
                "${Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${Calendars.DELETED} = 0"
            val selectionFallback = "${Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
            val args = arrayOf(Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
            val cursor = runCatching {
                resolver.query(Calendars.CONTENT_URI, projection, selectionWithDeleted, args, "${Calendars._ID} ASC")
            }.getOrElse {
                resolver.query(Calendars.CONTENT_URI, projection, selectionFallback, args, "${Calendars._ID} ASC")
            } ?: return@withContext emptyList()
            cursor.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val name = c.getString(1).orEmpty().ifBlank { AppStrings.current.calendarUnnamed }.take(64)
                        val accName = c.getString(2).orEmpty()
                        val accType = c.getString(3).orEmpty()
                        val owner = c.getString(4).orEmpty()
                        val isAnyAppOwned = accType == CalendarContract.ACCOUNT_TYPE_LOCAL &&
                            owner.startsWith(ownerPrefix)
                        if (isAnyAppOwned && owner != ownOwner) continue
                        val isAppOwned = isAnyAppOwned && owner == ownOwner
                        add(CalendarSyncDestination(name, id, accName, isAppOwned))
                    }
                }
            }
        }

    override suspend fun resolveDestination(
        accountNamespace: String,
        targetCalendarId: Long?,
    ): CalendarSyncDestination? = withContext(Dispatchers.IO) {
        check(granted(Manifest.permission.READ_CALENDAR)) { AppStrings.current.calendarPermMissing }
        if (targetCalendarId == null) {
            return@withContext ownedDestination(accountNamespace) ?: CalendarSyncDestination(
                displayName = displayName(accountNamespace),
                calendarId = null,
                accountName = accountLabel,
                isAppOwned = true,
            )
        }
        resolveCalendarWritable(targetCalendarId, accountNamespace)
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
    ): CalendarSyncTermRead = withContext(Dispatchers.IO) {
        check(granted(Manifest.permission.READ_CALENDAR)) { AppStrings.current.calendarPermMissing }
        val calendarId = destination.calendarId ?: return@withContext CalendarSyncTermRead(emptyMap())
        val read = queryTermEvents(calendarId, accountNamespace, term, source, destination.isAppOwned)
        if (withReminders) read.copy(snapshots = attachReminders(read.snapshots)) else read
    }

    private fun attachReminders(
        snapshots: Map<CalendarSyncKey, List<CalendarSyncSnapshot>>,
    ): Map<CalendarSyncKey, List<CalendarSyncSnapshot>> {
        val rows = mutableMapOf<Long, MutableList<Pair<Int, Int>>>()
        snapshots.values.flatten().map { it.eventId }.chunked(MAX_QUERY_IDS).forEach { ids ->
            checkNotNull(resolver.query(
                Reminders.CONTENT_URI, arrayOf(Reminders.EVENT_ID, Reminders.MINUTES, Reminders.METHOD),
                "${Reminders.EVENT_ID} IN (${ids.joinToString(",")})", null, null,
            )) { AppStrings.current.calendarReadReminderFailed }.use { c ->
                while (c.moveToNext()) rows.getOrPut(c.getLong(0)) { mutableListOf() } += c.getInt(1) to c.getInt(2)
            }
        }
        return snapshots.mapValues { (_, events) ->
            events.map { event ->
                val found = rows[event.eventId].orEmpty()
                val minutes = found.map { it.first }.distinct().sorted()
                val plain = minutes.size == found.size && found.all { it.second in plainReminderMethods }
                event.copy(reminders = minutes.takeIf { plain })
            }
        }
    }

    override val supportsReminders: Boolean get() = true
    override val supportsRecurrence: Boolean get() = true

    override val setCalendarColor: suspend (String, Int) -> Unit = { accountNamespace, color ->
        withContext(Dispatchers.IO) {
            writeAccess.withLock {
                ownedDestination(accountNamespace)?.let { calendar ->
                    check(resolver.update(
                        syncAdapterUri(Calendars.CONTENT_URI, calendar.accountName),
                        ContentValues().apply { put(Calendars.CALENDAR_COLOR, color) },
                        "${Calendars._ID} = ? AND $calendarAccount",
                        calendarArgs(accountNamespace, checkNotNull(calendar.calendarId)),
                    ) == 1) { AppStrings.current.calendarColorUnchanged }
                }
            }
        }
    }

    override val renameCalendar: suspend (CalendarSyncKey, CalendarSyncDestination, String, () -> Boolean) -> Unit =
        { key, previous, alias, current ->
            withContext(Dispatchers.IO) {
                writeAccess.withLock {
                    requireCurrent(current)
                    val id = checkNotNull(previous.calendarId)
                    val name = if (alias.isBlank()) displayName(key.accountNamespace) else calendarSyncDisplayName(key, alias)
                    val values = ContentValues().apply { put(Calendars.CALENDAR_DISPLAY_NAME, name) }
                    check(resolver.update(
                        Calendars.CONTENT_URI, values,
                        "${Calendars._ID} = ? AND $calendarAccount AND ${Calendars.CALENDAR_DISPLAY_NAME} = ?",
                        calendarArgs(key.accountNamespace, id) + previous.displayName,
                    ) == 1) { AppStrings.current.calendarChangedRepreview }
                }
            }
        }

    override suspend fun write(
        changes: List<CalendarSyncChange>,
        isCurrent: () -> Boolean,
        onCommitted: CalendarSyncCommitted,
    ) {
        withContext(Dispatchers.IO) {
            writeAccess.withLock {
                requireCurrent(isCurrent)
                val first = changes.first()
                val key = first.key
                val destination = checkNotNull(first.destination)
                require(changes.map { it.key }.distinct().size == changes.size && changes.all {
                    it.key.accountNamespace == key.accountNamespace && it.key.term == key.term &&
                        it.key.source == key.source && it.destination == destination &&
                        it.verifyIndependent === first.verifyIndependent
                })
                require(changes.all { it.fields.recurrence == null && it.previous?.fields?.recurrence == null }) {
                    AppStrings.current.calendarSeriesUseTermSync
                }
                val existing = ownedDestination(key.accountNamespace)
                check(existing == destination || (existing == null && destination.calendarId == null)) {
                    AppStrings.current.calendarChangedRepreview
                }
                // 等写锁期间，自动同步可能已把这一周并入系列。整批共享一次只读复核。
                first.verifyIndependent?.invoke()
                val calendar = existing?.calendarId ?: run {
                    check(changes.all { it.previous == null }) { AppStrings.current.calendarOwnerUnconfirmed }
                    requireCurrent(isCurrent)
                    createCalendar(key.accountNamespace, destination.displayName)
                        .also { onCommitted(it, emptyList(), emptyList()) }
                }
                // 所有课次在同一事务内复核并写入，避免权限变化或冲突时只改了半周。
                val operations = arrayListOf(
                    ContentProviderOperation.newAssertQuery(Calendars.CONTENT_URI)
                        .withSelection("${Calendars._ID} = ? AND $calendarAccount AND ${Calendars.CALENDAR_DISPLAY_NAME} = ?",
                            calendarArgs(key.accountNamespace, calendar) + destination.displayName)
                        .withExpectedCount(1).build(),
                )
                val indices = changes.map { change ->
                    val marker = eventMarker(change.key)
                    operations += ContentProviderOperation.newAssertQuery(Events.CONTENT_URI)
                        .withSelection(ownedEvent, arrayOf(calendar.toString(), marker))
                        .withExpectedCount(if (change.previous == null) 0 else 1).build()
                    operations += eventOperation(calendar, change)
                    operations.lastIndex
                }
                requireCurrent(isCurrent)
                val written = resolver.applyBatch(CalendarContract.AUTHORITY, operations)
                changes.forEachIndexed { index, change ->
                    requireCurrent(isCurrent)
                    val id = change.previous?.eventId ?: checkNotNull(
                        written[indices[index]].uri?.lastPathSegment?.toLongOrNull()
                    ) { AppStrings.current.calendarResultUnconfirmed }
                    check(matchingEvents(calendar, change.key) == listOf(CalendarSyncSnapshot(id, change.fields))) {
                        AppStrings.current.calendarResultUnconfirmedRepreview
                    }
                }
                onCommitted(calendar, changes, emptyList())
                existing?.let { refreshAccountLabel(key.accountNamespace, it) }
            }
        }
    }

    override suspend fun applyTermPlan(
        plan: CalendarSyncBatchPlan,
        isCurrent: () -> Boolean,
        onCommitted: CalendarSyncCommitted,
    ) {
        if (!plan.hasMutations) return
        withContext(Dispatchers.IO) {
            writeAccess.withLock {
                requireCurrent(isCurrent)
                val sampleKey = plan.changes.firstOrNull()?.key ?: plan.removals.first().key
                val ns = sampleKey.accountNamespace
                val term = sampleKey.term
                val source = sampleKey.source
                val destination = plan.destination

                val allKeys = plan.changes.map { it.key } + plan.removals.map { it.key }
                require(allKeys.distinct().size == allKeys.size) { AppStrings.current.calendarDupKeys }
                require(allKeys.all { it.accountNamespace == ns && it.term == term && it.source == source }) {
                    AppStrings.current.calendarCrossAccount
                }

                if (!destination.isAppOwned || source != CalendarSyncKey.TIMETABLE) {
                    require(plan.changes.all { it.fields.recurrence == null && it.previous?.fields?.recurrence == null } &&
                        plan.removals.all { it.previous.fields.recurrence == null }) {
                        AppStrings.current.calendarSeriesOnlyAppCal
                    }
                }

                val calendarId = if (destination.isAppOwned) {
                    val existing = ownedDestination(ns)
                    check(existing == destination || (existing == null && destination.calendarId == null)) {
                        AppStrings.current.calendarChangedRepreview
                    }
                    // 反向竞态：预览后单周同步先写了系列后续周，首节的 UID 断言不会发现它。
                    if (existing != null && plan.seriesMembers.isNotEmpty()) {
                        val now = queryTermEvents(checkNotNull(existing.calendarId), ns, term, source, appOwned = true)
                        check(plan.seriesMembers.none { it in now.snapshots || it in now.protectedKeys }) {
                            AppStrings.current.calendarSeriesChanged
                        }
                    }
                    existing?.let { refreshAccountLabel(ns, it) }
                    existing?.calendarId ?: run {
                        check(plan.changes.all { it.previous == null } && plan.removals.isEmpty()) {
                            AppStrings.current.calendarOwnerUnconfirmed
                        }
                        requireCurrent(isCurrent)
                        createCalendar(ns, destination.displayName).also { onCommitted(it, emptyList(), emptyList()) }
                    }
                } else {
                    val id = checkNotNull(destination.calendarId) { AppStrings.current.calendarDestInvalid }
                    val verified = resolveCalendarWritable(id, ns)
                        ?: error(AppStrings.current.calendarDestUnavailable)
                    check(verified.displayName == destination.displayName &&
                        verified.accountName == destination.accountName && !verified.isAppOwned) {
                        AppStrings.current.calendarDestChanged
                    }
                    id
                }

                // 仅在应用专属本地日历使用 CALLER_IS_SYNCADAPTER 硬删；第三方日历走普通 URI 以便其同步适配器传播删除。
                val deleteUri = if (destination.isAppOwned) {
                    syncAdapterUri(Events.CONTENT_URI, checkNotNull(ownedDestination(ns)).accountName)
                } else {
                    Events.CONTENT_URI
                }

                // 分批提交（每批最多 50 条变更 ≈ 100 个 op），防止整学期数据量触发 Binder 1 MB 上限。
                val mutations = buildList<TermMutation> {
                    plan.changes.forEach { add(TermMutation.Upsert(it)) }
                    plan.removals.forEach { add(TermMutation.Remove(it)) }
                }
                for (chunk in mutations.chunked(MAX_BATCH_MUTATIONS)) {
                    requireCurrent(isCurrent)
                    val ops = ArrayList<ContentProviderOperation>(chunk.size * 2 + 1)
                    ops += if (destination.isAppOwned) {
                        ContentProviderOperation.newAssertQuery(Calendars.CONTENT_URI)
                            .withSelection(
                                "${Calendars._ID} = ? AND $calendarAccount AND ${Calendars.CALENDAR_DISPLAY_NAME} = ?",
                                calendarArgs(ns, calendarId) + destination.displayName,
                            )
                            .withExpectedCount(1).build()
                    } else {
                        ContentProviderOperation.newAssertQuery(Calendars.CONTENT_URI)
                            .withSelection(
                                "${Calendars._ID} = ? AND ${Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND " +
                                    "COALESCE(${Calendars.ACCOUNT_NAME}, '') = ?",
                                arrayOf(
                                    calendarId.toString(), Calendars.CAL_ACCESS_CONTRIBUTOR.toString(),
                                    destination.accountName,
                                ),
                            )
                            .withExpectedCount(1).build()
                    }
                    for (mutation in chunk) {
                        when (mutation) {
                            is TermMutation.Upsert -> {
                                val change = mutation.change
                                ops += ContentProviderOperation.newAssertQuery(Events.CONTENT_URI)
                                    .withSelection(ownedEvent, arrayOf(calendarId.toString(), eventMarker(change.key)))
                                    .withExpectedCount(if (change.previous == null) 0 else 1).build()
                                checkNoExceptions(ops, change.previous)
                                ops += eventOperation(calendarId, change)
                                change.reminders?.let { addReminderOperations(ops, change.previous, it) }
                            }
                            is TermMutation.Remove -> {
                                checkNoExceptions(ops, mutation.removal.previous)
                                ops += deleteOperation(deleteUri, calendarId, mutation.removal)
                            }
                        }
                    }
                    requireCurrent(isCurrent)
                    resolver.applyBatch(CalendarContract.AUTHORITY, ops)
                    // 先核实这一批的实际结果再记快照。后续批次失败时，已核实的批次仍可识别。
                    val changes = chunk.mapNotNull { (it as? TermMutation.Upsert)?.change }
                    val removals = chunk.mapNotNull { (it as? TermMutation.Remove)?.removal }
                    val batchKeys = changes.map { it.key } + removals.map { it.key }
                    val verified = queryTermEvents(calendarId, ns, term, source, destination.isAppOwned, batchKeys)
                    verifyTermBatch(verified, changes, removals)
                    onCommitted(calendarId, changes, removals)
                }
                requireCurrent(isCurrent)
            }
        }
    }

    private fun verifyTermBatch(
        verified: CalendarSyncTermRead,
        changes: List<CalendarSyncChange>,
        removals: List<CalendarSyncRemoval>,
    ) {
        val reminderKeys = changes.filter { it.reminders != null }.mapTo(hashSetOf()) { it.key }
        val withReminders = attachReminders(verified.snapshots.filterKeys { it in reminderKeys })
        for (change in changes) {
            val found = verified.snapshots[change.key]?.singleOrNull()
            check(change.key !in verified.protectedKeys && found?.fields == change.fields &&
                (change.reminders == null || withReminders[change.key]?.singleOrNull()?.reminders == change.reminders?.sorted())) {
                AppStrings.current.calendarResultUnconfirmedResync
            }
        }
        for (removal in removals) {
            check(removal.key !in verified.protectedKeys && verified.snapshots[removal.key].isNullOrEmpty()) {
                AppStrings.current.calendarCleanupUnconfirmed
            }
        }
    }

    /**
     * 接在日程写入操作后面，同一批提交：先核对旧提醒还是读到的样子（用户刚改过就整批不写，下次重新规划），
     * 清掉后再写新的。[previous] 为空时引用刚插入的那条日程。
     */
    private fun addReminderOperations(
        ops: ArrayList<ContentProviderOperation>, previous: CalendarSyncSnapshot?, minutes: List<Int>,
    ) {
        val eventIndex = ops.lastIndex
        val eventId = previous?.eventId
        if (eventId != null) {
            val before = checkNotNull(previous.reminders) { AppStrings.current.calendarReminderUnconfirmed }
            val ofEvent = "${Reminders.EVENT_ID} = ?"
            ops += ContentProviderOperation.newAssertQuery(Reminders.CONTENT_URI)
                .withSelection(ofEvent, arrayOf(eventId.toString())).withExpectedCount(before.size).build()
            for (minute in before) {
                ops += ContentProviderOperation.newAssertQuery(Reminders.CONTENT_URI)
                    .withSelection(
                        "$ofEvent AND ${Reminders.MINUTES} = ? AND " +
                            "${Reminders.METHOD} IN (${plainReminderMethods.joinToString(",")})",
                        arrayOf(eventId.toString(), minute.toString()),
                    ).withExpectedCount(1).build()
            }
            ops += ContentProviderOperation.newDelete(Reminders.CONTENT_URI)
                .withSelection("${Reminders.EVENT_ID} = ?", arrayOf(eventId.toString())).build()
        }
        minutes.forEach { minute ->
            val insert = ContentProviderOperation.newInsert(Reminders.CONTENT_URI)
                .withValue(Reminders.MINUTES, minute)
                .withValue(Reminders.METHOD, Reminders.METHOD_ALERT)
            ops += (if (eventId != null) insert.withValue(Reminders.EVENT_ID, eventId)
                else insert.withValueBackReference(Reminders.EVENT_ID, eventIndex)).build()
        }
    }

    private sealed interface TermMutation {
        data class Upsert(val change: CalendarSyncChange) : TermMutation
        data class Remove(val removal: CalendarSyncRemoval) : TermMutation
    }

    /** 单次改期或取消通常另存一行，不一定沿用本应用的 UID 或包名。与更新、删除在同一事务复核。 */
    private fun checkNoExceptions(ops: ArrayList<ContentProviderOperation>, before: CalendarSyncSnapshot?) {
        if (before == null || before.fields.recurrence == null) return
        ops += ContentProviderOperation.newAssertQuery(Events.CONTENT_URI)
            .withSelection("${Events.ORIGINAL_ID} = ?", arrayOf(before.eventId.toString()))
            .withExpectedCount(0).build()
    }

    /** 保留原 UID。另标记本应用写过的规则，避免接管用户把旧版单条改成的重复事件。 */
    private fun seriesUri(rule: CalendarSyncRecurrence) = "dzhz:schedule/weekly/${rule.intervalWeeks}/${rule.count}"

    private fun duration(fields: CalendarSyncFields): String {
        val ms = Math.subtractExact(fields.endMs, fields.startMs)
        require(ms in 1L..86_400_000L && ms % 1000L == 0L) { AppStrings.current.calendarSeriesDurationInvalid }
        return "PT${ms / 1000L}S"
    }

    private fun eventOperation(calendar: Long, change: CalendarSyncChange): ContentProviderOperation {
        val before = change.previous
        val key = change.key
        val fields = change.fields
        val marker = eventMarker(key)
        val values = ContentValues().apply {
            put(Events.TITLE, fields.title)
            put(Events.DTSTART, fields.startMs)
            val recurrence = fields.recurrence
            if (recurrence == null) {
                put(Events.DTEND, fields.endMs)
                if (before?.fields?.recurrence != null) {
                    putNull(Events.DURATION)
                    putNull(Events.RRULE)
                    putNull(Events.CUSTOM_APP_URI)
                }
            } else {
                if (before != null && before.fields.recurrence == null) putNull(Events.DTEND)
                put(Events.DURATION, duration(fields))
                put(Events.RRULE, recurrence.rule)
                put(Events.CUSTOM_APP_URI, seriesUri(recurrence))
            }
            put(Events.EVENT_LOCATION, fields.location)
            put(Events.DESCRIPTION, fields.description)
            put(Events.EVENT_TIMEZONE, "Asia/Shanghai")
        }
        return if (before == null) {
            ContentProviderOperation.newInsert(Events.CONTENT_URI)
                .withValue(Events.CALENDAR_ID, calendar)
                .withValue(Events.UID_2445, marker)
                .withValue(Events.CUSTOM_APP_PACKAGE, context.packageName)
                .withValues(values).build()
        } else {
            val (where, args) = casWhereAndArgs(calendar, marker, before)
            ContentProviderOperation.newUpdate(Events.CONTENT_URI).withSelection(where, args)
                .withValues(values).withExpectedCount(1).build()
        }
    }

    private fun deleteOperation(
        deleteUri: Uri,
        calendar: Long,
        removal: CalendarSyncRemoval,
    ): ContentProviderOperation {
        val (where, args) = casWhereAndArgs(calendar, eventMarker(removal.key), removal.previous)
        return ContentProviderOperation.newDelete(deleteUri).withSelection(where, args)
            .withExpectedCount(1).build()
    }

    private fun casWhereAndArgs(
        calendar: Long,
        marker: String,
        before: CalendarSyncSnapshot,
    ): Pair<String, Array<String>> {
        val expected = before.fields
        val where = "${Events._ID} = ? AND $ownedEvent AND ${Events.CUSTOM_APP_PACKAGE} = ? AND " +
            "${Events.TITLE} = ? AND ${Events.DTSTART} = ? AND " +
            "COALESCE(${Events.EVENT_LOCATION}, '') = ? AND COALESCE(${Events.DESCRIPTION}, '') = ? AND " +
            "${Events.ALL_DAY} = 0 AND COALESCE(${Events.RDATE}, '') = '' AND " +
            "COALESCE(${Events.EXDATE}, '') = '' AND COALESCE(${Events.EXRULE}, '') = '' AND " +
            "${Events.ORIGINAL_ID} IS NULL AND ${Events.ORIGINAL_INSTANCE_TIME} IS NULL AND " +
            "COALESCE(${Events.ORIGINAL_SYNC_ID}, '') = '' AND COALESCE(${Events.STATUS}, 0) != ${Events.STATUS_CANCELED} AND "
        val args = arrayOf(
            before.eventId.toString(), calendar.toString(), marker, context.packageName,
            expected.title, expected.startMs.toString(), expected.location, expected.description,
        )
        val recurrence = expected.recurrence
        return if (recurrence == null) {
            val single = "${Events.DTEND} = ? AND COALESCE(${Events.RRULE}, '') = '' AND " +
                "COALESCE(${Events.DURATION}, '') = '' AND COALESCE(${Events.CUSTOM_APP_URI}, '') = ''"
            where + single to args + expected.endMs.toString()
        } else {
            val series = "${Events.DTEND} IS NULL AND ${Events.RRULE} = ? AND ${Events.DURATION} = ? AND " +
                "${Events.CUSTOM_APP_URI} = ? AND ${Events.EVENT_TIMEZONE} = ?"
            where + series to args + arrayOf(recurrence.rule, duration(expected), seriesUri(recurrence), "Asia/Shanghai")
        }
    }

    private suspend fun requireCurrent(isCurrent: () -> Boolean) {
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) throw CancellationException(AppStrings.current.calendarAccountOrTermSwitched)
        check(granted(Manifest.permission.READ_CALENDAR) && granted(Manifest.permission.WRITE_CALENDAR)) {
            AppStrings.current.calendarPermNotGranted
        }
    }

    private fun ownedCalendar(accountNamespace: String): Long? = ownedDestination(accountNamespace)?.calendarId

    private fun ownedDestination(accountNamespace: String): CalendarSyncDestination? {
        val cursor = checkNotNull(resolver.query(
            Calendars.CONTENT_URI,
            arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME),
            calendarAccount,
            calendarArgs(accountNamespace),
            null,
        )) { AppStrings.current.calendarReadAppCalFailed }
        return cursor.use {
            check(it.count <= 1) { AppStrings.current.calendarOwnerUnconfirmed }
            if (it.moveToFirst()) CalendarSyncDestination(it.getString(1), it.getLong(0), it.getString(2).orEmpty(), true)
            else null
        }
    }

    private fun resolveCalendarWritable(calendarId: Long, accountNamespace: String): CalendarSyncDestination? {
        val projection = arrayOf(
            Calendars._ID,
            Calendars.CALENDAR_DISPLAY_NAME,
            Calendars.ACCOUNT_NAME,
            Calendars.ACCOUNT_TYPE,
            Calendars.OWNER_ACCOUNT,
        )
        val cursor = runCatching {
            resolver.query(
                Calendars.CONTENT_URI, projection,
                "${Calendars._ID} = ? AND ${Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${Calendars.DELETED} = 0",
                arrayOf(calendarId.toString(), Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), null,
            )
        }.getOrElse {
            resolver.query(
                Calendars.CONTENT_URI, projection,
                "${Calendars._ID} = ? AND ${Calendars.CALENDAR_ACCESS_LEVEL} >= ?",
                arrayOf(calendarId.toString(), Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), null,
            )
        } ?: return null
        return cursor.use { c ->
            if (!c.moveToFirst()) return@use null
            val accName = c.getString(2).orEmpty()
            val accType = c.getString(3).orEmpty()
            val owner = c.getString(4).orEmpty()
            val isLocal = accType == CalendarContract.ACCOUNT_TYPE_LOCAL
            val isAppOwned = isLocal && owner == ownerId(accountNamespace)
            // 本应用给别的学校账号建的日历不能当普通日历写
            if (isLocal && !isAppOwned && owner.startsWith(ownerPrefix)) return@use null
            CalendarSyncDestination(
                c.getString(1).orEmpty().ifBlank { AppStrings.current.calendarUnnamed }.take(64),
                c.getLong(0),
                accName,
                isAppOwned,
            )
        }
    }

    private val eventColumns = arrayOf(
        Events._ID, Events.UID_2445, Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION,
        Events.DTSTART, Events.DTEND, Events.CUSTOM_APP_PACKAGE, Events.ALL_DAY, Events.RRULE, Events.RDATE,
        Events.DURATION, Events.CUSTOM_APP_URI, Events.EVENT_TIMEZONE, Events.EXDATE, Events.EXRULE,
        Events.ORIGINAL_ID, Events.ORIGINAL_INSTANCE_TIME, Events.ORIGINAL_SYNC_ID, Events.STATUS,
    )

    /** 仅接受本应用能按原样写回的结构。新增排除日、改成全天、用户另设的重复等交给保护逻辑。 */
    private fun Cursor.eventFields(allowSeries: Boolean): CalendarSyncFields? {
        fun text(column: String) = getString(getColumnIndexOrThrow(column)).orEmpty()
        fun missing(column: String) = isNull(getColumnIndexOrThrow(column))
        if (text(Events.CUSTOM_APP_PACKAGE) != context.packageName || getInt(getColumnIndexOrThrow(Events.ALL_DAY)) != 0 ||
            text(Events.RDATE).isNotEmpty() || text(Events.EXDATE).isNotEmpty() || text(Events.EXRULE).isNotEmpty() ||
            !missing(Events.ORIGINAL_ID) || !missing(Events.ORIGINAL_INSTANCE_TIME) || text(Events.ORIGINAL_SYNC_ID).isNotEmpty() ||
            getInt(getColumnIndexOrThrow(Events.STATUS)) == Events.STATUS_CANCELED || missing(Events.DTSTART)) return null
        val start = getLong(getColumnIndexOrThrow(Events.DTSTART))
        val rule = text(Events.RRULE)
        val durationText = text(Events.DURATION)
        val uri = text(Events.CUSTOM_APP_URI)
        val recurrence: CalendarSyncRecurrence?
        val end: Long
        if (rule.isEmpty()) {
            if (durationText.isNotEmpty() || uri.isNotEmpty() || missing(Events.DTEND)) return null
            recurrence = null
            end = getLong(getColumnIndexOrThrow(Events.DTEND))
        } else {
            if (!allowSeries || !missing(Events.DTEND) || text(Events.EVENT_TIMEZONE) != "Asia/Shanghai") return null
            recurrence = CalendarSyncRecurrence.parse(rule) ?: return null
            if (uri != seriesUri(recurrence)) return null
            val seconds = durationText.removePrefix("PT").removeSuffix("S").toLongOrNull() ?: return null
            if (durationText != "PT${seconds}S" || seconds !in 1L..86_400L) return null
            end = start + seconds * 1000L
        }
        return runCatching {
            CalendarSyncFields(text(Events.TITLE), text(Events.EVENT_LOCATION), text(Events.DESCRIPTION), start, end, recurrence)
        }.getOrNull()
    }

    private fun matchingEvents(calendar: Long, key: CalendarSyncKey): List<CalendarSyncSnapshot> {
        val cursor = checkNotNull(resolver.query(
            Events.CONTENT_URI, eventColumns, ownedEvent, arrayOf(calendar.toString(), eventMarker(key)), null,
        )) { AppStrings.current.calendarReadAppEventsFailed }
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val fields = checkNotNull(c.eventFields(allowSeries = false)) { AppStrings.current.calendarEventModifiedSeries }
                    add(CalendarSyncSnapshot(c.getLong(0), fields))
                }
            }
        }
    }

    private fun queryTermEvents(
        calendarId: Long,
        accountNamespace: String,
        term: String,
        source: String,
        appOwned: Boolean,
        batchKeys: List<CalendarSyncKey>? = null,
    ): CalendarSyncTermRead {
        // 每批只回读当前写入的 UID（最多 50 个），避免重复扫描整学期的系列与例外。
        val prefix = "${CalendarSyncKey.MARKER_PREFIX}$source/$accountNamespace/$term/"
        val markers = batchKeys?.map(::eventMarker) ?: listOf("$prefix%")
        val match = if (batchKeys == null) "LIKE ?" else "IN (${markers.joinToString(",") { "?" }})"
        val cursor = checkNotNull(resolver.query(
            Events.CONTENT_URI,
            eventColumns,
            "${Events.CALENDAR_ID} = ? AND ${Events.UID_2445} $match AND ${Events.DELETED} = 0 AND ${Events.CUSTOM_APP_PACKAGE} = ?",
            arrayOf(calendarId.toString(), *markers.toTypedArray(), context.packageName),
            null,
        )) { AppStrings.current.calendarReadAppEventsFailed }
        val snapshots = linkedMapOf<CalendarSyncKey, MutableList<CalendarSyncSnapshot>>()
        val protectedKeys = linkedSetOf<CalendarSyncKey>()
        val series = mutableMapOf<Long, CalendarSyncKey>()
        cursor.use { c ->
            while (c.moveToNext()) {
                val rawUid = c.getString(1).orEmpty()
                if (!rawUid.endsWith(SystemCalendarRules.OWN_UID_SUFFIX)) continue
                val identifier = rawUid.removeSuffix(SystemCalendarRules.OWN_UID_SUFFIX)
                val key = CalendarSyncKey.parseIdentifier(
                    identifier = identifier,
                    expectedNamespace = accountNamespace,
                    expectedTerm = term,
                    expectedSource = source,
                ) ?: continue
                val fields = c.eventFields(appOwned && source == CalendarSyncKey.TIMETABLE)
                if (fields == null) {
                    protectedKeys += key
                    continue
                }
                val id = c.getLong(0)
                if (fields.recurrence != null) series[id] = key
                snapshots.getOrPut(key) { mutableListOf() }.add(CalendarSyncSnapshot(id, fields))
            }
        }
        series.keys.chunked(MAX_QUERY_IDS).forEach { ids ->
            checkNotNull(resolver.query(
                Events.CONTENT_URI, arrayOf(Events.ORIGINAL_ID),
                "${Events.ORIGINAL_ID} IN (${ids.joinToString(",")})", null, null,
            )) { AppStrings.current.calendarExceptionCheckFailed }.use { c ->
                while (c.moveToNext()) series[c.getLong(0)]?.let { protectedKeys += it }
            }
        }
        protectedKeys.forEach { snapshots.remove(it) }
        return CalendarSyncTermRead(snapshots, protectedKeys)
    }

    private fun createCalendar(accountNamespace: String, name: String): Long {
        val uri = syncAdapterUri(Calendars.CONTENT_URI, accountLabel)
        val values = ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, accountLabel)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.NAME, ownerId(accountNamespace))
            put(Calendars.CALENDAR_DISPLAY_NAME, name)
            put(Calendars.OWNER_ACCOUNT, ownerId(accountNamespace))
            put(Calendars.CALENDAR_TIME_ZONE, "Asia/Shanghai")
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.VISIBLE, 1)
            put(Calendars.CALENDAR_COLOR, DEFAULT_SYNC_CALENDAR_COLOR)
            // 本地日历也需要此标志，系统才会在新日期范围展开 Instances。
            put(Calendars.SYNC_EVENTS, 1)
        }
        val id = resolver.insert(uri, values)?.let(ContentUris::parseId)
        check(id != null && ownedCalendar(accountNamespace) == id) { AppStrings.current.calendarConfirmAppCalFailed }
        return id
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private val ownerPrefix = "${context.packageName}.schedule.v2."

    /** 日历归属只认这个内部标识（存在 OWNER_ACCOUNT），系统日历里不显示。 */
    private fun ownerId(accountNamespace: String) = ownerPrefix + accountNamespace

    /** 系统日历里显示的账户名：应用名。旧版这里也用内部标识，用户看到的是一长串包名加编号。 */
    private val accountLabel: String by lazy {
        context.applicationInfo.loadLabel(context.packageManager).toString().ifBlank { AppStrings.current.calendarDefaultAppName }
    }

    private fun syncAdapterUri(uri: Uri, accountName: String): Uri = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, accountName)
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    /** 旧版建的日历原地换成好认的账户名，日程不动；系统不让改就保持原样，不影响同步。 */
    private fun refreshAccountLabel(accountNamespace: String, calendar: CalendarSyncDestination) {
        if (calendar.accountName == accountLabel) return
        runCatching {
            resolver.update(
                syncAdapterUri(Calendars.CONTENT_URI, calendar.accountName),
                ContentValues().apply { put(Calendars.ACCOUNT_NAME, accountLabel) },
                "${Calendars._ID} = ? AND $calendarAccount",
                calendarArgs(accountNamespace, checkNotNull(calendar.calendarId)),
            )
        }.onFailure { Log.w("AndroidCalendarSync", "calendar account label not updated: ${it.message}") }
    }

    private fun calendarArgs(accountNamespace: String, id: Long? = null) =
        listOfNotNull(id?.toString(), CalendarContract.ACCOUNT_TYPE_LOCAL, ownerId(accountNamespace)).toTypedArray()

    private fun eventMarker(key: CalendarSyncKey) = key.identifier + SystemCalendarRules.OWN_UID_SUFFIX

    companion object {
        private val writeAccess = Mutex()
        private const val MAX_BATCH_MUTATIONS = 50
        private const val MAX_QUERY_IDS = 400
        /** 本应用只写「通知」；有的系统读回来是「默认」。 */
        private val plainReminderMethods = setOf(Reminders.METHOD_DEFAULT, Reminders.METHOD_ALERT)
        private const val calendarAccount = "${Calendars.ACCOUNT_TYPE} = ? AND ${Calendars.OWNER_ACCOUNT} = ?"
        private const val ownedEvent = "${Events.CALENDAR_ID} = ? AND ${Events.UID_2445} = ? AND ${Events.DELETED} = 0"
    }
}

/** 后台课表变化后静默执行一次整学期自动同步（仅在已开启开关且已授予权限时执行）。 */
internal object AndroidAutoCalendarSync {
    private const val TAG = "AndroidAutoCalendarSync"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    /** 正在同步时又来的请求：这一轮读到的可能是旧课表，结束后补跑一次。 */
    @Volatile private var pending = false

    fun requestSync(context: Context) {
        val app = context.applicationContext
        scope.launch {
            pending = true
            while (pending && mutex.tryLock()) {
                try {
                    pending = false
                    syncOnce(app, DemoOptions.generation)
                } finally {
                    mutex.unlock()
                }
            }
        }
    }

    private suspend fun syncOnce(app: Context, generation: Long) {
        try {
            if (DemoOptions.isActive() || generation != DemoOptions.generation) return
            val accountId = AccountStore().activeAccountId()?.takeIf(String::isNotEmpty) ?: return
            val prefs = CalendarSyncStateStore.readPreferences(accountId)
            if (!prefs.autoSyncEnabled) return
            val writer = headlessAndroidCalendarWriter(app)
            if (!writer.hasAuthorization(readOnly = false)) {
                CalendarSyncStateStore.updatePreferences(accountId) {
                    it.copy(
                        lastSyncStatus = CalendarSyncRunStatus.NO_PERMISSION,
                        lastSyncError = AppStrings.current.calendarPermErrorHint,
                    )
                }
                return
            }
            val cache = DataCache(app, accountId)
            val term = ScheduleCache.readConfirmedCurrentTerm(cache)?.takeIf { CalendarSyncKey.isValidTermCode(it) }
                ?: return
            val start = ScheduleCache.readStartDate(cache, term) ?: return
            val courses = ScheduleCache.readOptimizedCourses(cache, term, Long.MAX_VALUE)
                ?.filter { !it.isUserCreated && !it.isExam && !it.isSystemCalendar }
                ?.takeIf { it.isNotEmpty() } ?: return
            val totalWeeks = ScheduleCache.totalWeeks(cache, term, courses)
                .coerceAtLeast(TermWeeks.DEFAULT_TOTAL_WEEKS)
            val isCurrent = {
                !DemoOptions.isActive() && generation == DemoOptions.generation &&
                    AccountStore().activeAccountId() == accountId &&
                    ScheduleCache.readConfirmedCurrentTerm(cache) == term &&
                    CalendarSyncStateStore.readPreferences(accountId).let {
                        it.autoSyncEnabled && it.targetCalendarId == prefs.targetCalendarId &&
                            it.reminderMinutes == prefs.reminderMinutes
                    }
            }
            if (!isCurrent()) return
            val namespace = CalendarSyncIds.ensureNamespace(accountId, isCurrent)
            val destination = writer.resolveTarget(namespace, prefs) ?: run {
                CalendarSyncStateStore.updatePreferences(accountId) {
                    it.copy(
                        lastSyncStatus = CalendarSyncRunStatus.TARGET_MISSING,
                        lastSyncError = AppStrings.current.calendarDestErrorHint,
                    )
                }
                return
            }
            val desired = CalendarSyncIds.termTimetable(courses, accountId, term, start, totalWeeks, isCurrent)
            val termRead = writer.readTermDetailed(
                namespace, term, CalendarSyncKey.TIMETABLE, destination, prefs.reminderMinutes != null,
            )
            val reminders = CalendarSyncStateStore.reminderPolicy(accountId, term, destination.calendarId, prefs)
            val managed = destination.calendarId?.let {
                CalendarSyncStateStore.readManagedSnapshots(accountId, term, it)
            }.orEmpty()
            val plan = buildTermSyncPlan(
                destination, desired, termRead.snapshots, managed, termRead.protectedKeys, reminders,
                recurrenceAccountId = accountId.takeIf { writer.supportsRecurrence },
            )
            if (!isCurrent()) return
            CalendarSyncStateStore.prepareSnapshots(accountId, destination.calendarId, desired, plan)
            if (plan.hasMutations) {
                writer.applyTermPlan(plan, isCurrent, CalendarSyncStateStore.recorder(accountId, destination))
                writer.colorNewCalendar(accountId, destination)
                if (!isCurrent()) return
            }
            val finalDest = writer.resolveTarget(namespace, prefs) ?: destination
            val finalCalendarId = finalDest.calendarId
            val fp = termSyncFingerprint(term, finalCalendarId, desired)
            val summary = if (plan.hasMutations) {
                buildList {
                    if (plan.insertCount > 0) add(AppStrings.current.calendarSyncInserted(plan.insertCount))
                    if (plan.updateCount > 0) add(AppStrings.current.calendarSyncUpdated(plan.updateCount))
                    if (plan.removeCount > 0) add(AppStrings.current.calendarSyncRemoved(plan.removeCount))
                    if (plan.protectedCount > 0) add(AppStrings.current.calendarSyncProtected(plan.protectedCount))
                }.joinToString("，")
            } else {
                if (plan.protectedCount > 0) AppStrings.current.calendarSyncUptodateProtected(plan.protectedCount)
                else AppStrings.current.calendarSyncUptodateTotal(desired.size)
            }
            CalendarSyncStateStore.updatePreferences(accountId) {
                it.copy(
                    lastSyncTerm = term,
                    lastSyncAtMs = System.currentTimeMillis(),
                    lastSyncTargetName = finalDest.displayName,
                    lastSyncTargetId = finalCalendarId,
                    lastSyncStatus = CalendarSyncRunStatus.SUCCESS,
                    lastSyncSummary = summary,
                    lastSyncError = null,
                    lastSyncedFingerprint = fp,
                )
            }
            if (plan.hasMutations) SystemCalendar.refreshSurfaces(app)
        } catch (_: CancellationException) {
            // 换了账号、学期或设置时这一轮自己停下，不能连排队的那次也带走；真被取消时照常抛出
            currentCoroutineContext().ensureActive()
        } catch (e: Exception) {
            Log.w(TAG, "background auto calendar sync failed: ${e.message}")
        }
    }
}
