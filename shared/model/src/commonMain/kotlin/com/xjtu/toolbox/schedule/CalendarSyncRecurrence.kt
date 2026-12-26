package com.xjtu.toolbox.schedule

import kotlinx.serialization.Serializable

/** 课表同步只会生成有限次的每周或隔周事件，首次上课也计入 [count]。 */
@Serializable
data class CalendarSyncRecurrence(val intervalWeeks: Int, val count: Int) {
    init {
        require(intervalWeeks in 1..2 && count in 2..53)
    }

    val rule: String get() = "FREQ=WEEKLY;INTERVAL=$intervalWeeks;COUNT=$count;WKST=MO"

    companion object {
        private val weekly = Regex("FREQ=WEEKLY;INTERVAL=([12]);COUNT=([1-9][0-9]?);WKST=MO")

        /** 未知规则可能由用户编辑过，不忽略筛选条件或补默认值。 */
        fun parse(rule: String): CalendarSyncRecurrence? {
            val (interval, count) = weekly.matchEntire(rule)?.destructured ?: return null
            val times = count.toInt().takeIf { it in 2..53 } ?: return null
            return CalendarSyncRecurrence(interval.toInt(), times)
        }
    }
}

private const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L

// class:学期:周次:星期:起始节次:编码后的课号（缺课号时为课程名）
private val timetableSlot = Regex("class:([^:]+):([1-9][0-9]?):([1-7]:[1-9][0-9]?:[^:]+)")

/** 只返回可以逐次还原的连续等差段。未分组的课次沿用原单次日程。 */
internal fun recurringTimetableSlots(
    entries: List<Pair<String, CalendarSyncFields>>,
    anchors: Set<String> = emptySet(),
): List<List<String>> {
    val groups = mutableMapOf<Pair<String, CalendarSyncFields>, MutableList<Pair<Int, String>>>()
    for ((slot, fields) in entries.sortedBy { it.second.startMs }) {
        val (term, weekText, identity) = timetableSlot.matchEntire(slot)?.destructured ?: continue
        val week = weekText.toInt()
        if (week !in 1..53) continue
        // 起止时间都折回第一周。夏季作息、调休或节长变化会分开，其他字段也必须完全相同。
        val shift = (week - 1) * WEEK_MS
        val firstWeek = fields.copy(startMs = fields.startMs - shift, endMs = fields.endMs - shift)
        groups.getOrPut("$term:$identity" to firstWeek) { mutableListOf() }.add(week to slot)
    }

    return buildList {
        for (rows in groups.values) {
            var start = 0
            while (start < rows.lastIndex) {
                val step = rows[start + 1].first - rows[start].first
                if (step !in 1..2 || rows[start + 1].second in anchors) {
                    start++
                    continue
                }
                var end = start + 2
                while (end < rows.size && rows[end].second !in anchors &&
                    rows[end].first - rows[end - 1].first == step) end++
                add(rows.subList(start, end).map { it.second })
                start = end
            }
        }
    }
}
