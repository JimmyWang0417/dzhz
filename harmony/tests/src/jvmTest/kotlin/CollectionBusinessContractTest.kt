package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.AgentFileSessions
import com.xjtu.toolbox.agent.AgentSessionFiles
import com.xjtu.toolbox.agent.StoredConversation
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsCategory
import com.xjtu.toolbox.lms.LmsCourseOutline
import com.xjtu.toolbox.lms.LmsLiveStream
import com.xjtu.toolbox.lms.LmsReplayVideo
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CollectionBusinessContractTest {
    private val term = "2026-2027-1"
    private val course = CustomCourse(
        id = 42, accountId = "owner", courseName = "自习", weekBits = "1",
        dayOfWeek = 1, startSection = 1, endSection = 1, termCode = term, createdAt = 1,
    )

    @Test fun multiTermAppendRollsBackIfOwnerChangesBeforeCommit() = runBlocking {
        val legacy = keyValueStore("course-archive-${System.nanoTime()}")
        try {
            SqliteReplay().use { db ->
                val rows = RowDocuments(db, legacy, checkNotNull(CollectionRows.layout("mobile_schedule_account_fixture")))
                val store = KeyValueCustomCourseStore(rows, course.accountId)
                val old = JsonObject(AppJson.encodeToJsonElement(course).jsonObject + ("future" to JsonPrimitive("keep")))
                val initial = JsonArray(listOf(old)).toString()
                legacy.putStringDurably(KeyValueCustomCourseStore.KEY, initial)
                val expected = store.getAll(course.accountId)
                val batch = listOf(course.copy(id = 0, courseName = "研讨"), course.copy(id = 0, termCode = "2027-2028-1"))
                var calls = 0
                assertFailsWith<IllegalStateException> {
                    store.appendIfUnchanged(course.accountId, expected, batch) { ++calls == 1 }
                }
                assertEquals(2, calls)
                assertEquals(initial, rows.getString(KeyValueCustomCourseStore.KEY))
                store.appendIfUnchanged(course.accountId, expected, batch) { true }
                assertEquals(3, store.getAll(course.accountId).size)
                assertTrue(rows.getString(KeyValueCustomCourseStore.KEY)!!.contains("keep"))
            }
        } finally {
            legacy.clear()
        }
    }

    @Test fun replacementAndAppendShareOneCommitAndKeepUnknownColumns() = runBlocking {
        val legacy = keyValueStore("course-replace-${System.nanoTime()}")
        try {
            SqliteReplay().use { db ->
                val rows = RowDocuments(db, legacy, checkNotNull(CollectionRows.layout("mobile_schedule_account_fixture")))
                val store = KeyValueCustomCourseStore(rows, course.accountId)
                val old = JsonObject(AppJson.encodeToJsonElement(course).jsonObject + ("future" to JsonPrimitive("keep")) + ("id" to JsonPrimitive("042")))
                legacy.putStringDurably(KeyValueCustomCourseStore.KEY, JsonArray(listOf(old)).toString())
                val expected = store.snapshotForAppend(course.accountId)
                val added = listOf(course.copy(id = 0, courseName = "新日程"))
                val changed = course.copy(note = "新备注")
                var calls = 0
                assertFailsWith<IllegalStateException> {
                    store.importIfUnchanged(course.accountId, expected, added, listOf(changed)) { ++calls == 1 }
                }
                assertEquals(expected, store.snapshotForAppend(course.accountId))
                store.importIfUnchanged(course.accountId, expected, added, listOf(changed)) { true }
                assertEquals(listOf(changed, added.single().copy(id = course.id + 1)), store.snapshotForAppend(course.accountId))
                val raw = rows.getString(KeyValueCustomCourseStore.KEY)!!
                assertTrue(raw.contains("keep"))
                assertTrue(raw.contains("\"042\""))
                store.update(course)
                assertEquals(course, store.snapshotForAppend(course.accountId).first())
                store.delete(course)
                assertEquals(listOf(43L), store.snapshotForAppend(course.accountId).map { it.id })
            }
        } finally { legacy.clear() }
    }

    @Test fun courseBatchRetainsUntouchedFieldsAndRollsBackConflictingOwnership() = runBlocking {
        val key = KeyValueCustomCourseStore.KEY
        val legacy = keyValueStore("business-courses-${System.nanoTime()}")
        try {
            SqliteReplay().use { db ->
                val rows = RowDocuments(db, legacy, checkNotNull(CollectionRows.layout("mobile_schedule_account_fixture")))
                val courses = KeyValueCustomCourseStore(rows, ownerAccountId = course.accountId)
                val untouched = JsonObject(AppJson.encodeToJsonElement(course.copy(id = 43)).jsonObject +
                    ("futureField" to JsonPrimitive("保留")))
                val original = JsonArray(listOf(AppJson.encodeToJsonElement(course), untouched))
                legacy.putStringDurably(key, original.toString())
                assertEquals(2, courses.getByTerm(course.accountId, term).size)
                assertNull(courses.saveTogether(listOf(course.copy(courseName = "研讨")), emptyList()) { null })
                assertEquals(untouched, rows.editRows(key) { find(emptyList(), CollectionRows.id(43L)).single() })
                val withForeignRow = JsonArray(listOf(AppJson.encodeToJsonElement(course), untouched,
                    AppJson.encodeToJsonElement(course.copy(accountId = "other"))))
                rows.putStringDurably(key, withForeignRow.toString())
                val revision = KeyValueCustomCourseStore.revisions.value
                assertFailsWith<IllegalStateException> { courses.update(course.copy(courseName = "拒绝")) }
                assertFailsWith<IllegalStateException> { courses.delete(course) }
                assertFailsWith<IllegalStateException> {
                    courses.saveTogether(listOf(course.copy(id = 43, courseName = "回滚"), course), emptyList()) { null }
                }
                assertEquals(revision, KeyValueCustomCourseStore.revisions.value)
                assertEquals(withForeignRow.toString(), rows.getString(key))
            }
        } finally {
            legacy.clear()
        }
    }

    @Test fun agentEditsOneIndexRowAndKeepsItsUnknownFields() {
        val legacy = keyValueStore("business-agent-${System.nanoTime()}")
        try {
            SqliteReplay().use { db ->
                val rows = RowDocuments(db, legacy, checkNotNull(CollectionRows.layout("agent_index_fixture")))
                val index = """[{"id":"one","title":"原名","future":7},{"id":"two","title":"另一条"}]"""
                legacy.putStringDurably("index", index)
                val documents = mutableMapOf<String, String>()
                val files = object : AgentSessionFiles {
                    override fun names() = documents.keys.toList()
                    override fun modifiedAt(name: String): Long? = null
                    override fun read(name: String) = if (name == "index.json") rows.getString("index") else documents[name]
                    override fun replace(name: String, contents: String) {
                        check(name != "index.json") { "Unexpected full-index write" }
                        documents[name] = contents
                    }
                    override fun remove(name: String) { documents.remove(name) }
                    override fun removeImage(path: String) = Unit
                    override fun <T> editIndexRows(fallback: () -> T, edit: CollectionRows.Editor.() -> T): T =
                        rows.editRows("index", edit)
                }
                val sessions = AgentFileSessions(files, newId = { "new" }, now = { 100 })
                assertEquals(2, sessions.list().size)
                db.queries.clear()
                sessions.rename("one", "用户改名", lock = true, ai = false)
                sessions.save("one", StoredConversation(), "自动标题")
                assertTrue(sessions.isLocked("one"))
                assertFalse(sessions.canAiRetitle("one"))
                assertTrue(db.queries.none { "SELECT p,v" in it || "id:" in it && "two" in it })
                val saved = rows.editRows("index") { find(emptyList(), CollectionRows.id("one")).single().jsonObject }
                assertEquals(JsonPrimitive("用户改名"), saved["title"])
                assertEquals(JsonPrimitive(7), saved["future"])
                sessions.delete("one")
                assertEquals(listOf("two"), sessions.list().map { it.id })
            }
        } finally {
            legacy.clear()
        }
    }

    @Test fun activitySnapshotsKeepOfflineListDataWithoutReplayOrStreamUrls() = runBlocking {
        val legacy = keyValueStore("business-lms-${System.nanoTime()}")
        try {
            SqliteReplay().use { db ->
                val rows = RowDocuments(db, legacy, checkNotNull(CollectionRows.layout("mobile_schedule_account_fixture")))
                val cache = StoreLmsCache(object : ScheduleCacheStore {
                    override fun readJson(key: String, ttlMs: Long) = readJsonStale(key)
                    override fun writeJson(key: String, json: String) = rows.putStringDurably(key, "123\n$json")
                    override fun readJsonStale(key: String) = rows.getString(key)?.substringAfter('\n')
                    override fun dropJson(key: String) = rows.remove(key)
                    override fun ageMsOfJson(key: String): Long? = null
                })
                val signed = "https://example.invalid/video?signature=synthetic-only"
                val video = LmsReplayVideo(downloadUrl = signed, playUrl = signed)
                val activity = LmsActivity(id = 1, courseId = 2, title = "课堂回放", replayVideos = listOf(video),
                    replayDownloadUrls = listOf(signed), liveReplayVideos = listOf(video),
                    liveStreams = listOf(LmsLiveStream(src = signed)), replayVideoCount = 1)
                val outline = LmsCourseOutline(listOf(activity), listOf(LmsCategory("liveVideo", listOf(1))), mapOf(1 to true))
                val safe = LmsActivity(id = 1, courseId = 2, title = "课堂回放", replayVideoCount = 1)
                cache.writeActivities(2, listOf(activity))
                cache.writeOutline(2, outline)
                assertEquals(listOf(safe), cache.readActivities(2))
                assertEquals(outline.copy(activities = listOf(safe)), cache.readOutline(2))
                for (key in listOf("lms_activities_2", "lms_outline_2")) {
                    val raw = checkNotNull(rows.getString(key))
                    assertTrue(raw.startsWith("123\n"))
                    assertFalse("synthetic-only" in raw)
                }
                cache.writeActivities(2, emptyList())
                assertEquals(emptyList(), cache.readActivities(2))
            }
        } finally {
            legacy.clear()
        }
    }

    @Test fun legacyAndExistingActivitySnapshotsAreScrubbedWithoutLosingOtherFields() {
        val legacy = keyValueStore("business-lms-recovery-${System.nanoTime()}")
        val signed = "https://example.invalid/video?signature=legacy-fixture"
        val activity = """{"id":1,"title":"课堂","future":{"keep":true}}"""
        val unsafe = activity.dropLast(1) +
            ""","replayVideos":[{"playUrl":"$signed"}],"liveReplayVideos":[{"downloadUrl":"$signed"}],"replayDownloadUrls":["$signed"],"liveStreams":[{"src":"$signed"}]}"""
        val activitiesKey = "lms_activities_2"
        val outlineKey = "lms_outline_2"
        val databaseFile = kotlin.io.path.createTempFile("legacy-lms", ".sqlite").toFile()
        try {
            legacy.putStringDurably(activitiesKey, "123\n[$unsafe]")
            SqliteReplay(databaseFile.path).use { db ->
                val layout = checkNotNull(CollectionRows.layout("mobile_schedule_account_fixture"))
                val failingLegacy = object : KeyValueStore by legacy {
                    override fun putStringDurably(key: String, value: String?) {
                        error("模拟旧文件写入失败")
                    }
                }
                assertFailsWith<IllegalStateException> { RowDocuments(db, failingLegacy, layout).getString(activitiesKey) }
                assertEquals("123\n[$unsafe]", legacy.getString(activitiesKey))
                val rows = RowDocuments(db, legacy, layout)
                db.failCommit = true
                assertFailsWith<IllegalStateException> { rows.getString(activitiesKey) }
                assertEquals("123\n[$activity]", legacy.getString(activitiesKey))
                db.failCommit = false
                assertEquals("123\n[$activity]", rows.getString(activitiesKey))
                assertFalse(db.query("SELECT v FROM entries WHERE k='$activitiesKey'") { it.text(0) }
                    .any { signed in it })
                // Seed the exact persisted shape from before sanitization was added.
                val outline = """{"activities":[$unsafe],"categories":[],"extra":7}"""
                val safeOutline = """{"activities":[$activity],"categories":[],"extra":7}"""
                legacy.putStringDurably(outlineKey, "200\n$outline")
                db.execute("INSERT INTO documents(k,stamp) VALUES('$outlineKey','234')")
                CollectionRows.split(outline).forEach { (path, value) ->
                    db.execute("INSERT INTO entries(k,p,v) VALUES('$outlineKey','$path','$value')")
                }
                val reopened = RowDocuments(db, legacy, layout)
                reopened.editRows(outlineKey) {
                    assertEquals(234L, stamp)
                    assertEquals(AppJson.parseToJsonElement(safeOutline), get(emptyList()))
                }
                assertEquals("234\n$safeOutline", reopened.getString(outlineKey))
                assertEquals("200\n$safeOutline", legacy.getString(outlineKey))
                assertFalse(db.query("SELECT v FROM entries WHERE k='$outlineKey'") { it.text(0) }
                    .any { signed in it })
                var oldFileOpens = 0
                val countedLegacy = object : ProcessSnapshotStore, KeyValueStore by legacy {
                    override fun <T> withFreshSnapshot(block: () -> T): T {
                        oldFileOpens++
                        return block()
                    }
                }
                SqliteReplay(databaseFile.path).use { reopenedDb ->
                    val afterReopen = RowDocuments(reopenedDb, countedLegacy, layout)
                    assertEquals("234\n$safeOutline", afterReopen.getString(outlineKey))
                    afterReopen.editRows(outlineKey) { assertEquals(234L, stamp) }
                    assertEquals(0, oldFileOpens)
                    assertEquals(1, reopenedDb.queries.count { it.startsWith("SELECT p,v FROM entries") })
                    afterReopen.withFreshSnapshot { afterReopen.evictCachedValue(outlineKey) }
                    assertFalse(legacy.contains(outlineKey))
                    assertFalse(RowDocuments(reopenedDb, legacy, layout).contains(outlineKey))
                    assertTrue(legacy.contains(activitiesKey))
                    afterReopen.remove(activitiesKey)
                    assertFalse(activitiesKey in afterReopen.keys())
                    assertTrue(activitiesKey in afterReopen.keysForEviction())
                    afterReopen.evictCachedValue(activitiesKey)
                    assertFalse(legacy.contains(activitiesKey))
                    assertFalse(activitiesKey in afterReopen.keysForEviction())
                }
            }
        } finally {
            legacy.clear()
            databaseFile.delete()
        }
    }
}
