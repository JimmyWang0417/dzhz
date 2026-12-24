package com.xjtu.toolbox.data

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.library.LibraryLog
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.platform.keyValueStore
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecordStorageTest {
    @After fun close() = uninstallRecordStorage()

    @Test fun failedLegacyRemovalIsRetriedBeforeDeletingRoomCopy() {
        val app = RuntimeEnvironment.getApplication()
        val store = "library_log_Retry"
        val key = "marks"
        val old = """[{"at":7}]"""
        val memory = app.getSharedPreferences(store, Context.MODE_PRIVATE)
        check(memory.edit().putString(key, old).commit())
        var disk: String? = old
        var fail = true
        val prefs = object : SharedPreferences by memory {
            override fun edit(): SharedPreferences.Editor {
                val delegate = memory.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun remove(key: String?) = apply { delegate.remove(key) }

                    override fun commit(): Boolean {
                        check(delegate.commit())
                        if (fail) {
                            fail = false
                            return false
                        }
                        disk = memory.getString(key, null)
                        return true
                    }
                }
            }
        }
        val backend = RecordStorage(app)
        try {
            val records = RecordPreferences(backend, store, prefs)
            check(runCatching { records.getString(key, null) }.exceptionOrNull() is IllegalStateException)
            check(key in backend.keys(store))
            check(memory.getString(key, null) == old)
            check(records.edit().remove(key).commit())
            check(disk == null && !records.contains(key))
        } finally {
            backend.close()
        }
    }

    @Test fun damagedMarksSurviveStatusUpdateAndCanBeRepaired() {
        val app = RuntimeEnvironment.getApplication()
        initAndroidPlatform(app)
        val store = "library_log_Damaged"
        val prefs = app.getSharedPreferences(store, Context.MODE_PRIVATE)
        check(prefs.edit().putString("marks", "[").commit())
        installRecordStorage(app)
        LibraryLog.recordStatus("Damaged", "A", "12", "active", now = 1)
        check(!prefs.contains("marks"))
        check(keyValueStore(store).getString("marks") == "[")
        keyValueStore(store).putStringDurably("marks", "[]")
        LibraryLog.recordStatus("Damaged", "A", "12", "active", now = 2)
        check(LibraryLog.readMarks("Damaged").single().at == 2L)
        LibraryLog.clearAccount("Damaged")
    }

    @Test fun unreadableLegacyIndexDoesNotBlockRoomAndCannotReappearAfterDeletion() {
        val app = RuntimeEnvironment.getApplication()
        val file = File(app.filesDir, "agent_sessions_Unreadable/index.json")
        check(file.parentFile!!.mkdirs())
        val legacy = """[{"id":"legacy"}]"""
        file.writeText(legacy)
        val stored = """[{"id":"room"}]"""
        var readable = false
        val backend = RecordStorage(app) { index ->
            if (!readable) throw IOException("legacy index unavailable")
            index.readText()
        }
        try {
            check(backend.read(file) == null)
            backend.write(file, stored)
            check(backend.read(file) == stored)
            check(file.readText() == legacy)
            backend.setIndex(file, null)
            readable = true
            check(!file.exists())
            check(backend.read(file) == null)
        } finally {
            backend.close()
        }
    }

    @Test fun exportRoomOnlyIndexWithoutExistingDirectory() {
        val app = RuntimeEnvironment.getApplication()
        initAndroidPlatform(app)
        val file = File(app.filesDir, "agent_sessions_Imported/index.json")
        val raw = """[{"id":"session"}]"""
        installRecordStorage(app)
        writeSessionIndex(file, raw)
        check(!file.parentFile!!.exists())
        uninstallRecordStorage()
        installRecordStorage(app, exportLegacy = true)
        check(file.readText() == raw)
    }

    @Test fun deadlineVersionsStayIndependentAcrossUpgradeAndRollback() {
        val app = RuntimeEnvironment.getApplication()
        initAndroidPlatform(app)
        val store = "lms_due_A"
        val legacy = "lms_due_items"
        val current = "lms_due_items_v2"
        val old = """[{"courseId":1,"activityId":3,"deadline":"2027-01-01T00:00:00Z"}]"""
        val correction = """[{"courseId":1,"activityId":3,"deadline":"2027-01-02T00:00:00Z","deadlineNotificationAt":42}]"""
        val prefs = app.getSharedPreferences(store, Context.MODE_PRIVATE)
        check(prefs.edit().putString(legacy, old).putString(current, correction).commit())
        installRecordStorage(app)
        check(keyValueStore(store).getString(current) == correction)
        check(!prefs.contains(current) && prefs.contains(legacy))
        check(keyValueStore(store).getString(legacy) == old)
        check(!prefs.contains(legacy))
        val updated = correction.replace(":42", ":43")
        keyValueStore(store).putStringDurably(current, updated)
        uninstallRecordStorage()
        installRecordStorage(app, exportLegacy = true)
        check(prefs.getString(current, null) == updated)
        check(prefs.getString(legacy, null) == old)
        // 回退期间旧代码只认识原键。再升级时不能覆盖带通知时间的更正。
        check(prefs.edit().putString(legacy, "[]").commit())
        installRecordStorage(app)
        check(keyValueStore(store).getString(legacy) == "[]")
        check(keyValueStore(store).getString(current) == updated)
        check(!prefs.contains(legacy) && !prefs.contains(current))
    }

    @Test fun upgradeRestartRollbackAndUpgradeAgain() {
        val app = RuntimeEnvironment.getApplication()
        initAndroidPlatform(app)
        installRecordStorage(app)
        exerciseUpgrade(app)
    }
}

