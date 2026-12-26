package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalUuidApi::class)
class TermCalendarSyncTest {
    private val testDispatcher = StandardTestDispatcher()
    private val term = "2026-2027-1"
    private val start = LocalDate(2026, 9, 7)
    private val oldTerm = "2025-2026-2"
    private val oldStart = LocalDate(2026, 3, 2)
    private lateinit var accountId: String

    @BeforeTest fun setUp() {
        Dispatchers.setMain(testDispatcher)
        accountId = "term-sync-" + Uuid.random()
    }

    @AfterTest fun tearDown() {
        CalendarSyncIds.clearAccount(accountId)
        Dispatchers.resetMain()
    }

    @Test
    fun preservedReminderMismatchIsNotReportedAsUpToDate() {
        val plan = CalendarSyncBatchPlan(
            CalendarSyncDestination("课表", 7, "app", isAppOwned = true),
            emptyList(), emptyList(), unchangedCount = 1, protectedCount = 0, preservedReminderCount = 1,
        )
        assertEquals("1 条日程的提醒未同步，请在系统日历核对", ScheduleCalendarSync.formatPlanSummary(plan))
    }

    private class FakeWriter : SystemCalendarWriter {
        var readGranted = true
        var writeGranted = true
        var nextEventId = 100L
        var nextCalendarId = 10L
        val calendars = linkedMapOf<Long, CalendarSyncDestination>()
        val eventsByCalendar = linkedMapOf<Long, MutableMap<CalendarSyncKey, CalendarSyncSnapshot>>()
        val protectedByCalendar = linkedMapOf<Long, MutableSet<CalendarSyncKey>>()
        var appCalendarId: Long? = null
        var applyCalls = 0
        var renameSupported = false
        val colors = mutableListOf<Int>()

        override val supportsReminders = true
        override var supportsRecurrence = false
        override val setCalendarColor: suspend (String, Int) -> Unit = { _, color -> colors += color }

        override val renameCalendar: (suspend (CalendarSyncKey, CalendarSyncDestination, String, () -> Boolean) -> Unit)?
            get() = if (renameSupported) { _, _, _, _ -> } else null

        override fun hasAuthorization(readOnly: Boolean): Boolean =
            if (readOnly) readGranted else readGranted && writeGranted

        override suspend fun authorize(readOnly: Boolean): Boolean =
            if (readOnly) readGranted else readGranted && writeGranted

        override suspend fun read(key: CalendarSyncKey): List<CalendarSyncSnapshot> {
            val id = appCalendarId ?: return emptyList()
            return listOfNotNull(eventsByCalendar[id]?.get(key))
        }

        /** 非空时只写进这么多条就断掉，模拟分批写到一半失败。 */
        var failAfterChanges: Int? = null
        var beforeApply: () -> Unit = {}

        override suspend fun write(
            changes: List<CalendarSyncChange>,
            isCurrent: () -> Boolean,
            onCommitted: CalendarSyncCommitted,
        ) {
            error("use applyTermPlan")
        }

        override suspend fun listWritableCalendars(accountNamespace: String?): List<CalendarSyncDestination> =
            calendars.values.toList()

        override suspend fun resolveDestination(
            accountNamespace: String,
            targetCalendarId: Long?,
        ): CalendarSyncDestination? {
            if (targetCalendarId == null) {
                return appCalendarId?.let { calendars[it] } ?: CalendarSyncDestination(
                    displayName = "岱宗盒子课表",
                    calendarId = null,
                    accountName = "app.schedule.v2.$accountNamespace",
                    isAppOwned = true,
                )
            }
            return calendars[targetCalendarId]
        }

        override suspend fun readTermDetailed(
            accountNamespace: String,
            term: String,
            source: String,
            destination: CalendarSyncDestination,
            withReminders: Boolean,
        ): CalendarSyncTermRead {
            val id = destination.calendarId ?: return CalendarSyncTermRead(emptyMap())
            val map = eventsByCalendar[id].orEmpty()
                .filterKeys { it.accountNamespace == accountNamespace && it.term == term && it.source == source }
                .mapValues { listOf(if (withReminders) it.value else it.value.copy(reminders = null)) }
            val protected = protectedByCalendar[id].orEmpty()
                .filter { it.accountNamespace == accountNamespace && it.term == term && it.source == source }
                .toSet()
            return CalendarSyncTermRead(map, protected)
        }

