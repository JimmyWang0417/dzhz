package com.xjtu.toolbox.agent

import io.ktor.http.parseUrl
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.TermAgenda
import kotlinx.datetime.LocalDateTime

/**
 * Pure mapping from locally cached KMP state into [ProactiveSignals].
 * Never triggers network requests or campus logins.
 */
object ProactiveSignalsMapper {
    private const val FRESH_WINDOW_MS = 24 * 60 * 60 * 1000L
    private const val LIBRARY_TODO_PREFIX = "library:"
    private const val NOTICE_ID_PREFIX = "notice:"

    data class Snapshot(
        val signals: ProactiveSignals,
        val gradeIds: Set<String> = emptySet(),
        val noticeId: String? = null,
        val attendanceId: String? = null,
        val couponId: String? = null,
        val libraryId: String? = null,
    )

    fun map(
        now: LocalDateTime,
        nowMs: Long,
        agenda: TermAgenda?,
        exams: List<ExamItem>,
        balance: Double?,
        nextCourseName: String?,
        minutesToClass: Long?,
        scheduleChange: String?,
        inbox: InboxData,
        consumedIds: Set<String>,
        libraryActionOverride: String? = null,
    ): Snapshot {
        fun unreadFresh(category: String): List<InboxItem> = inbox.messages
            .asSequence()
            .filter { item ->
                item.category == category &&
                    item.id !in inbox.readAt &&
                    item.id !in inbox.cleared &&
                    item.id !in consumedIds &&
                    (item.time <= 0L || nowMs - item.time < FRESH_WINDOW_MS)
            }
            .sortedByDescending { it.time }
            .toList()

        val grades = unreadFresh(InboxCategories.GRADE)
        val notices = unreadFresh(InboxCategories.NOTICE)
        val latestNotice = notices.firstOrNull()
        val latestNoticeLink = latestNotice?.let { item ->
            browserUrlOf(item.route)
                ?: item.id.removePrefix(NOTICE_ID_PREFIX).takeIf { item.id.startsWith(NOTICE_ID_PREFIX) && it.isNotBlank() }
        }
        val latestNoticeSource = latestNotice?.let { item ->
            NotificationSource.entries.firstOrNull { src ->
                src.name == item.source || item.source.contains(src.displayName)
            } ?: latestNoticeLink?.let { link ->
                // OwnInbox stores a localized label. The official site host survives locale changes.
                val host = parseUrl(link)?.host
                NotificationSource.entries.firstOrNull { it.baseUrl.substringAfter("://").substringBefore('/') == host }
            }
        }

        val attendance = unreadFresh(InboxCategories.ATTENDANCE).firstOrNull()
        val couponTodo = inbox.todos[InboxCategories.COUPON]
            .orEmpty()
            .firstOrNull { it.id !in inbox.ignored && it.id !in consumedIds }
        val libraryTodo = inbox.todos[InboxCategories.LIBRARY]
            .orEmpty()
            .firstOrNull {
                it.id.startsWith(LIBRARY_TODO_PREFIX) && it.id.removePrefix(LIBRARY_TODO_PREFIX).isNotBlank() &&
                    it.id !in inbox.ignored && it.id !in consumedIds
            }

        val libraryAction = libraryActionOverride?.takeIf { it.isNotBlank() }
            ?: libraryTodo?.id?.removePrefix(LIBRARY_TODO_PREFIX)?.takeIf { it.isNotBlank() }

        val validBalance = balance?.takeIf { it >= 0.0 }
        val signals = ProactiveSignals(
            balance = validBalance,
            nextCourseName = nextCourseName,
            minutesToClass = minutesToClass,
            newGradeCount = grades.size,
            latestNotice = latestNotice?.title,
            latestNoticeLink = latestNoticeLink,
            latestNoticeSource = latestNoticeSource,
            libraryPendingAction = libraryAction,
            examCountdown = ExamCountdown.next(exams, now),
            scheduleChange = scheduleChange,
            attendanceAlert = attendance?.title,
            couponAlert = couponTodo?.title,
            inClass = AgentNowFacts.classNow(now, agenda) != null,
            examToday = ExamCountdown.anyOn(exams, now.date),
        )
        return Snapshot(
            signals = signals,
            gradeIds = grades.mapTo(LinkedHashSet()) { it.id },
            noticeId = latestNotice?.id,
            attendanceId = attendance?.id,
            couponId = couponTodo?.id,
            libraryId = libraryTodo?.id,
        )
    }

    /** Extract the target browser URL from an [AppRoute.Browser] route string, if present. */
    fun browserUrlOf(route: String?): String? =
        route?.let(::appRouteOf)?.let { it as? AppRoute.Browser }?.url?.takeIf { it.isNotBlank() }
}