internal fun exerciseUpgrade(app: Context) {
    val samples = listOf(
        Triple("library_log_A", "marks", """[{"at":1,"seat":"A"}]"""),
        Triple("inbox_A", "data", """{"messages":[{"id":"a"}],"readAt":{"a":1}}"""),
        Triple("self_todos_A", "data", """[{"id":"work"}]"""),
        Triple("feedback", "tickets", """[{"id":"keep"}]"""),
        Triple("lms_submit_log_A", "records", """{"7":{"submittedAt":1}}"""),
        Triple("friend_timetables", "list_A", """[{"id":"f"}]"""),
        Triple("lms_downloads", "records", """[{"uri":"content://example"}]"""),
        Triple("attendance_records_ug_A", "2025-2026-2", """{"records":[{"sbh":"1"}],"sealed":true}"""),
        Triple("lms_due_A", "lms_due_items", """[{"activityId":3}]"""),
        Triple("major_history_A", "records", """[{"at":1}]"""),
    )
    fun old(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)
    val file = File(app.filesDir, "agent_sessions_A/index.json")
    file.parentFile!!.mkdirs()
    file.writeText("""[{"id":"one"}]""")
    for ((store, key, raw) in samples) {
        check(old(store).edit().putString(key, raw).commit())
        check(keyValueStore(store).getString(key) == raw) { store }
        check(!old(store).contains(key))
    }
    check(readSessionIndex(file) == """[{"id":"one"}]""")
    check(!file.exists())
    val renamed = """[{"id":"one","title":"new"}]"""
    writeSessionIndex(file, renamed)
    FeedbackStore.addTicket(FeedbackStore.Ticket("new", "其他", "ok", 42))
    check(FeedbackStore.tickets().map { it.id } == listOf("new", "keep"))
    val updated = checkNotNull(keyValueStore("feedback").getString("tickets"))
    keyValueStore("feedback_demo").putStringDurably("tickets", """[{"id":"old","category":"版本评价"}]""")
    FeedbackStore.demo.addTicket(FeedbackStore.Ticket("demo", "其他", "ok", 42))
    check("old" !in keyValueStore("feedback_demo").getString("tickets").orEmpty())
    keyValueStore("feedback").putString("draft", "draft")
    check(old("feedback").getString("draft", null) == "draft")
    // 模拟 Room 已提交，清除旧键之前进程中断。旧值不能覆盖新工单。
    check(old("feedback").edit().putString("tickets", "[]").commit())
    keyValueStore("self_todos_B").putString("data", "[]")
    keyValueStore("self_todos_A").clear()
    LibraryLog.recordStatus("A", "hall", "12", "ok", now = 42)
    LibraryLog.recordStatus("A", "hall", "12", "ok", now = 43)
    check(LibraryLog.readMarks("A").map { it.at } == listOf(1L, 42L))
    uninstallRecordStorage()
    installRecordStorage(app)
    check(keyValueStore("feedback").getString("tickets") == updated)
    check(!old("feedback").contains("tickets"))
    check(keyValueStore("self_todos_A").getString("data") == null)
    check(keyValueStore("self_todos_B").getString("data") == "[]")
    check(readSessionIndex(file) == renamed)
    uninstallRecordStorage()
    installRecordStorage(app, exportLegacy = true)
    check(file.readText() == renamed)
    check(old("feedback").getString("tickets", null) == updated)
    check(!old("self_todos_A").contains("data"))
    check(old("self_todos_B").getString("data", null) == "[]")
    installRecordStorage(app)
    check(recordPreferenceNames().isEmpty() && sessionIndexDirectories().isEmpty())
    check(keyValueStore("feedback").getString("tickets") == updated)
    check(LibraryLog.readMarks("A").size == 2)
    check(readSessionIndex(file) == renamed)
}
