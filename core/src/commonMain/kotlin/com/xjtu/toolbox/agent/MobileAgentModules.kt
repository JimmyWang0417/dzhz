package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.bus.BusAgentTools
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.campusmap.CampusMapAgentTools
import com.xjtu.toolbox.degree.DegreeAgentTools
import com.xjtu.toolbox.degree.DegreeConfirmations
import com.xjtu.toolbox.degree.DegreeSource
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.schedule.CustomCourseConflicts
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.MAX_SECTIONS
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.venue.VenueAgentTools
import com.xjtu.toolbox.venue.VenueSource
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock

/** Feature tools are registered once. Each mobile host supplies its session-bound data sources. */
fun mobileAgentModules(
    bus: BusSource,
    degree: DegreeSource?,
    accountId: String,
    current: () -> Boolean,
    locate: (suspend () -> Pair<Double, Double>?)? = null,
    venue: (suspend () -> VenueSource)? = null,
    venueLoginFailure: (Exception) -> String = { ToolReply.loginFailed("场馆预订", "connection", it.message?.take(60)) }, // l10n-ignore — 小岱工具和上下文协议
    isVenueLoginFailure: (Exception) -> Boolean = { false },
): List<AgentTools> = buildList {
    add(BusAgentTools(bus))
    // Without an explicit location provider the catalog requires a named origin and omits my_location.
    add(CampusMapAgentTools(locate))
    if (degree != null) {
        add(DegreeAgentTools(degree, current) { DegreeConfirmations.loadForAccount(accountId) })
    }
    if (venue != null) {
        add(
            VenueAgentTools(
                source = {
                    if (!current()) throw StaleSessionOperation()
                    venue()
                },
                loginFailure = { error ->
                    if (error is SessionExpiredFailure || error is AccountSwitchedFailure) throw error
                    if (!current()) throw StaleSessionOperation()
                    venueLoginFailure(error)
                },
                isLoginFailure = isVenueLoginFailure,
            ),
        )
    }
}

/** 共享的 `add_schedule_event` 执行逻辑：校验参数、基于 [agentScheduleEventPlan] 生成候选日程、检查正式课与自建日程冲突后写入。 */
suspend fun mobileAddScheduleEvent(
    args: JsonObject,
    accountId: String,
    cache: ScheduleCacheStore,
    customCourses: CustomCourseStore,
    current: () -> Boolean,
    ensureSchedule: (suspend () -> String?)? = null,
    onAdded: () -> Unit = {},
    summerNow: Boolean = XjtuTime.isSummerTime(),
    createdAt: Long = Clock.System.now().toEpochMilliseconds(),
): String {
    if (!current()) throw StaleSessionOperation()
    val input = when (val parsed = parseAgentScheduleEventInput(args)) {
        is ScheduleEventInput.Invalid -> return parsed.reply
        is ScheduleEventInput.Valid -> parsed
    }
    ensureSchedule?.invoke()?.let { return it }
    if (!current()) throw StaleSessionOperation()
    val termCode = ScheduleCache.readCurrentTerm(cache)
        ?: return ToolReply.failed("add_schedule_event", "no_term_code")
    val termStart = ScheduleCache.readStartDate(cache, termCode)
        ?: return ToolReply.failed("add_schedule_event", "no_term_start_date")
    val plan = when (val candidate = agentScheduleEventPlan(
        accountId = accountId,
        termCode = termCode,
        termStart = termStart,
        day = input.date,
        title = input.title,
        startMinute = input.startMinute,
        endMinute = input.endMinute,
        location = input.location,
        note = input.note,
        weeks = input.weeks,
        summerNow = summerNow,
        createdAt = createdAt,
    )) {
        is AgentScheduleEventPlan.Invalid -> return candidate.reply
        is AgentScheduleEventPlan.Ready -> candidate
    }
    val entity = plan.event
    val conflicts = mutableListOf<String>()
    customCourses.getConflicts(accountId, termCode, entity.dayOfWeek, 1, MAX_SECTIONS)
        .filter { CustomCourseConflicts.conflicts(entity.toCourseItem(), it.toCourseItem(), sameTerm = entity.termCode == it.termCode) }
        .forEach { other ->
            val shared = CustomCourseConflicts.sharedWeeks(entity.weekBits, other.weekBits)
            conflicts += "${other.courseName}（自建，${CustomCourseConflicts.describeWeeks(shared)}）" // l10n-ignore — 小岱工具和上下文协议
        }
    val official = ScheduleCache.readCourses(cache, termCode, rememberCourseNames = false).orEmpty()
    official.filter(plan::overlapsOfficialTime).forEach { course ->
        val shared = CustomCourseConflicts.sharedWeeks(entity.weekBits, course.weekBits)
        if (shared.isNotEmpty()) {
            conflicts += "${course.courseName}（课程，${CustomCourseConflicts.describeWeeks(shared)}）" // l10n-ignore — 小岱工具和上下文协议
        }
    }
    if (conflicts.isNotEmpty() && !input.force) {
        return "error: conflict; not_added: true; with: ${conflicts.joinToString("；")}; retry_with: force=true"
    }
    if (!current()) throw StaleSessionOperation()
    return try {
        customCourses.insert(entity)
        if (current()) onAdded()
        val timeText = "${formatTwoDigits(input.startMinute / 60)}:${formatTwoDigits(input.startMinute % 60)}-" +
            "${formatTwoDigits(input.endMinute / 60)}:${formatTwoDigits(input.endMinute % 60)}"
        "ok: added; term: $termCode; title: ${input.title}; weekday: ${entity.dayOfWeek}; " +
            "time: $timeText; weeks: ${CustomCourseConflicts.describeWeeks(plan.weeks)}" +
            if (conflicts.isNotEmpty()) "; overlaps_kept: ${conflicts.joinToString("；")}" else ""
    } catch (e: Exception) {
        if (e is CancellationException || e is SessionExpiredFailure || e is AccountSwitchedFailure) throw e
        ToolReply.failed("add_schedule_event", e.message)
    }
}
