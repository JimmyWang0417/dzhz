package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.DemoScheduleSource
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.lms.LmsCourseSummary
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.schedule.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.*
import kotlin.time.Instant

class ScheduleAgentQueriesTest {
    private val monday = LocalDate(2026, 9, 14)
    private val term = "fixture-current"
    private val lesson = CourseItem("线性代数", "示例老师", "甲楼", "1101", 1, 1, 2, "M1")
    private val own = CustomCourse(
        id = 4, accountId = "fixture", termCode = term, courseName = "小组讨论", weekBits = "1",
        dayOfWeek = 1, startSection = 3, endSection = 4, startMinuteOfDay = 720, endMinuteOfDay = 780,
    )
    private val cache = DemoScheduleHost().cache(null).also {
        ScheduleCache.writeCurrentTerm(it, term)
        ScheduleCache.writeStartDate(it, term, monday)
        ScheduleCache.writeRawCourses(it, term, listOf(lesson))
    }
    private val noArgs = buildJsonObject {}
    private val day = buildJsonObject { put("date", monday.toString()) }
    private val queries = ScheduleAgentQueries(
        cache = cache,
        custom = { if (it == term) listOf(own) else emptyList() },
        readHolidays = { mapOf(monday to "示例假期") },
        changes = {
            listOf(
                ScheduleChangeEvent("线性代数", "M1", ScheduleChangeEvent.Kind.ADDED),
                ScheduleChangeEvent("无关课程", "X", ScheduleChangeEvent.Kind.CANCELLED),
            )
        },
        today = { monday },
    )

    @Test fun cachedDayAndWeekUseTheSameTextAndWidgetsAsTheApp() = runTest {
        val dated = queries.query("get_schedule", day) { true }
        assertEquals(queries.schedule(monday.toString(), term), dated)
        assertTrue(dated.text.startsWith("2026-09-14 第1周周一｜法定假日 示例假期"))
        assertContains(dated.text, "甲楼｜示例老师")
        assertContains(dated.text, "小组讨论｜周一 12:00–13:00")
        assertContains(dated.text, "调课记录：线性代数补课")
        assertFalse("无关课程" in dated.text)
        assertEquals(listOf(lesson, own.toCourseItem()), assertIs<ScheduleWidget>(dated.widget).courses)
        val week = queries.query("get_schedule", noArgs) { true }
        assertContains(week.text, "第1周（2026-09-14 至 2026-09-20")
        assertContains(week.text, "周一 2026-09-14（今天）")
        assertContains(week.text, "停课（示例假期）")
        assertEquals("第1周课表", assertIs<ScheduleWidget>(week.widget).title)
        assertEquals(ToolReply.badFormat("date", "yyyy-MM-dd"), queries.schedule("invalid", null).text)
    }

    @Test fun historicalSummaryUsesItsOwnTermAndDoesNotAttachCurrentCoursework() = runTest {
        ScheduleCache.writeRawCourses(cache, "old", listOf(lesson, lesson.copy(dayOfWeek = 3)))
        val result = queries.query("get_schedule", buildJsonObject { put("term", "old") }) { true }
        assertContains(result.text, "old学期课表（共1门，含手动添加0）")
        assertContains(result.text, "第1-2、4周")
        assertEquals(2, assertIs<ScheduleWidget>(result.widget).courses.size)
        assertNull(queries.schedule(null, "unknown").widget)
    }

    @Test fun dayAndWeekAttachOnlyCurrentCachedCourseCountsAndTheEarliestInstant() = runTest {
        val now = Instant.parse("2026-09-14T00:00:00Z")
        StoreLmsCache(cache).writeCourses(listOf(
            LmsCourseSummary(3, "线性代数实验"),
            LmsCourseSummary(7, "线性代数"),
            LmsCourseSummary(8, "小组讨论"),
        ))
        var reads = 0
        val app = ScheduleAgentQueries(
            cache, custom = { listOf(own) }, readHolidays = { emptyMap() }, today = { monday },
            lmsLinks = {
                cachedScheduleLmsLinks(cache, "owner", { true }, now) { owner ->
                    assertEquals("owner", owner)
                    reads++
                    val due = LmsDue(courseId = 7, title = "私有作业标题", fetchedAt = now.toEpochMilliseconds())
                    listOf(
                        due.copy(deadline = "2026-09-14T06:00:00Z"),
                        due.copy(deadline = "2026-09-14T12:00:00+08:00[Asia/Shanghai]"),
                        due.copy(deadline = "2026-09-14T00:00:00Z"),
                        due.copy(deadline = "2026-09-14T01:00:00Z", submitted = true),
                        due.copy(courseId = 8, deadline = "2026-09-14T02:00:00Z"),
                    )
                }
            },
        )
        for (args in listOf(day, noArgs)) {
            val text = app.query("get_schedule", args) { true }.text
            assertContains(text, "lms_due_as_of: 2026-09-14 08:00")
            assertContains(text, "思源 id 7｜待交 2，最近 2026-09-14 12:00 截止")
            assertFalse("思源 id 8" in text || "思源 id 3" in text || "私有作业标题" in text)
        }
        ScheduleCache.writeRawCourses(cache, "old", listOf(lesson))
        ScheduleCache.writeStartDate(cache, "old", monday)
        assertFalse("思源" in app.schedule(monday.toString(), "old").text)
        assertEquals(2, reads)
    }