        override suspend fun applyTermPlan(
            plan: CalendarSyncBatchPlan,
            isCurrent: () -> Boolean,
            onCommitted: CalendarSyncCommitted,
        ) {
            beforeApply()
            if (!isCurrent()) throw kotlinx.coroutines.CancellationException("已切换")
            applyCalls++
            val calId = plan.destination.calendarId ?: run {
                val createdId = nextCalendarId++
                val created = plan.destination.copy(calendarId = createdId)
                calendars[createdId] = created
                if (created.isAppOwned) appCalendarId = createdId
                createdId
            }
            val bucket = eventsByCalendar.getOrPut(calId) { linkedMapOf() }
            val written = plan.changes.take(failAfterChanges ?: plan.changes.size)
            written.forEach { change ->
                val id = change.previous?.eventId ?: nextEventId++
                bucket[change.key] = CalendarSyncSnapshot(
                    id, change.fields, change.reminders ?: change.previous?.reminders ?: emptyList(),
                )
            }
            if (failAfterChanges != null) {
                onCommitted(calId, written, emptyList())
                error("写到一半断了")
            }
            plan.removals.forEach { removal ->
                bucket.remove(removal.key)
            }
            onCommitted(calId, plan.changes, plan.removals)
        }
    }

    /** 课表按学期从缓存取；[currentTerm] 决定「当前学期」接口答什么、什么时候答。 */
    private inner class FakeSource(
        private val courses: (String) -> List<CourseItem>,
        private val confirmed: Boolean = true,
        private val currentTerm: suspend () -> String,
    ) : JwxtScheduleSource {
        override fun isConfirmedTerm(term: String) = confirmed
        override fun termNames() = emptyMap<String, String>()
        override fun termWeeksOf(term: String): Int? = null
        override suspend fun currentTerm() = currentTerm.invoke()
        override suspend fun termList() = listOf(term, oldTerm)
        override suspend fun schedule(term: String?) = SourceSchedule(courses(term.orEmpty()))
        override suspend fun examSchedule(term: String?) = emptyList<ExamItem>()
        override suspend fun changes(term: String) = emptyList<ScheduleChangeEvent>()
        override suspend fun termStart(term: String) =
            TermStartData(term, (if (term == oldTerm) oldStart else start).toString())
        override suspend fun textbooks(studentId: String, term: String?) = emptyList<TextbookItem>()
    }

    private val course = CourseItem("高等数学", location = "A", weekBits = "1000", dayOfWeek = 1, startSection = 1, endSection = 2, courseCode = "MATH1")
    private val oldCourse = course.copy(courseName = "旧学期课", courseCode = "OLD1")

    private fun makeHost(
        writer: FakeWriter,
        courses: List<CourseItem>,
        source: JwxtScheduleSource? = null,
        currentTermKnown: Boolean = true,
        lastTerm: String? = term,
    ): Pair<ScheduleHost, ScheduleViewModel> {
        val cache = KeyValueScheduleCacheStore(keyValueStore("schedule_$accountId", retainCorruptCopy = false))
        if (currentTermKnown) ScheduleCache.writeCurrentTerm(cache, term, confirmed = true)
        lastTerm?.let { ScheduleCache.writeLastTerm(cache, it) }
        ScheduleCache.writeStartDate(cache, term, start, weeks = 4)
        ScheduleCache.writeOptimizedCourses(cache, term, courses)
        ScheduleCache.writeStartDate(cache, oldTerm, oldStart, weeks = 4)
        ScheduleCache.writeOptimizedCourses(cache, oldTerm, listOf(oldCourse))
        val host = object : ScheduleHost {
            override val honored = emptySet<ScheduleCapability>()
            override val io = Dispatchers.Unconfined
            override val courseLinks = null
            override val systemCalendarWriter: SystemCalendarWriter = writer
            override fun cache(accountId: String?) = cache
            override val customCourses = KeyValueCustomCourseStore(keyValueStore("custom_$accountId", retainCorruptCopy = false))
            override val login = object : ScheduleLogin {
                override val accountId = this@TermCalendarSyncTest.accountId
                override val studentId = ""
                override val hasCredentials = false
            }
            override val session = object : ScheduleSession {
                override val source = source
                override val isLoggedIn = source != null
                override suspend fun ensureLogin(userInitiated: Boolean) = source ?: error("offline")
                override suspend fun reAuthenticate(userInitiated: Boolean) = source ?: error("offline")
                override suspend fun fetchSchedule(source: JwxtScheduleSource, termCode: String, userInitiated: Boolean) =
                    ServedSchedule(source.schedule(termCode).courses, "jwxt")
            }
            override val holidays = object : HolidaySource {
                override fun peekCached(cache: ScheduleCacheStore) = emptyMap<LocalDate, String>()
                override suspend fun refresh(cache: ScheduleCacheStore, force: Boolean) = emptyMap<LocalDate, String>()
            }
        }
        return host to ScheduleViewModel(host)
    }

