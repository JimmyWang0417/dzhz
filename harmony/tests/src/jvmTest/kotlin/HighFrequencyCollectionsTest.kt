package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxRowEdits
import com.xjtu.toolbox.inbox.SelfTodoRowEdits
import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlin.time.Instant
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsDue
import kotlin.test.*

class HighFrequencyCollectionsTest {
    @Test fun inboxRowEditsMatchLegacyRulesAndSkipUnrelatedPayloads() {
        val raw = """{"read":["old"],"messages":[{"id":"x","category":"msg.notice","source":"s","title":"t"}],
            "todos":{"a":[{"id":"todo","category":"a","source":"s","title":"t","future":7}]},
            "importance":{"todo":5},"future":{"large":"untouched"}}"""
        val legacy = keyValueStore("high-frequency-inbox")
        try {
            legacy.putString("data", raw)
            SqliteReplay().use { db ->
                val store = RowDocuments(db, legacy) { CollectionRows.Format.JSON }
                store.getString("data")
                db.queries.clear()
                val ids = listOf("old", "x")
                val original = InboxRules.migrate(AppJson.decodeFromString<InboxData>(raw), 3)
                store.editRows("data") {
                    val edit = InboxRowEdits(this)
                    val before = edit.clearMessages(ids, 3)
                    assertEquals(mapOf("old" to 3L), before)
                    edit.unclearMessages(ids, before, 3)
                    edit.ignore("todo", 4)
                }
                assertTrue(db.queries.none { "SELECT p,v" in it || "messages" in it || "future" in it })
                val changed = assertNotNull(store.getString("data"))
                val expected = InboxRules.ignore(InboxRules.unclear(InboxRules.clear(original, ids, 3), ids, original.readAt), "todo", 4)
                assertEquals(expected, AppJson.decodeFromString<InboxData>(changed))
                assertContains(changed, """"future":7""")
                db.failCommit = true
                assertFails { store.editRows("data") { InboxRowEdits(this).drop("todo") } }
                db.failCommit = false
                assertEquals(changed, store.getString("data"))
                assertEquals(5, store.editRows("data") { InboxRowEdits(this).drop("todo") })
                val dropped = InboxRules.dropTodo(expected, "todo")
                assertEquals(dropped, AppJson.decodeFromString<InboxData>(store.getString("data")!!))
                db.queries.clear()
                val replacement = dropped.messages.single().copy(id = "replacement", category = "a")
                store.editRows("data") { InboxRowEdits(this).replaceTodos("a", listOf(replacement), 5) }
                assertTrue(db.queries.none { "messages" in it || "SELECT p,v" in it })
                val replaced = InboxRules.replaceTodos(dropped, "a", listOf(replacement), 5)
                assertEquals(replaced, AppJson.decodeFromString<InboxData>(store.getString("data")!!))
                db.queries.clear()
                store.editRows("data") { InboxRowEdits(this).mergeMessages(listOf(replacement), 6) }
                assertTrue(db.queries.none { "todos" in it || "SELECT p,v" in it })
                assertEquals(InboxRules.merge(replaced, listOf(replacement), 6), AppJson.decodeFromString<InboxData>(store.getString("data")!!))
            }
        } finally {
            legacy.clear()
        }
    }

    @Test fun selfTodoRowEditChangesDuplicatesInPlaceAndKeepsUnknownFields() {
        val raw = """[{"id":"same","title":"first","future":1},{"id":"other","title":"other","status":2},{"id":"same","title":"second"}]"""
        val legacy = keyValueStore("high-frequency-self")
        try {
            legacy.putString("data", raw)
            SqliteReplay().use { db ->
                val store = RowDocuments(db, legacy) { CollectionRows.Format.JSON }
                store.getString("data")
                db.queries.clear()
                store.editRows("data") {
                    val edit = SelfTodoRowEdits(this)
                    assertEquals("first", edit.find("same")?.title)
                    edit.change("same") { it.copy(colorArgb = 123) }
                    edit.change("missing") { error("missing row unexpectedly changed") }
                }
                assertTrue(db.queries.none { "SELECT p,v" in it || "other" in it })
                val changed = store.getString("data")!!
                val expected = AppJson.decodeFromString<List<SelfTodo>>(raw).map {
                    if (it.id == "same") it.copy(colorArgb = 123) else it
                }
                assertEquals(expected, AppJson.decodeFromString<List<SelfTodo>>(changed))
                assertContains(changed, """"future":1""")
                store.editRows("data") {
                    val edit = SelfTodoRowEdits(this)
                    assertEquals(expected.filterNot(SelfTodo::done), edit.snapshot(openOnly = true))
                    val first = expected.first().copy(dueDate = "2030-01-01T10:00:00+0800", isAllDay = true)
                    edit.change("same") { it.copy(dueDate = first.dueDate, isAllDay = true) }
                    edit.change("same") { it.copy(dueDate = null, colorArgb = null, isAllDay = false) }
                    assertNull(edit.find("same")?.dueDate)
                    assertNull(edit.find("same")?.colorArgb)
                    assertFalse(assertNotNull(edit.find("same")).isAllDay)
                    assertContains(get(emptyList()).toString(), """"future":1""")
                    edit.delete("same")
                    edit.append(expected.first())
                }
                assertEquals(listOf(expected[1], expected[0]), AppJson.decodeFromString<List<SelfTodo>>(store.getString("data")!!))
            }
        } finally {
            legacy.clear()
        }
    }

