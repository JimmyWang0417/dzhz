package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxRowEdits
import com.xjtu.toolbox.inbox.SelfTodoRowEdits
import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.lms.LmsDueStore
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
            assertEquals(listOf(due, due.copy(exam = true)), LmsDueStore.save(listOf(due, due.copy(exam = true)), a))
            assertTrue(LmsDueStore.load(b).isEmpty())
        } finally {
            SelfTodoStore.all(a).forEach { SelfTodoStore.delete(it.id, a) }
            InboxStore.clearAccount(a)
            LmsDueStore.clear(a)
        }
    }
}
