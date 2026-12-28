package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals

class PidaiTaskTest {

    private val mondayMorning = LocalDateTime(2026, 10, 19, 8, 30) // 周一
    private fun at(t: LocalDateTime) = t.toInstant(CampusTimeZone).toEpochMilliseconds()

    @Test
    fun `过了点、今天在选定的日子里、今天还没跑过才算到点`() {
        val daily = PidaiTask("a", "看通知", 8, 0)
        val mondays = PidaiTask("b", "看奖学金", 8, 0, days = listOf(1))
        val fridays = PidaiTask("c", "周末去哪", 8, 0, days = listOf(5))
        val later = PidaiTask("d", "晚点", 9, 0)
        val ranToday = PidaiTask("e", "跑过了", 8, 0, lastRun = at(LocalDateTime(2026, 10, 19, 8, 5)))
        val ranYesterday = PidaiTask("f", "昨天跑的", 8, 0, lastRun = at(LocalDateTime(2026, 10, 18, 8, 5)))
        val due = PidaiTaskStore.due(mondayMorning, listOf(daily, mondays, fridays, later, ranToday, ranYesterday))
        assertEquals(listOf("a", "b", "f"), due.map { it.id })
    }

    @Test
    fun `深夜的任务，后台跨过零点才轮到时补跑一次`() {
        val justAfterMidnight = LocalDateTime(2026, 10, 20, 0, 20) // 周二凌晨
        val lateDaily = PidaiTask("a", "看通知", 23, 45, lastRun = at(LocalDateTime(2026, 10, 18, 23, 50)))
        val mondayNight = PidaiTask("b", "周一深夜", 23, 45, days = listOf(1))
        val sundayNight = PidaiTask("c", "周日深夜", 23, 45, days = listOf(7))
        val ran = PidaiTask("d", "昨晚跑过了", 23, 45, lastRun = at(LocalDateTime(2026, 10, 19, 23, 50)))
        val evening = PidaiTask("e", "晚上七点的", 19, 0)
        val tasks = listOf(lateDaily, mondayNight, sundayNight, ran, evening)
        assertEquals(listOf("a", "b"), PidaiTaskStore.due(justAfterMidnight, tasks).map { it.id })
        // 补的算昨天那次，不和今晚正常那次撞同一条收纳
        assertEquals(LocalDate(2026, 10, 19), PidaiTaskStore.dueDate(justAfterMidnight, lateDaily))
        // 到了白天就不补昨晚的了
        assertEquals(emptyList(), PidaiTaskStore.due(LocalDateTime(2026, 10, 20, 9, 0), listOf(mondayNight)).map { it.id })
    }

    @Test
    fun `要查登录后的数据时先说明，旧任务默认查不了`() {
        val context = ToolCallContext(false, emptySet())
        fun detail(extra: String) = PidaiTaskAgentTools.approvalFor("task", """{"action":"add","prompt":"看成绩","time":"08:00"$extra}""", context)!!.detail
        assertEquals(true, "登录学校系统" in detail(""","campus_data":true"""))
        assertEquals(false, "登录学校系统" in detail(""))
        val old = com.xjtu.toolbox.util.AppJson.decodeFromString(PidaiTask.serializer(), """{"id":"a","prompt":"看通知","hour":8,"minute":0}""")
        assertEquals(false, old.campusData)
    }

    @Test
    fun `取消任务的旧工具名也要用户点头`() {
        val args = """{"keyword":"通知"}"""
        assertEquals(true, PidaiTaskAgentTools.approvalFor("cancel_task", args, ToolCallContext(false, emptySet())) != null)
    }
}