    @Test fun deadlinePointLookupAndGlobalMergeKeepSeparateExamAndHomework() {
        val legacy = keyValueStore("high-frequency-deadline")
        val key = LmsDeadlineCache.KEY
        val raw = """[{"courseId":1,"activityId":2,"title":"homework","fetchedAt":3,"future":true},
            {"courseId":1,"activityId":2,"title":"exam","exam":true,"fetchedAt":7},
            {"courseId":8,"activityId":1,"deadline":"2000-01-01T00:00:00Z"},
            {"activityId":4,"title":"default course"},
            {"courseId":6,"title":"default activity"},
            {"courseId":7,"activityId":null,"exam":null,"title":"explicit null defaults"}]"""
        try {
            legacy.putString(key, raw)
            SqliteReplay().use { db ->
                val store = RowDocuments(db, legacy) { CollectionRows.Format.JSON }
                store.getString(key)
                db.queries.clear()
                assertEquals("homework", LmsDeadlineCache.findIn(store, 1, 2, false)?.title)
                assertEquals("exam", LmsDeadlineCache.findIn(store, 1, 2, true)?.title)
                assertEquals("default course", LmsDeadlineCache.findIn(store, 0, 4, false)?.title)
                assertEquals("default activity", LmsDeadlineCache.findIn(store, 6, 0, false)?.title)
                assertEquals("explicit null defaults", LmsDeadlineCache.findIn(store, 7, 0, false)?.title)
                assertTrue(db.queries.none { "SELECT p,v" in it || "due:8" in it })
                val now = Instant.parse("2026-12-19T00:00:00Z")
                val incoming = listOf(LmsDue(courseId = 1, activityId = 2, exam = true, fetchedAt = 8, title = "new exam"))
                val expected = LmsDeadlineCache.mergeDue(AppJson.decodeFromString(raw), incoming, now)
                assertEquals(expected, LmsDeadlineCache.saveTo(store, incoming, now))
                val changed = store.getString(key)!!
                assertEquals(expected, AppJson.decodeFromString<List<LmsDue>>(changed))
                assertContains(changed, """"future":true""")
                db.failCommit = true
                assertFails { LmsDeadlineCache.saveTo(store, incoming.map { it.copy(fetchedAt = 9) }, now) }
                db.failCommit = false
                assertEquals(changed, store.getString(key))
            }
        } finally {
            legacy.clear()
        }
    }

    @Test fun legacyStoresKeepAccountsAndUndoStateSeparate() {
        val a = "rowsContractA"
        val b = "rowsContractB"
        try {
            InboxStore.clearAccount(a)
            InboxStore.markRead(listOf("old"), a)
            InboxStore.setImportance("old", 3, a)
            assertEquals(3, InboxRules.importanceOf(InboxStore.load(a), "old"))
            assertEquals(InboxData(), InboxStore.load(b))
            val todo = assertNotNull(SelfTodoStore.create("synthetic", account = a))
            val id = com.xjtu.toolbox.inbox.SelfTodoRules.inboxId(todo.id)
            InboxStore.setImportance(id, 5, a)
            val importance = SelfTodoStore.delete(todo.id, a)
            assertEquals(5, importance)
            SelfTodoStore.restore(todo, importance, a)
            assertEquals(listOf(todo), SelfTodoStore.all(a))
            assertEquals(id, InboxStore.load(a).todos.getValue(InboxCategories.SELF).single().id)
            assertTrue(SelfTodoStore.all(b).isEmpty())
            val due = LmsDue(courseId = 1, activityId = 2, fetchedAt = 3)
            assertEquals(listOf(due, due.copy(exam = true)), LmsDeadlineCache.save(listOf(due, due.copy(exam = true)), a))
            assertTrue(LmsDeadlineCache.load(b).isEmpty())
        } finally {
            SelfTodoStore.all(a).forEach { SelfTodoStore.delete(it.id, a) }
            InboxStore.clearAccount(a)
            LmsDeadlineCache.clear(a)
        }
    }
}
