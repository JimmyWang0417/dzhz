package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.weekdayZh
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** 截止时间的解析与剩余时间的措辞。 */
fun LmsActivity.deadlineInstant(): Instant? {
    val raw = deadline?.takeIf { it.isNotBlank() } ?: endTime?.takeIf { it.isNotBlank() } ?: return null
    return runCatching { Instant.parse(stripZoneName(raw)) }.getOrNull()
}

/** 解析一条上游时间串（不挑 deadline / endTime）。 */
fun lmsInstant(raw: String): Instant? = runCatching { Instant.parse(stripZoneName(raw)) }.getOrNull()

/** `ZonedDateTime.parse` 认 `2026-09-14T00:00:00+08:00[Asia/Shanghai]` 这种带时区名的形状， ISO 的 `Instant.parse` 不认（它只认到偏移量）。 */
private fun stripZoneName(raw: String): String {
    val text = raw.trim()
    val bracket = text.indexOf('[')
    return if (bracket > 0) text.substring(0, bracket) else text
}

/** 截止的口语说法：今天 / 明天 / 周几（一周内）/ M/d，后跟 HH:mm。 */
fun dueLabel(due: Instant, now: Instant = Clock.System.now()): String {
    val at = campusDateTimeOf(due.toEpochMilliseconds())
    val day = when (campusDateTimeOf(now.toEpochMilliseconds()).date.daysUntil(at.date)) {
        0 -> "今天"
        1 -> "明天"
        in 2..6 -> weekdayZh(at.date.dayOfWeek.isoDayNumber)
        else -> "${at.month.number}/${at.day}"
    }
    return "$day ${minuteOfDayText(at.hour * 60 + at.minute)}"
}

/** 剩余时间的措辞：不到一小时说「不到 1 小时」，够一天说「剩 N 天 M 小时」，不够一天说「剩 N 小时」。 */
fun remaining(now: Instant, deadline: Instant): String {
    val totalMinutes = (deadline - now).inWholeMinutes
    if (totalMinutes < 60) return "不到 1 小时"
    val days = totalMinutes / (60 * 24)
    val hours = (totalMinutes / 60) % 24
    return when {
        days <= 0 -> "剩 $hours 小时"
        hours <= 0 -> "剩 $days 天"
        else -> "剩 $days 天 $hours 小时"
    }
}
