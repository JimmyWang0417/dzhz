package com.xjtu.toolbox.calendar

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.schedule.CalendarSyncDestination
import com.xjtu.toolbox.schedule.CalendarSyncIds
import com.xjtu.toolbox.schedule.CalendarSyncReview
import com.xjtu.toolbox.schedule.calendarSyncDisplayName
import com.xjtu.toolbox.schedule.CalendarSyncChange
import com.xjtu.toolbox.schedule.CalendarSyncFields
import com.xjtu.toolbox.schedule.CalendarSyncKey
import com.xjtu.toolbox.schedule.CalendarSyncSnapshot
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.SystemCalendarWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Composable
internal fun rememberAndroidCalendarWriter(): SystemCalendarWriter {
    val context = LocalContext.current.applicationContext
    val result = remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val pending = result.value
        result.value = null
        pending?.complete(it)
    }
    return remember(context, launcher) {
        AndroidCalendarWriter(context) { permission ->
            withContext(Dispatchers.Main.immediate) {
                if (result.value != null) return@withContext false
                val pending = CompletableDeferred<Boolean>()
                result.value = pending
                try {
                    launcher.launch(permission)
                } catch (error: Exception) {
                    result.value = null
                    throw error
                }
                pending.await()
            }
        }
    }
}

private class AndroidCalendarWriter(
    private val context: Context,
    private val requestPermission: suspend (String) -> Boolean,
) : SystemCalendarWriter {
    private val resolver = context.contentResolver

    override suspend fun authorize(readOnly: Boolean): Boolean {
        val permission = if (readOnly) Manifest.permission.READ_CALENDAR else Manifest.permission.WRITE_CALENDAR
        return granted(permission) || requestPermission(permission)
    }

    override suspend fun read(key: CalendarSyncKey): List<CalendarSyncSnapshot> = withContext(Dispatchers.IO) {
        check(granted(Manifest.permission.READ_CALENDAR)) { "日历读取权限未授予" }
        ownedCalendar(key)?.let { matchingEvents(it, key) }.orEmpty()
    }

    private fun displayName(key: CalendarSyncKey): String {
        val accounts = AccountStore().list()
        accounts.singleOrNull { CalendarSyncIds.knownNamespace(it.accountId) == key.accountNamespace }
            ?: error("日历账号归属已变化")
        if (accounts.size == 1) return "岱宗盒子课表"
        return calendarSyncDisplayName(key, null)
    }

    override suspend fun preview(key: CalendarSyncKey): CalendarSyncReview = withContext(Dispatchers.IO) {
        check(granted(Manifest.permission.READ_CALENDAR)) { "日历读取权限未授予" }
        val destination = ownedDestination(key) ?: CalendarSyncDestination(displayName(key))
        CalendarSyncReview(destination.calendarId?.let { matchingEvents(it, key) }.orEmpty(), destination)
    }

    override val renameCalendar: suspend (CalendarSyncKey, CalendarSyncDestination, String, () -> Boolean) -> Unit =
        { key, previous, alias, current ->
            withContext(Dispatchers.IO) {
                writeAccess.withLock {
                    requireCurrent(current)
                    val id = checkNotNull(previous.calendarId)
                    val name = if (alias.isBlank()) displayName(key) else calendarSyncDisplayName(key, alias)
                    val values = ContentValues().apply { put(Calendars.CALENDAR_DISPLAY_NAME, name) }
                    check(resolver.update(
                        Calendars.CONTENT_URI, values,
                        "${Calendars._ID} = ? AND $calendarAccount AND ${Calendars.CALENDAR_DISPLAY_NAME} = ?",
                        calendarArgs(key, id) + previous.displayName,
                    ) == 1) { "日历已变化，请重新预览" }
                }
            }
        }

    override suspend fun write(changes: List<CalendarSyncChange>, isCurrent: () -> Boolean) {
        withContext(Dispatchers.IO) {
            writeAccess.withLock {
                requireCurrent(isCurrent)
                val key = changes.first().key
                val destination = checkNotNull(changes.first().destination)
                require(changes.map { it.key }.distinct().size == changes.size && changes.all {
                    it.key.accountNamespace == key.accountNamespace && it.key.term == key.term &&
                        it.key.source == key.source && it.destination == destination
                })
                val existing = ownedDestination(key)
                check(existing == destination || (existing == null && destination.calendarId == null)) {
                    "日历已变化，请重新预览"
                }
                val calendar = existing?.calendarId ?: run {
                    check(changes.all { it.previous == null }) { "日历归属无法确认" }
                    requireCurrent(isCurrent)
                    createCalendar(key, destination.displayName)
                }
                // 所有课次在同一事务内复核并写入，避免权限变化或冲突时只改了半周。
                val operations = arrayListOf(
                    ContentProviderOperation.newAssertQuery(Calendars.CONTENT_URI)
                        .withSelection("${Calendars._ID} = ? AND $calendarAccount AND ${Calendars.CALENDAR_DISPLAY_NAME} = ?",
                            calendarArgs(key, calendar) + destination.displayName)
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
                    ) { "系统日历结果无法确认" }
                    check(matchingEvents(calendar, change.key) == listOf(CalendarSyncSnapshot(id, change.fields))) {
                        "系统日历结果无法确认，请重新预览"
                    }
                }
            }
        }
    }

    private fun eventOperation(calendar: Long, change: CalendarSyncChange): ContentProviderOperation {
        val before = change.previous
        val key = change.key
        val fields = change.fields
        val marker = eventMarker(key)
        val values = ContentValues().apply {
            put(Events.TITLE, fields.title)
            put(Events.DTSTART, fields.startMs)
            put(Events.DTEND, fields.endMs)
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
            // The provider compares these fields and updates the single row in one transaction.
            val where = "${Events._ID} = ? AND $ownedEvent AND ${Events.CUSTOM_APP_PACKAGE} = ? AND " +
                "${Events.TITLE} = ? AND ${Events.DTSTART} = ? AND ${Events.DTEND} = ? AND " +
                "COALESCE(${Events.EVENT_LOCATION}, '') = ? AND COALESCE(${Events.DESCRIPTION}, '') = ? AND " +
                "${Events.ALL_DAY} = 0 AND COALESCE(${Events.RRULE}, '') = '' AND COALESCE(${Events.RDATE}, '') = ''"
            val expected = before.fields
            val args = arrayOf(
                before.eventId.toString(), calendar.toString(), marker, context.packageName,
                expected.title, expected.startMs.toString(), expected.endMs.toString(),
                expected.location, expected.description,
            )
            ContentProviderOperation.newUpdate(Events.CONTENT_URI).withSelection(where, args)
                .withValues(values).withExpectedCount(1).build()
        }
    }

    private suspend fun requireCurrent(isCurrent: () -> Boolean) {
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) throw CancellationException("账号或学期已切换")
        check(granted(Manifest.permission.READ_CALENDAR) && granted(Manifest.permission.WRITE_CALENDAR)) {
            "日历权限未授予"
        }
    }

    private fun ownedCalendar(key: CalendarSyncKey): Long? = ownedDestination(key)?.calendarId

    private fun ownedDestination(key: CalendarSyncKey): CalendarSyncDestination? {
        val cursor = checkNotNull(resolver.query(
            Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME), calendarAccount, calendarArgs(key), null,
        )) { "无法读取本应用的系统日历" }
        return cursor.use {
            check(it.count <= 1) { "日历归属无法确认" }
            if (it.moveToFirst()) CalendarSyncDestination(it.getString(1), it.getLong(0)) else null
        }
    }

    private fun matchingEvents(calendar: Long, key: CalendarSyncKey): List<CalendarSyncSnapshot> {
        val columns = arrayOf(
            Events._ID, Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.DTSTART, Events.DTEND,
            Events.CUSTOM_APP_PACKAGE, Events.ALL_DAY, Events.RRULE, Events.RDATE,
        )
        val cursor = checkNotNull(resolver.query(
            Events.CONTENT_URI, columns, ownedEvent, arrayOf(calendar.toString(), eventMarker(key)), null,
        )) { "无法读取本应用的系统日程" }
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    check(it.getString(6) == context.packageName && it.getInt(7) == 0 &&
                        it.getString(8).isNullOrEmpty() && it.getString(9).isNullOrEmpty()) {
                        "系统日历事件归属无法确认"
                    }
                    add(CalendarSyncSnapshot(
                        it.getLong(0),
                        CalendarSyncFields(
                            it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getString(3).orEmpty(),
                            it.getLong(4), it.getLong(5),
                        ),
                    ))
                }
            }
        }
    }

    private fun createCalendar(key: CalendarSyncKey, name: String): Long {
        val account = accountName(key)
        val uri = Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(Calendars.ACCOUNT_NAME, account)
            .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            .build()
        val values = ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, account)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.NAME, account)
            put(Calendars.CALENDAR_DISPLAY_NAME, name)
            put(Calendars.OWNER_ACCOUNT, account)
            put(Calendars.CALENDAR_TIME_ZONE, "Asia/Shanghai")
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.VISIBLE, 1)
            // 本地日历也需要此标志，系统才会在新日期范围展开 Instances。
            put(Calendars.SYNC_EVENTS, 1)
        }
        val id = resolver.insert(uri, values)?.let(ContentUris::parseId)
        check(id != null && ownedCalendar(key) == id) { "无法确认本应用的系统日历" }
        return id
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun accountName(key: CalendarSyncKey) = "${context.packageName}.schedule.v2.${key.accountNamespace}"

    private fun calendarArgs(key: CalendarSyncKey, id: Long? = null) =
        listOfNotNull(id?.toString(), accountName(key), CalendarContract.ACCOUNT_TYPE_LOCAL, accountName(key)).toTypedArray()

    private fun eventMarker(key: CalendarSyncKey) = key.identifier + SystemCalendarRules.OWN_UID_SUFFIX

    companion object {
        private val writeAccess = Mutex()
        private const val calendarAccount = "${Calendars.ACCOUNT_NAME} = ? AND ${Calendars.ACCOUNT_TYPE} = ? AND ${Calendars.OWNER_ACCOUNT} = ?"
        private const val ownedEvent = "${Events.CALENDAR_ID} = ? AND ${Events.UID_2445} = ? AND ${Events.DELETED} = 0"
    }
}
