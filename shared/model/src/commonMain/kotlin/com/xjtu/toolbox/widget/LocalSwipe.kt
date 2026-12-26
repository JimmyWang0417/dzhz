package com.xjtu.toolbox.widget

import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.attendance.AttendanceStream

/** 一条本机记下的刷卡事实（学校那边刷上了，但考勤结果还没结算）。 */
data class LocalSwipe(
    /** 距 00:00 的分钟，用来和课表时间窗比。 */
    val minuteOfDay: Int,
    val location: String = "",
) {
    /** `14:14`，直接画在卡片上。 */
    val clock: String = minuteOfDayText(minuteOfDay)

    companion object {
        /** 学校写成 `2026/11/18`、`2026-11-18T14:14:37` 也按 `2026-11-18 14:14:37` 认。 */
        private fun plain(collectTime: String) = collectTime.trim().replace('T', ' ').replace('/', '-')

        fun minuteOfDay(collectTime: String): Int? {
            val text = plain(collectTime)
            val time = text.substringAfter(' ', "").ifBlank { text.substringBefore(' ') }
            val parts = time.split(':')
            val hour = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
            val minute = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: return null
            if (hour !in 0..23 || minute !in 0..59) return null
            return hour * 60 + minute
        }

        fun latest(streams: List<AttendanceStream>, day: String, singleDay: Boolean): LocalSwipe? =
            streams.asSequence().filter { row ->
                row.effective && plain(row.collectTime).let { it.startsWith("$day ") || singleDay && ' ' !in it }
            }.mapNotNull { row ->
                minuteOfDay(row.collectTime)?.let { LocalSwipe(it, row.location) to plain(row.collectTime) }
            }.maxWithOrNull(compareBy({ it.first.minuteOfDay }, { it.second }))?.first
    }
}