    @Test
    fun termPreviewAndAutoSyncUseSeriesAndBlockIndividualWeeks() = runTest(testDispatcher) {
        val writer = FakeWriter().apply { supportsRecurrence = true }
        val courses = listOf(
            CourseItem("高等数学", weekBits = "1111", dayOfWeek = 1, startSection = 1, endSection = 2),
            CourseItem("实验", weekBits = "1010", dayOfWeek = 3, startSection = 3, endSection = 4),
        )
        val (host, vm) = makeHost(writer, courses)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            vm.bind()
            advanceUntilIdle()
            var now = 1_700_000_000_000L
            val sync = ScheduleCalendarSync(host, vm, scope) { now }
            sync.setAutoSyncEnabled(true)
            advanceUntilIdle()
            val review = assertNotNull(sync.termReview)
            assertEquals(6, review.summary.sessionCount)
            assertEquals(listOf(CalendarSyncRecurrence(1, 4), CalendarSyncRecurrence(2, 2)),
                review.plan.changes.map { it.fields.recurrence })
            sync.confirmTermSync(review)
            advanceUntilIdle()
            val calendar = writer.calendars.getValue(assertNotNull(writer.appCalendarId))
            val second = CalendarSyncIds.timetable(courses, accountId, term, start, 2) { true }
            assertTrue(runCatching { writer.requireIndependentLessons(accountId, calendar, second.keys) }.isFailure)
            now += 900_000L
            sync.runAutoSyncIfNeeded()
            advanceUntilIdle()
            assertEquals(1, writer.applyCalls)
            assertEquals(2, writer.eventsByCalendar[calendar.calendarId]?.size)
            assertEquals(CalendarSyncRunStatus.SUCCESS, sync.prefs.lastSyncStatus)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun firstTimeEnableAutoSyncRequiresPreviewAndPermissionAndIsIdempotent() = runTest(testDispatcher) {
        val writer = FakeWriter()
        val courses = listOf(
            CourseItem("高等数学", location = "中二 1201", teacher = "张老师", weekBits = "1110", dayOfWeek = 1, startSection = 1, endSection = 2, courseCode = "MATH1"),
            CourseItem("线性代数", location = "东二 301", teacher = "李老师", weekBits = "1010", dayOfWeek = 3, startSection = 3, endSection = 4, courseCode = "LA1"),
        )
        val (host, vm) = makeHost(writer, courses)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            vm.bind()
            advanceUntilIdle()
            var fakeNow = 1_700_000_000_000L
            val sync = ScheduleCalendarSync(host, vm, scope) { fakeNow }

            // 拒绝写入权限时，不得开启自动同步且记录 NO_PERMISSION
            writer.writeGranted = false
            sync.setAutoSyncEnabled(true)
            advanceUntilIdle()
            assertFalse(CalendarSyncStateStore.readPreferences(accountId).autoSyncEnabled)
            assertEquals(CalendarSyncRunStatus.NO_PERMISSION, sync.prefs.lastSyncStatus)

            // 授权后首次开启：先进入预览弹窗，取消则不开启也不写入
            writer.writeGranted = true
            sync.setAutoSyncEnabled(true)
            advanceUntilIdle()
            val review = assertNotNull(sync.termReview)
            assertTrue(review.enableAutoSyncOnConfirm)
            assertEquals(2, review.summary.courseCount)
            assertEquals(5, review.summary.sessionCount)
            assertEquals(1, review.summary.startWeek)
            assertEquals(3, review.summary.endWeek)
            assertEquals(5, review.plan.insertCount)
            assertEquals(0, writer.applyCalls)
            sync.dismiss()
            assertNull(sync.termReview)
            assertFalse(CalendarSyncStateStore.readPreferences(accountId).autoSyncEnabled)

            // 重新预览并确认开启
            sync.setAutoSyncEnabled(true)
            advanceUntilIdle()
            val confirmedReview = assertNotNull(sync.termReview)
            sync.confirmTermSync(confirmedReview)
            advanceUntilIdle()
            assertTrue(sync.prefs.autoSyncEnabled)
            assertEquals(CalendarSyncRunStatus.SUCCESS, sync.prefs.lastSyncStatus)
            assertEquals(1, writer.applyCalls)
            val createdCalId = assertNotNull(writer.appCalendarId)
            assertEquals(5, writer.eventsByCalendar[createdCalId]?.size)

            // 重复自动同步：幂等无新增、无重复写入
            fakeNow += 60_000L
            sync.runAutoSyncIfNeeded()
            advanceUntilIdle()
            assertEquals(1, writer.applyCalls)
            assertEquals(5, writer.eventsByCalendar[createdCalId]?.size)

            // 关闭自动同步
            sync.setAutoSyncEnabled(false)
            assertFalse(sync.prefs.autoSyncEnabled)
            assertFalse(CalendarSyncStateStore.readPreferences(accountId).autoSyncEnabled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun switchingTargetCalendarAndMissingTargetAreHandledCleanly() = runTest(testDispatcher) {
        val writer = FakeWriter()
        val personalCal = CalendarSyncDestination("个人日历", 77, "me@example.com", isAppOwned = false)
        writer.calendars[77] = personalCal
        val courses = listOf(
            CourseItem("大学物理", location = "中三 2101", weekBits = "1100", dayOfWeek = 2, startSection = 1, endSection = 2, courseCode = "PHY1"),
        )
        val (host, vm) = makeHost(writer, courses)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            vm.bind()
            advanceUntilIdle()
            val sync = ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }
            sync.loadWritableCalendars()
            advanceUntilIdle()
            assertEquals(listOf(personalCal), sync.writableCalendars)

            sync.selectTargetCalendar(personalCal)
            assertEquals(77L, sync.prefs.targetCalendarId)
            sync.prepareTermTimetable()
            advanceUntilIdle()
            val review = assertNotNull(sync.termReview)
            assertEquals(77L, review.plan.destination.calendarId)
            sync.confirmTermSync(review)
            advanceUntilIdle()
            assertEquals(2, writer.eventsByCalendar[77]?.size)
            assertNull(writer.appCalendarId)

            // 编号被另一个日历占用时，不能写进去
            writer.calendars[77] = personalCal.copy(displayName = "共享日历")
            sync.prepareTermTimetable()
            advanceUntilIdle()
            assertNull(sync.termReview)
            assertEquals(CalendarSyncRunStatus.TARGET_MISSING, sync.prefs.lastSyncStatus)
            writer.calendars[77] = personalCal

            // 目标日历被用户删除后，预览应报 TARGET_MISSING 而非静默覆盖默认日历
            writer.calendars.remove(77)
            sync.prepareTermTimetable()
            advanceUntilIdle()
            assertNull(sync.termReview)
            assertEquals(CalendarSyncRunStatus.TARGET_MISSING, sync.prefs.lastSyncStatus)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun revokedPermissionDuringAutoSyncRecordsNoPermissionStatus() = runTest(testDispatcher) {
        val writer = FakeWriter()
        val courses = listOf(
            CourseItem("概率论", location = "中二 101", weekBits = "1000", dayOfWeek = 4, startSection = 5, endSection = 6, courseCode = "PROB1"),
        )
        val (host, vm) = makeHost(writer, courses)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            vm.bind()
            advanceUntilIdle()
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true) }
            writer.writeGranted = false
            val sync = ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }
            sync.runAutoSyncIfNeeded()
            advanceUntilIdle()
            assertEquals(CalendarSyncRunStatus.NO_PERMISSION, sync.prefs.lastSyncStatus)
            assertEquals(0, writer.applyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun autoSyncWritesOnlyTheCurrentTerm() = runTest(testDispatcher) {
        val writer = FakeWriter()
        val (host, vm) = makeHost(writer, listOf(course))
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            vm.bind()
            advanceUntilIdle()
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true) }
            val sync = ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }

