package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.harmony.SqliteReplay
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.usesCollectionRows
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class LmsDueStoreHarmonyTest {
    private val now = Instant.parse("2026-12-18T01:00:00Z")
    private val old = LmsDue(courseId = 2, activityId = 7, deadline = (now + 1.days).toString())
    private fun parse(raw: String) = parseLmsTodos(Json.parseToJsonElement(raw).jsonObject)

    @Test fun missingListIsNotACompletedAssignment() {
        for (invalid in listOf("{}", """{"todo_list":null}""", """{"todo_list":{}}""")) {
            assertFails { parse(invalid) }
        }
        val empty = parse("""{"todo_list":[]}""")
        assertTrue(LmsDueStore.merge(empty, listOf(old), now).single().submitted)
    }

    @Test fun matchingExamDoesNotReplaceHomework() {
        val todos = parse("""{"todo_list":[null,{"type":"exam","id":7,"course_id":2,
            "title":"Quiz","end_time":"2026-12-18T12:00:00+08:00[Asia/Shanghai]"}]}""")
        val result = LmsDueStore.merge(todos, listOf(old), now)
        assertTrue(result.single { !it.exam }.submitted)
        assertFalse(result.single { it.exam }.submitted)
        assertEquals("2026-12-18T04:00:00Z", result.single { it.exam }.deadline)
    }

    @Test fun reopenedHomeworkKeepsLastValidDeadline() {
        val todos = listOf(LmsTodo("homework", 7, 2, "Course", "Task", "invalid"))
        val item = LmsDueStore.merge(todos, listOf(old.copy(submitted = true)), now).single()
        assertFalse(item.submitted)
        assertEquals(old.deadline, item.deadline)
        assertEquals(now.toEpochMilliseconds(), item.fetchedAt)
    }

    @Test fun weeklyHistoryKeepsOnlyNewerEntriesWithinEightDays() {
        val stale = old.copy(activityId = 9, deadline = (now - 8.days).toString())
        val past = old.copy(deadline = (now - 7.days).toString())
        val newer = past.copy(fetchedAt = 2, title = "Updated")
        assertEquals(listOf(newer), LmsDueStore.mergeDue(listOf(past, stale), listOf(newer), now))
    }

    private fun withDueRows(test: (RowDocuments, KeyValueStore, SqliteReplay) -> Unit) {
        val legacy = keyValueStore("syntheticLmsDueLegacy")
        val layout = requireNotNull(CollectionRows.layout("lms_due_user_1"))
        try {
            SqliteReplay().use { db -> test(RowDocuments(db, legacy, layout), legacy, db) }
        } finally {
            legacy.clear()
        }
    }

    @Test fun deadlinePointLookupAndGlobalMergeKeepSeparateExamAndHomework() = withDueRows { store, legacy, db ->
        val key = LmsDueStore.KEY
        val raw = """[{"courseId":1,"activityId":2,"title":"homework","fetchedAt":3,"future":true},
            {"courseId":1,"activityId":2,"title":"exam","exam":true,"fetchedAt":7},
            {"courseId":8,"activityId":1,"deadline":"2000-01-01T00:00:00Z"},
            {"activityId":4,"title":"default course"},
            {"courseId":6,"title":"default activity"},
            {"courseId":7,"activityId":null,"exam":null,"title":"explicit null defaults"}]"""
        legacy.putString(key, raw)
        store.getString(key)
        db.queries.clear()
        assertEquals("homework", LmsDueStore.findIn(store, 1, 2, false)?.title)
        assertEquals("exam", LmsDueStore.findIn(store, 1, 2, true)?.title)
        assertEquals("default course", LmsDueStore.findIn(store, 0, 4, false)?.title)
        assertEquals("default activity", LmsDueStore.findIn(store, 6, 0, false)?.title)
        assertEquals("explicit null defaults", LmsDueStore.findIn(store, 7, 0, false)?.title)
        assertTrue(db.queries.none { "SELECT p,v" in it || "due:8" in it })
        val incoming = listOf(LmsDue(courseId = 1, activityId = 2, exam = true, fetchedAt = 8, title = "new exam"))
        val expected = LmsDueStore.mergeDue(AppJson.decodeFromString(raw), incoming, now)
        assertEquals(expected, LmsDueStore.saveTo(store, incoming, now))
        val changed = assertNotNull(store.getString("lms_due_items_v2"))
        assertEquals(expected, AppJson.decodeFromString<List<LmsDue>>(changed))
        assertContains(changed, """"future":true""")
        db.failCommit = true
        assertFails { LmsDueStore.saveTo(store, incoming.map { it.copy(fetchedAt = 9) }, now) }
        db.failCommit = false
        assertEquals(changed, store.getString("lms_due_items_v2"))
    }

    @Test fun lmsDueV2RowStoreSupportsFindAndMergeWithoutLosingSourceFields() = withDueRows { store, legacy, _ ->
        val v1 = """[{"courseId":1,"activityId":2,"title":"old","deadline":"2026-12-25T00:00:00Z","fetchedAt":1}]"""
        val v2 = """[{"courseId":1,"activityId":2,"title":"v2","deadline":"2026-12-26T00:00:00Z","fetchedAt":5,"deadlineNotificationAt":777,"future":"keep"}]"""
        legacy.putString("lms_due_items", v1)
        legacy.putString("lms_due_items_v2", v2)
        val now = Instant.parse("2026-12-24T00:00:00Z")
        val found = LmsDueStore.findIn(store, 1, 2, false)
        assertNotNull(found)
        assertEquals("v2", found.title)
        assertEquals(777L, found.deadlineNotificationAt)
        val extra = LmsDue(courseId = 3, activityId = 4, title = "added", deadline = "2026-12-27T00:00:00Z", fetchedAt = 6)
        LmsDueStore.saveTo(store, listOf(extra), now)
        val rawV2 = assertNotNull(store.getString("lms_due_items_v2"))
        assertTrue(""""future":"keep"""" in rawV2)
        assertTrue(""""deadlineNotificationAt":777""" in rawV2)
        assertEquals(v1, store.getString("lms_due_items"))
    }

    private fun withPhoneAccounts(vararg accounts: String, block: () -> Unit) {
        val previous = usesCollectionRows
        usesCollectionRows = true
        try {
            block()
        } finally {
            try {
                accounts.forEach {
                    LmsDueStore.clear(it)
                    InboxStore.clearAccount(it)
                }
            } finally {
                usesCollectionRows = previous
            }
        }
    }

    @Test fun accountCleanupCannotDeleteTheOtherHistoryOrAdoptAmbiguousLegacyInbox() {
        val a = "syntheticLmsDue-A"
        val b = "syntheticLmsDue_A"
        val legacy = keyValueStore("inbox_syntheticLmsDue_A")
        val original = """{"readAt":{"legacy":42}}"""
        try {
            legacy.putString("data", original)
            withPhoneAccounts(a, b) {
                for (account in listOf(a, b)) {
                    assertFalse("legacy" in InboxStore.load(account).readAt)
                    assertFalse("legacy" in InboxStore.readForWidget(account).readAt)
                }
                LmsDueStore.save(listOf(old.copy(deadline = "", title = "A")), a)
                LmsDueStore.save(listOf(old.copy(deadline = "", title = "B")), b)
                assertEquals("A", LmsDueStore.load(a).single().title)
                assertEquals("A", InboxStore.load(a).todos.getValue(InboxCategories.LMS).single().title)
                LmsDueStore.clear(a)
                InboxStore.clearAccount(a)
                assertTrue(LmsDueStore.load(a).isEmpty())
                assertEquals("B", LmsDueStore.load(b).single().title)
                assertEquals("B", InboxStore.load(b).todos.getValue(InboxCategories.LMS).single().title)
            }
            assertEquals(original, legacy.getString("data"))
        } finally {
            legacy.clear()
        }
    }

    @Test fun confirmingHomeworkUpdatesInboxAndPreservesExamWithSameId() {
        val account = "syntheticLmsDueConfirmation"
        val homework = old.copy(title = "Task", deadline = "", fetchedAt = 1)
        val exam = homework.copy(title = "Quiz", exam = true)
        fun todoIds() = InboxStore.load(account).todos[InboxCategories.LMS].orEmpty().map { it.id }.toSet()
        withPhoneAccounts(account) {
            LmsDueStore.save(listOf(homework, exam), account)
            assertEquals(setOf("lms:2:7", "lms:exam:2:7"), todoIds())
            LmsDueStore.confirmSubmitted(account, homework.courseId, homework.activityId)
            assertTrue(LmsDueStore.load(account).single { !it.exam }.submitted)
            assertEquals(exam, LmsDueStore.load(account).single { it.exam })
            assertEquals(setOf("lms:exam:2:7"), todoIds())
        }
    }

    @Test fun readsAndUpdatesImportedV2KeyWhenPresent() {
        val account = "syntheticLmsDue-V2"
        val kv = keyValueStore("lms_due" + AccountContext.scheduleSuffix(account))
        val future = kotlin.time.Clock.System.now() + 2.days
        val v1 = old.copy(title = "legacy", deadline = (future - 1.days).toString(), fetchedAt = 1)
        val v2 = old.copy(title = "imported-v2", deadline = future.toString(), fetchedAt = 5, deadlineNotificationAt = 99L)
        withPhoneAccounts(account) {
            kv.putString(LmsDueStore.KEY, Json.encodeToString(listOf(v1)))
            assertEquals(listOf(v1), LmsDueStore.load(account))
            kv.putString("lms_due_items_v2", Json.encodeToString(listOf(v2)))
            assertEquals(listOf(v2), LmsDueStore.load(account))
            val added = old.copy(activityId = 99, title = "new", deadline = (future + 1.days).toString(), fetchedAt = 6)
            LmsDueStore.save(listOf(added), account)
            assertEquals(setOf(v2, added), LmsDueStore.load(account).toSet())
            assertEquals(listOf(v1), Json.decodeFromString<List<LmsDue>>(kv.getString(LmsDueStore.KEY)!!))
        }
    }
}