    @Test fun noDeadlineReadForMissingCoursesGuestOrStaleSession() = runTest {
        assertNull(cachedScheduleLmsLinks(cache, "owner", { true }) { fail("no LMS courses") })
        StoreLmsCache(cache).writeCourses(listOf(LmsCourseSummary(7, "线性代数")))
        assertNull(cachedScheduleLmsLinks(cache, "", { true }) { fail("guest") })
        assertFailsWith<StaleSessionOperation> {
            cachedScheduleLmsLinks(cache, "owner", { false }) { fail("stale") }
        }
        var current = true
        assertFailsWith<StaleSessionOperation> {
            cachedScheduleLmsLinks(cache, "owner", { current }) {
                current = false
                emptyList()
            }
        }
        val links = assertNotNull(cachedScheduleLmsLinks(cache, "owner", { true }) {
            listOf(LmsDue(courseId = 7, deadline = ""))
        })
        assertEquals("思源 id 7｜待交 1", links.of(lesson))
    }

    @Test fun appExtensionsAreIncludedOnlyWhenProvided() = runTest {
        val app = ScheduleAgentQueries(
            cache, custom = { emptyList() }, readHolidays = { emptyMap() },
            lmsLinks = { ScheduleAgentQueries.LmsLinks("昨天") { "思源 id 7" } },
            systemCalendarNote = { _, _, _, _ -> "系统日历示例" },
        )
        val text = app.schedule(monday.toString(), null).text
        assertContains(text, "lms_due_as_of: 昨天")
        assertContains(text, "思源 id 7")
        assertContains(text, "系统日历示例")
        val local = queries.query("get_schedule", day) { true }
        assertFalse("思源" in local.text || "系统日历示例" in local.text)
    }

    @Test fun missingTermIsLoadedOnceBeforeRenderingAndNeverForExamRequests() = runTest {
        val loads = mutableListOf<String?>()
        val app = ScheduleAgentQueries(
            cache, { emptyList() }, { emptyMap() },
            loadMissing = { code ->
                loads += code
                if (code == "old") {
                    ScheduleCache.writeRawCourses(cache, code, listOf(lesson))
                    ScheduleCache.writeStartDate(cache, code, monday)
                    null
                } else "缺少学期"
            },
        )
        app.schedule(monday.toString(), " ")
        app.query("get_exam_schedule", noArgs) { true }
        assertTrue(loads.isEmpty())
        repeat(2) {
            val result = app.query("get_schedule", buildJsonObject { put("term", "old") }) { true }
            assertContains(result.text, "old学期课表")
        }
        assertEquals(listOf<String?>("old"), loads)
        assertEquals(ScheduleAgentResult("缺少学期"), app.schedule(null, "missing"))
        assertEquals(term, ScheduleCache.readCurrentTerm(cache))
    }

    @Test fun supplementaryReadsCannotReturnAfterSwitchOrCancellation() = runTest {
        var owner = true
        val app = ScheduleAgentQueries(
            cache, { emptyList() }, { emptyMap() },
            loadMissing = { owner = false; "旧会话" },
            nextTermNote = { throw CancellationException() },
            today = { LocalDate(2026, 8, 1) },
        )
        assertFailsWith<CancellationException> { app.query("get_schedule", noArgs) { owner } }
        assertFailsWith<StaleSessionOperation> {
            app.query("get_schedule", buildJsonObject { put("term", "missing") }) { owner }
        }
    }

    private fun source(fetch: suspend (String?) -> List<ExamItem>) = object : JwxtScheduleSource by DemoScheduleSource() {
        override suspend fun examSchedule(term: String?) = fetch(term)
    }