            vm.switchTerm(oldTerm)
            advanceUntilIdle()
            assertEquals(listOf("旧学期课"), vm.courses.map { it.courseName })
            sync.runAutoSyncIfNeeded()
            assertEquals(0, writer.applyCalls)

            // 手动整学期同步仍可选别的学期
            sync.prepareTermTimetable()
            advanceUntilIdle()
            assertEquals(oldTerm, assertNotNull(sync.termReview).term)
            sync.dismiss()

            vm.switchTerm(term)
            advanceUntilIdle()
            sync.runAutoSyncIfNeeded()
            assertEquals(1, writer.applyCalls)
            assertEquals(setOf(term), writer.eventsByCalendar.values.flatMap { it.keys }.map { it.term }.toSet())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun autoSyncWaitsUntilTheCurrentTermIsKnown() = runTest(testDispatcher) {
        val writer = FakeWriter()
        val answer = CompletableDeferred<String>()
        val source = FakeSource({ if (it == term) listOf(course) else listOf(oldCourse) }) { answer.await() }
        val (host, vm) = makeHost(writer, listOf(course), source, currentTermKnown = false, lastTerm = null)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true) }
            vm.bind()
            advanceUntilIdle()
            val sync = ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }
            vm.switchTerm(oldTerm)
            advanceUntilIdle()
            assertEquals("", vm.currentTermCode)
            assertEquals(listOf("旧学期课"), vm.courses.map { it.courseName })
            sync.runAutoSyncIfNeeded()
            assertEquals(0, writer.applyCalls)

            // 当前学期落定后，仍停在旧学期就不写，切回来才写
            answer.complete(term)
            vm.refreshSchedule()
            advanceUntilIdle()
            assertEquals(term, vm.currentTermCode)
            sync.runAutoSyncIfNeeded()
            assertEquals(0, writer.applyCalls)
            vm.switchTerm(term)
            advanceUntilIdle()
            sync.runAutoSyncIfNeeded()
            assertEquals(1, writer.applyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun failedCurrentTermLookupDoesNotTurnTheViewedTermIntoTheCurrentOne() = runTest(testDispatcher) {
        val writer = FakeWriter()
        val source = FakeSource({ if (it == term) listOf(course) else listOf(oldCourse) }) { error("超时") }
        // 上次停在旧学期，这次打开和下拉刷新时都问不到当前学期
        val (host, vm) = makeHost(writer, listOf(course), source, lastTerm = oldTerm)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true) }
            vm.bind()
            advanceUntilIdle()
            val sync = ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }
            fun check() {
                assertEquals(oldTerm, vm.selectedTermCode)
                assertEquals(listOf("旧学期课"), vm.courses.map { it.courseName })
                assertEquals(term, vm.currentTermCode)
                // 后台自动同步读的是缓存里的当前学期
                assertEquals(term, ScheduleCache.readCurrentTerm(host.cache(accountId)))
            }
            check()
            sync.runAutoSyncIfNeeded()
            vm.refreshSchedule()
            advanceUntilIdle()
            check()
            sync.runAutoSyncIfNeeded()
            assertEquals(0, writer.applyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unchangedSyncRepairsAStaleSnapshotInAutoAndManualPaths() = runTest(testDispatcher) {
        val writer = FakeWriter().apply { renameSupported = true }
        val (host, vm) = makeHost(writer, listOf(course))
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            vm.bind()
            advanceUntilIdle()
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true) }
            val sync = ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }
            sync.runAutoSyncIfNeeded()
            val calendarId = assertNotNull(writer.appCalendarId)
            val synced = CalendarSyncStateStore.readManagedSnapshots(accountId, term, calendarId)
            assertEquals(1, synced.size)
            fun loseSnapshot() = CalendarSyncStateStore.recordCommitted(
                accountId, calendarId,
                writer.eventsByCalendar.getValue(calendarId).map { (key, event) ->
                    CalendarSyncChange(key, event.fields.copy(location = "更早的教室"))
                },
            )

            loseSnapshot()
            sync.runAutoSyncIfNeeded()
            assertEquals(synced, CalendarSyncStateStore.readManagedSnapshots(accountId, term, calendarId))

            // 手动同步没有变更时只弹出改名框，快照也要补上
            loseSnapshot()
            sync.prepareTermTimetable()
            advanceUntilIdle()
            assertFalse(assertNotNull(sync.termReview).plan.hasMutations)
            assertEquals(synced, CalendarSyncStateStore.readManagedSnapshots(accountId, term, calendarId))
            sync.dismiss()

            // 确认时的保存同样生效
            sync.setAutoSyncEnabled(true)
            advanceUntilIdle()
            val review = assertNotNull(sync.termReview)
            loseSnapshot()
            sync.confirmTermSync(review)
            advanceUntilIdle()
            assertEquals(synced, CalendarSyncStateStore.readManagedSnapshots(accountId, term, calendarId))
            assertEquals(1, writer.applyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unconfirmedTermNeverQualifiesForAutoSync() = runTest(testDispatcher) {
        val writer = FakeWriter()
        val source = FakeSource({ if (it == term) listOf(course) else listOf(oldCourse) }) { error("超时") }
        // 从没问到过当前学期，只知道上次看的是旧学期
        val (host, vm) = makeHost(writer, listOf(course), source, currentTermKnown = false, lastTerm = oldTerm)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true) }
            vm.bind()
            advanceUntilIdle()
            assertEquals(listOf("旧学期课"), vm.courses.map { it.courseName })
            assertNull(ScheduleCache.readConfirmedCurrentTerm(host.cache(accountId)))
            ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }.runAutoSyncIfNeeded()
            assertEquals(0, writer.applyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun dateInferredTermIsShownButNotAutoSynced() = runTest(testDispatcher) {
        val writer = FakeWriter()
        // 教务没给当前学期，数据层按日期推了一个
        val source = FakeSource({ listOf(course) }, confirmed = false) { term }
        val (host, vm) = makeHost(writer, listOf(course), source, currentTermKnown = false, lastTerm = null)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true) }
            vm.bind()
            advanceUntilIdle()
            assertEquals(term, vm.currentTermCode)
            assertEquals(1, vm.courses.size)
            val cache = host.cache(accountId)
            assertEquals(term, ScheduleCache.readCurrentTerm(cache))
            assertNull(ScheduleCache.readConfirmedCurrentTerm(cache))
            ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }.runAutoSyncIfNeeded()
            assertEquals(0, writer.applyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun partialWriteFollowedByAnotherChangeStillUpdates() = runTest(testDispatcher) {
        val writer = FakeWriter()
        var room = "A"
        val source = FakeSource({ listOf(course.copy(weekBits = "1100", location = room)) }) { term }
        val (host, vm) = makeHost(writer, listOf(course.copy(weekBits = "1100")), source)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true) }
            vm.bind()
            advanceUntilIdle()
            val sync = ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }
            suspend fun rooms(next: String): List<String> {
                room = next
                vm.refreshSchedule()
                advanceUntilIdle()
                sync.runAutoSyncIfNeeded()
                return writer.eventsByCalendar.values.single().values.map { it.fields.location }
            }
            assertEquals(listOf("A", "A"), rooms("A"))
            writer.failAfterChanges = 1
            assertEquals(listOf("B", "A"), rooms("B"))
            assertEquals(CalendarSyncRunStatus.FAILED, sync.prefs.lastSyncStatus)
            writer.failAfterChanges = null
            assertEquals(listOf("C", "C"), rooms("C"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun changingTheTargetStopsAnAutoSyncAlreadyRunning() = runTest(testDispatcher) {
        val writer = FakeWriter()
        val personal = CalendarSyncDestination("个人日历", 77, "me@example.com", isAppOwned = false)
        writer.calendars[77] = personal
        val (host, vm) = makeHost(writer, listOf(course))
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true) }
            vm.bind()
            advanceUntilIdle()
            val sync = ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }
            writer.beforeApply = {
                writer.beforeApply = {}
                sync.selectTargetCalendar(personal)
            }
            runCatching { sync.runAutoSyncIfNeeded() }
            assertEquals(0, writer.applyCalls)
            assertTrue(writer.eventsByCalendar.isEmpty())
            // 旧的停下后自动补跑，写进新选的日历
            advanceUntilIdle()
            assertEquals(setOf(77L), writer.eventsByCalendar.keys)

            // 途中改成「不设置」提醒，也会接着把课写完
            sync.setReminders(listOf(10))
            advanceUntilIdle()
            writer.eventsByCalendar.clear()
            CalendarSyncIds.clearAccount(accountId)
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true, reminderMinutes = listOf(10)) }
            sync.refreshPreferences()
            writer.beforeApply = {
                writer.beforeApply = {}
                sync.setReminders(null)
            }
            runCatching { sync.runAutoSyncIfNeeded() }
            assertTrue(writer.eventsByCalendar.isEmpty())
            advanceUntilIdle()
            assertEquals(1, writer.eventsByCalendar.values.single().size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun reminderAndColorSettingsReachTheCalendar() = runTest(testDispatcher) {
        val writer = FakeWriter()
        val (host, vm) = makeHost(writer, listOf(course))
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        try {
            CalendarSyncStateStore.updatePreferences(accountId) { it.copy(autoSyncEnabled = true, calendarColor = 0x123456) }
            vm.bind()
            advanceUntilIdle()
            val sync = ScheduleCalendarSync(host, vm, scope) { 1_700_000_000_000L }
            sync.runAutoSyncIfNeeded()
            fun reminders() = writer.eventsByCalendar.values.single().values.single().reminders
            assertEquals(emptyList(), reminders())
            assertEquals(listOf(0x123456), writer.colors)

            // 自动同步开着：改完提醒马上写到已有日程；颜色只在新建和用户改时写
            sync.setReminders(listOf(20, 10, 10))
            advanceUntilIdle()
            assertEquals(listOf(10, 20), reminders())
            assertEquals(1, writer.colors.size)
            sync.setCalendarColor(null)
            advanceUntilIdle()
            assertEquals(DEFAULT_SYNC_CALENDAR_COLOR, writer.colors.last())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun previewRowsMergeTheSameCourseByAction() {
        val dest = CalendarSyncDestination("岱宗盒子课表", 7, "app", isAppOwned = true)
        fun key() = CalendarSyncKey(Uuid.random().toString(), term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        fun at(title: String, startMs: Long) = CalendarSyncFields(title, "A", "", startMs, startMs + 1)
        val old = CalendarSyncSnapshot(1, at("数学", 5))
        val plan = CalendarSyncBatchPlan(
            dest,
            changes = listOf(
                CalendarSyncChange(key(), at("数学", 30)), CalendarSyncChange(key(), at("体育", 20)),
                CalendarSyncChange(key(), at("数学", 10)), CalendarSyncChange(key(), at("数学", 6), old),
            ),
            removals = listOf(CalendarSyncRemoval(key(), old, dest)),
            unchangedCount = 0,
            protectedCount = 0,
        )
        assertEquals(
            listOf("新增 数学 2 10", "新增 体育 1 20", "更新 数学 1 6", "清理 数学 1 5"),
            termPlanRows(plan).map { "${it.action} ${it.first.title} ${it.count} ${it.first.startMs}" },
        )
    }
}
