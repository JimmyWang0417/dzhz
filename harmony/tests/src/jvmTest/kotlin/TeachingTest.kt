package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.schedule.ScheduleChangeEvent.Kind
import com.xjtu.toolbox.schedule.ScheduleExport
import com.xjtu.toolbox.schedule.JwxtScheduleCore
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.jwapp.CjcxApiCore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.*

private const val TERM = "2026-2027-1"
private const val BASE = "https://jwxt.xjtu.edu.cn/jwapp/sys"
private const val TIMETABLE = "$BASE/wdkb/modules/xskcb"
private const val COURSE = """{"JXBID":"A","KCM":"实验课","JASMC":"甲101","SKZC":"111","SKXQ":"1","KSJC":1,"JSJC":2,"KCXZDM_DISPLAY":"必修"}"""
private const val MOVED = """{"TKLXDM":"01","JXBID":"A","SKZC":"100","SKXQ":1,"KSJC":1,"JSJC":2,"XSKZC":"100","XSKXQ":3,"XKSJC":3,"XJSJC":4,"XJASMC":"乙202"}"""
private const val CANCELLED = """{"TKLXDM":"02","JXBID":"A","SKZC":"010","SKXQ":1,"KSJC":1,"JSJC":2}"""

private fun response(key: String, vararg rows: String): String =
    """{"datas":{"$key":{"rows":[${rows.joinToString()}]}}}"""

class TeachingTest {
    private fun fixture(request: suspend (String, String?) -> String) =
        JwxtScheduleCore { url, fields, _ ->
            request(url, fields?.joinToString("&") { (key, value) -> "$key=$value" })
        }

    @Test
    fun termFormsAndCacheAreScopedToOneTeachingSession() = runTest {
        val other = fixture { _, _ -> error("second session must remain offline") }
        val calls = mutableListOf<Pair<String, String?>>()
        val source = fixture { url, form ->
            calls += url to form
            when (url) {
                "$BASE/wdkb/modules/jshkcb/dqxnxq.do" ->
                    response("dqxnxq", """{"DM":"$TERM","MC":"第一学期"}""")
                "$BASE/wdkb/modules/jshkcb/cxjcs.do" ->
                    response("cxjcs", """{"XQKSRQ":"2026-09-07 00:00:00","ZZC":"19"}""")
                "$BASE/kcbcx/*default/index.do" -> "<html></html>"
                "$BASE/kcbcx/modules/bjkcb/xnxqcx.do" ->
                    response("xnxqcx", """{"DM":"$TERM","MC":"秋季"}""", """{"DM":"2025-2026-2"}""")
                else -> error("unexpected teaching route")
            }
        }
        assertEquals(TERM, source.currentTerm())
        val original = source.termNames()
        assertEquals("2026-09-07", source.termStart(TERM).startDate)
        assertEquals(19, source.termWeeksOf(TERM))
        assertEquals(listOf(TERM, "2025-2026-2"), source.termList())
        assertEquals(listOf("", "XN=2026-2027&XQ=1", null, "*order=-DM"), calls.map { it.second })
        assertEquals("第一学期", original[TERM])
        assertEquals("秋季", source.termNames()[TERM])
        assertNull(source.termNames()["2025-2026-2"])
        assertTrue(other.termNames().isEmpty())
        assertNull(other.termWeeksOf(TERM))
    }

    @Test
    fun invalidTermListDoesNotPartiallyOverwriteTheLastGoodSnapshot() = runTest {
        val source = fixture { url, _ ->
            when (url) {
                "$BASE/wdkb/modules/jshkcb/dqxnxq.do" -> response("dqxnxq", """{"DM":"$TERM","MC":"秋季"}""")
                "$BASE/kcbcx/*default/index.do" -> ""
                "$BASE/kcbcx/modules/bjkcb/xnxqcx.do" ->
                    response("xnxqcx", """{"DM":"$TERM","MC":"意外覆盖"}""", """{"MC":"缺少学期代码"}""")
                else -> fail("unexpected route")
            }
        }
        source.currentTerm()
        assertFailsWith<IllegalStateException> { source.termList() }
        assertEquals(mapOf(TERM to "秋季"), source.termNames())
    }

