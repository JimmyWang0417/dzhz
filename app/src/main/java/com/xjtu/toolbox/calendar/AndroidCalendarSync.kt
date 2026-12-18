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

    override suspend fun write(change: CalendarSyncChange, isCurrent: () -> Boolean): Long =
        withContext(Dispatchers.IO) {
            writeAccess.withLock {
                requireCurrent(isCurrent)
                val key = change.key
                val before = change.previous
                val calendar = ownedCalendar(key) ?: run {
                    check(before == null) { "日历归属无法确认" }
                    requireCurrent(isCurrent)
                    createCalendar(key)
                }
                val found = matchingEvents(calendar, key)
                check(found == listOfNotNull(before)) { "系统日历已变化，请重新预览" }
                requireCurrent(isCurrent)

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
                val operation = if (before == null) {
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
                val assertOwnCalendar = ContentProviderOperation.newAssertQuery(Calendars.CONTENT_URI)
                    .withSelection("${Calendars._ID} = ? AND $calendarAccount", calendarArgs(key, calendar))
                    .withExpectedCount(1).build()
                val operations = arrayListOf(assertOwnCalendar)
                if (before == null) {
                    operations += ContentProviderOperation.newAssertQuery(Events.CONTENT_URI)
                        .withSelection(ownedEvent, arrayOf(calendar.toString(), marker)).withExpectedCount(0).build()
                }
                operations += operation
                val written = resolver.applyBatch(CalendarContract.AUTHORITY, operations).last()
                val id = before?.eventId ?: checkNotNull(written.uri?.lastPathSegment?.toLongOrNull()) {
                    "系统日历结果无法确认"
                }
                requireCurrent(isCurrent)
                check(matchingEvents(calendar, key) == listOf(CalendarSyncSnapshot(id, fields))) {
                    "系统日历结果无法确认，请重新预览"
                }
                id
            }
        }

    private suspend fun requireCurrent(isCurrent: () -> Boolean) {
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) throw CancellationException("账号或学期已切换")
        check(granted(Manifest.permission.READ_CALENDAR) && granted(Manifest.permission.WRITE_CALENDAR)) {
            "日历权限未授予"
        }
    }

    private fun ownedCalendar(key: CalendarSyncKey): Long? {
        val cursor = checkNotNull(resolver.query(
            Calendars.CONTENT_URI, arrayOf(Calendars._ID), calendarAccount, calendarArgs(key), null,
        )) { "无法读取本应用的系统日历" }
        return cursor.use {
            check(it.count <= 1) { "日历归属无法确认" }
            if (it.moveToFirst()) it.getLong(0).also { id -> check(id > 0) } else null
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

    private fun createCalendar(key: CalendarSyncKey): Long {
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
            put(Calendars.CALENDAR_DISPLAY_NAME, "岱宗盒子课表")
            put(Calendars.OWNER_ACCOUNT, account)
            put(Calendars.CALENDAR_TIME_ZONE, "Asia/Shanghai")
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.VISIBLE, 1)
            put(Calendars.SYNC_EVENTS, 0)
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
