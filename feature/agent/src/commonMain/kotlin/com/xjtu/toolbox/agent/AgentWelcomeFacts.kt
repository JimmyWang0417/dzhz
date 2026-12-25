package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.HolidaySource
import com.xjtu.toolbox.widget.BalanceCardStore
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.XjtuTime
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus

/** 仅供首屏展示。按学校作息与自建日程的实际分钟筛选未开始的课。 */
fun localWelcomeFacts(
    now: LocalDateTime,
    agenda: TermAgenda?,
    chatter: ChatterFacts,
    exam: ExamCountdown.Next?,
    balance: Float,
    todaySpend: Float,
): WelcomeFacts {
    fun on(date: LocalDate) = if (agenda?.start == null) emptyList() else
        agenda.coursesOn(date).distinctBy { Triple(it.courseName, it.startSection, it.location) }
    val minute = now.hour * 60 + now.minute
    val summer = XjtuTime.isSummerTime(now.month.ordinal + 1)
    val upcoming = on(now.date).filter { it.clockMinutes(summer).first > minute }
    return WelcomeFacts(
        chatter = chatter,
        nextToday = upcoming.firstOrNull(),
        todayLeft = upcoming.size,
        tomorrow = on(now.date.plus(1, DateTimeUnit.DAY)),
        exam = exam,
        balance = balance,
        todaySpend = todaySpend,
    )
}

fun nextWelcomeHoliday(holidayAtOffset: (Int) -> String?): Pair<String, Int>? =
    (1..14).firstNotNullOfOrNull { d ->
        val name = holidayAtOffset(d) ?: return@firstNotNullOfOrNull null
        if (holidayAtOffset(d - 1) == name) null else name to d
    }

/** 本地缓存读完前可能已经切号，旧页面不能拿到快照。 */
inline fun guardedWelcomeFacts(current: () -> Boolean, read: () -> WelcomeFacts): WelcomeFacts {
    if (!current()) return WelcomeFacts()
    return try {
        read().takeIf { current() } ?: WelcomeFacts()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        WelcomeFacts()
    }
}

/** Reuse the schedule page's committed cache. No session restore or network reads. */
suspend fun cachedWelcomeFacts(
    now: LocalDateTime,
    accountId: String,
    cache: ScheduleCacheStore,
    custom: CustomCourseStore,
    holidaySource: HolidaySource,
    current: () -> Boolean,
): WelcomeFacts = guardedWelcomeFacts(current) {
    val holidays = holidaySource.peekCached(cache)
    val agenda = TermAgenda.load(cache, custom, accountId, holidays, rememberCourseNames = false)
    val exams = agenda?.let { ScheduleCache.readExams(cache, it.termCode) }.orEmpty()
    val card = BalanceCardStore(accountId).current(now.date)
    localWelcomeFacts(
        now, agenda,
        chatter = ChatterFacts(
            todayHoliday = holidays[now.date],
            nextHoliday = nextWelcomeHoliday { holidays[now.date.plus(it, DateTimeUnit.DAY)] },
        ),
        exam = ExamCountdown.next(exams, now),
        balance = card.balance,
        todaySpend = card.todaySpend,
    )
}
