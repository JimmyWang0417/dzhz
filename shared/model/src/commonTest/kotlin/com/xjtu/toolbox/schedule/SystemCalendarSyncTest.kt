@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class SystemCalendarSyncTest {
    private val term = "2026-2027-1"
    private val start = LocalDate(2026, 9, 9)
    private val course = CustomCourse(
        id = 11, accountId = "sample", courseName = "自建日程", location = "教室", weekBits = "101",
        dayOfWeek = 1, startSection = 1, endSection = 1, startMinuteOfDay = 23 * 60 + 45,
        endMinuteOfDay = 24 * 60, termCode = term, note = encodeAgendaNote("只展示确认的这一条"), createdAt = 1000,
    )

    @Test
    fun occurrenceUsesTheSharedWeekAndCampusClock() {
        val event = checkNotNull(calendarSyncOccurrence(course, "sample", term, start, 3)).fields
        assertEquals(LocalDateTime(2026, 9, 21, 23, 45), campusDateTimeOf(event.startMs))
        assertEquals(LocalDateTime(2026, 9, 22, 0, 0), campusDateTimeOf(event.endMs))
        assertEquals("只展示确认的这一条", event.description)
        assertNull(calendarSyncOccurrence(course, "sample", term, start, 2))
        assertNull(calendarSyncOccurrence(course, "other", term, start, 1))
        assertNull(calendarSyncOccurrence(course, "sample", "2026-2027-2", start, 1))
        assertNull(calendarSyncOccurrence(course.copy(id = 0), "sample", term, start, 1))
    }

    @Test
    fun editKeepsOpaqueIdentityButReusedRowAndOtherSelectionsDoNot() {
        val owner = "sample-" + Uuid.random()
        val other = "sample-" + Uuid.random()
        val saved = course.copy(accountId = owner)
        fun key(row: CustomCourse, week: Int = 1): CalendarSyncKey {
            val occurrence = checkNotNull(calendarSyncOccurrence(row, row.accountId, row.termCode, start, week))
            return CalendarSyncIds.keyFor(occurrence) { true }
        }
        try {
            assertNull(CalendarSyncIds.knownNamespace(owner))
            val first = key(saved)
            val edit = key(saved.copy(courseName = "改名", dayOfWeek = 5, startMinuteOfDay = 12 * 60))
            assertEquals(first, edit)
            assertEquals(first.accountNamespace, CalendarSyncIds.knownNamespace(owner))
            assertNotEquals(first.uid, key(saved.copy(createdAt = 2000)).uid)
            assertNotEquals(first.uid, key(saved, 3).uid)
            assertNotEquals(first.uid, key(saved.copy(termCode = "2026-2027-2")).uid)
            assertNotEquals(first.accountNamespace, key(saved.copy(accountId = other)).accountNamespace)
            assertFalse(first.identifier.contains(owner))
            assertTrue(Json.encodeToString(first).contains("\"source\":\"self-created\""))
        } finally {
            CalendarSyncIds.clearAccount(owner)
            CalendarSyncIds.clearAccount(other)
        }
    }

    @Test
    fun planCanOnlyAddOrUpdateAUniqueOwnedEvent() {
        val key = CalendarSyncKey(Uuid.random().toString(), term, Uuid.random().toString(), CalendarSyncKey.SOURCE)
        val fields = checkNotNull(calendarSyncOccurrence(course, "sample", term, start, 1)).fields
        val old = CalendarSyncSnapshot(42, fields)
        assertEquals(CalendarSyncChange(key, fields), calendarSyncChange(key, fields, emptyList()))
        assertNull(calendarSyncChange(key, fields, listOf(old)))
        val changed = fields.copy(location = "新教室")
        assertEquals(CalendarSyncChange(key, changed, old), calendarSyncChange(key, changed, listOf(old)))
        assertFailsWith<IllegalStateException> {
            calendarSyncChange(key, changed, listOf(old, old.copy(eventId = 43)))
        }
    }

    @Test
    fun displayNameUsesTheAliasAloneAndBoundsTheSystemLabel() {
        val first = CalendarSyncKey(
            "232b97d7-94ee-49a6-bfc4-6666cfa382b4", term, Uuid.random().toString(), CalendarSyncKey.SOURCE,
        )
        val other = first.copy(accountNamespace = "c9629b03-9ba3-46d8-acb8-3cca8383a684")
        assertEquals("岱宗盒子课表（样例）", calendarSyncDisplayName(first, " 样例\n "))
        assertNotEquals(calendarSyncDisplayName(first, null), calendarSyncDisplayName(other, null))
        assertEquals("岱宗盒子课表（232b97d7）", calendarSyncDisplayName(first, " \u0000"))
        val truncated = calendarSyncDisplayName(first, "甲".repeat(31) + "😀")
        assertEquals("岱宗盒子课表（" + "甲".repeat(31) + "）", truncated)
    }

    @Test
    fun staleAccountCannotAllocateAnIdentifier() {
        val owner = "sample-" + Uuid.random()
        val occurrence = checkNotNull(calendarSyncOccurrence(course.copy(accountId = owner), owner, term, start, 1))
        assertFailsWith<IllegalArgumentException> {
            CalendarSyncIds.keyFor(occurrence) { false }
        }
        assertNull(CalendarSyncIds.knownNamespace(owner))
    }

    private val lecture = CourseItem(
        courseName = "示例课", courseCode = "CS101", location = "A", teacher = "教师",
        weekBits = "110", dayOfWeek = 1, startSection = 1, endSection = 2,
    )

    @Test
    fun timetableIncludesOnlyTeachingSlotsOfSelectedWeek() {
        val owner = "sample-" + Uuid.random()
        try {
            val courses = listOf(
                lecture.copy(dayOfWeek = 3), lecture, lecture,
                lecture.copy(weekBits = "001"), lecture.copy(courseCode = "syscal:1"),
                lecture.copy(courseCode = "exam:1"), course.toCourseItem(),
            )
            val entries = CalendarSyncIds.timetable(courses, owner, term, start, 1) { true }
            assertEquals(2, entries.size)
            val first = entries.values.first()
            assertEquals(LocalDateTime(2026, 9, 7, 8, 0), campusDateTimeOf(first.startMs))
            assertEquals(LocalDateTime(2026, 9, 7, 9, 50), campusDateTimeOf(first.endMs))
            assertTrue(entries.keys.all { it.source == CalendarSyncKey.TIMETABLE && "CS101" !in it.identifier })
            assertEquals(2, entries.keys.map { it.uid }.distinct().size)
        } finally {
            CalendarSyncIds.clearAccount(owner)
        }
    }

    @Test
    fun timetableEditsKeepKeysAndSeparateAccountsWeeksAndTerms() {
        val owner = "sample-" + Uuid.random()
        val other = "sample-" + Uuid.random()
        fun key(item: CourseItem, account: String = owner, week: Int = 1, semester: String = term) =
            CalendarSyncIds.timetable(listOf(item), account, semester, start, week) { true }.keys.single()
        try {
            val first = key(lecture)
            assertEquals(first, key(lecture.copy(location = "B", teacher = "新教师", endSection = 3)))
            assertNotEquals(first, key(lecture, week = 2))
            assertNotEquals(first, key(lecture, semester = "2026-2027-2"))
            assertNotEquals(first.accountNamespace, key(lecture, other).accountNamespace)
            val custom = calendarSyncOccurrence(course.copy(accountId = owner), owner, term, start, 1)!!
            assertEquals(first.accountNamespace, CalendarSyncIds.keyFor(custom) { true }.accountNamespace)
        } finally {
            CalendarSyncIds.clearAccount(owner)
            CalendarSyncIds.clearAccount(other)
        }
    }

    @Test
    fun groupsOfOneClassBecomeASingleEvent() {
        val owner = "sample-" + Uuid.random()
        try {
            val alone = CalendarSyncIds.timetable(listOf(lecture), owner, term, start, 1) { true }
            val merged = CalendarSyncIds.timetable(
                listOf(lecture, lecture.copy(location = "B", teacher = "另一位")), owner, term, start, 1,
            ) { true }
            assertEquals(alone.keys, merged.keys, "还是日历里原来那一条")
            val fields = merged.values.single()
            assertEquals("${lecture.location}；B", fields.location)
            assertEquals("${lecture.teacher}；另一位", fields.description)
        } finally {
            CalendarSyncIds.clearAccount(owner)
        }
    }

    @Test
    fun staleTimetableStopsBeforeWriting() {
        val owner = "sample-" + Uuid.random()
        assertFailsWith<IllegalArgumentException> {
            CalendarSyncIds.timetable(listOf(lecture), owner, term, start, 1) { false }
        }
        assertNull(CalendarSyncIds.knownNamespace(owner))
    }

    @Test
    fun termTimetableExpandsAllWeeksAndReusesLegacySingleWeekUuids() {
        val owner = "sample-" + Uuid.random()
        try {
            val singleWeek = CalendarSyncIds.timetable(listOf(lecture), owner, term, start, 1) { true }
            val multiWeekCourse = lecture.copy(weekBits = "1101")
            val summary = CalendarSyncIds.summarizeTermTimetable(
                listOf(multiWeekCourse, lecture.copy(courseCode = "syscal:1"), lecture.copy(courseCode = "exam:1"), course.toCourseItem()),
                term = term,
                totalWeeks = 10,
            )
            assertEquals(1, summary.startWeek)
            assertEquals(4, summary.endWeek)
            assertEquals(1, summary.courseCount)
            assertEquals(3, summary.sessionCount)

            val entries = CalendarSyncIds.termTimetable(
                listOf(multiWeekCourse, lecture.copy(courseCode = "syscal:1"), course.toCourseItem()),
                owner, term, start, totalWeeks = 10,
            ) { true }
            assertEquals(3, entries.size)
            val week1Key = singleWeek.keys.single()
            assertTrue(week1Key in entries.keys, "Term timetable must reuse legacy single-week UUID")
            val repeated = CalendarSyncIds.termTimetable(
                listOf(multiWeekCourse), owner, term, start, totalWeeks = 10,
            ) { true }
            assertEquals(entries.keys, repeated.keys)
        } finally {
            CalendarSyncIds.clearAccount(owner)
        }
    }

    @Test
    fun buildTermSyncPlanHandlesAddUpdateRemoveAndProtectsUserEdits() {
        val ns = Uuid.random().toString()
        val dest = CalendarSyncDestination("岱宗盒子课表", 7, "app.schedule.v2.$ns", isAppOwned = true)
        val kAdd = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        val kKeep = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        val kUpdate = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        val kEditedKeep = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        val kRemove = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        val kEditedRemove = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        val kProtected = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)

        fun f(title: String, loc: String, offset: Long) = CalendarSyncFields(title, loc, "师", 1000L + offset, 2000L + offset)

        val desired = mapOf(
            kAdd to f("新课", "A1", 0),
            kKeep to f("不变", "A2", 10),
            kUpdate to f("调教室", "新教室", 20),
            kEditedKeep to f("被改过", "课表教室", 30),
            kProtected to f("重复日程", "A4", 40),
        )
        val managed = mapOf(
            kKeep.uid to f("不变", "A2", 10),
            kUpdate.uid to f("调教室", "旧教室", 20),
            kEditedKeep.uid to f("被改过", "原教室", 30),
            kRemove.uid to f("已停课", "B1", 50),
            kEditedRemove.uid to f("停课但被改", "B2", 60),
        )
        val existing = mapOf(
            kKeep to listOf(CalendarSyncSnapshot(1, f("不变", "A2", 10))),
            kUpdate to listOf(CalendarSyncSnapshot(2, f("调教室", "旧教室", 20))),
            kEditedKeep to listOf(CalendarSyncSnapshot(3, f("被改过", "用户手改备注", 30))),
            kRemove to listOf(CalendarSyncSnapshot(4, f("已停课", "B1", 50))),
            kEditedRemove to listOf(CalendarSyncSnapshot(5, f("停课但被改", "用户手改", 60))),
        )

        val plan = buildTermSyncPlan(dest, desired, existing, managed, protectedKeys = setOf(kProtected))
        assertEquals(1, plan.insertCount)
        assertEquals(1, plan.updateCount)
        assertEquals(1, plan.removeCount)
        assertEquals(1, plan.unchangedCount)
        assertEquals(3, plan.protectedCount)
        assertEquals(listOf(kAdd, kUpdate), plan.changes.map { it.key })
        assertEquals(listOf(kRemove), plan.removals.map { it.key })
    }

    @Test
    fun interruptedUpdateRecoversItsSnapshotButUserEditsStayProtected() {
        val owner = "sample-" + Uuid.random()
        try {
            val ns = CalendarSyncIds.ensureNamespace(owner) { true }
            val dest = CalendarSyncDestination("岱宗盒子课表", 7, "app", isAppOwned = true)
            val moved = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
            val edited = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
            fun at(room: String) = CalendarSyncFields("示例课", room, "师", 1000L, 2000L)
            fun desired(room: String) = mapOf(moved to at(room), edited to at(room))
            fun managed() = CalendarSyncStateStore.readManagedSnapshots(owner, term, 7)
            val calendar = mapOf(
                moved to listOf(CalendarSyncSnapshot(1, at("B"))),
                edited to listOf(CalendarSyncSnapshot(2, at("用户手改"))),
            )

            // 上次已把 moved 改成 B，但快照没存上，仍是 A
            CalendarSyncStateStore.recordCommitted(owner, 7, desired("A").map { CalendarSyncChange(it.key, it.value) })
            val resync = buildTermSyncPlan(dest, desired("B"), calendar, managed())
            assertFalse(resync.hasMutations)
            assertEquals(1, resync.protectedCount)
            CalendarSyncStateStore.prepareSnapshots(owner, 7, desired("B"), resync)
            assertEquals(mapOf(moved.uid to at("B"), edited.uid to at("A")), managed())

            // 再调到 C：moved 正常更新，用户改过的仍跳过
            val next = buildTermSyncPlan(dest, desired("C"), calendar, managed())
            assertEquals(listOf(moved), next.changes.map { it.key })
            assertEquals(1, next.protectedCount)
            CalendarSyncStateStore.recordCommitted(owner, 7, next.changes)
            assertEquals(mapOf(moved.uid to at("C"), edited.uid to at("A")), managed())

            // 账号数据清掉后，迟到的回写不再复活
            CalendarSyncIds.clearAccount(owner)
            CalendarSyncStateStore.recordCommitted(owner, 7, next.changes)
            assertTrue(managed().isEmpty())
        } finally {
            CalendarSyncIds.clearAccount(owner)
        }
    }

    @Test
    fun eventsWithoutSnapshotOrDeletedByUserAreLeftAlone() {
        val ns = Uuid.random().toString()
        val app = CalendarSyncDestination("岱宗盒子课表", 7, "app", isAppOwned = true)
        val external = app.copy(calendarId = 8, isAppOwned = false)
        fun key() = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
        fun at(room: String) = CalendarSyncFields("示例课", room, "师", 1000L, 2000L)
        val legacyEdited = key()
        val legacyGone = key()
        val deleted = key()
        val desired = mapOf(legacyEdited to at("A"), deleted to at("A"))

        // 旧版单周同步没存过快照：内容对不上就当用户改过，不覆盖也不删
        val existing = mapOf(
            legacyEdited to listOf(CalendarSyncSnapshot(1, at("用户手改"))),
            legacyGone to listOf(CalendarSyncSnapshot(2, at("停课"))),
        )
        val plan = buildTermSyncPlan(app, desired, existing, mapOf(deleted.uid to at("A")))
        assertFalse(plan.hasMutations)
        assertEquals(3, plan.protectedCount)

        // 用户删到一条不剩也不加回；没写过的才新增
        val managed = desired.mapKeys { it.key.uid }
        assertEquals(0, buildTermSyncPlan(app, desired, emptyMap(), managed).insertCount)
        assertEquals(0, buildTermSyncPlan(external, desired, emptyMap(), managed).insertCount)
        assertEquals(2, buildTermSyncPlan(external, desired, emptyMap(), emptyMap()).insertCount)
    }

    @Test
    fun recreatedCalendarWithAReusedIdForgetsOldSnapshots() {
        val owner = "sample-" + Uuid.random()
        try {
            val ns = CalendarSyncIds.ensureNamespace(owner) { true }
            val first = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
            val rest = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
            val fields = CalendarSyncFields("示例课", "A", "师", 1000L, 2000L)
            val desired = mapOf(first to fields, rest to fields)
            CalendarSyncStateStore.recordCommitted(owner, 7, desired.map { CalendarSyncChange(it.key, it.value) })

            // 日历删掉重建，系统又给了 7 号；只写进第一条就断了（或只同步了一周）
            val missing = CalendarSyncDestination("岱宗盒子课表", null, "app", isAppOwned = true)
            val otherTerm = first.copy(term = "2025-2026-2")
            CalendarSyncStateStore.recordCommitted(owner, 7, listOf(CalendarSyncChange(otherTerm, fields)))
            CalendarSyncStateStore.recordCommitted(owner, 17, listOf(CalendarSyncChange(first, fields)))
            val record = CalendarSyncStateStore.recorder(owner, missing)
            record(7, emptyList(), emptyList())
            assertTrue(CalendarSyncStateStore.readManagedSnapshots(owner, term, 7).isEmpty())
            assertTrue(CalendarSyncStateStore.readManagedSnapshots(owner, otherTerm.term, 7).isEmpty())
            assertEquals(1, CalendarSyncStateStore.readManagedSnapshots(owner, term, 17).size)
            record(7, listOf(CalendarSyncChange(first, fields)), emptyList())
            val plan = buildTermSyncPlan(
                missing.copy(calendarId = 7), desired, mapOf(first to listOf(CalendarSyncSnapshot(1, fields))),
                CalendarSyncStateStore.readManagedSnapshots(owner, term, 7),
            )
            assertEquals(listOf(rest), plan.changes.map { it.key })
        } finally {
            CalendarSyncIds.clearAccount(owner)
        }
    }

    @Test
    fun remindersFollowTheSettingButKeepWhatTheUserChanged() {
        val owner = "sample-" + Uuid.random()
        try {
            val ns = CalendarSyncIds.ensureNamespace(owner) { true }
            val dest = CalendarSyncDestination("岱宗盒子课表", 7, "app", isAppOwned = true)
            val plain = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
            val touched = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
            fun at(room: String) = CalendarSyncFields("示例课", room, "师", 1000L, 2000L)
            fun desired(room: String) = mapOf(plain to at(room), touched to at(room))
            fun plan(room: String, now: Map<CalendarSyncKey, List<CalendarSyncSnapshot>>, minutes: List<Int>?) =
                buildTermSyncPlan(
                    dest, desired(room), now, CalendarSyncStateStore.readManagedSnapshots(owner, term, 7),
                    reminders = CalendarSyncStateStore.reminderPolicy(
                        owner, term, 7, CalendarSyncPreferences(reminderMinutes = minutes),
                    ),
                )

            // 新建时带提醒；没设置过时不带
            assertTrue(plan("A", emptyMap(), null).changes.all { it.reminders == null })
            val created = plan("A", emptyMap(), listOf(15))
            assertTrue(created.changes.all { it.reminders == listOf(15) })
            CalendarSyncStateStore.recordCommitted(owner, 7, created.changes)

            // 用户把其中一条的提醒改成 30：换设置、调教室都不动它的提醒，但教室照常更新
            fun calendar(room: String, plainReminder: Int) = mapOf(
                plain to listOf(CalendarSyncSnapshot(1, at(room), listOf(plainReminder))),
                touched to listOf(CalendarSyncSnapshot(2, at(room), listOf(30))),
            )
            val switched = plan("A", calendar("A", 15), listOf(10, 20))
            assertEquals(listOf(plain to listOf(10, 20)), switched.changes.map { it.key to it.reminders })
            assertEquals(0, switched.protectedCount)
            val moved = plan("B", calendar("A", 15), listOf(15)).changes.associate { it.key to it.reminders }
            assertEquals(mapOf(plain to null, touched to null), moved)

            // 改成不提醒：清掉自己写的，留下用户的
            val off = plan("A", calendar("A", 15), emptyList())
            assertEquals(listOf(plain to emptyList()), off.changes.map { it.key to it.reminders })
        } finally {
            CalendarSyncIds.clearAccount(owner)
        }
    }

    @Test
    fun stateStorePersistsPreferencesAndClearsWithAccount() {
        val owner = "sample-" + Uuid.random()
        try {
            val saved = CalendarSyncStateStore.updatePreferences(owner) {
                it.copy(
                    autoSyncEnabled = true,
                    targetCalendarId = 9,
                    targetCalendarName = "个人日历",
                    lastSyncStatus = CalendarSyncRunStatus.SUCCESS,
                    lastSyncSummary = "新增 10 条",
                )
            }
            assertEquals(saved, CalendarSyncStateStore.readPreferences(owner))
            val fields = CalendarSyncFields("高数", "中二", "教师", 1000L, 2000L)
            val ns = CalendarSyncIds.ensureNamespace(owner) { true }
            val key = CalendarSyncKey(ns, term, Uuid.random().toString(), CalendarSyncKey.TIMETABLE)
            CalendarSyncStateStore.recordCommitted(owner, 9, listOf(CalendarSyncChange(key, fields)))
            assertEquals(mapOf(key.uid to fields), CalendarSyncStateStore.readManagedSnapshots(owner, term, 9))
            CalendarSyncIds.clearAccount(owner)
            assertFalse(CalendarSyncStateStore.readPreferences(owner).autoSyncEnabled)
            assertTrue(CalendarSyncStateStore.readManagedSnapshots(owner, term, 9).isEmpty())
        } finally {
            CalendarSyncIds.clearAccount(owner)
        }
    }

    @Test
    fun parseIdentifierStrictlyValidatesPrefixNamespaceTermAndSource() {
        val ns = Uuid.random().toString()
        val uid = Uuid.random().toString()
        val key = CalendarSyncKey(ns, term, uid, CalendarSyncKey.TIMETABLE)
        assertEquals(key, CalendarSyncKey.parseIdentifier(key.identifier, ns, term, CalendarSyncKey.TIMETABLE))
        assertNull(CalendarSyncKey.parseIdentifier(key.identifier, Uuid.random().toString(), term, CalendarSyncKey.TIMETABLE))
        assertNull(CalendarSyncKey.parseIdentifier(key.identifier, ns, "2026-2027-2", CalendarSyncKey.TIMETABLE))
        assertNull(CalendarSyncKey.parseIdentifier(key.identifier, ns, term, CalendarSyncKey.SOURCE))
        assertNull(CalendarSyncKey.parseIdentifier("not-dzhz/$ns/$term/$uid"))
    }
}
