package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ScheduleCache
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AgentScheduleEventTest {
    private val host = DemoScheduleHost()
    private val cache = host.cache(null)
    private val store = host.customCourses
    private val term = "fixture"
    private val monday = LocalDate(2026, 9, 14)

    init {
        ScheduleCache.writeCurrentTerm(cache, term)
        ScheduleCache.writeStartDate(cache, term, monday)
        // 第 1、2 节，9 月是夏季作息
        ScheduleCache.writeRawCourses(cache, term, listOf(CourseItem("线性代数", "示例老师", "甲楼", "1", 1, 1, 2, "M1")))
    }

    private fun event(start: String, end: String? = null, force: Boolean? = null) = buildJsonObject {
        put("title", "讨论")
        put("date", monday.toString())
        put("start", start)
        end?.let { put("end", it) }
        force?.let { put("force", it) }
    }

    private suspend fun add(args: JsonObject, current: () -> Boolean = { true }) =
        agentAddScheduleEvent(args, "me", cache, store, { error("课表已在本机，不该再取") }, current)

    private suspend fun saved() = store.getByTerm("me", term)

    @Test fun conflictIsReportedAndOnlyWrittenAfterTheUserInsists() = runTest {
        val conflict = add(event("08:30"))
        assertContains(conflict, "error: conflict; not_added: true")
        assertContains(conflict, "线性代数")
        assertTrue(saved().isEmpty())
        assertContains(add(event("08:30", force = true)), "overlaps_kept")
        assertEquals(1, saved().size)
    }

    @Test fun endDefaultsToOneHourAndMustStayOnTheSameDay() = runTest {
        assertContains(add(event("20:00")), "time: 20:00-21:00")
        assertContains(add(event("23:30")), "out_of_range")
        assertContains(add(event("21:00", "20:00")), "out_of_range")
        assertEquals(1, saved().size)
    }

    @Test fun nothingIsWrittenAfterSwitchingAccounts() = runTest {
        assertFailsWith<StaleSessionOperation> { add(event("20:00")) { false } }
        assertTrue(saved().isEmpty())
    }
}
