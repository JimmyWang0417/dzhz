package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.util.collapseWhitespace
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinRules
import com.xjtu.toolbox.bulletin.inboxId
import com.xjtu.toolbox.community.CommunityActivity
import com.xjtu.toolbox.community.CommunityActivityKind
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.library.URGENT_BOOKING_ACTIONS
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.lmsInstant
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notice.l10n.NoticeStrings
import com.xjtu.toolbox.notice.l10n.localizedName
import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.util.todayOnCampus
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** 我们自己的提醒转成收纳条目，调用方一行搞定。 */
object OwnInbox {
    /** @param courses 新出分的课名（可空）；门数不变的一增一删靠它区分条目 id。 */
    fun grade(newCount: Int, total: Int, courses: List<String> = emptyList()): InboxItem {
        val s = NoticeStrings.current
        val body = when {
            courses.isEmpty() -> s.ownGradeBodyEmpty(total)
            courses.size > 3 -> s.ownGradeBodyCoursesMore(courses.take(3).joinToString(s.listSeparator), total)
            else -> s.ownGradeBodyCourses(courses.joinToString(s.listSeparator), total)
        }
        return InboxItem(
            id = if (courses.isEmpty()) "grade:$total" else "grade:$total:${courses.sorted().joinToString("|").hashCode()}",
            category = InboxCategories.GRADE, source = s.ownGradeSource,
            title = s.ownGradeTitle(newCount),
            body = body,
            time = Clock.System.now().toEpochMilliseconds(), route = "jwapp_score",
        )
    }

    fun attendance(text: String): InboxItem {
        val s = NoticeStrings.current
        return InboxItem(
            id = "attendance:${todayOnCampus()}:$text", category = InboxCategories.ATTENDANCE, source = s.ownAttendanceSource,
            title = text, time = Clock.System.now().toEpochMilliseconds(), route = "new_attendance",
        )
    }

    /** 校园卡余额不足三顿饭钱（#606）。 */
    @OptIn(ExperimentalUuidApi::class)
    fun campusCardLow(detail: String, now: Instant = Clock.System.now()): InboxItem {
        val s = NoticeStrings.current
        return InboxItem(
            id = "campus_card_low:${Uuid.random()}",
            category = InboxCategories.CAMPUS_CARD,
            source = s.ownCampusCardSource,
            title = s.ownCampusCardLowTitle,
            body = detail,
            time = now.toEpochMilliseconds(),
            route = AppRoute.CampusCard.id,
        )
    }

    fun scheduleChange(text: String): InboxItem {
        val s = NoticeStrings.current
        return InboxItem(
            id = "schedule:${todayOnCampus()}:${text.hashCode()}", category = InboxCategories.SCHEDULE, source = s.ownScheduleSource,
            title = s.ownScheduleChangeTitle, body = text, time = Clock.System.now().toEpochMilliseconds(), route = "schedule",
        )
    }

    fun examChange(changeId: String, text: String, now: Instant = Clock.System.now()): InboxItem {
        val s = NoticeStrings.current
        return InboxItem(
            id = "exam_change:$changeId", category = InboxCategories.SCHEDULE, source = s.ownExamSource,
            title = s.ownExamChangeTitle, body = text, time = now.toEpochMilliseconds(), route = "schedule",
        )
    }

    /** 没写日期的用收到的时间：排序用的那个日期是跟着相邻公告估的，可能老到一进来就过了保留期。 */
    fun notice(n: Notification) = InboxItem(
        id = "notice:${n.link}", category = InboxCategories.NOTICE, source = n.source.localizedName(NoticeStrings.current),
        title = n.title,
        time = if (n.dated) com.xjtu.toolbox.util.campusEpochMsOf(kotlinx.datetime.LocalDateTime(n.date, kotlinx.datetime.LocalTime(0, 0)))
            else Clock.System.now().toEpochMilliseconds(),
        route = AppRoute.Browser(n.link).id,
    )

