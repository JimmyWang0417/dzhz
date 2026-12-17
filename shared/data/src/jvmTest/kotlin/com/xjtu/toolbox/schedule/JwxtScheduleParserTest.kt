package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class JwxtScheduleParserTest {

    private val parser = JwxtScheduleParser
    private val term = "2031-2032-1"

    private fun response(model: String, rows: String) =
        """{"datas":{"$model":{"rows":$rows}}}""".safeParseJsonObject()

    @Test
    fun currentTermUsesFirstRowAndAllowsDateFallbackOnlyForEmptyRows() {
        val configured = response("dqxnxq", """[{"DM":" $term ","MC":"合成学期"},0]""")
        assertEquals(TermOption(term, "合成学期"), parser.currentTerm(configured))
        assertEquals(TermOption(term, term), parser.currentTerm(response("dqxnxq", """[{"DM":"$term"}]""")))
        assertNull(parser.currentTerm(response("dqxnxq", "[]")))
        assertFailsWith<IllegalStateException> { parser.currentTerm(response("dqxnxq", """[{"DM":" "}]""")) }
        assertFailsWith<IllegalStateException> { parser.currentTerm("""{"datas":{}}""".safeParseJsonObject()) }
    }

    @Test
    fun termOptionsPreserveUpstreamOrderAndDefaultMissingNameToCode() {
        val list = response("xnxqcx", """[{"DM":"$term","MC":"合成学期"},{"DM":"2030-2031-2"}]""")
        assertEquals(
            listOf(TermOption(term, "合成学期"), TermOption("2030-2031-2", "2030-2031-2")),
            parser.termList(list),
        )
        assertFailsWith<IllegalStateException> { parser.termList(response("xnxqcx", """[{"MC":"缺学期号"}]""")) }
        assertEquals(term, parser.requireTermCode(term))
        assertFailsWith<IllegalStateException> { parser.requireTermCode("2031-2032-10") }
    }

    @Test
    fun missingNamesUseCodeAndOnlyScheduleFiltersAndLimitsOptions() {
        for (name in listOf("null", "\"\"", "\"   \"")) {
            val rows = """[{"DM":"$term","MC":$name}]"""
            assertEquals(TermOption(term, term), parser.currentTerm(response("dqxnxq", rows)))
            assertEquals(TermOption(term, term), parser.termList(response("xnxqcx", rows)).single())
        }
        val valid = (2031 downTo 2010).map { TermOption("$it-${it + 1}-1", "秋季") }
        val special = TermOption("2031-2032-10", "特殊学期")
        assertEquals(valid.take(20), parser.forSchedule(listOf(special) + valid))
        assertFailsWith<IllegalStateException> { parser.termList("""{"code":"-1"}""".safeParseJsonObject()) }
    }

    @Test
    fun termStartRequiresDateAndBoundsWeekCount() {
        val date = "2031-09-01"
        val start = response("cxjcs", """[{"XQKSRQ":"$date 00:00:00","ZZC":18}]""")
        val tooMany = response("cxjcs", """[{"XQKSRQ":"$date","ZZC":${TermWeeks.MAX_REASONABLE + 1}}]""")
        val spaced = response("cxjcs", """[{"XQKSRQ":"$date","ZZC":" 18 "}]""")
        assertEquals(TermStartData(term, date, 18), parser.termStart(start, term))
        assertEquals(TermStartData(term, date, 0), parser.termStart(tooMany, term))
        assertEquals(TermStartData(term, date, 0), parser.termStart(spaced, term))
        assertFailsWith<IllegalStateException> { parser.termStart(response("cxjcs", "[]"), term) }
        assertFailsWith<IllegalStateException> { parser.termStart(response("cxjcs", """[{}]"""), term) }
    }

    @Test
    fun missingSectionCannotFabricateAMondayMorningCourse() {
        for (row in listOf(
            """{"SKZC":"1","KCM":"合成课"}""",
            """{"SKZC":"01","SKXQ":2,"KSJC":3}""",
            """{"SKZC":"1","SKXQ":2,"JSJC":3}""",
        )) {
            assertFailsWith<IllegalStateException> { parser.scheduleRows(response("xskcb", "[$row]")) }
        }
    }

    @Test
    fun scheduleRowsKeepCourseTypeFallbackAndApplyChangesUsingClassId() {
        val base = response(
            "xskcb",
            """[{"JXBID":"demo","KCM":"合成课","KCH":"C1","JASMC":"A","SKZC":"11",
                "SKXQ":2,"KSJC":"3","JSJC":4,"KCFLMC":"合成类型"}]""",
        )
        val changes = response(
            "xsdkkc",
            """[{"TKLXDM":"1","JXBID":"demo","SKZC":"10","SKXQ":2,"KSJC":3,"JSJC":4,
                "XSKZC":"10","XSKXQ":3,"XKSJC":3,"XJSJC":4,"XJASMC":"B"},{"TKLXDM":"99"}]""",
        )
        val schedule = JwxtChanges.apply(parser.scheduleRows(base), parser.rawChanges(changes))
        assertEquals(ScheduleChangeEvent.Kind.MOVED, schedule.changes.single().kind)
        assertEquals(mapOf("A" to "01", "B" to "10"), schedule.courses.associate { it.location to it.weekBits })
        assertEquals("合成类型", schedule.courses.single { it.location == "B" }.courseType)
        val missingNumbers = parser.scheduleRows(response("xskcb", """[{"KCM":"合成课"}]""")).single().course
        assertEquals(listOf(1, 1, 1), listOf(missingNumbers.dayOfWeek, missingNumbers.startSection, missingNumbers.endSection))
    }

    @Test
    fun unscheduledFiltersBlankNamesAndUsesCourseIdFallback() {
        val rows = response(
            "xswpkc",
            """[{"KCM":" 合成课 ","KCH":"C1","KXH":"2","SKJS":" 合成教师 ","SKZC":"1-2周","XF":2.0},{"KCM":""}]""",
        )
        val expected = listOf(UnscheduledCourse("C1-2", "合成课", "合成教师", "1-2周", "2"))
        assertEquals(expected, parser.unscheduled(rows))
    }

    @Test
    fun examsNormalizeDateAndTimeWhileKeepingUpstreamOrder() {
        val rows = response(
            "wdksap",
            """[{"KCH":"C2","KCMC":"合成考试","KSRQ":"2032-01-03 00:00:00","KSSJMS":"2032-01-03 - 09:00",
                "JASMC":"B","ZWH":2},{"KCH":"C1","KSRQ":"2032-01-02","KSSJMS":"2032-01-02"}]""",
        )
        val later = ExamItem("合成考试", "C2", "2032-01-03", "09:00", "B", "2")
        val earlier = ExamItem("C1", "C1", "2032-01-02", "2032-01-02", "", "")
        assertEquals(listOf(later, earlier), parser.exams(rows))
    }

    @Test
    fun businessErrorDoesNotTurnIntoEmptyScheduleOrExams() {
        val error = """{"code":"-1"}""".safeParseJsonObject()
        assertFailsWith<IllegalStateException> { parser.scheduleRows(error) }
        assertFailsWith<IllegalStateException> { parser.exams(error) }
        assertFailsWith<IllegalStateException> { parser.rawChanges(error) }
        assertFailsWith<IllegalStateException> { parser.unscheduled(error) }
        assertEquals(emptyList(), parser.scheduleRows(response("xskcb", "[]")))
        assertEquals(emptyList(), parser.exams(response("wdksap", "[]")))
        assertEquals(emptyList(), parser.exams("""{"datas":{}}""".safeParseJsonObject()))
    }
}
