package com.xjtu.toolbox.archive

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CourseArchiveImportTest {
    private val first = CustomCourse(91, "owner", "自习", weekBits = "101", dayOfWeek = 2,
        startSection = 3, endSection = 4, termCode = "2025-2026-1", createdAt = 55)
    private val next = first.copy(termCode = "2025-2026-2")
    private fun archive(vararg courses: CustomCourse) = StoreArchive.export(
        listOf(ArchiveAccount("owner", "_owner", "UNDERGRADUATE", 1)),
        "android", "test", emptyList(),
        listOf(ArchiveFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL, AppJson.encodeToString(courses.toList()))),
    )
    private fun testStore(block: suspend (KeyValueCustomCourseStore) -> Unit) = runBlocking {
        val kv = keyValueStore("test_course_import_${System.nanoTime()}")
        try { block(KeyValueCustomCourseStore(kv, "owner")) } finally { kv.clear() }
    }

    @Test fun multiTermMergeIgnoresOtherAccountsAndInvalidRows() = testStore { store ->
        val entries = archive(first, next, first, first.copy(accountId = "other"), first.copy(dayOfWeek = 0))
        val preview = assertNotNull(CourseArchiveImport.preview(entries, "owner", store))
        assertEquals(2, preview.diff.rows.single().added)
        assertTrue(preview.summary.contains(first.termCode) && preview.summary.contains(next.termCode))
        assertTrue(store.getAll("owner").isEmpty())
        preview.applyTo(store) { true }
        assertEquals(listOf(next.copy(id = 2), first.copy(id = 1)), store.getAll("owner"))
        assertNull(CourseArchiveImport.preview(entries, "owner", store))
        assertNull(CourseArchiveImport.preview(archive(first.copy(accountId = "other")), "owner", store))
    }

    @Test fun malformedRowsDoNotHideValidOnesOrLeakOtherAccountCounts() = testStore { store ->
        val input = archive(first.copy(startMinuteOfDay = 500), first, next, first.copy(weekBits = "000"), first.copy(weekBits = "1".repeat(63)),
            first.copy(accountId = "other", dayOfWeek = 0)).toMutableMap()
        val path = ArchivePaths.filePath("", ArchiveRowFamilies.CUSTOM_COURSES_REL)
        input[path] = input.getValue(path).replace("\"id\":91", "\"extra\":true,\"id\":91")
            .replace("\"termCode\":\"${next.termCode}\"", "\"other\":0")
        val preview = assertNotNull(CourseArchiveImport.preview(input, "owner", store))
        assertEquals(4, preview.diff.rows.single().skipped)
        preview.applyTo(store) { true }
        assertEquals(listOf(first.copy(id = 1)), store.getAll("owner"))
    }

    @Test fun replacingOnlyMatchingCoursesKeepsIdsAndUnrelatedRows() = testStore { store ->
        val old = first.copy(id = store.insert(first))
        val unrelated = next.copy(courseName = "其他")
        store.insert(unrelated)
        val incoming = first.copy(id = 2, location = "东楼", note = "已换教室")
        val entries = archive(incoming, incoming, next, first.copy(accountId = "other"))
        val merge = assertNotNull(CourseArchiveImport.preview(entries, "owner", store))
        assertEquals(1, merge.diff.rows.single().added)
        assertEquals(0, merge.diff.rows.single().replaced)
        merge.applyTo(store) { true }
        assertTrue(old in store.getAll("owner"))
        val plan = assertNotNull(CourseArchiveImport.preview(entries, "owner", store))
        assertTrue(plan.diff.quiet)
        assertEquals(1, plan.mirrorDiff!!.rows.single().replaced)
        assertTrue(plan.mirrorSummary!!.contains(first.courseName))
        assertFails { plan.replaceMatching(store) { false } }
        plan.replaceMatching(store) { true }
        val result = store.getAll("owner")
        assertEquals(3, result.size)
        assertTrue(incoming.copy(id = old.id) in result)
        assertTrue(unrelated.copy(id = 2) in result)
        assertNull(CourseArchiveImport.preview(entries, "owner", store))
    }

    @Test fun mirrorUpgradesUniqueLegacyTimeAndKeepsItWhenImportingAnOlderBackup() = testStore { store ->
        val id = store.insert(first)
        val precise = first.copy(id = 123, startMinuteOfDay = 620, endMinuteOfDay = 640)
        val backup = archive(precise, precise)
        val preview = assertNotNull(CourseArchiveImport.preview(backup, "owner", store))
        assertTrue(preview.mirrorSummary!!.contains("时间"))
        preview.replaceMatching(store) { true }
        assertEquals(precise.copy(id = id), store.getAll("owner").single())
        assertNull(CourseArchiveImport.preview(backup, "owner", store))
        val older = archive(first.copy(note = "备注"))
        val update = assertNotNull(CourseArchiveImport.preview(older, "owner", store))
        update.replaceMatching(store) { true }
        assertEquals(precise.copy(id = id, note = "备注"), store.getAll("owner").single())
        assertNull(CourseArchiveImport.preview(older, "owner", store))
    }

    @Test fun replacementAbortsWhenPreviewChangedOrIdentityIsAmbiguous() = testStore { store ->
        store.insert(first)
        val entries = archive(first.copy(note = "备份"))
        val preview = assertNotNull(CourseArchiveImport.preview(entries, "owner", store))
        store.update(first.copy(id = 1, note = "新修改"))
        assertFails { preview.replaceMatching(store) { true } }
        assertEquals("新修改", store.getAll("owner").single().note)
        store.insert(first)
        assertNull(CourseArchiveImport.preview(entries, "owner", store))
    }

    @Test fun damagedLocalDataDoesNotTriggerRecoveryWritesDuringPreview() = runBlocking {
        val kv = keyValueStore("test_course_preview_${System.nanoTime()}")
        try {
            kv.putString(KeyValueCustomCourseStore.KEY, "[{}]")
            val store = KeyValueCustomCourseStore(kv, "owner")
            assertFails { CourseArchiveImport.preview(archive(first), "owner", store) }
            assertFalse(kv.contains(KeyValueCustomCourseStore.BROKEN_KEY))
            assertEquals("[{}]", kv.getString(KeyValueCustomCourseStore.KEY))
        } finally { kv.clear() }
    }

    @Test fun changedOwnerOrConcurrentEditInvalidatesPreview() = testStore { store ->
        val entries = archive(first, next)
        val preview = assertNotNull(CourseArchiveImport.preview(entries, "owner", store))
        assertFails { preview.applyTo(store) { false } }
        assertTrue(store.getAll("owner").isEmpty())
        store.insert(next)
        assertFails { preview.applyTo(store) { true } }
        assertEquals(listOf(next.copy(id = 1)), store.getAll("owner"))
        assertFails { CourseArchiveImport.preview(entries - "manifest.json", "owner", store) }
    }

    @Test fun exportRoundTripIsAccountScopedAndHasNoSettingsStores() = testStore { store ->
        suspend fun prepare(current: () -> Boolean) =
            CourseArchiveExport.prepare("owner", "UNDERGRADUATE", "harmony", "test", store, current)
        assertNull(prepare { true })
        store.insert(next)
        store.insert(first.copy(note = "自习 📖"))
        var checks = 0
        assertNull(prepare { ++checks < 3 })
        val bytes = assertNotNull(prepare { true })
        val entries = java.util.zip.ZipInputStream(bytes.inputStream()).use { input ->
            buildMap {
                while (true) {
                    val entry = input.nextEntry ?: break
                    put(entry.name, input.readBytes().decodeToString())
                }
            }
        }
        assertEquals(CourseArchiveImport.paths, entries.keys)
        val inspected = assertIs<ArchiveInspection.Ok>(StoreArchive.inspect(archiveSourceOf(entries)))
        assertTrue(inspected.manifest.stores.isEmpty())
        assertEquals("owner", inspected.manifest.accounts.single().accountId)
        testStore { fresh ->
            val plan = assertNotNull(CourseArchiveImport.preview(entries, "owner", fresh))
            plan.applyTo(fresh) { true }
            assertEquals("自习 📖", fresh.getAll("owner").single { it.termCode == first.termCode }.note)
            assertEquals(2, fresh.getAll("owner").size)
        }
    }
}
