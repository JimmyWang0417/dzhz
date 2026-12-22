package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.CalendarAgentQueries
import com.xjtu.toolbox.agent.ReviewedCalendarNote
import com.xjtu.toolbox.agent.ScheduleAgentQueries
import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.agent.cachedScheduleLmsLinks
import com.xjtu.toolbox.schedule.MobileScheduleRouter
import com.xjtu.toolbox.schedule.ensureScheduleCache
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.error.AccountSwitchedFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** 课表读日程页缓存，考试沿用当前账号的非交互教务源。 */
internal suspend fun PhoneScheduleHost.agentScheduleQuery(name: String, args: JsonObject, foreground: () -> Any?): ScheduleAgentResult =
    withContext(Dispatchers.IO) {
        val current = captureSession()
        val calendar = ReviewedCalendarNote(
            PhoneCalendar.preferences, current, foreground, { PhoneCalendar.changes.value },
            PhoneCalendar::readScope, ::systemCalendarEvents,
        ) { term -> customCourses.getByTerm(accountId, term) }
        val result = ScheduleAgentQueries(
            systemCalendarNote = calendar::read,
            cache = screenCache,
            custom = { term -> customCourses.getByTerm(accountId, term) },
            readHolidays = { holidays.peekCached(screenCache) },
            changes = { term -> MobileScheduleRouter.changeEvents(term, accountId) },
            lmsLinks = { cachedScheduleLmsLinks(screenCache, accountId, current) },
            nextTermNote = { day ->
                if (current() && isOnline()) CalendarAgentQueries(screenCache, publicFeeds.calendar).nextTermNote(day)
                else ""
            },
            loadMissing = { term ->
                val api = source ?: throw StaleSessionOperation()
                if (!current()) throw StaleSessionOperation()
                if (isOnline()) {
                    try {
                        ensureScheduleCache(
                            screenCache, api, term, studentId = accountId, isCurrent = current,
                            fetchCourses = { fetchSchedule(api, it, userInitiated = false).courses },
                            holidays = { holidays.peekCached(screenCache) },
                        )
                    } catch (e: Exception) {
                        if (e is CancellationException || e is AccountSwitchedFailure) throw e
                        // 离线或部分同步时仍允许读取已有的历史学期概览。
                    }
                }
                if (!current()) throw StaleSessionOperation()
                null
            },
        ).query(name, args, examSource = source, isOnline = ::isOnline) { isLoggedIn && current() }
        calendar.protect(result)
    }