    /**
     * 社区里别人的回复或 @。标题用帖子标题，同一帖的多条在收纳里折成一组。
     *
     * 点开落到 App 内的那一帖（[AppRoute.CommunityPost]），不再丢给浏览器里的 github.com：
     * 社区本来就是 App 里自带的页面，跳出去等于让用户重新登录一遍 GitHub。
     * 只有编号拿不到（老数据 / 接口没给）时才退回网页。
     */
    fun community(a: CommunityActivity): InboxItem {
        val s = NoticeStrings.current
        val snippet = a.body.collapseWhitespace().take(80)
        return InboxItem(
            id = "community:${a.id}", category = InboxCategories.COMMUNITY, source = s.ownCommunitySource,
            title = a.title,
            body = if (a.kind == CommunityActivityKind.MENTION) {
                s.ownCommunityMention(a.author, snippet)
            } else {
                s.ownCommunityReply(a.author, snippet)
            },
            time = runCatching { Instant.parse(a.createdAt).toEpochMilliseconds() }.getOrElse { Clock.System.now().toEpochMilliseconds() },
            route = a.number.takeIf { it > 0 }?.let { AppRoute.CommunityPost(it).id } ?: AppRoute.Browser(a.url).id,
        )
    }

    /** 工具箱公告。时间取开始时间，没有就取 id 开头的日期（公告 id 都以发布日期开头），再没有就算现在。 */
    fun bulletin(b: Bulletin): InboxItem {
        val s = NoticeStrings.current
        val dated = BulletinRules.parseInstant(b.id.take(10))?.toEpochMilliseconds()
        return InboxItem(
            id = b.inboxId, category = InboxCategories.BULLETIN, source = s.ownBulletinSource,
            title = b.title, body = b.body, time = b.startsAt?.toEpochMilliseconds() ?: dated ?: Clock.System.now().toEpochMilliseconds(),
            route = b.url?.let { AppRoute.Browser(it).id },
        )
    }

    fun libraryUrgentAction(booking: MyBookingInfo?): String? =
        booking?.actionUrls?.keys?.firstOrNull { it in URGENT_BOOKING_ACTIONS }

    fun publishLibrary(booking: MyBookingInfo?, account: String?): String? {
        val action = libraryUrgentAction(booking)
        InboxStore.setTodos(InboxCategories.LIBRARY, listOfNotNull(action?.let { library(it, booking) }), account)
        return action
    }

    /** 图书馆座位要马上做的事（入馆签到 / 中途返回），随每次查到的预约整块替换。 */
    fun library(action: String, b: MyBookingInfo?): InboxItem {
        val s = NoticeStrings.current
        return InboxItem(
            id = "library:$action", category = InboxCategories.LIBRARY, source = s.ownLibrarySource,
            title = listOfNotNull(
                b?.seatId?.takeIf { it.isNotBlank() }?.let { s.ownLibrarySeat(it) },
                s.ownLibraryPendingAction(action),
            ).joinToString(" "),
            body = listOfNotNull(b?.area?.takeIf { it.isNotBlank() }, b?.statusText?.takeIf { it.isNotBlank() }).joinToString(" · "),
            time = Clock.System.now().toEpochMilliseconds(), route = AppRoute.Library.id,
        )
    }

    fun todo(category: String, id: String, source: String, title: String, route: String?, expiresAt: Long = 0L) =
        InboxItem(id = id, category = category, source = source, title = title, time = Clock.System.now().toEpochMilliseconds(), route = route, expiresAt = expiresAt)

    /** 思源学堂还没交、没过截止的作业和测试。截止解析不了的照样列出，不带截止（`expiresAt = 0`）。 */
    fun lmsTodos(items: List<LmsDue>): List<InboxItem> {
        val s = NoticeStrings.current
        return items
            .filter { !it.submitted }
            .map { d ->
                val deadline = runCatching { Instant.parse(d.deadline).toEpochMilliseconds() }.getOrDefault(0L)
                InboxItem(
                    id = (if (d.exam) "lms:exam:" else "lms:") + "${d.courseId}:${d.activityId}",
                    category = InboxCategories.LMS, source = d.courseName,
                    title = if (d.exam) s.ownLmsExamTitle(d.title) else d.title,
                    time = d.fetchedAt, route = AppRoute.Lms(d.courseId, d.activityId.takeUnless { d.exam }).id, expiresAt = deadline,
                    availableAt = d.startTime?.let(::lmsInstant)?.toEpochMilliseconds() ?: 0L,
                )
            }
    }
}
