package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsCourseSummary
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrivateScheduleStorageTest {
    @get:Rule val files = TemporaryFolder()

    private val term = "2026-2027-1"

    private fun schedule(owner: String?, current: () -> Boolean = { true }) = PrivateScheduleStorage(owner, current)

    private fun cache(schedule: PrivateScheduleStorage, now: () -> Long = { 100L }) =
        KeyValueScheduleCacheStore(MemoryValues(), timetable = schedule, nowMs = now)

    private fun course(owner: String, name: String) = CustomCourse(
        accountId = owner, courseName = name, weekBits = "1", dayOfWeek = 1,
        startSection = 1, endSection = 2, termCode = term,
    )

    private suspend fun inStorageRoot(body: suspend (File) -> Unit) {
        val previous = keyValueStoreRootOverride
        val root = files.newFolder()
        keyValueStoreRootOverride = root
        try {
            body(root)
        } finally {
            keyValueStoreRootOverride = previous
        }
    }

    @Test
    fun coursePaletteFollowsTheCacheOwnerAndRejectsRetiredWriters() = runTest {
        inStorageRoot {
            var live = true
            val first = cache(schedule("a-b") { live })
            val second = cache(schedule("a_b"))
            val guest = cache(schedule(null))
            val colors = first.courseColorOwner
            val courses = listOf(CourseItem(courseName = "  合成演示  ", weekBits = "10", dayOfWeek = 1))
            ScheduleCache.writeRawCourses(first, term, courses)
            ScheduleCache.readCourses(first, term, rememberCourseNames = false)
            assertEquals(emptyList(), colors.names())
            ScheduleCache.readCourses(first, term)
            colors.note(listOf("合成演示", "自建日程"))
            assertEquals(listOf("合成演示", "自建日程"), colors.names())
            assertEquals(true, colors.saveColor("合成演示", 42))
            second.courseColorOwner.note(listOf("乙"))
            guest.courseColorOwner.note(listOf("访客"))
            val prefs = com.xjtu.toolbox.account.AccountPreferences
            prefs.clearSavedData("a-b", setOf("prefs:course_colors"))
            assertEquals(listOf("合成演示", "自建日程"), colors.names())
            prefs.clearSavedData("a-b")
            assertEquals(emptyList(), colors.names())
            assertEquals(listOf("乙"), second.courseColorOwner.names())
            live = false
            PrivateScheduleStorage.clearAccount("a-b")
            colors.note(listOf("迟到的课名"))
            assertEquals(false, colors.saveColor("合成演示", 55))
            assertEquals(emptyList(), cache(schedule("a-b")).courseColorOwner.names())
            assertEquals(listOf("乙"), second.courseColorOwner.names())
            assertEquals(listOf("访客"), guest.courseColorOwner.names())
        }
    }

    @Test
    fun reopensDiskSnapshotWithTimetableExamAndCustomCourseOnly() = runTest {
        inStorageRoot { root ->
            val storage = schedule("synthetic-account")
            val before = cache(storage)
            val courses = listOf(CourseItem(courseName = "工程制图", weekBits = "10", dayOfWeek = 1))
            val exams = listOf(ExamItem(courseName = "工程制图", examDate = "2027-01-03"))
            val start = LocalDate(2026, 9, 7)
            ScheduleCache.writeTermList(before, listOf(term))
            ScheduleCache.writeCurrentTerm(before, term)
            ScheduleCache.writeLastTerm(before, term)
            ScheduleCache.writeRawCourses(before, term, courses)
            ScheduleCache.writeExams(before, term, exams)
            ScheduleCache.writeStartDate(before, term, start, 18)
            storage.customCourses.insert(course("synthetic-account", "自建实验"))
            for (key in listOf("jwapp_grades", "campus_cookie", "schedule_${term}_session", "card_balance")) {
                before.writeJson(key, "\"session-only-fixture\"")
                assertEquals("\"session-only-fixture\"", before.readJsonStale(key))
            }

            // A different absolute path forces the JVM backend to load the actual file.
            val reopened = files.newFolder()
            root.copyRecursively(reopened, overwrite = true)
            keyValueStoreRootOverride = reopened
            val afterStorage = schedule("synthetic-account")
            val after = cache(afterStorage) { 150L }
            assertEquals(ScheduleCache.TermSchedule(term, courses, start), ScheduleCache.readCurrentTermSchedule(after, false))
            assertEquals(exams, ScheduleCache.readExams(after, term))
            assertEquals(18, ScheduleCache.totalWeeks(after, term, courses))
            assertEquals(50L, after.ageMsOfJson(ScheduleCache.rawKey(term)))
            assertEquals(listOf("自建实验"), afterStorage.customCourses.getByTerm("synthetic-account", term).map { it.courseName })
            for (key in listOf("jwapp_grades", "campus_cookie", "schedule_${term}_session", "card_balance")) {
                assertNull(after.readJsonStale(key))
            }
        }
    }

    @Test
    fun accountRemovalDoesNotTouchGuestOrSimilarAccountIdAndFencesOldOwner() = runTest {
        inStorageRoot {
            var ownerActive = true
            val old = schedule("a-b") { ownerActive }
            cache(old).writeJson(ScheduleCache.rawKey(term), "[]")
            old.customCourses.insert(course("a-b", "甲"))
            val similar = schedule("a_b")
            similar.customCourses.insert(course("a_b", "乙"))
            val guest = schedule(null)
            guest.customCourses.insert(course("", "访客"))
            assertFailsWith<IllegalArgumentException> {
                old.customCourses.insert(course("a_b", "不属于甲"))
            }

            ownerActive = false
            PrivateScheduleStorage.clearAccount("a-b")
            assertFailsWith<CancellationException> { cache(old).writeJson(ScheduleCache.rawKey(term), "[]") }
            assertFailsWith<CancellationException> { old.customCourses.insert(course("a-b", "晚到写入")) }
            assertNull(cache(schedule("a-b")).readJsonStale(ScheduleCache.rawKey(term)))
            assertEquals(emptyList(), schedule("a-b").customCourses.getAll("a-b"))
            assertEquals(listOf("乙"), similar.customCourses.getAll("a_b").map { it.courseName })
            assertEquals(listOf("访客"), guest.customCourses.getAll("").map { it.courseName })
        }
    }

    @Test
    fun refreshRacingExpiryKeepsNewSnapshot() = runTest {
        inStorageRoot {
            val key = ScheduleCache.rawKey(term)
            val schedule = schedule("synthetic")
            cache(schedule).writeJson(key, "[0]")
            val refreshed = cache(schedule) { 200L }
            val racingReader = cache(schedule) {
                refreshed.writeJson(key, "[1]")
                200L
            }
            assertNull(racingReader.readJson(key, 20L))
            assertEquals("[1]", refreshed.readJson(key, 20L))
            assertEquals(0L, refreshed.ageMsOfJson(key))
            assertNull(cache(schedule) { 250L }.readJson(key, 20L))
            // TTL 只影响正常读取，离线兜底仍应拿到最后刷新的一份。
            assertEquals("[1]", refreshed.readJsonStale(key))
            refreshed.dropJson(key)
            assertNull(refreshed.readJsonStale(key))
        }
    }

    @Test
    fun vaultLockedDoesNotOpenGuestFileOrAcceptAWrite() = runTest {
        inStorageRoot { root ->
            val locked = schedule(null) { false }
            assertNull(cache(locked).readJsonStale(ScheduleCache.rawKey(term)))
            assertEquals(emptyList(), locked.customCourses.getByTerm("", term))
            assertFailsWith<CancellationException> { locked.customCourses.insert(course("", "禁止写入")) }
            assertEquals(emptyList(), root.listFiles().orEmpty().toList())
        }
    }

    @Test
    fun lmsSnapshotsShareTheDurableAccountLeaseAndCleanup() = runTest {
        inStorageRoot { root ->
            val owner = "synthetic-lms"
            var current = true
            val ownerCache = cache(schedule(owner) { current })
            val lms = StoreLmsCache(ownerCache)
            val courses = listOf(LmsCourseSummary(id = 1, name = "课程甲"))
            val activities = listOf(LmsActivity(id = 2, courseId = 1, title = "实验"))
            lms.writeCourses(courses)
            lms.writeActivities(1, activities)
            StoreLmsCache(cache(schedule("similar-lms"))).writeCourses(listOf(LmsCourseSummary(3, "课程乙")))
            ownerCache.writeJson("lms_play_token", "\"fixture-only\"")
            ownerCache.writeJson("lms_outline_not_an_id", "\"fixture-only\"")

            val reopened = files.newFolder()
            root.copyRecursively(reopened, overwrite = true)
            keyValueStoreRootOverride = reopened
            val restoredCache = cache(schedule(owner) { current })
            val restored = StoreLmsCache(restoredCache)
            assertEquals(courses, restored.readCourses())
            assertEquals(activities, restored.readActivities(1))
            assertNull(restoredCache.readJsonStale("lms_play_token"))
            assertNull(restoredCache.readJsonStale("lms_outline_not_an_id"))

            current = false
            PrivateScheduleStorage.clearAccount(owner)
            assertNull(restored.readCourses())
            assertFailsWith<CancellationException> { restoredCache.writeJson("lms_courses", "[]") }
            assertNull(StoreLmsCache(cache(schedule(owner))).readActivities(1))
            assertEquals("课程乙", StoreLmsCache(cache(schedule("similar-lms"))).readCourses()?.single()?.name)
        }
    }

    @Test fun directoryIndexReopensOnlyInItsOwnPartitionAndIsEvictable() = runTest {
        inStorageRoot {
            val key = OFFICIAL_DIRECTORY_INDEX
            cache(schedule("a-b")).writeJson(key, "index")
            assertNull(cache(schedule("a_b")).readJsonStale(key))
            assertEquals("index", cache(schedule("a-b")).readJsonStale(key))
            cache(schedule("a-b")).visitCache(clear = true)
            assertNull(cache(schedule("a-b")).readJsonStale(key))
        }
    }

    @Test fun clearOnlyRebuildableDataInCurrentPartition() = runTest {
        inStorageRoot {
            val owner = schedule("a-b")
            val temporary = MemoryValues()
            val current = KeyValueScheduleCacheStore(temporary, owner) { 9L }
            val other = cache(schedule("a_b"))
            val key = ScheduleCache.rawKey(term)
            val dismissed = ScheduleCache.dismissedNudgeKey(term)
            owner.customCourses.insert(course("a-b", "本机课程"))
            current.writeJson(key, "甲")
            current.writeJson(dismissed, "true")
            current.writeJson("lms_courses", "[]")
            current.writeJson("score_all_terms", "123")
            temporary.putString("unrelated", "keep")
            other.writeJson(key, "other")
            val revision = current.revision.value
            assertEquals(14L, current.visitCache(clear = false))
            assertEquals(revision, current.revision.value)
            assertEquals(14L, current.visitCache(clear = true))
            assertEquals(revision + 1, current.revision.value)
            assertEquals(0L, current.visitCache(clear = false))
            assertNull(temporary.getString("score_all_terms"))
            assertNull(current.ageMsOfJson("score_all_terms"))
            assertEquals("keep", temporary.getString("unrelated"))
            assertNull(cache(owner).readJsonStale(key))
            assertNull(cache(owner).readJsonStale("lms_courses"))
            assertEquals("true", cache(owner).readJsonStale(dismissed))
            assertEquals("other", other.readJsonStale(key))
            assertEquals("本机课程", owner.customCourses.getByTerm("a-b", term).single().courseName)
        }
    }

    @Test fun savedPagesKeysPersistEvictAndClearWithAccount() = runTest {
        inStorageRoot { root ->
            val owner = "acct-pages"
            val other = "acct-other"
            var active = true
            val pageKey = "page_attendance"
            assertEquals(true, PrivateScheduleStorage.storesCacheKey(pageKey))
            assertEquals(true, PrivateScheduleStorage.storesCacheKey("home_lms_unavailable"))
            assertEquals(false, PrivateScheduleStorage.storesCacheKey("page_"))
            val ownerCache = cache(schedule(owner) { active })
            val otherCache = cache(schedule(other))
            ownerCache.writeJson(pageKey, """{"term":"2026秋"}""")
            otherCache.writeJson(pageKey, """{"term":"other"}""")

            val reopened = files.newFolder()
            root.copyRecursively(reopened, overwrite = true)
            keyValueStoreRootOverride = reopened
            val restored = cache(schedule(owner) { active })
            assertEquals("""{"term":"2026秋"}""", restored.readJsonStale(pageKey))
            assertTrue(restored.visitCache(clear = false) > 0L)
            assertTrue(restored.visitCache(clear = true) > 0L)
            assertNull(restored.readJsonStale(pageKey))
            assertEquals("""{"term":"other"}""", cache(schedule(other)).readJsonStale(pageKey))

            restored.writeJson(pageKey, """{"term":"again"}""")
            active = false
            PrivateScheduleStorage.clearAccount(owner)
            assertNull(cache(schedule(owner)).readJsonStale(pageKey))
            assertEquals("""{"term":"other"}""", cache(schedule(other)).readJsonStale(pageKey))
        }
    }

    @Test fun retiredSettingsCannotClearTheNextSession() = runTest {
        inStorageRoot {
            var current = true
            val stale = cache(schedule("fixture") { current })
            stale.writeJson(ScheduleCache.rawKey(term), "original")
            current = false
            assertFailsWith<CancellationException> { stale.visitCache(clear = true) }
            assertEquals("original", cache(schedule("fixture")).readJsonStale(ScheduleCache.rawKey(term)))
        }
    }

    private class MemoryValues : KeyValueStore {
        override fun keys() = values.keys.toSet()
        private val values = mutableMapOf<String, String>()
        override fun getString(key: String) = values[key]
        override fun putString(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
        override fun getBoolean(key: String, default: Boolean) = values[key]?.toBooleanStrictOrNull() ?: default
        override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
        override fun getInt(key: String, default: Int) = values[key]?.toIntOrNull() ?: default
        override fun putInt(key: String, value: Int) = putString(key, value.toString())
        override fun getStringSet(key: String): Set<String>? = error("No set values in a schedule cache")
        override fun putStringSet(key: String, value: Set<String>) = error("No set values in a schedule cache")
        override fun remove(key: String) = putString(key, null)
        override fun contains(key: String) = key in values
        override fun clear() = values.clear()
    }
}