    @Test
    fun skipsUnsupportedCodesAndPreservesGoodNamesAcrossIncompleteResponses() = runTest {
        var result = response("xnxqcx", """{"DM":"2026-2027-10"}""", """{"DM":"特殊学期"}""",
            """{"DM":"$TERM","MC":null}""", """{"DM":"2025-2026-2","MC":" "}""")
        val source = fixture { url, _ ->
            when {
                url.endsWith("dqxnxq.do") -> response("dqxnxq", """{"DM":"$TERM","MC":"秋季"}""")
                url.endsWith("index.do") -> ""
                else -> result
            }
        }
        source.currentTerm()
        assertEquals(listOf(TERM, "2025-2026-2"), source.termList())
        for (bad in listOf("""{"code":"-1"}""", """{"datas":{}}""", """{"datas":{"xnxqcx":{"rows":null}}}""")) {
            result = bad
            assertFailsWith<IllegalStateException> { source.termList() }
        }
        assertEquals(mapOf(TERM to "秋季"), source.termNames())
    }

    @Test
    fun validEmptyTermsUseCurrentSemesterAndPreserveCancellation() = runTest {
        var cancelled = false
        val source = fixture { url, _ ->
            when {
                cancelled -> throw CancellationException()
                url.endsWith("index.do") -> ""
                url.endsWith("xnxqcx.do") -> response("xnxqcx")
                else -> response("dqxnxq", """{"DM":"$TERM","MC":null}""")
            }
        }
        val terms = source.termList()
        assertEquals(8, terms.size)
        assertEquals(listOf(TERM, "2025-2026-3", "2025-2026-2"), terms.take(3))
        assertTrue(source.termNames().isEmpty())
        cancelled = true
        assertFailsWith<CancellationException> { source.termList() }
    }

    @Test
    fun rejectsUntrustedTermBeforeBuildingFormAndClampsBadWeekCount() = runTest {
        val offline = fixture { _, _ -> fail("invalid term must not reach the transport") }
        assertFailsWith<IllegalArgumentException> { offline.schedule("$TERM&extra=1") }
        assertFailsWith<IllegalArgumentException> { offline.examSchedule("1") }
        val invalid = fixture { _, _ -> response("dqxnxq", """{"DM":"2026-01"}""") }
        assertFailsWith<IllegalArgumentException> { invalid.currentTerm() }
        assertTrue(invalid.termNames().isEmpty())
        val noWeeks = fixture { _, _ -> response("cxjcs", """{"XQKSRQ":"2026-09-07","ZZC":900}""") }
        assertEquals(0, noWeeks.termStart(TERM).totalWeeks)
    }

    @Test
    fun movementAndCancellationReachTheExportedCalendar() = runTest {
        val source = fixture { url, form ->
            assertEquals("XNXQDM=$TERM", form)
            when (url) {
                "$TIMETABLE/xskcb.do" -> response("xskcb", COURSE)
                "$TIMETABLE/xsdkkc.do" -> response("xsdkkc", MOVED, CANCELLED, """{"TKLXDM":"99"}""")
                "$TIMETABLE/xswpkc.do" -> response("xswpkc", "{}", """{"KCM":"研讨","JXBID":"B","XF":"2.0"}""")
                else -> error("unexpected schedule route")
            }
        }
        val schedule = source.schedule(TERM)
        assertEquals(listOf(Kind.MOVED, Kind.CANCELLED), schedule.changes.map { it.kind })
        assertEquals(schedule.changes, source.changes(TERM))
        assertTrue(schedule.changes.all { it.courseName == "实验课" && it.fromLocation == "甲101" })
        assertEquals("2", source.unscheduled(TERM).single().credit)
        assertEquals(2, schedule.courses.size)
        val original = schedule.courses.single { it.dayOfWeek == 1 }
        val moved = schedule.courses.single { it.dayOfWeek == 3 }
        assertEquals("001", original.weekBits)
        assertEquals("100", moved.weekBits)
        assertEquals("乙202", moved.location)
        assertEquals("必修", moved.courseType)
        val ics = ScheduleExport.generateIcs(schedule.courses, LocalDate(2026, 9, 7), TERM)
        assertEquals(2, ics.lines().count { it == "BEGIN:VEVENT" })
        assertContains(ics, "DTSTART;TZID=Asia/Shanghai:20260909T")
        assertContains(ics, "DTSTART;TZID=Asia/Shanghai:20260921T")
        assertFalse("20260914T" in ics)
    }

