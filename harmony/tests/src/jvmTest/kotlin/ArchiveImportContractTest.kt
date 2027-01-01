package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.StoredArchiveZip
import com.xjtu.toolbox.jiaocai1.LOCAL_PDF_PREFIX
import com.xjtu.toolbox.jiaocai1.isLocalPdfSsno
import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.JvmZipCodec
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.testZip
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * JVM contract tests mirroring the HarmonyOS storage primitives used by PhoneArchiveImportTarget:
 * BoundedZip full-archive reading, RowDocuments custom_courses & jiaocai_shelf row edits with
 * rollback, local PDF preservation, and TIMED LMS snapshot temporary-media scrubbing.
 */
class ArchiveImportContractTest {

    private fun withRowStore(
        name: String,
        layout: (String) -> CollectionRows.Format?,
        block: (RowDocuments, KeyValueStore) -> Unit,
    ) {
        val file = Files.createTempFile(name, ".db").toFile()
        val legacy = keyValueStore(file.name)
        try {
            SqliteReplay(file.path).use { db ->
                block(RowDocuments(db, legacy, layout), legacy)
            }
        } finally {
            legacy.clear()
            file.delete()
        }
    }

    @Test
    fun fullArchiveZipRoundTripAllowsPayloadsBeyondTwoMiBSelectionCap() {
        val large = "x".repeat(2_200_000)
        val zip = testZip(
            mapOf(
                "manifest.json" to """{"format":"xjtu-toolbox-archive","version":1}""".encodeToByteArray(),
                "accounts/_2253415556/files/agent_sessions/convo_big.json" to """{"text":"$large"}""".encodeToByteArray(),
                "global/" to byteArrayOf(),
            ),
        )
        val reader = BoundedZip(zip, 2_000, 64L * 1024 * 1024, JvmZipCodec)
        val entries = reader.names.filterNot { it.endsWith("/") }.associateWith { name ->
            assertTrue(ArchivePaths.isSafeRelativePath(name))
            val bytes = ByteArray(reader.size(name))
            var offset = 0
            reader.read(name) { chunk, count ->
                chunk.copyInto(bytes, offset, 0, count)
                offset += count
            }
            bytes.decodeToString(throwOnInvalidSequence = true)
        }
        assertEquals(2, entries.size)
        assertTrue(entries.getValue("accounts/_2253415556/files/agent_sessions/convo_big.json").contains(large))

        val stored = StoredArchiveZip.encode(
            mapOf(
                "manifest.json" to """{"format":"xjtu-toolbox-archive","version":1}""",
                "global/files/courses/custom_courses.json" to "[]",
            )
        )
        val storedReader = BoundedZip(stored, 2_000, 64L * 1024 * 1024, JvmZipCodec)
        assertEquals(
            setOf("manifest.json", "global/files/courses/custom_courses.json"),
            storedReader.names.toSet(),
        )
    }

    @Test
    fun customCoursesRowAppendReplaceAndRollbackPreserveExistingRows() = withRowStore(
        "archive-courses",
        requireNotNull(CollectionRows.layout("mobile_schedule_account_test")),
    ) { store, _ ->
        val original = Json.parseToJsonElement(
            """{"id":7,"accountId":"u1","courseName":"数学","weekBits":"101","dayOfWeek":1,"startSection":1,"endSection":2,"termCode":"2026-2027-1","location":"主楼","createdAt":10}"""
        ) as JsonObject
        val replacement = Json.parseToJsonElement(
            """{"id":99,"accountId":"u1","courseName":"数学","weekBits":"101","dayOfWeek":1,"startSection":1,"endSection":2,"termCode":"2026-2027-1","location":"东楼","createdAt":10}"""
        ) as JsonObject
        val added = Json.parseToJsonElement(
            """{"id":42,"accountId":"u1","courseName":"物理","weekBits":"11","dayOfWeek":2,"startSection":3,"endSection":4,"termCode":"2026-2027-1","createdAt":20}"""
        ) as JsonObject

        store.editRows("custom_courses") {
            append(emptyList(), original)
        }
        val (insertedId, oldRow) = store.editRows("custom_courses") {
            val oldId = original["id"] as JsonPrimitive
            update(emptyList(), CollectionRows.id(oldId)) { JsonObject(replacement + ("id" to oldId)) }
            val newId = 8L
            append(emptyList(), JsonObject(added + ("id" to JsonPrimitive(newId))))
            newId to original
        }

        val afterApply = store.editRows("custom_courses") {
            mapRows(emptyList()) { it as? JsonObject }
        }
        assertEquals(2, afterApply.size)
        val updated = afterApply.single { (it["courseName"] as JsonPrimitive).content == "数学" }
        assertEquals("7", (updated["id"] as JsonPrimitive).content)
        assertEquals("东楼", (updated["location"] as JsonPrimitive).content)

        // Rollback removes inserted id and restores original row untouched.
        store.editRows("custom_courses") {
            delete(emptyList(), CollectionRows.id(insertedId))
            upsert(emptyList(), oldRow)
        }
        val afterRollback = store.editRows("custom_courses") {
            mapRows(emptyList()) { it as? JsonObject }
        }
        assertEquals(listOf(original), afterRollback)
    }

