package com.xjtu.toolbox.schedule

import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleTermSwitchTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun lateHolidaysUpdateCurrentTermCacheWhileViewingAnotherTerm() {
        val currentStart = LocalDate(2025, 9, 1)
        val oldStart = LocalDate(2025, 2, 17)
        val holidayResponse = CompletableDeferred<Map<LocalDate, String>>()
        val current = CourseItem(courseName = "本学期课程", dayOfWeek = 1, weekBits = "11")
        val old = current.copy(courseName = "历史课程")
        val source = object : TermSwitchSource() {
            override suspend fun termStart(term: String) =
                TermStartData(term, (if (term == "new") currentStart else oldStart).toString())
            override suspend fun schedule(term: String?) = SourceSchedule(listOf(if (term == "new") current else old))
        }

        withSchedule(source, holidayRefresh = { force -> if (force) emptyMap() else holidayResponse.await() }) { vm, cache ->
            vm.bind()
            runCurrent()
            assertEquals(listOf(current), ScheduleCache.readOptimizedCourses(cache, "new"))

            vm.switchTerm("old")
            runCurrent()
            assertEquals(listOf(old), vm.courses)
            holidayResponse.complete(mapOf(currentStart to "假期", oldStart to "假期"))
            runCurrent()

            assertEquals("old", vm.selectedTermCode)
            assertEquals(listOf(current.copy(weekBits = "01")), ScheduleCache.readOptimizedCourses(cache, "new"))
            val filteredOld = listOf(old.copy(weekBits = "01"))
            assertEquals(filteredOld, ScheduleCache.readOptimizedCourses(cache, "old"))
            assertEquals(filteredOld, vm.courses)
        }
    }

    @Test
    fun lateHolidaysUseTheCoursesFetchedWhenReturningToTheCurrentTerm() {
        val start = LocalDate(2099, 9, 7)
        val holidayResponse = CompletableDeferred<Map<LocalDate, String>>()
        val original = CourseItem(courseName = "数学", dayOfWeek = 1, weekBits = "11", location = "教一")
        val moved = original.copy(location = "教二")
        var currentCourse = original
        val source = object : TermSwitchSource() {
            override suspend fun termStart(term: String) = TermStartData(term, start.toString())
            override suspend fun schedule(term: String?) =
                SourceSchedule(if (term == "new") listOf(currentCourse) else emptyList())
        }

        withSchedule(source, holidayRefresh = { force -> if (force) emptyMap() else holidayResponse.await() }) { vm, cache ->
            vm.bind()
            runCurrent()
            assertEquals(listOf(original), ScheduleCache.readRawCourses(cache, "new"))

            vm.switchTerm("old")
            runCurrent()
            currentCourse = moved
            vm.switchTerm("new")
            runCurrent()
            assertEquals(listOf(moved), vm.courses)
            assertEquals(listOf(moved), ScheduleCache.readRawCourses(cache, "new"))

            holidayResponse.complete(mapOf(start to "假期"))
            runCurrent()

            val filtered = listOf(moved.copy(weekBits = "01"))
            assertEquals(filtered, vm.courses)
            assertEquals(filtered, ScheduleCache.readOptimizedCourses(cache, "new"))
        }
    }

    @Test
    fun firstSyncAlsoRefiltersWhenTheHolidayResponseArrivesLast() {
        val start = LocalDate(2025, 9, 1)
        val holidayResponse = CompletableDeferred<Map<LocalDate, String>>()
        val course = CourseItem(courseName = "数学", dayOfWeek = 1, weekBits = "11")
        val source = object : TermSwitchSource() {
            override suspend fun termStart(term: String) = TermStartData(term, start.toString())
            override suspend fun schedule(term: String?) = SourceSchedule(listOf(course))
        }

        withSchedule(source, holidayRefresh = { holidayResponse.await() }) { vm, cache ->
            vm.bind()
            runCurrent()
            assertEquals(start, vm.startOfTerm)
            assertEquals(listOf(course), ScheduleCache.readOptimizedCourses(cache, "new"))

            holidayResponse.complete(mapOf(start to "假期"))
            runCurrent()
            val filtered = listOf(course.copy(weekBits = "01"))
            assertEquals(filtered, ScheduleCache.readOptimizedCourses(cache, "new"))
            assertEquals(filtered, vm.courses)
        }
    }

    @Test
    fun lateHolidayWriteFailureKeepsTheLastPersistedCoursesOnScreen() {
        val start = LocalDate(2025, 9, 1)
        val holidayResponse = CompletableDeferred<Map<LocalDate, String>>()
        val course = CourseItem(courseName = "数学", dayOfWeek = 1, weekBits = "11")
        val source = object : TermSwitchSource() {
            override suspend fun termStart(term: String) = TermStartData(term, start.toString())
            override suspend fun schedule(term: String?) = SourceSchedule(listOf(course))
        }
        var dropOptimizedWrites = false
        withSchedule(
            source,
            holidayRefresh = { holidayResponse.await() },
            dropWrite = { key -> dropOptimizedWrites && key == ScheduleCache.optimizedScheduleKey("new") },
        ) { vm, cache ->
            vm.bind()
            runCurrent()
            assertEquals(listOf(course), ScheduleCache.readOptimizedCourses(cache, "new"))

            dropOptimizedWrites = true
            holidayResponse.complete(mapOf(start to "假期"))
            runCurrent()

            assertEquals(listOf(course), ScheduleCache.readOptimizedCourses(cache, "new"))
            assertEquals(listOf(course), vm.courses)
        }
    }

    @Test
    fun firstSyncPersistsHolidayFilteringWhenTheTermStartArrivesLate() {
        val start = LocalDate(2025, 9, 1)
        val startResponse = CompletableDeferred<TermStartData>()
        val course = CourseItem(courseName = "数学", dayOfWeek = 1, weekBits = "11")
        val source = object : TermSwitchSource() {
            override suspend fun termStart(term: String) = startResponse.await()
            override suspend fun schedule(term: String?) = SourceSchedule(listOf(course))
        }

        withSchedule(source, holidays = mapOf(start to "假期")) { vm, cache ->
            val events = mutableListOf<ScheduleEvent>()
            backgroundScope.launch { vm.events.collect { events += it } }
            vm.bind()
            runCurrent()
            assertNull(vm.startOfTerm)
            assertEquals(listOf(course), vm.courses)

            startResponse.complete(TermStartData("new", start.toString()))
            runCurrent()
            val filtered = listOf(course.copy(weekBits = "01"))
            assertEquals(listOf(course), ScheduleCache.readRawCourses(cache, "new"))
            assertEquals(filtered, ScheduleCache.readOptimizedCourses(cache, "new"))
            assertEquals(filtered, vm.courses)

            events.clear()
            vm.loadInitialData()
            runCurrent()
            assertEquals(filtered, vm.courses)
            assertTrue(ScheduleEvent.Loaded in events)
            assertFalse(events.filterIsInstance<ScheduleEvent.Message>().any { it.text == "日程有更新" })
        }
    }

    @Test
    fun lateTermStartFiltersTheLatestManualRefresh() {
        val start = LocalDate(2025, 9, 1)
        val startResponse = CompletableDeferred<TermStartData>()
        val course = CourseItem(courseName = "数学", dayOfWeek = 1, weekBits = "11")
        val refreshed = course.copy(location = "新教室")
        var onlineCourse = course
        val source = object : TermSwitchSource() {
            override suspend fun termStart(term: String) = startResponse.await()
            override suspend fun schedule(term: String?) = SourceSchedule(listOf(onlineCourse))
        }

        withSchedule(source, holidays = mapOf(start to "假期")) { vm, cache ->
            vm.bind()
            runCurrent()
            onlineCourse = refreshed
            vm.refreshSchedule()
            runCurrent()
            assertEquals(listOf(refreshed), vm.courses)

            startResponse.complete(TermStartData("new", start.toString()))
            runCurrent()
            val filtered = listOf(refreshed.copy(weekBits = "01"))
            assertEquals(listOf(refreshed), ScheduleCache.readRawCourses(cache, "new"))
            assertEquals(filtered, ScheduleCache.readOptimizedCourses(cache, "new"))
            assertEquals(filtered, vm.courses)
        }
    }

    @Test
    fun reloadingAnEmptyTermKeepsTheEmptyPageInsteadOfTheSkeleton() {
        val response = CompletableDeferred<SourceSchedule>()
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?) = response.await()
        }
        withSchedule(source) { vm, cache ->
            ScheduleCache.writeLastTerm(cache, "new")
            ScheduleCache.writeOptimizedCourses(cache, "new", emptyList())
            vm.bind()
            assertTrue(vm.isLoading)
            runCurrent()
            assertFalse(vm.isLoading)

            // 冷启动时教务登录晚一步完成，会再加载一遍
            vm.loadInitialData()
            assertFalse(vm.isLoading)
            runCurrent()
            assertFalse(vm.isLoading)

            response.complete(SourceSchedule(emptyList()))
            runCurrent()
            assertFalse(vm.isLoading)
            assertNull(vm.errorMessage)
        }
    }

    @Test
    fun offlineSwitchReadsOnlyTheSelectedTermsCoursesAndStartDate() = withSchedule { vm, cache ->
        val course = CourseItem(courseName = "数学", weekBits = "1")
        val start = LocalDate(2025, 9, 1)
        ScheduleCache.writeRawCourses(cache, "full", listOf(course))
        ScheduleCache.writeStartDate(cache, "full", start, 16)
        ScheduleCache.writeOptimizedCourses(cache, "coursesOnly", listOf(course.copy(courseName = "物理")))
        ScheduleCache.writeStartDate(cache, "startOnly", start)
        ScheduleCache.writeOptimizedCourses(cache, "empty", emptyList())

        vm.switchTerm("full")
        runCurrent()
        assertEquals(listOf(course), vm.courses)
        assertEquals(start, vm.startOfTerm)

        vm.switchTerm("missing")
        // 导出菜单在异步读取新学期缓存之前也不能取到上学期的数据。
        assertTrue(vm.courses.isEmpty())
        assertNull(vm.startOfTerm)
        runCurrent()
        assertTrue(vm.errorMessage.orEmpty().contains("暂无缓存"))
        assertFalse(vm.showingStaleData)

        vm.switchTerm("coursesOnly")
        runCurrent()
        assertEquals(listOf("物理"), vm.courses.map { it.courseName })
        assertNull(vm.startOfTerm)
        assertTrue(vm.showingStaleData)

        vm.switchTerm("startOnly")
        runCurrent()
        assertTrue(vm.courses.isEmpty())
        assertEquals(start, vm.startOfTerm)
        assertTrue(vm.errorMessage.orEmpty().contains("暂无缓存"))

        vm.switchTerm("full")
        vm.switchTerm("empty")
        runCurrent()
        assertEquals("empty", vm.selectedTermCode)
        assertTrue(vm.courses.isEmpty())
        assertNull(vm.startOfTerm)
        assertNull(vm.errorMessage)
        assertTrue(vm.showingStaleData)
    }

    @Test
    fun failedRequestAfterAutomaticTermChangeDoesNotFallBackToThePreviousTerm() {
        val oldCourse = CourseItem(courseName = "数学", weekBits = "1")
        var lateRefresh: CompletableDeferred<SourceSchedule>? = null
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?): SourceSchedule {
                if (term == "old") return lateRefresh?.await() ?: SourceSchedule(listOf(oldCourse))
                throw java.io.IOException("offline")
            }
        }
        withSchedule(source) { vm, cache ->
            ScheduleCache.writeLastTerm(cache, "old")
            ScheduleCache.writeOptimizedCourses(cache, "old", listOf(oldCourse))
            ScheduleCache.writeStartDate(cache, "old", LocalDate(2025, 9, 1))
            vm.bind()
            runCurrent()
            assertEquals("new", vm.selectedTermCode)
            assertTrue(vm.errorMessage.orEmpty().contains("暂无缓存"))
            assertFalse(vm.showingStaleData)
            assertTrue(vm.courses.isEmpty())
            assertNull(vm.startOfTerm)

            ScheduleCache.writeOptimizedCourses(cache, "empty", emptyList())
            vm.switchTerm("empty")
            runCurrent()
            assertNull(vm.errorMessage)
            assertTrue(vm.showingStaleData)

            vm.switchTerm("old")
            runCurrent()
            lateRefresh = CompletableDeferred()
            vm.refreshSchedule()
            runCurrent()
            vm.switchTerm("missing")
            runCurrent()
            lateRefresh.complete(SourceSchedule(listOf(oldCourse)))
            runCurrent()
            assertTrue(vm.errorMessage.orEmpty().contains("暂无缓存"))
            assertFalse(vm.showingStaleData)
            assertTrue(vm.courses.isEmpty())
        }
    }

    @Test
    fun termSwitchLoadsTheStartDateWhenCoursesOrExamsFallBackToCache() {
        val start = LocalDate(2025, 9, 1)
        val freshCourse = CourseItem(courseName = "数学", dayOfWeek = 1, weekBits = "1")
        val cachedExam = ExamItem(courseName = "物理考试")
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?) =
                if (term == "cachedOnly") throw java.io.IOException("课程接口不可用") else SourceSchedule(listOf(freshCourse))
            override suspend fun examSchedule(term: String?): List<ExamItem> =
                if (term == "old") throw java.io.IOException("考试接口不可用") else emptyList()
            override suspend fun termStart(term: String) = TermStartData(term, start.toString())
        }
        withSchedule(source) { vm, cache ->
            vm.bind()
            runCurrent()
            ScheduleCache.writeRawCourses(cache, "old", listOf(freshCourse.copy(courseName = "旧课")))
            ScheduleCache.writeExams(cache, "old", listOf(cachedExam))
            vm.switchTerm("old")
            runCurrent()

            assertEquals(start, vm.startOfTerm)
            assertEquals(start, ScheduleCache.readStartDate(cache, "old"))
            assertEquals(listOf(freshCourse), vm.courses)
            assertEquals(listOf(cachedExam), vm.exams)
            assertEquals(listOf(cachedExam), ScheduleCache.readExams(cache, "old"))
            val ics = ScheduleExport.generateIcs(vm.courses, checkNotNull(vm.startOfTerm), vm.selectedTermCode)
            assertTrue(ics.contains("DTSTART;TZID=Asia/Shanghai:20250901T"))

            ScheduleCache.writeExams(cache, "empty", listOf(cachedExam))
            vm.switchTerm("empty")
            runCurrent()
            assertTrue(vm.exams.isEmpty())
            assertEquals(emptyList(), ScheduleCache.readExams(cache, "empty"))

            val cachedCourse = freshCourse.copy(courseName = "缓存课")
            ScheduleCache.writeRawCourses(cache, "cachedOnly", listOf(cachedCourse))
            vm.switchTerm("cachedOnly")
            runCurrent()
            assertEquals(start, vm.startOfTerm)
            assertEquals(start, ScheduleCache.readStartDate(cache, "cachedOnly"))
            assertEquals(listOf(cachedCourse), vm.courses)
            assertTrue(vm.showingStaleData)
        }
    }

    @Test
    fun termSwitchFiltersCachedCoursesWhenOnlyTheStartDateLoads() {
        val start = LocalDate(2025, 9, 1)
        val oldCourse = CourseItem(courseName = "历史课程", dayOfWeek = 1, weekBits = "11")
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?): SourceSchedule {
                if (term != "new") throw java.io.IOException("课程接口不可用")
                return SourceSchedule(emptyList())
            }
            override suspend fun termStart(term: String) = TermStartData(term, start.toString())
        }
        withSchedule(
            source,
            holidays = mapOf(start to "假期"),
            dropWrite = { it == ScheduleCache.optimizedScheduleKey("failedWrite") },
        ) { vm, cache ->
            vm.bind()
            runCurrent()
            ScheduleCache.writeRawCourses(cache, "old", listOf(oldCourse))
            ScheduleCache.writeOptimizedCourses(cache, "old", listOf(oldCourse))

            vm.switchTerm("old")
            runCurrent()

            val filtered = listOf(oldCourse.copy(weekBits = "01"))
            assertEquals(start, vm.startOfTerm)
            assertEquals(filtered, vm.courses)
            assertEquals(filtered, ScheduleCache.readOptimizedCourses(cache, "old"))
            assertEquals(listOf(oldCourse), ScheduleCache.readRawCourses(cache, "old"))
            assertTrue(vm.showingStaleData)

            ScheduleCache.writeRawCourses(cache, "failedWrite", listOf(oldCourse))
            vm.switchTerm("failedWrite")
            runCurrent()

            assertEquals(listOf(oldCourse), vm.courses)
            assertNull(ScheduleCache.readOptimizedCourses(cache, "failedWrite"))
            assertTrue(vm.showingStaleData)
        }
    }

    @Test
    fun lateExamRefreshUpdatesOnlyTheOriginalTermsCache() {
        val oldExam = ExamItem(courseName = "数学", location = "教一")
        val movedExam = oldExam.copy(location = "教二")
        val newExam = ExamItem(courseName = "物理")
        var oldRefresh: CompletableDeferred<List<ExamItem>>? = null
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?) = SourceSchedule(listOf(CourseItem(courseName = "数学")))
            override suspend fun examSchedule(term: String?) =
                if (term == "old") oldRefresh?.await() ?: listOf(oldExam) else listOf(newExam)
        }

        withSchedule(source) { vm, cache ->
            vm.bind()
            runCurrent()
            vm.switchTerm("old")
            runCurrent()
            assertEquals(listOf(oldExam), vm.exams)

            oldRefresh = CompletableDeferred()
            vm.refreshExams()
            runCurrent()
            vm.switchTerm("new")
            runCurrent()
            assertEquals(listOf(newExam), vm.exams)

            oldRefresh.complete(listOf(movedExam))
            runCurrent()
            assertEquals(listOf(newExam), vm.exams)
            assertEquals(listOf(newExam), ScheduleCache.readExams(cache, "new"))
            assertEquals(listOf(movedExam), ScheduleCache.readExams(cache, "old"))
        }
    }

    @Test
    fun automaticTermChangeKeepsLateCourseAndExamRefreshesOffTheNewPage() {
        val oldTermLookup = CompletableDeferred<String>()
        val oldCourses = CompletableDeferred<SourceSchedule>()
        val oldExams = CompletableDeferred<List<ExamItem>>()
        var refreshing = false
        val source = object : TermSwitchSource() {
            override suspend fun currentTerm() = if (refreshing) "new" else oldTermLookup.await()
            override suspend fun schedule(term: String?): SourceSchedule =
                if (refreshing && term == "old") oldCourses.await()
                else SourceSchedule(listOf(CourseItem(courseName = term.orEmpty())))

            override suspend fun examSchedule(term: String?): List<ExamItem> =
                if (refreshing && term == "old") oldExams.await()
                else listOf(ExamItem(courseName = term.orEmpty()))
        }

        withSchedule(source) { vm, cache ->
            ScheduleCache.writeLastTerm(cache, "old")
            vm.bind()
            runCurrent()
            assertEquals("old", vm.selectedTermCode)
            refreshing = true
            vm.refreshSchedule()
            vm.refreshExams()
            runCurrent()

            oldTermLookup.complete("new")
            runCurrent()
            assertEquals("new", vm.selectedTermCode)
            val newCourse = CourseItem(courseName = "new")
            val newExam = ExamItem(courseName = "new")
            assertEquals(listOf(newCourse), vm.courses)
            assertEquals(listOf(newExam), vm.exams)

            oldCourses.complete(SourceSchedule(listOf(CourseItem(courseName = "old refresh"))))
            oldExams.complete(listOf(ExamItem(courseName = "old refresh")))
            runCurrent()
            assertEquals(listOf(newCourse) to listOf(newExam), vm.courses to vm.exams)
        }
    }

    @Test
    fun refreshFiltersHolidaysUsingTheTermStartReceivedWhileItWasRunning() {
        val start = LocalDate(2025, 9, 1)
        val startResponse = CompletableDeferred<TermStartData>()
        val refreshResponse = CompletableDeferred<SourceSchedule>()
        val course = CourseItem(courseName = "数学", dayOfWeek = 1, weekBits = "11")
        var refreshing = false
        val source = object : TermSwitchSource() {
            override suspend fun currentTerm() = "old"
            override suspend fun termStart(term: String) = startResponse.await()
            override suspend fun schedule(term: String?) =
                if (refreshing) refreshResponse.await() else SourceSchedule(listOf(course))
        }

        withSchedule(source, holidays = mapOf(start to "假期")) { vm, cache ->
            ScheduleCache.writeLastTerm(cache, "old")
            vm.bind()
            runCurrent()
            assertEquals(listOf(course), vm.courses)
            assertNull(vm.startOfTerm)
            refreshing = true
            vm.refreshSchedule()
            runCurrent()
            startResponse.complete(TermStartData("old", start.toString()))
            runCurrent()
            assertEquals(start, vm.startOfTerm)

            refreshResponse.complete(SourceSchedule(listOf(course)))
            runCurrent()
            assertEquals(listOf(course), ScheduleCache.readRawCourses(cache, "old"))
            assertEquals(listOf(course.copy(weekBits = "01")), ScheduleCache.readOptimizedCourses(cache, "old"))
            assertEquals(listOf(course.copy(weekBits = "01")), vm.courses)
        }
    }

    @Test
    fun lateExamRefreshIsDiscardedAfterSwitchingAwayAndBack() {
        val response = CompletableDeferred<List<ExamItem>>()
        val original = ExamItem(courseName = "当前考试")
        var refresh = false
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?) = SourceSchedule(listOf(CourseItem(courseName = "测试课程")))
            override suspend fun examSchedule(term: String?) = if (refresh) response.await() else listOf(original)
        }
        withSchedule(source) { vm, cache ->
            val epoch = AccountContext.switchEpoch
            try {
                vm.bind()
                runCurrent()
                refresh = true
                vm.refreshExams()
                runCurrent()
                AccountContext.switchEpoch += 2
                response.complete(listOf(ExamItem(courseName = "过期结果")))
                runCurrent()

                assertEquals(listOf(original), ScheduleCache.readExams(cache, "new"))
                assertEquals(listOf(original), vm.exams)
            } finally {
                AccountContext.switchEpoch = epoch
            }
        }
    }

    @Test
    fun loadUnscheduledTriggersCreditsLookupAndChainsWithoutDuplicatingInFlightWork() {
        val scheduledCreditGate = CompletableDeferred<CreditLookup>()
        val unscheduledCreditGate = CompletableDeferred<CreditLookup>()
        val creditCalls = mutableListOf<List<String>>()
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?) = SourceSchedule(
                listOf(CourseItem(courseName = "已排课", courseCode = "SCH1", dayOfWeek = 1, weekBits = "1")),
            )

            override suspend fun unscheduled(term: String) = listOf(
                UnscheduledCourse(id = "U1", name = "综合训练", credit = "0", courseCode = "TRN05"),
            )

            override suspend fun courseCredits(term: String, codes: Collection<String>): CreditLookup {
                val requested = codes.toList()
                creditCalls += requested
                return if ("SCH1" in requested && "TRN05" !in requested) {
                    scheduledCreditGate.await()
                } else {
                    unscheduledCreditGate.await()
                }
            }
        }

        withSchedule(source) { vm, cache ->
            vm.bind()
            runCurrent()
            vm.loadCredits()
            runCurrent()
            assertEquals(listOf(listOf("SCH1")), creditCalls)

            // 同一个学期内，拉到未排课后不应取消正在飞的 SCH1 请求，应串联补查 TRN05
            vm.loadUnscheduled()
            runCurrent()
            assertEquals(listOf(listOf("SCH1")), creditCalls)

            // 重复调用 loadCredits 不应再次触发重复请求
            vm.loadCredits()
            runCurrent()
            assertEquals(listOf(listOf("SCH1")), creditCalls)

            scheduledCreditGate.complete(CreditLookup(credits = mapOf("SCH1" to 2.0)))
            runCurrent()
            assertEquals(listOf(listOf("SCH1"), listOf("TRN05")), creditCalls)

            unscheduledCreditGate.complete(CreditLookup(credits = mapOf("TRN05" to 0.5)))
            runCurrent()

            assertEquals(mapOf("SCH1" to 2.0, "TRN05" to 0.5), vm.credits)
            assertEquals(mapOf("SCH1" to 2.0, "TRN05" to 0.5), ScheduleCache.readCredits(cache, "new"))
        }
    }

    @Test
    fun ignoredUnscheduledCourseCanBeRestored() {
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?) = SourceSchedule(emptyList())

            override suspend fun unscheduled(term: String) = listOf(UnscheduledCourse(id = "U1", name = "科研训练"))
        }
        withSchedule(source) { vm, _ ->
            vm.bind()
            runCurrent()
            vm.loadUnscheduled()
            runCurrent()

            vm.ignoreUnscheduled("U1")
            // 重新打开页面后仍记得忽略过
            vm.loadUnscheduled()
            runCurrent()
            assertEquals(emptyList(), vm.pendingUnscheduled)
            assertEquals(listOf("U1"), vm.ignoredUnscheduled.map { it.id })

            vm.restoreUnscheduled("U1")
            assertEquals(listOf("U1"), vm.pendingUnscheduled.map { it.id })
            assertEquals(emptyList(), vm.ignoredUnscheduled)
        }
    }

    @Test
    fun loadUnscheduledTriggersCreditsLookupWhenScheduledCoursesAreEmpty() {
        val creditCalls = mutableListOf<List<String>>()
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?) = SourceSchedule(emptyList())

            override suspend fun unscheduled(term: String) = listOf(
                UnscheduledCourse(id = "U2", name = "单独训练", credit = "0", courseCode = "TRN06"),
            )

            override suspend fun courseCredits(term: String, codes: Collection<String>): CreditLookup {
                creditCalls += codes.toList()
                return CreditLookup(credits = mapOf("TRN06" to 0.5))
            }
        }

        withSchedule(source) { vm, cache ->
            vm.bind()
            runCurrent()
            vm.loadUnscheduled()
            runCurrent()

            assertEquals(listOf(listOf("TRN06")), creditCalls)
            assertEquals(0.5, vm.credits["TRN06"])
            assertEquals(0.5, ScheduleCache.readCredits(cache, "new")["TRN06"])
        }
    }

    @Test
    fun loadCreditsReplacesStaleInFlightLookupAfterSessionEpochChange() {
        val firstGate = CompletableDeferred<CreditLookup>()
        val secondGate = CompletableDeferred<CreditLookup>()
        val creditCalls = mutableListOf<List<String>>()
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?) = SourceSchedule(
                listOf(CourseItem(courseName = "训练课", courseCode = "TRN07", dayOfWeek = 1, weekBits = "1")),
            )

            override suspend fun courseCredits(term: String, codes: Collection<String>): CreditLookup {
                creditCalls += codes.toList()
                return if (creditCalls.size == 1) firstGate.await() else secondGate.await()
            }
        }

        val epoch = AccountContext.switchEpoch
        withSchedule(source) { vm, cache ->
            try {
                vm.bind()
                runCurrent()
                vm.loadCredits()
                runCurrent()
                assertEquals(1, creditCalls.size)

                // 模拟同一账号/学期下 session epoch 发生变化
                AccountContext.switchEpoch += 2
                vm.loadCredits()
                runCurrent()
                assertEquals(2, creditCalls.size)

                firstGate.complete(CreditLookup(credits = mapOf("TRN07" to 9.0)))
                secondGate.complete(CreditLookup(credits = mapOf("TRN07" to 0.5)))
                runCurrent()

                assertEquals(0.5, vm.credits["TRN07"])
                assertEquals(0.5, ScheduleCache.readCredits(cache, "new")["TRN07"])
            } finally {
                AccountContext.switchEpoch = epoch
            }
        }
    }

    @Test
    fun expiredSessionExplainsATermWithoutCacheAndKeepsACachedOne() {
        var expired = false
        val source = object : TermSwitchSource() {
            override suspend fun schedule(term: String?) =
                if (expired) throw Expired() else SourceSchedule(listOf(CourseItem(courseName = "数学")))
        }

        withSchedule(source) { vm, _ ->
            vm.bind()
            runCurrent()
            expired = true

            vm.switchTerm("old")
            runCurrent()
            assertTrue(vm.courses.isEmpty())
            assertNotNull(vm.errorMessage)

            vm.switchTerm("new")
            runCurrent()
            assertEquals(listOf("数学"), vm.courses.map { it.courseName })
            assertNull(vm.errorMessage)
        }
    }

    private class Expired : RuntimeException("登录态已失效"), SessionExpiredFailure

    private abstract class TermSwitchSource : JwxtScheduleSource {
        override fun termNames() = emptyMap<String, String>()
        override fun termWeeksOf(term: String): Int? = null
        override suspend fun currentTerm() = "new"
        override suspend fun termList() = listOf("new", "old")
        override suspend fun examSchedule(term: String?) = emptyList<ExamItem>()
        override suspend fun changes(term: String) = emptyList<ScheduleChangeEvent>()
        override suspend fun termStart(term: String) = TermStartData(term, if (term == "old") "2025-09-01" else null)
        override suspend fun textbooks(studentId: String, term: String?) = emptyList<TextbookItem>()
    }

    private fun withSchedule(
        source: JwxtScheduleSource? = null,
        holidays: Map<LocalDate, String> = emptyMap(),
        holidayRefresh: suspend (Boolean) -> Map<LocalDate, String> = { holidays },
        dropWrite: (String) -> Boolean = { false },
        check: TestScope.(ScheduleViewModel, ScheduleCacheStore) -> Unit,
    ) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val previousRoot = keyValueStoreRootOverride
        keyValueStoreRootOverride = files.root
        Dispatchers.setMain(dispatcher)
        val store = KeyValueScheduleCacheStore(keyValueStore("schedule"))
        val cache = object : ScheduleCacheStore by store {
            override fun writeJson(key: String, json: String) {
                if (!dropWrite(key)) store.writeJson(key, json)
            }
        }
        val host = object : ScheduleHost {
            override val io = dispatcher
            override val honored = emptySet<ScheduleCapability>()
            override val courseLinks = null
            override val login = object : ScheduleLogin {
                override val accountId = "test"
                override val studentId = "test"
                override val hasCredentials = false
            }
            override val customCourses = KeyValueCustomCourseStore(keyValueStore("custom"))
            override val session = object : ScheduleSession {
                override val source = source
                override val isLoggedIn = source != null
                override suspend fun ensureLogin(userInitiated: Boolean) = checkNotNull(source)
                override suspend fun reAuthenticate(userInitiated: Boolean) = checkNotNull(source)
                override suspend fun fetchSchedule(source: JwxtScheduleSource, termCode: String, userInitiated: Boolean) =
                    ServedSchedule(source.schedule(termCode).courses, "jwxt")
            }
            override val holidays = object : HolidaySource {
                override fun peekCached(cache: ScheduleCacheStore) = holidays
                override suspend fun refresh(cache: ScheduleCacheStore, force: Boolean) = holidayRefresh(force)
            }
            override fun cache(accountId: String?): ScheduleCacheStore = cache
        }
        val vm = ScheduleViewModel(host)
        try {
            check(vm, cache)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
            keyValueStoreRootOverride = previousRoot
        }
    }
}