    @Test
    fun examRowsKeepApkResponseOrderSeatAndAlternateTitle() = runTest {
        val source = fixture { url, form ->
            assertEquals("$BASE/studentWdksapApp/modules/wdksap/wdksap.do", url)
            assertEquals("XNXQDM=$TERM&*order=-KSRQ,-KSSJMS", form)
            response("wdksap",
                """{"KCH":"B","KSRQ":"2027-01-08","KSSJMS":"14:00-16:00"}""",
                """{"KCMC":"课程甲","KSRQ":"2027-01-05 00:00:00","KSSJMS":"2027-01-05 - 08:30-10:30","ZWH":"07"}""")
        }
        val exams = source.examSchedule(TERM)
        assertEquals(listOf("B", "课程甲"), exams.map { it.courseName })
        assertEquals("2027-01-05", exams.last().examDate)
        assertEquals("08:30-10:30", exams.last().examTime)
        assertEquals("07", exams.last().seatNumber)
    }

    @Test
    fun scoresPageThroughAnExactHundredAndKeepLetterGrades() = runTest {
        var calls = 0
        val source = CjcxApiCore { url, form, _ ->
            calls++
            if (calls == 1) {
                assertEquals("$BASE/cjcx/*default/index.do", url)
                assertNull(form)
                return@CjcxApiCore ""
            }
            assertEquals("$BASE/cjcx/modules/cjcx/xscjcx.do", url)
            val fields = assertNotNull(form)
            assertEquals("100", fields["pageSize"])
            assertEquals((calls - 1).toString(), fields["pageNumber"])
            assertContains(fields.getValue("querySetting"), "\"SFYX\"")
            val rows = when (calls) {
                2 -> List(100) { """{"KCM":"甲$it","ZCJ":"87","XF":3,"XFJD":"3.7","XNXQDM":"$TERM"}""" }.joinToString()
                3 -> """{"KCM":"乙","ZCJ":"93","DJCJMC":"优秀"}"""
                else -> fail("unnecessary page")
            }
            """{"code":0,"datas":{"xscjcx":{"totalSize":101,"rows":[$rows]}}}"""
        }
        val result = source.getAllScores()
        assertEquals(101, result.size)
        assertEquals(87.0, result.first().zcj)
        assertEquals(3.7, result.first().xfjd)
        assertEquals("优秀", result.last().djcjmc)
        assertEquals(93.0, result.last().zcj)
    }

    @Test
    fun expiryAndMalformedRowsNeverBecomeEmptySuccess() = runTest {
        val outage: Throwable = assertFailsWith<RuntimeException> { fixture { _, _ -> "<html>502 Bad Gateway</html>" }.currentTerm() }
        assertTrue(outage !is AuthExpiredException)
        val login = """<form id="fm1" action="/cas/login"><input name="execution"></form>"""
        for (body in listOf(login, """{"code":401}""", """{"code":"403"}""")) {
            val source = fixture { _, _ -> body }
            val failure: Throwable = assertFailsWith<AuthExpiredException> { source.currentTerm() }
            assertIs<com.xjtu.toolbox.error.SessionExpiredFailure>(failure)
            assertTrue(source.termNames().isEmpty())
        }
        val source = fixture { url, _ ->
            if (url.endsWith("xsdkkc.do")) return@fixture response("xsdkkc")
            assertEquals("$TIMETABLE/xskcb.do", url)
            response("xskcb", """{"SKZC":"1","KCM":"未提供节次"}""")
        }
        assertTrue(source.schedule(TERM).courses.isEmpty())
        val errorPage = CjcxApiCore { _, _, _ -> """{"code":"-1"}""" }
        assertFailsWith<RuntimeException> { errorPage.getAllScores() }
    }

    @Test
    fun cancellationStopsBothParallelScheduleRequests() = runTest {
        val started = CompletableDeferred<Unit>()
        var stopped = 0
        var calls = 0
        val source = fixture { _, _ ->
            calls++
            if (calls == 2) started.complete(Unit)
            try { awaitCancellation() } finally { stopped++ }
        }
        val job = launch { source.schedule(TERM) }
        started.await()
        job.cancelAndJoin()
        assertEquals(2, calls)
        assertEquals(2, stopped)
        assertFailsWith<CancellationException> {
            fixture { _, _ -> throw CancellationException() }.currentTerm()
        }
    }