    @Test
    fun jiaocaiShelfPreservesLocalPdfRowsAndRollsBackNumericSsnoReplacements() = withRowStore(
        "archive-shelf",
        requireNotNull(CollectionRows.layout("jiaocai1_shelf")),
    ) { store, _ ->
        val localPdf = Json.parseToJsonElement(
            """{"ssno":"${LOCAL_PDF_PREFIX}abc123","title":"本地讲义","totalPages":12,"lastReadAt":50,"addedAt":50}"""
        ) as JsonObject
        val numericRemote = Json.parseToJsonElement(
            """{"ssno":1001,"title":"旧书名","totalPages":100,"lastReadAt":10,"addedAt":10}"""
        ) as JsonObject
        val incomingReplace = Json.parseToJsonElement(
            """{"ssno":"1001","title":"新书名","totalPages":100,"lastReadAt":20,"addedAt":10}"""
        ) as JsonObject
        val incomingNew = Json.parseToJsonElement(
            """{"ssno":"2002","title":"新增教材","totalPages":80,"lastReadAt":30,"addedAt":30}"""
        ) as JsonObject
        val incomingLocalPdf = Json.parseToJsonElement(
            """{"ssno":"${LOCAL_PDF_PREFIX}evil","title":"伪造本地书","totalPages":1,"lastReadAt":99,"addedAt":99}"""
        ) as JsonObject

        store.editRows("rows") {
            append(emptyList(), localPdf)
            append(emptyList(), numericRemote)
        }

        // Apply mirrors PhoneArchiveImportTarget.writeJiaocaiShelfRows semantics.
        val safeAdd = listOf(incomingNew, incomingLocalPdf).filterNot {
            (it["ssno"] as? JsonPrimitive)?.contentOrNull?.let(::isLocalPdfSsno) != false
        }
        store.editRows("rows") {
            delete(emptyList(), CollectionRows.id(1001L))
            upsert(emptyList(), incomingReplace)
            safeAdd.forEach { upsert(emptyList(), it) }
        }

        val afterApply = store.editRows("rows") { mapRows(emptyList()) { it as? JsonObject } }
        val ssnosAfterApply = afterApply.map { (it["ssno"] as JsonPrimitive).content }
        assertTrue("${LOCAL_PDF_PREFIX}abc123" in ssnosAfterApply)
        assertFalse("${LOCAL_PDF_PREFIX}evil" in ssnosAfterApply)
        assertEquals(setOf("${LOCAL_PDF_PREFIX}abc123", "1001", "2002"), ssnosAfterApply.toSet())

        // Rollback removes inserted remote row and restores numeric remote row without touching local PDF.
        store.editRows("rows") {
            delete(emptyList(), CollectionRows.id("2002"))
            delete(emptyList(), CollectionRows.id("1001"))
            delete(emptyList(), CollectionRows.id(1001L))
            upsert(emptyList(), numericRemote)
        }

        val afterRollback = store.editRows("rows") { mapRows(emptyList()) { it as? JsonObject } }
        assertEquals(setOf(localPdf, numericRemote), afterRollback.toSet())
    }

    @Test
    fun timedLmsActivitySnapshotScrubsTemporaryMediaAndSupportsRemoval() = withRowStore(
        "archive-lms",
        requireNotNull(CollectionRows.layout("mobile_schedule_account_test")),
    ) { store, _ ->
        val key = "lms_activities_101"
        val dirty = """1760000000000
[{"id":1,"title":"微积分","replayVideos":["https://tmp.invalid/a.mp4"],"liveStreams":["https://tmp.invalid/live"]}]"""
        store.putStringDurably(key, dirty)

        val stored = assertNotNull(store.getString(key))
        val sep = stored.indexOf('\n')
        assertTrue(sep > 0)
        assertEquals("1760000000000", stored.substring(0, sep))
        val array = Json.parseToJsonElement(stored.substring(sep + 1)) as JsonArray
        val obj = array.single() as JsonObject
        assertEquals("微积分", (obj["title"] as JsonPrimitive).content)
        assertNull(obj["replayVideos"])
        assertNull(obj["liveStreams"])
        assertTrue(key in store.keys())

        store.putStringDurably(key, null)
        assertNull(store.getString(key))
        assertFalse(key in store.keys())

        assertFailsWith<IllegalArgumentException> {
            store.putStringDurably(key, "not-timed")
        }
    }