    @Test fun examsKeepTheOriginalFieldsAndDistinguishMissingFromEmpty() = runTest {
        suspend fun read() = queries.query("get_exam_schedule", noArgs) { true }
        assertEquals(ScheduleAgentResult(ToolReply.noCache(ToolReply.failed("get_exam_schedule", "bad_cache"))), read())
        ScheduleCache.writeExams(cache, term, emptyList())
        assertContains(read().text, ToolReply.empty("exams"))
        val exams = listOf(
            ExamItem("尚未排期"),
            ExamItem("已结束", examDate = "2026-09-14", examTime = "08:00-09:00"),
            ExamItem("进行中", examDate = "2026-09-14", examTime = "09:30-11:30", location = "乙楼", seatNumber = "7"),
        )
        ScheduleCache.writeExams(cache, term, exams)
        val live = queries.query("get_exam_schedule", noArgs, source { exams }) { true }
        assertEquals(exams, assertIs<ExamWidget>(live.widget).exams)
        val text = queries.exams(exams, LocalDateTime(2026, 9, 14, 10, 0)).text
        assertContains(text, "未考（1）：\n进行中｜2026-09-14 09:30-11:30｜乙楼｜座位 7")
        assertContains(text, "已考（1）：\n已结束")
        assertContains(text, "日期不明（1）：\n尚未排期")
        assertContains(text, "座位 待定")
    }

    @Test fun liveExamQueryUsesDefaultTermAndNeverReplacesAnEmptySuccessWithCache() = runTest {
        val old = listOf(ExamItem("旧缓存"))
        ScheduleCache.writeExams(cache, term, old)
        val args = buildJsonObject { put("term", "ignored") }
        val calls = mutableListOf<String?>()
        val api = source { requested -> calls += requested; emptyList() }
        queries.query("get_schedule", day, api) { true }
        assertTrue(calls.isEmpty())
        val result = queries.query("get_exam_schedule", args, api) { true }
        assertEquals(listOf<String?>(null), calls)
        assertEquals(ScheduleAgentResult(ToolReply.empty("exams")), result)
        assertEquals(old, ScheduleCache.readExams(cache, term))
    }

    @Test fun offlineAndNetworkFailureLabelAccountCacheWithoutExposingFailureDetails() = runTest {
        ScheduleCache.writeExams(cache, term, listOf(ExamItem("本账号考试")))
        var calls = 0
        val api = source { calls++; error("private transport failure") }
        for (online in listOf(false, true)) {
            val result = queries.query("get_exam_schedule", noArgs, api, isOnline = { online }) { true }
            assertEquals(if (online) 1 else 0, calls)
            assertTrue(result.text.startsWith("warning: live_fetch_failed; as_of: "))
            assertFalse("unknown" in result.text || "private transport" in result.text)
            assertContains(result.text, "本账号考试")
            assertNull(result.widget)
        }
    }

    @Test fun failedExamQuerySaysWhyAndPrefersWhateverWasSeenLast() = runTest {
        suspend fun offline() = queries.query("get_exam_schedule", noArgs, null, examProblem = { "error: not_logged_in; system: 教务" }).text
        assertEquals("error: not_logged_in; system: 教务; cache: none", offline())
        // 日程页没存过考试表时，小岱上次查到的那份能顶上
        queries.query("get_exam_schedule", noArgs, source { listOf(ExamItem("小岱查过的")) })
        assertContains(offline(), "小岱查过的")
        assertTrue(offline().startsWith("warning: live_fetch_failed; as_of: "))
    }

    @Test fun cancellationAndAccountChangeDoNotFallBackToCachedExams() = runTest {
        ScheduleCache.writeExams(cache, term, listOf(ExamItem("本账号考试")))
        val switched = object : Exception(), AccountSwitchedFailure {}
        assertSame(switched, assertFailsWith<Exception> {
            queries.query("get_exam_schedule", noArgs, source { throw switched }) { true }
        })
        assertFailsWith<CancellationException> {
            queries.query("get_exam_schedule", noArgs, source { throw CancellationException() }) { true }
        }
        var owner = true
        val late = source { owner = false; listOf(ExamItem("迟到结果")) }
        assertFailsWith<StaleSessionOperation> {
            queries.query("get_exam_schedule", noArgs, late) { owner }
        }
    }

    @Test fun staleOrCancelledReadsNeverReturnTextOrWidgets() = runTest {
        var current = true
        val stale = ScheduleAgentQueries(cache, { current = false; listOf(own) }, { emptyMap() })
        assertFailsWith<StaleSessionOperation> { stale.query("get_schedule", day) { current } }
        assertFailsWith<StaleSessionOperation> { queries.query("get_exam_schedule", noArgs) { false } }
        val cancelled = ScheduleAgentQueries(cache, { throw CancellationException() }, { emptyMap() })
        assertFailsWith<CancellationException> { cancelled.query("get_schedule", day) { true } }
        assertEquals(ScheduleAgentResult(ToolReply.notFound("tool", "add_schedule_event")),
            queries.query("add_schedule_event", noArgs) { true })
    }
}
