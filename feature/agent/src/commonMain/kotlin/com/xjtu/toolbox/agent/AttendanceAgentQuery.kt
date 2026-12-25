package com.xjtu.toolbox.agent

import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 只读考勤流水。学期信息允许缺失，取消、会话过期及切号均不可继续或读取旧缓存。 */
object AttendanceAgentQuery {
    private const val CACHE = "agent_attendance"

    suspend fun query(
        source: AttendanceSource,
        cache: ScheduleCacheStore,
        limit: Int,
        current: () -> Boolean = { true },
    ): ScheduleAgentResult {
        val context = currentCoroutineContext()
        fun checkOwner() {
            context.ensureActive()
            if (!current()) throw StaleSessionOperation()
        }
        fun checkFailure(e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
            checkOwner()
        }
        checkOwner()
        val count = limit.coerceIn(1, 200)
        var scope = "limit=$count"
        return try {
            val term = try {
                source.getTermBh()
            } catch (e: Exception) {
                checkFailure(e)
                null
            }
            checkOwner()
            if (term != null) scope += ";term=$term"
            val start = if (term == null) null else try {
                source.getTermList().firstOrNull { it.bh == term }?.startDate
            } catch (e: Exception) {
                checkFailure(e)
                null
            }
            checkOwner()
            val all = source.getWaterRecords(termBh = term, startDate = start.orEmpty())
            checkOwner()
            val records = all.take(count)
            val text = if (records.isEmpty()) ToolReply.empty("attendance") else attendanceText(all, records)
            checkOwner()
            cache.saveAgentReply(CACHE, scope, text)
            checkOwner()
            ScheduleAgentResult(text, if (records.isEmpty()) null else AttendanceWidget(records))
        } catch (e: Exception) {
            checkFailure(e)
            val text = cache.previousAgentReply(CACHE, scope, "get_attendance")
            checkOwner()
            ScheduleAgentResult(text)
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