    @Test
    fun creditLookupUsesExactMatchAndKeepsUnknownSeparateFromZero() = runTest {
        var pages = 0
        val source = JwxtScheduleCore { url, form, headers ->
            if (form == null) {
                assertEquals("$BASE/kcbcx/*default/index.do", url)
                return@JwxtScheduleCore ""
            }
            assertEquals("$BASE/kcbcx/modules/qxkcb/qxfbkccx.do", url)
            assertEquals("XMLHttpRequest", headers["X-Requested-With"])
            val fields = form.toMap()
            assertEquals("+KKDWDM,+KCH,+KXH", fields["*order"])
            assertEquals("50", fields["pageSize"])
            pages++
            val query = fields.getValue("querySetting")
            when {
                "NONE" in query -> response("qxfbkccx")
                "RETRY" in query -> error("temporary")
                fields["pageNumber"] == "1" ->
                    """{"datas":{"qxfbkccx":{"totalSize":51,"rows":[{"KCH":"ABC12","XF":3}]}}}"""
                else -> response("qxfbkccx", """{"KCH":"ABC1","XF":0}""")
            }
        }
        val result = source.courseCredits(TERM, listOf("ABC1", "ABC1", "NONE", "RETRY"))
        assertEquals(4, pages)
        assertEquals(mapOf("ABC1" to 0.0), result.credits)
        assertEquals(setOf("NONE"), result.notFound)
    }

    @Test
    fun unavailableChangesKeepBaseScheduleButCancellationPropagates() = runTest {
        var cancel = false
        val source = fixture { url, _ ->
            if (url.endsWith("xskcb.do")) response("xskcb", COURSE)
            else if (cancel) throw CancellationException() else error("offline")
        }
        assertEquals("111", source.schedule(TERM).courses.single().weekBits)
        cancel = true
        assertFailsWith<CancellationException> { source.schedule(TERM) }
    }

    private val report = "$BASE/frReport2/show.do"
    private val table = """<table><tr><th>课程号</th><th>课程名称</th><th>教材名称</th></tr>
        <tr><td>M01</td><td>数学</td><td>甲&amp;乙</td></tr></table>"""

    @Test
    fun textbookReportKeepsDuplicateFieldsAndLoadsPositionedCellsAcrossPages() = runTest {
        var step = 0
        val source = JwxtScheduleCore { url, form, headers ->
            when (++step) {
                1 -> {
                    assertEquals(report, url)
                    assertEquals("$report?__cumulatepagenumber__=false", headers["Referer"])
                    assertContains(assertNotNull(form).toMap().getValue("reportlets"), "'xnxqdm':'$TERM'")
                    """<form name="submitForm" action="/jwapp/sys/frReport2/show.do">
                    <input type="hidden" name="key" value="a&amp;b"><input type="hidden" name="key" value="c">
                    <input type="text" name="other"></form><script>submitForm.submit()</script>"""
                }
                2 -> {
                    assertEquals(report, url)
                    assertEquals(listOf("key" to "a&b", "key" to "c"), form)
                    "FR.SessionMgr.register('123', true)"
                }
                3 -> {
                    assertNull(form)
                    assertEquals("XMLHttpRequest", headers["X-Requested-With"])
                    assertTrue(url.endsWith("sessionID=123&pn=1"))
                    "$table<script>FR._p.reportTotalPage=2</script>"
                }
                4 -> {
                    assertNull(form)
                    assertTrue(url.endsWith("sessionID=123&pn=2"))
                    listOf("课程号","课程名称","教材名称","N02","物理","力学").mapIndexed { i, text ->
                        """<div style="position:absolute;left:${i%3*20}px;top:${i/3*20}px">$text</div>"""
                    }.joinToString("")
                }
                else -> fail("extra request")
            }
        }
        val books = source.textbooks("student", TERM)
        assertEquals(listOf("M01","N02"), books.map { it.courseCode })
        assertEquals(listOf("甲&乙","力学"), books.map { it.textbookName })
    }

    @Test
    fun textbookReportRejectsExternalPostAndPartialFailure() = runTest {
        var calls = 0
        val unsafe = JwxtScheduleCore { _, _, _ ->
            calls++
            """<form name="submitForm" action="https://example.invalid/"><input type="hidden" name="key" value="x"></form>
            <script>submitForm.submit()</script>"""
        }
        assertFailsWith<IllegalArgumentException> { unsafe.textbooks("student", TERM) }
        assertEquals(1, calls)
        val incomplete = JwxtScheduleCore { url, _, _ ->
            when {
                url == report -> "sessionID=321"
                url.endsWith("pn=1") -> "$table<script>FR._p.reportTotalPage=2</script>"
                else -> "FR-Engine_Error"
            }
        }
        assertFailsWith<RuntimeException> { incomplete.textbooks("student", TERM) }
        assertEquals("M01", fixture { _, _ -> table }.textbooks("student", TERM).single().courseCode)
    }
}