    @Test
    fun lmsDueV2RowStoreSupportsFindAndMergeWithoutLosingSourceFields() = withRowStore(
        "archive-lms-due-v2",
        requireNotNull(CollectionRows.layout("lms_due_user_1")),
    ) { store, legacy ->
        val v1 = """[{"courseId":1,"activityId":2,"title":"old","deadline":"2026-12-25T00:00:00Z","fetchedAt":1}]"""
        val v2 = """[{"courseId":1,"activityId":2,"title":"v2","deadline":"2026-12-26T00:00:00Z","fetchedAt":5,"deadlineNotificationAt":777,"future":"keep"}]"""
        legacy.putString("lms_due_items", v1)
        legacy.putString("lms_due_items_v2", v2)
        val now = kotlin.time.Instant.parse("2026-12-24T00:00:00Z")
        val found = com.xjtu.toolbox.lms.LmsDeadlineCache.findIn(store, 1, 2, false)
        assertNotNull(found)
        assertEquals("v2", found.title)
        assertEquals(777L, found.deadlineNotificationAt)
        val extra = com.xjtu.toolbox.lms.LmsDue(courseId = 3, activityId = 4, title = "added", deadline = "2026-12-27T00:00:00Z", fetchedAt = 6)
        com.xjtu.toolbox.lms.LmsDeadlineCache.saveTo(store, listOf(extra), now)
        val rawV2 = assertNotNull(store.getString("lms_due_items_v2"))
        assertTrue(""""future":"keep"""" in rawV2)
        assertTrue(""""deadlineNotificationAt":777""" in rawV2)
        assertEquals(v1, store.getString("lms_due_items"))
    }

    @Test
    fun libraryLogAndLmsSubmitLogClearAccountAreIsolated() {
        val a = "clear_acct_a"
        val b = "clear_acct_b"
        try {
            com.xjtu.toolbox.library.LibraryLog.recordStatus(a, "北馆", "A1", "使用中", now = 100L)
            com.xjtu.toolbox.library.LibraryLog.recordStatus(b, "南馆", "B2", "使用中", now = 200L)
            val recA = com.xjtu.toolbox.util.LmsSubmitRecord("高数", "作业1", 1000L, 900L)
            val recB = com.xjtu.toolbox.util.LmsSubmitRecord("物理", "作业2", 2000L, 1900L)
            com.xjtu.toolbox.util.LmsSubmitLog.record(1, recA, a)
            com.xjtu.toolbox.util.LmsSubmitLog.record(2, recB, b)

            com.xjtu.toolbox.library.LibraryLog.clearAccount(a)
            com.xjtu.toolbox.util.LmsSubmitLog.clearAccount(a)

            assertTrue(com.xjtu.toolbox.library.LibraryLog.readMarks(a).isEmpty())
            assertEquals("B2", com.xjtu.toolbox.library.LibraryLog.readMarks(b).single().seat)
            assertTrue(com.xjtu.toolbox.util.LmsSubmitLog.all(a).isEmpty())
            assertEquals(listOf(recB), com.xjtu.toolbox.util.LmsSubmitLog.all(b))
        } finally {
            com.xjtu.toolbox.library.LibraryLog.clearAccount(a)
            com.xjtu.toolbox.library.LibraryLog.clearAccount(b)
            com.xjtu.toolbox.util.LmsSubmitLog.clearAccount(a)
            com.xjtu.toolbox.util.LmsSubmitLog.clearAccount(b)
        }
    }

    @Test
    fun rowStoreKeysAndReadsHideDeletedScheduleSnapshotsFromLegacyFile() = withRowStore(
        "archive-schedule-rdb",
        requireNotNull(CollectionRows.layout("mobile_schedule_account_test")),
    ) { store, legacy ->
        val deletedKey = "lms_activities_10"
        val rdbOnlyKey = "lms_activities_20"
        legacy.putString(deletedKey, "100\n[{\"id\":1,\"title\":\"stale\"}]")
        store.putStringDurably(deletedKey, null)
        store.putStringDurably(rdbOnlyKey, "200\n[{\"id\":2,\"title\":\"fresh\"}]")

        val keys = store.keys()
        assertFalse(deletedKey in keys)
        assertTrue(rdbOnlyKey in keys)
        assertNull(store.getString(deletedKey))
        assertEquals("200\n[{\"id\":2,\"title\":\"fresh\"}]", store.getString(rdbOnlyKey))
    }
}
