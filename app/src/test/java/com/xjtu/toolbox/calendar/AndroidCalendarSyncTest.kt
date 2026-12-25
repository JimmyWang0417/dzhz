package com.xjtu.toolbox.calendar

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentProviderOperation
import android.content.ContentProviderResult
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.schedule.CalendarReminderPolicy
import com.xjtu.toolbox.schedule.CalendarSyncDestination
import com.xjtu.toolbox.schedule.CalendarSyncFields
import com.xjtu.toolbox.schedule.CalendarSyncIds
import com.xjtu.toolbox.schedule.CalendarSyncKey
import com.xjtu.toolbox.schedule.CalendarSyncRemoval
import com.xjtu.toolbox.schedule.CalendarSyncSnapshot
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.buildTermSyncPlan
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AndroidCalendarSyncTest {
    private lateinit var app: Application
    private lateinit var provider: FakeCalendarProvider
    private lateinit var accountId: String

    @Before fun setUp() {
        app = RuntimeEnvironment.getApplication()
        initAndroidPlatform(app)
        com.xjtu.toolbox.platform.initDataPlatform(app)
        provider = FakeCalendarProvider()
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, provider)
        accountId = "cal-test-" + Uuid.random()
        AccountStore().upsert(Account(accountId, "synthetic-pw"), setActive = true)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    }

    @After fun tearDown() {
        CalendarSyncIds.clearAccount(accountId)
        AccountStore().list().forEach { AccountStore().remove(it.accountId) }
    }

    @Test fun listWritableCalendarsFiltersReadOnlyAndOtherAccountsAppCalendars() = runBlocking {
        val ownNs = CalendarSyncIds.ensureNamespace(accountId) { true }
        val otherNs = Uuid.random().toString()
        provider.insertCalendar("可写个人日历", "me@example.com", "com.google", Calendars.CAL_ACCESS_OWNER)
        provider.insertCalendar("只读订阅", "sub@example.com", "com.google", Calendars.CAL_ACCESS_READ)
        provider.insertCalendar("他号专属", "${app.packageName}.schedule.v2.$otherNs", CalendarContract.ACCOUNT_TYPE_LOCAL, Calendars.CAL_ACCESS_OWNER)
        provider.insertCalendar("岱宗盒子课表", "${app.packageName}.schedule.v2.$ownNs", CalendarContract.ACCOUNT_TYPE_LOCAL, Calendars.CAL_ACCESS_OWNER)

        val writer = headlessAndroidCalendarWriter(app)
        val listed = writer.listWritableCalendars(ownNs)
        assertEquals(listOf("可写个人日历", "岱宗盒子课表"), listed.map { it.displayName })
        assertFalse(listed[0].isAppOwned)
        assertTrue(listed[1].isAppOwned)
    }

    @Test fun applyTermPlanChunksLargeBatchesAndProtectsUserEditedAndForeignEvents() = runBlocking {
        val ns = CalendarSyncIds.ensureNamespace(accountId) { true }
        val term = "2026-2027-1"
        val writer = headlessAndroidCalendarWriter(app)
        val dest = checkNotNull(writer.resolveDestination(ns, null))
        assertNull(dest.calendarId)

        // 构造 65 节课（超过每批 50 条的上限，应分至少 2 次 applyBatch 提交）
        val desired = (0 until 65).associate { i ->
            val key = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
            key to CalendarSyncFields("课程$i", "教室$i", "教师$i", 1_700_000_000_000L + i * 10_000L, 1_700_000_005_000L + i * 10_000L)
        }
        val initialPlan = buildTermSyncPlan(dest, desired, emptyMap(), emptyMap())
        val committed = mutableListOf<Int>()
        writer.applyTermPlan(initialPlan, { true }) { _, changes, _ -> committed += changes.size }
        assertEquals(listOf(0, 50, 15), committed)
        assertEquals(2, provider.batchCalls)
        // 系统日历里显示应用名，内部标识只放在归属字段
        val created = provider.calendars.values.single()
        assertEquals(app.applicationInfo.loadLabel(app.packageManager).toString(), created.accountName)
        assertEquals("${app.packageName}.schedule.v2.$ns", created.owner)
        assertEquals(65, provider.events.size)

        val createdDest = checkNotNull(writer.resolveDestination(ns, null))
        val calId = checkNotNull(createdDest.calendarId)

        // 在同一日历放入一条非本应用创建的个人事件
        provider.insertRawEvent(calId, "用户自建会议", "user-uid-1", "com.other.app", allDay = 0, rrule = null)
        // 把第 0 条应用事件改成重复事件（RRULE），模拟用户手动编辑
        val keys = desired.keys.toList()
        val recurringKey = keys[0]
        provider.events.values.single { it.uid2445 == recurringKey.identifier + SystemCalendarRules.OWN_UID_SUFFIX }
            .rrule = "FREQ=WEEKLY"
        // 删除本地课表里的第 1 条（应被安全清理），修改第 2 条的教室（应原地更新）
        val removedKey = keys[1]
        val updatedKey = keys[2]
        val managed = desired.mapKeys { it.key.uid }
        val nextDesired = desired.toMutableMap().apply {
            remove(removedKey)
            put(updatedKey, getValue(updatedKey).copy(location = "新教室"))
        }

        provider.deleteUris.clear()
        val termRead = writer.readTermDetailed(ns, term, CalendarSyncKey.TIMETABLE, createdDest)
        assertTrue(recurringKey in termRead.protectedKeys)
        val diffPlan = buildTermSyncPlan(createdDest, nextDesired, termRead.snapshots, managed, termRead.protectedKeys)
        assertEquals(1, diffPlan.updateCount)
        assertEquals(1, diffPlan.removeCount)
        assertEquals(1, diffPlan.protectedCount)

        writer.applyTermPlan(diffPlan, { true })
        // 应用专属本地日历删除必须带 CALLER_IS_SYNCADAPTER=true
        assertTrue(provider.deleteUris.single().getBooleanQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, false))
        // 个人事件完好无损，重复事件被保护，第 1 条已删除，第 2 条已更新
        assertTrue(provider.events.values.any { it.title == "用户自建会议" })
        assertTrue(provider.events.values.any { it.uid2445 == recurringKey.identifier + SystemCalendarRules.OWN_UID_SUFFIX })
        assertFalse(provider.events.values.any { it.uid2445 == removedKey.identifier + SystemCalendarRules.OWN_UID_SUFFIX })
        assertEquals(
            "新教室",
            provider.events.values.single { it.uid2445 == updatedKey.identifier + SystemCalendarRules.OWN_UID_SUFFIX }.location,
        )
    }

    @Test fun externalCalendarDeleteDoesNotUseCallerIsSyncAdapter() = runBlocking {
        val ns = CalendarSyncIds.ensureNamespace(accountId) { true }
        val term = "2026-2027-1"
        val calId = provider.insertCalendar("个人外部日历", "me@example.com", "com.google", Calendars.CAL_ACCESS_OWNER)
        val writer = headlessAndroidCalendarWriter(app)
        val dest = checkNotNull(writer.resolveDestination(ns, calId))
        assertFalse(dest.isAppOwned)

        val key = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        val fields = CalendarSyncFields("高数", "A101", "老师", 1_700_000_000_000L, 1_700_000_005_000L)
        val eventId = provider.insertRawEvent(
            calId, fields.title, key.identifier + SystemCalendarRules.OWN_UID_SUFFIX, app.packageName,
            location = fields.location, description = fields.description,
            startMs = fields.startMs, endMs = fields.endMs,
        )
        val plan = com.xjtu.toolbox.schedule.CalendarSyncBatchPlan(
            destination = dest,
            changes = emptyList(),
            removals = listOf(CalendarSyncRemoval(key, CalendarSyncSnapshot(eventId, fields), dest)),
            unchangedCount = 0,
            protectedCount = 0,
        )
        writer.applyTermPlan(plan, { true })
        assertFalse(provider.deleteUris.single().getBooleanQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, false))
        assertTrue(provider.events.isEmpty())
    }

    @Test fun oldCalendarKeepsItsEventsAndGetsAReadableAccountName() = runBlocking {
        val ns = CalendarSyncIds.ensureNamespace(accountId) { true }
        val term = "2026-2027-1"
        val oldName = "${app.packageName}.schedule.v2.$ns"
        val calId = provider.insertCalendar("岱宗盒子课表", oldName, CalendarContract.ACCOUNT_TYPE_LOCAL, Calendars.CAL_ACCESS_OWNER)
        val writer = headlessAndroidCalendarWriter(app)
        val dest = checkNotNull(writer.resolveDestination(ns, null))
        assertEquals(calId, dest.calendarId)
        val key = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        val fields = CalendarSyncFields("高数", "A101", "老师", 1_700_000_000_000L, 1_700_000_005_000L)
        writer.applyTermPlan(buildTermSyncPlan(dest, mapOf(key to fields), emptyMap(), emptyMap()), { true })

        val label = app.applicationInfo.loadLabel(app.packageManager).toString()
        val calendar = provider.calendars.values.single()
        assertEquals(calId, calendar.id)
        assertEquals(label, calendar.accountName)
        assertEquals(oldName, calendar.owner)

        // 改名后仍认得出是自己的日历，删除带的账户参数也跟着变
        val renamed = checkNotNull(writer.resolveDestination(ns, null))
        assertEquals(calId, renamed.calendarId)
        val existing = writer.readTermDetailed(ns, term, CalendarSyncKey.TIMETABLE, renamed)
        writer.applyTermPlan(buildTermSyncPlan(renamed, emptyMap(), existing.snapshots, mapOf(key.uid to fields)), { true })
        assertEquals(label, provider.deleteUris.single().getQueryParameter(Calendars.ACCOUNT_NAME))
        assertTrue(provider.events.isEmpty())
    }

    @Test fun remindersAndColorAreWrittenWithoutTouchingOtherEvents() = runBlocking {
        val ns = CalendarSyncIds.ensureNamespace(accountId) { true }
        val term = "2026-2027-1"
        val writer = headlessAndroidCalendarWriter(app)
        val key = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        val fields = CalendarSyncFields("高数", "A101", "老师", 1_700_000_000_000L, 1_700_000_005_000L)
        val dest = checkNotNull(writer.resolveDestination(ns, null))
        fun plan(existing: Map<CalendarSyncKey, List<CalendarSyncSnapshot>>, to: List<Int>, written: List<Int>, at: CalendarSyncDestination) =
            buildTermSyncPlan(
                at, mapOf(key to fields), existing, mapOf(key.uid to fields),
                reminders = CalendarReminderPolicy(to, mapOf(key.uid to written)),
            )
        writer.applyTermPlan(plan(emptyMap(), listOf(10, 30), emptyList(), dest), { true })
        val created = checkNotNull(writer.resolveDestination(ns, null))
        val other = provider.insertRawEvent(checkNotNull(created.calendarId), "用户自建", "u", "com.other")
        provider.reminders += FakeCalendarProvider.Rem(other, 5)

        suspend fun read() = writer.readTermDetailed(ns, term, CalendarSyncKey.TIMETABLE, created, withReminders = true).snapshots
        assertEquals(listOf(10, 30), read().getValue(key).single().reminders)
        writer.applyTermPlan(plan(read(), listOf(15), listOf(10, 30), created), { true })
        assertEquals(listOf(15), read().getValue(key).single().reminders)
        writer.applyTermPlan(plan(read(), emptyList(), listOf(15), created), { true })
        assertEquals(emptyList<Int>(), read().getValue(key).single().reminders)
        assertEquals(listOf(5), provider.reminders.map { it.minutes })

        // 用户加的邮件提醒：读成「不去动」；读完才被改的，整批不写
        val eventId = read().getValue(key).single().eventId
        provider.reminders += FakeCalendarProvider.Rem(eventId, 10)
        val stale = plan(read(), listOf(15), listOf(10), created)
        assertEquals(1, stale.updateCount)
        provider.reminders += FakeCalendarProvider.Rem(eventId, 10, Reminders.METHOD_EMAIL)
        assertTrue(runCatching { writer.applyTermPlan(stale, { true }) }.isFailure)
        assertEquals(listOf(10, 10), provider.reminders.filter { it.eventId == eventId }.map { it.minutes })
        assertNull(read().getValue(key).single().reminders)
        assertFalse(plan(read(), listOf(15), listOf(10), created).hasMutations)

        checkNotNull(writer.setCalendarColor)(ns, 0x123456)
        assertEquals(0x123456, provider.calendars.getValue(created.calendarId!!).color)
    }

    @Test fun externalCalendarReplacedByAnotherAccountIsNotWritten() = runBlocking {
        val ns = CalendarSyncIds.ensureNamespace(accountId) { true }
        val calId = provider.insertCalendar("课程", "me@example.com", "com.google", Calendars.CAL_ACCESS_OWNER)
        val writer = headlessAndroidCalendarWriter(app)
        val dest = checkNotNull(writer.resolveDestination(ns, calId))
        val key = CalendarSyncKey(ns, "2026-2027-1", Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        val fields = CalendarSyncFields("高数", "A101", "老师", 1_700_000_000_000L, 1_700_000_005_000L)
        val plan = buildTermSyncPlan(dest, mapOf(key to fields), emptyMap(), emptyMap())
        provider.calendars.getValue(calId).accountName = "other@example.com"
        assertTrue(runCatching { writer.applyTermPlan(plan, { true }) }.isFailure)
        assertTrue(provider.events.isEmpty())
    }

    @Test fun headlessWriterChecksPermissionWithoutPrompting() = runBlocking {
        val writer = headlessAndroidCalendarWriter(app)
        assertTrue(writer.hasAuthorization(readOnly = false))
        shadowOf(app).denyPermissions(Manifest.permission.WRITE_CALENDAR)
        assertTrue(writer.hasAuthorization(readOnly = true))
        assertFalse(writer.hasAuthorization(readOnly = false))
        assertFalse(writer.authorize(readOnly = false))
    }

    private class FakeCalendarProvider : ContentProvider() {
        data class Cal(val id: Long, val name: String, var accountName: String, val accountType: String, val access: Int, val owner: String, var color: Int = 0)
        data class Rem(val eventId: Long, val minutes: Int, val method: Int = Reminders.METHOD_ALERT)
        data class Ev(
            val id: Long,
            val calendarId: Long,
            var title: String,
            var location: String,
            var description: String,
            var startMs: Long,
            var endMs: Long,
            val uid2445: String,
            val pkg: String,
            var allDay: Int = 0,
            var rrule: String? = null,
            var rdate: String? = null,
            var deleted: Int = 0,
        )

        private var nextCalId = 1L
        private var nextEventId = 1L
        val calendars = linkedMapOf<Long, Cal>()
        val events = linkedMapOf<Long, Ev>()
        val reminders = mutableListOf<Rem>()
        var batchCalls = 0
        val deleteUris = mutableListOf<Uri>()

        fun insertCalendar(name: String, accName: String, accType: String, access: Int, owner: String = accName): Long {
            val id = nextCalId++
            calendars[id] = Cal(id, name, accName, accType, access, owner)
            return id
        }

        fun insertRawEvent(
            calId: Long,
            title: String,
            uid2445: String,
            pkg: String,
            location: String = "",
            description: String = "",
            startMs: Long = 1000L,
            endMs: Long = 2000L,
            allDay: Int = 0,
            rrule: String? = null,
        ): Long {
            val id = nextEventId++
            events[id] = Ev(id, calId, title, location, description, startMs, endMs, uid2445, pkg, allDay, rrule)
            return id
        }

        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val cols = projection ?: emptyArray()
            val cursor = MatrixCursor(cols)
            when (uri.path) {
                Calendars.CONTENT_URI.path -> filterCalendars(selection, selectionArgs).forEach { cal ->
                    cursor.addRow(cols.map { col ->
                        when (col) {
                            Calendars._ID -> cal.id
                            Calendars.CALENDAR_DISPLAY_NAME -> cal.name
                            Calendars.ACCOUNT_NAME -> cal.accountName
                            Calendars.ACCOUNT_TYPE -> cal.accountType
                            Calendars.CALENDAR_ACCESS_LEVEL -> cal.access
                            Calendars.OWNER_ACCOUNT -> cal.owner
                            else -> null
                        }
                    })
                }
                Reminders.CONTENT_URI.path -> {
                    var idx = 0
                    val clauses = checkNotNull(selection).split(" AND ").map { clause ->
                        val column = clause.substringBefore(" ")
                        val values = if (clause.endsWith("= ?")) listOf(checkNotNull(selectionArgs)[idx++].toLong())
                            else clause.substringAfter("IN (").substringBefore(")").split(",").map(String::toLong)
                        column to values
                    }
                    fun value(rem: Rem, column: String): Long = when (column) {
                        Reminders.EVENT_ID -> rem.eventId
                        Reminders.MINUTES -> rem.minutes.toLong()
                        Reminders.METHOD -> rem.method.toLong()
                        else -> error(column)
                    }
                    reminders.filter { rem -> clauses.all { (column, values) -> value(rem, column) in values } }
                        .forEach { rem -> cursor.addRow(cols.map { value(rem, it) }) }
                }
                Events.CONTENT_URI.path -> filterEvents(selection, selectionArgs).forEach { ev ->
                    cursor.addRow(cols.map { col ->
                        when (col) {
                            Events._ID -> ev.id
                            Events.CALENDAR_ID -> ev.calendarId
                            Events.UID_2445 -> ev.uid2445
                            Events.TITLE -> ev.title
                            Events.EVENT_LOCATION -> ev.location
                            Events.DESCRIPTION -> ev.description
                            Events.DTSTART -> ev.startMs
                            Events.DTEND -> ev.endMs
                            Events.CUSTOM_APP_PACKAGE -> ev.pkg
                            Events.ALL_DAY -> ev.allDay
                            Events.RRULE -> ev.rrule
                            Events.RDATE -> ev.rdate
                            Events.DELETED -> ev.deleted
                            else -> null
                        }
                    })
                }
            }
            return cursor
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            val v = values ?: return null
            return when (uri.path) {
                Calendars.CONTENT_URI.path -> {
                    val id = insertCalendar(
                        v.getAsString(Calendars.CALENDAR_DISPLAY_NAME).orEmpty(),
                        v.getAsString(Calendars.ACCOUNT_NAME).orEmpty(),
                        v.getAsString(Calendars.ACCOUNT_TYPE).orEmpty(),
                        v.getAsInteger(Calendars.CALENDAR_ACCESS_LEVEL) ?: Calendars.CAL_ACCESS_OWNER,
                        v.getAsString(Calendars.OWNER_ACCOUNT).orEmpty(),
                    )
                    ContentUris.withAppendedId(Calendars.CONTENT_URI, id)
                }
                Events.CONTENT_URI.path -> {
                    val id = insertRawEvent(
                        calId = v.getAsLong(Events.CALENDAR_ID) ?: 0L,
                        title = v.getAsString(Events.TITLE).orEmpty(),
                        uid2445 = v.getAsString(Events.UID_2445).orEmpty(),
                        pkg = v.getAsString(Events.CUSTOM_APP_PACKAGE).orEmpty(),
                        location = v.getAsString(Events.EVENT_LOCATION).orEmpty(),
                        description = v.getAsString(Events.DESCRIPTION).orEmpty(),
                        startMs = v.getAsLong(Events.DTSTART) ?: 0L,
                        endMs = v.getAsLong(Events.DTEND) ?: 0L,
                    )
                    ContentUris.withAppendedId(Events.CONTENT_URI, id)
                }
                Reminders.CONTENT_URI.path -> {
                    reminders += Rem(v.getAsLong(Reminders.EVENT_ID), v.getAsInteger(Reminders.MINUTES))
                    ContentUris.withAppendedId(Reminders.CONTENT_URI, reminders.size.toLong())
                }
                else -> null
            }
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            val v = values ?: return 0
            if (uri.path == Calendars.CONTENT_URI.path) {
                val matched = filterCalendars(selection, selectionArgs)
                matched.forEach { cal -> v.getAsString(Calendars.ACCOUNT_NAME)?.let { cal.accountName = it }
                    v.getAsInteger(Calendars.CALENDAR_COLOR)?.let { cal.color = it } }
                return matched.size
            }
            if (uri.path != Events.CONTENT_URI.path) return 0
            val matched = filterEvents(selection, selectionArgs)
            matched.forEach { ev ->
                v.getAsString(Events.TITLE)?.let { ev.title = it }
                v.getAsString(Events.EVENT_LOCATION)?.let { ev.location = it }
                v.getAsString(Events.DESCRIPTION)?.let { ev.description = it }
                v.getAsLong(Events.DTSTART)?.let { ev.startMs = it }
                v.getAsLong(Events.DTEND)?.let { ev.endMs = it }
            }
            return matched.size
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            if (uri.path == Reminders.CONTENT_URI.path) {
                val id = checkNotNull(selectionArgs).single().toLong()
                val before = reminders.size
                reminders.removeAll { it.eventId == id }
                return before - reminders.size
            }
            deleteUris += uri
            if (uri.path != Events.CONTENT_URI.path) return 0
            val matched = filterEvents(selection, selectionArgs)
            matched.forEach { events.remove(it.id) }
            return matched.size
        }

        override fun applyBatch(operations: ArrayList<ContentProviderOperation>): Array<ContentProviderResult> {
            batchCalls++
            return super.applyBatch(operations)
        }

        private fun filterCalendars(selection: String?, args: Array<out String>?): List<Cal> {
            val sel = selection.orEmpty()
            val a = args ?: emptyArray()
            return calendars.values.filter { cal ->
                var idx = 0
                var ok = true
                for (clause in sel.split(" AND ").map(String::trim).filter(String::isNotEmpty)) {
                    ok = ok && when {
                        clause == "${Calendars._ID} = ?" -> cal.id == a[idx++].toLong()
                        clause == "${Calendars.ACCOUNT_NAME} = ?" -> cal.accountName == a[idx++]
                        clause == "COALESCE(${Calendars.ACCOUNT_NAME}, '') = ?" -> cal.accountName == a[idx++]
                        clause == "${Calendars.ACCOUNT_TYPE} = ?" -> cal.accountType == a[idx++]
                        clause == "${Calendars.OWNER_ACCOUNT} = ?" -> cal.owner == a[idx++]
                        clause == "${Calendars.CALENDAR_DISPLAY_NAME} = ?" -> cal.name == a[idx++]
                        clause == "${Calendars.CALENDAR_ACCESS_LEVEL} >= ?" -> cal.access >= a[idx++].toInt()
                        clause == "${Calendars.DELETED} = 0" -> true
                        else -> true
                    }
                }
                ok
            }
        }

        private fun filterEvents(selection: String?, args: Array<out String>?): List<Ev> {
            val sel = selection.orEmpty()
            val a = args ?: emptyArray()
            return events.values.filter { ev ->
                var idx = 0
                var ok = true
                for (clause in sel.split(" AND ").map(String::trim).filter(String::isNotEmpty)) {
                    ok = ok && when {
                        clause == "${Events._ID} = ?" -> ev.id == a[idx++].toLong()
                        clause == "${Events.CALENDAR_ID} = ?" -> ev.calendarId == a[idx++].toLong()
                        clause == "${Events.UID_2445} = ?" -> ev.uid2445 == a[idx++]
                        clause == "${Events.UID_2445} LIKE ?" -> {
                            val prefix = a[idx++].removeSuffix("%")
                            ev.uid2445.startsWith(prefix)
                        }
                        clause == "${Events.DELETED} = 0" -> ev.deleted == 0
                        clause == "${Events.CUSTOM_APP_PACKAGE} = ?" -> ev.pkg == a[idx++]
                        clause == "${Events.TITLE} = ?" -> ev.title == a[idx++]
                        clause == "${Events.DTSTART} = ?" -> ev.startMs == a[idx++].toLong()
                        clause == "${Events.DTEND} = ?" -> ev.endMs == a[idx++].toLong()
                        clause == "COALESCE(${Events.EVENT_LOCATION}, '') = ?" -> ev.location == a[idx++]
                        clause == "COALESCE(${Events.DESCRIPTION}, '') = ?" -> ev.description == a[idx++]
                        clause == "${Events.ALL_DAY} = 0" -> ev.allDay == 0
                        clause == "COALESCE(${Events.RRULE}, '') = ''" -> ev.rrule.isNullOrEmpty()
                        clause == "COALESCE(${Events.RDATE}, '') = ''" -> ev.rdate.isNullOrEmpty()
                        else -> true
                    }
                }
                ok
            }
        }
    }
}
