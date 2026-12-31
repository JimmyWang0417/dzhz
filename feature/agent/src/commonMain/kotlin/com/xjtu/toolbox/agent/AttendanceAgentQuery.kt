package com.xjtu.toolbox.agent

import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.schedule.ScheduleCacheStore

/** 只读考勤流水。学期信息允许缺失。 */
object AttendanceAgentQuery {
    private const val CACHE = "agent_attendance"

    suspend fun query(
        source: AttendanceSource,
        cache: ScheduleCacheStore,
        limit: Int,
        current: () -> Boolean = { true },
    ): ScheduleAgentResult {
        val count = limit.coerceIn(1, 200)
        val scope = "limit=$count"
        return agentLiveQuery(
            current,
            read = {
                val term = optionalRead { source.getTermBh() }
                val start = term?.let { bh -> optionalRead { source.getTermList().firstOrNull { it.bh == bh }?.startDate } }
                source.getWaterRecords(termBh = term, startDate = start.orEmpty())
            },
            onFailure = { ScheduleAgentResult(cache.previousAgentReply(CACHE, scope, "get_attendance", it)) },
        ) { all ->
            val records = all.take(count)
            val text = if (records.isEmpty()) ToolReply.empty("attendance") else attendanceText(all, records)
            cache.saveAgentReply(CACHE, scope, text)
            ScheduleAgentResult(text, if (records.isEmpty()) null else AttendanceWidget(records))
        }
    }

    /** 统计按本学期全部记录算（不受 limit 影响），「这学期迟到几次」「高数缺了几次」直接看这里；再列最近几条。 */
    private fun attendanceText(
        all: List<AttendanceWaterRecord>,
        records: List<AttendanceWaterRecord>,
    ): String = buildString {
        fun counts(list: List<AttendanceWaterRecord>) =
            list.groupingBy { it.status.displayName }.eachCount().entries.sortedByDescending { it.value }
                .joinToString("，") { "${it.key} ${it.value}" }
        append("本学期 ${all.size} 条｜${counts(all)}\n")
        append("按课程：\n")
        all.groupBy { it.courseName }.entries.sortedByDescending { it.value.size }.forEach { (course, list) ->
            append("• $course｜${counts(list)}\n")
        }
        append("最近 ${records.size} 条" + (if (all.size > records.size) "（shown: ${records.size}/${all.size}）" else "") + "：\n")
        records.forEach { r ->
            append("${r.courseName}｜${r.date} ${r.startTime}–${r.endTime}节｜${r.status.displayName}")
            if (r.location.isNotBlank()) append("｜${r.location}")
            append("\n")
        }
    }
}
