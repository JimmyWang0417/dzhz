package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeyValueScheduleCacheStoreTest {
    private val previous = keyValueStoreRootOverride

    @BeforeTest fun setUp() { keyValueStoreRootOverride = Files.createTempDirectory("schedule-cache-").toFile() }
    @AfterTest fun tearDown() { keyValueStoreRootOverride = previous }

    @Test fun onlyTheSelectedScheduleChangeCanBeConsumed() {
        val store = keyValueStore("pending-test")
        store.putString("pending", "旧版调课")
        val legacy = checkNotNull(ScheduleDiff.pendingChange(store))
        ScheduleDiff.setPending(store, "新调课")
        val selected = checkNotNull(ScheduleDiff.pendingChange(store))
        ScheduleDiff.consumePending(store, legacy)
        assertEquals(selected, ScheduleDiff.pendingChange(store))
        ScheduleDiff.setPending(store, selected.text)
        ScheduleDiff.consumePending(store, selected)
        val next = checkNotNull(ScheduleDiff.pendingChange(store))
        assertTrue(next.revision > selected.revision)
        ScheduleDiff.consumePending(store, next)
        assertNull(ScheduleDiff.pending(store))
    }

    @Test fun clearCachePreservesCoursesAndDismissalsButRemovesConfirmedTerm() = runTest {
        val files = PrivateScheduleStorage("a") { true }
        val store = files.cacheStore()
        val cache = KeyValueScheduleCacheStore(store)
        val course = CustomCourse(
            accountId = "a", courseName = "math", weekBits = "01", dayOfWeek = 1,
            startSection = 1, endSection = 2, termCode = "2026-2027-1",
        )
        files.customCourses.insert(course)
        ScheduleCache.writeCurrentTerm(cache, course.termCode, confirmed = true)
        val dismissed = "dismissed_${course.termCode}"
        cache.writeJson(dismissed, "kept")
        assertEquals(course.termCode, ScheduleCache.readConfirmedCurrentTerm(cache))
        store.clear()
        assertNull(files.readCachedEntry("schedule_confirmed_term"))
        assertEquals("kept", cache.readJsonStale(dismissed))
        assertEquals("math", files.customCourses.getAll("a").single().courseName)
        PrivateScheduleStorage.clearAccount("a")
        assertTrue(PrivateScheduleStorage("a") { true }.customCourses.getAll("a").isEmpty())
    }

    @Test fun removalAlsoDropsLegacyPairAndRetiredSessionCannotEvict() {
        val store = keyValueStore("session")
        val key = "schedule_confirmed_term"
        val files = PrivateScheduleStorage("a") { true }
        val cache = KeyValueScheduleCacheStore(store, files)
        KeyValueScheduleCacheStore(store).writeJson(key, "old")
        cache.writeJson(key, "current")
        var checks = 0
        val retired = PrivateScheduleStorage("a") { ++checks == 1 }
        assertFailsWith<CancellationException> { retired.visitCachedEntries(clear = true) }
        assertEquals("current", cache.readJsonStale(key))
        cache.dropJson(key)
        assertNull(cache.readJsonStale(key))
        assertNull(store.getString(key))
        assertNull(store.getString("$key#written_at"))
    }

    @Test
    fun `过期的读不到，断网兜底仍读得到`() {
        var now = 1_000L
        val cache = KeyValueScheduleCacheStore(keyValueStore("stale_probe"), nowMs = { now })
        cache.writeJson("yellow_page", "[1]")
        now += 10_000
        assertNull(cache.readJson("yellow_page", ttlMs = 5_000))
        assertEquals("[1]", cache.readJsonStale("yellow_page"))
        assertEquals(10_000, cache.ageMsOfJson("yellow_page"))
    }
}
