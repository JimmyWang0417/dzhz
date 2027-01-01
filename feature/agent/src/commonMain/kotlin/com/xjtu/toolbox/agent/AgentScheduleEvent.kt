package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.CustomCourseConflicts
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.MAX_SECTIONS
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock

private const val LAST_MINUTE = 24 * 60 - 1
private val CLOCK = Regex("""(\d{1,2})[:：](\d{2})""")

/**
 * 往本 App 的日程里加一条（和日程页「添加日程」同一张表），只加进当前学期。
 *
 * 写入前查冲突：正式课表（缓存）和已有的自建日程都算，周次、星期、时间三样都重叠才算撞。
 * 撞了默认不写，把冲突列给模型，由它问过用户再带 force 重试：日程页手动添加时也是先弹「时间冲突」让人选。
 *
 * [loadSchedule] 在本机还没有课表时补取，返回给模型看的原因，null 表示已经就绪；[current] 见 [checkAgentTurn]；
 * [onAdded] 交出写进去的那条。
 */
suspend fun agentAddScheduleEvent(
    args: JsonObject,
    accountId: String,
    cache: ScheduleCacheStore,
    store: CustomCourseStore,
    loadSchedule: suspend () -> String?,
    current: () -> Boolean = { true },
    onAdded: suspend (CustomCourse) -> Unit = {},
): String {
    val title = args.argStr("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return ToolReply.missing("title")
    val day = args.argStr("date")?.trim()?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?: return ToolReply.badFormat("date", "yyyy-MM-dd")
    val start = minuteOf(args.argStr("start")) ?: return ToolReply.badFormat("start", "HH:mm")
    val endText = args.argStr("end")?.trim().orEmpty()
    val end = if (endText.isEmpty()) start + 60 else minuteOf(endText) ?: return ToolReply.badFormat("end", "HH:mm")
    if (end !in start + 1..LAST_MINUTE) return ToolReply.outOfRange("end", "> start，且不跨天")

    if (!ScheduleCache.isReady(cache, null)) loadSchedule()?.let { return it }
    val term = ScheduleCache.readCurrentTerm(cache) ?: return ToolReply.failed("add_schedule_event", "no_term_code")
    val termStart = ScheduleCache.readStartDate(cache, term) ?: return ToolReply.failed("add_schedule_event", "no_term_start_date")
    val plan = when (val made = agentScheduleEventPlan(
        accountId = accountId, termCode = term, termStart = termStart, day = day,
        title = title, startMinute = start, endMinute = end,
        location = args.argStr("location"), note = args.argStr("note"), weeks = args.argStr("weeks"),
        summerNow = XjtuTime.isSummerTime(todayOnCampus().month.number),
        createdAt = Clock.System.now().toEpochMilliseconds(),
    )) {
        is AgentScheduleEventPlan.Invalid -> return made.reply
        is AgentScheduleEventPlan.Ready -> made
    }
    val conflicts = conflictsOf(plan, cache, store)
    if (conflicts.isNotEmpty() && args.argBool("force") != true) {
        return "error: conflict; not_added: true; with: ${conflicts.joinToString("；")}; retry_with: force=true"
    }
    checkAgentTurn(current)
    onAdded(plan.event.copy(id = store.insert(plan.event)))
    return "ok: added; term: $term; title: $title; weekday: ${plan.event.dayOfWeek}; " +
        "time: ${minuteOfDayText(start)}-${minuteOfDayText(end)}; " +
        "weeks: ${weeksText(plan.weeks.sorted())}" +
        if (conflicts.isEmpty()) "" else "; overlaps_kept: ${conflicts.joinToString("；")}"
}

private suspend fun conflictsOf(plan: AgentScheduleEventPlan.Ready, cache: ScheduleCacheStore, store: CustomCourseStore): List<String> {
    val event = plan.event
    fun shared(weekBits: String) = CustomCourseConflicts.sharedWeeks(event.weekBits, weekBits)
    val own = store.getConflicts(event.accountId, event.termCode, event.dayOfWeek, 1, MAX_SECTIONS)
        .filter { CustomCourseConflicts.conflicts(event.toCourseItem(), it.toCourseItem(), sameTerm = true) }
        .map { "${it.courseName}（自建，${weeksText(shared(it.weekBits))}）" }
    // 正式课按真实上课时刻比：夏季 / 冬季作息按日程那天所在月份
    val official = ScheduleCache.readCourses(cache, event.termCode).orEmpty()
        .filter { plan.overlapsOfficialTime(it) && shared(it.weekBits).isNotEmpty() }
        .map { "${it.courseName}（课程，${weeksText(shared(it.weekBits))}）" }
    return own + official
}

private fun minuteOf(text: String?): Int? {
    val (hour, minute) = CLOCK.matchEntire(text?.trim().orEmpty())?.destructured ?: return null
    return (hour.toInt() * 60 + minute.toInt()).takeIf { hour.toInt() < 24 && minute.toInt() < 60 }
}

/** 连续的周合并成区间，如「第 3–5、8 周」。 */
private fun weeksText(weeks: List<Int>): String = "第 ${TermWeeks.formatRanges(weeks, sep = "、", dash = "–")} 周"
