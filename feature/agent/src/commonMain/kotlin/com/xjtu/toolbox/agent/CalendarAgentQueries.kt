package com.xjtu.toolbox.agent

import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.calendar.SchoolTerm
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.weekdayZh
import kotlinx.datetime.*
import kotlinx.serialization.json.JsonObject

/** 作息表与教学周来自当前账号的日程缓存。学校校历不读取系统日历。 */
class CalendarAgentQueries(
    private val cache: ScheduleCacheStore,
    private val calendar: SchoolCalendarSource,
    private val demoWeeks: Int? = null,
) {
    suspend fun query(args: JsonObject, now: LocalDateTime = nowOnCampus()): String =
        currentTime(now) + "\n\n" + schoolCalendar(args.argStr("term"), now.date)

    fun currentTime(now: LocalDateTime = nowOnCampus()): String {
        val today = now.date
        val isSummer = XjtuTime.isSummerTime(today.month.number)
        val nowMinute = now.hour * 60 + now.minute

        val currentSection = (1..11).firstOrNull { s ->
            val ct = XjtuTime.getClassTime(s, isSummer) ?: return@firstOrNull false
            nowMinute in (ct.start.hour * 60 + ct.start.minute)..(ct.end.hour * 60 + ct.end.minute)
        }
        val nextSection = (1..11).firstOrNull { s ->
            val ct = XjtuTime.getClassTime(s, isSummer) ?: return@firstOrNull false
            ct.start.hour * 60 + ct.start.minute > nowMinute
        }

        val termCode = ScheduleCache.readCurrentTerm(cache)
        val termLabel = termCode?.let { code ->
            com.xjtu.toolbox.schedule.ScheduleTermStore.officialName(
                code,
                live = emptyMap(),
                disk = com.xjtu.toolbox.schedule.ScheduleTermStore.read(cache),
            )
        }
        val start = termCode?.let { ScheduleCache.readStartDate(cache, it) }
        val weekInfo = start?.let { sd ->
            val startStr = sd.toString()
            val daysSince = sd.daysUntil(today)
            val w = com.xjtu.toolbox.schedule.TermWeeks.weekOf(sd, today)
            // 含起始日与已过天数，便于推算"整学期"区间（如校园卡整学期账单天数）
            val maxWeek = demoWeeks ?: 25
            if (w in 1..maxWeek) "第${w}周（起始 $startStr，开学至今 $daysSince 天）" else null
        }
        val weekend = today.dayOfWeek.isoDayNumber >= 6
        val weekKnown = start != null
        val outOfTerm = weekKnown && weekInfo == null

        return buildString {
            append("当前：$today ${formatTwoDigits(now.hour)}:${formatTwoDigits(now.minute)}，${weekdayZh(today.dayOfWeek.isoDayNumber)}")
            if (termCode != null) {
                append("，学期 $termCode")
                termLabel?.takeIf { it != termCode }?.let { append("（$it）") }
            }
            weekInfo?.let { append("，$it") }
            if (outOfTerm) append("，不在教学周内")
            // 作息表上的节次，不代表本人这节有课
            when {
                outOfTerm || weekend -> {}
                currentSection != null -> append("，作息：第${currentSection}节（${XjtuTime.getClassStartStr(currentSection, isSummer)} 开始）")
                nextSection != null -> append("，作息：课间，下一节第${nextSection}节 ${XjtuTime.getClassStartStr(nextSection, isSummer)}")
                else -> append("，作息：今天各节已结束")
            }
            // 今天适用的作息表：用户问「第 9 节几点」时不必再猜冬季还是夏季
            append("\n作息（${if (isSummer) "夏季，5–9 月" else "冬季，10–4 月"}）：")
            append((1..11).mapNotNull { s ->
                XjtuTime.getClassTime(s, isSummer)?.let { "$s ${it.start}–${it.end}" }
            }.joinToString("｜"))
        }
    }

    private fun nextTerm(terms: List<SchoolTerm>, today: LocalDate): String? =
        terms.filter { it.startDate > today }.minByOrNull { it.startDate }
            ?.let { "下学期 ${it.termName} ${it.startDate} 开始" }

    suspend fun nextTermNote(today: LocalDate): String = try {
        nextTerm(calendar.terms(), today)?.let { "$it。" }.orEmpty()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException || e is AccountSwitchedFailure) throw e
        ""
    }

    suspend fun schoolCalendar(term: String?, today: LocalDate = nowOnCampus().date): String {
        return try {
            val terms = calendar.terms()
            if (terms.isEmpty()) return ToolReply.empty("school_calendar")
            val selected = if (term.isNullOrBlank()) {
                if (demoWeeks != null) {
                    terms[com.xjtu.toolbox.calendar.defaultTermIndex(terms, today)]
                } else {
                    terms.firstOrNull { today in it.startDate..it.endDate }
                        ?: terms.lastOrNull { it.startDate <= today }
                        ?: terms.last()
                }
            } else {
                terms.firstOrNull {
                    it.id.contains(term, ignoreCase = true) ||
                        it.termName.contains(term, ignoreCase = true) ||
                        it.yearName.contains(term, ignoreCase = true)
                } ?: return ToolReply.notFound("term", term, terms.takeLast(6).map { it.termName })
            }
            val week = selected.currentWeek(today)
            buildString {
                append("${selected.termName}校历：\n")
                append("• 学期：${selected.startDate} 至 ${selected.endDate}，共${selected.totalWeeks}周")
                if (week > 0) append("；今天是第${week}周")
                else if (term.isNullOrBlank()) {
                    append("；今天（$today）不在学期内")
                    nextTerm(terms, today)?.let { append("；$it") }
                }
                append("\n")
                if (selected.events.isEmpty()) {
                    append("重要事件：无")
                } else {
                    append("重要事件：\n")
                    selected.events.forEach { event ->
                        append("• ${event.name}：${event.startDate}")
                        if (event.endDate != event.startDate) append(" 至 ${event.endDate}")
                        if (event.days > 0) append("（${event.days}天）")
                        if (event.remark.isNotBlank()) append("；${event.remark}")
                        append("\n")
                    }
                }
            }.trimEnd()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is AccountSwitchedFailure) throw e
            ToolReply.failed("get_calendar", null)
        }
    }
}
