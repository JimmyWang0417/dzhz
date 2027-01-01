package com.xjtu.toolbox.home

import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.emptyroom.StudySeat
import com.xjtu.toolbox.emptyroom.StudySeatRules
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.util.CampusTimeZone
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toLocalDateTime

/** 头部小行、展开面板里的一件事。 */
sealed interface HeadItem {
    /** 待办；[at] 是截止时刻，没有截止时间为 null。 */
    data class Todo(val item: InboxItem, val at: LocalDateTime?) : HeadItem

    /** 考试；[HomeExam.startAt] 只有日期没有钟点时按当天零点算。 */
    data class Exam(val exam: HomeExam) : HeadItem
    data class Notice(val bulletin: Bulletin, val urgent: Boolean) : HeadItem

    /** 饭点、空堂这类顺带一提的建议，不算一件事。[care] 是关心的那几句里的哪一种。 */
    data class Hint(val text: String, val care: CareKind? = null) : HeadItem

    /** 问一次怎么称呼用户；[suggestion] 是建议的叫法，没有为 null。 */
    data class AskName(val suggestion: String?) : HeadItem

    /** 小贴士的内容由界面自己取，这里只说「该它出场了」。 */
    data object Tip : HeadItem

    /** 两周没课，也没有任何待办、公告、提示。 */
    data object Empty : HeadItem
}

/** 最近一场考试。[hasClock] 为 false 时教务只给了日期。 */
data class HomeExam(
    val title: String,
    val startAt: LocalDateTime,
    val hasClock: Boolean,
    /** 「还有 3 天」「近 7 天 2 场」。 */
    val label: String,
    /** 考场与座号。 */
    val place: String? = null,
    /** 开考时的天气，前一晚才有。 */
    val weather: String? = null,
)

/**
 * 头部要显示的全部内容：大卡 [lead]、它下面一行 [line]、展开后的 [rest]。
 * [lead] 为 null 时没有带时间的事可说：[line] 自己当主角，卡片跟着变矮，不拿一张大卡讲「没有安排」。
 * [more] 是大卡和小行都没露出来的件数。
 */
data class HomeHeadline(
    val lead: HomeNextUp?,
    val line: HeadItem?,
    val rest: List<HeadItem>,
    val more: Int,
)

/**
 * 头部的取舍（纯规则，不碰界面）：
 * - 大卡给最先到的那一件：课和日程、待办截止、考试、自习的教室有课按时间比；登录、同步这类提示不让。
 * - 小行只露一条，按重要公告 → 今天截止或明天以内的考试 → 关心的话 → 顺带提示 → 其余待办和考试 → 问称呼 → 普通公告 → 小贴士挑。
 */
object HomeHeadlines {

    fun of(
        scheduled: HomeNextUp?,
        todos: List<InboxItem>,
        exam: HomeExam?,
        notices: List<Bulletin>,
        hint: String?,
        hasTip: Boolean,
        now: LocalDateTime,
        /** 「我坐这儿」标的教室。 */
        seat: StudySeat? = null,
        askName: HeadItem.AskName? = null,
        care: CareKind? = null,
    ): HomeHeadline {
        val exams = listOfNotNull(exam)
        val timedTodos = todos.map { HeadItem.Todo(it, it.deadline()) }
        val dueTodo = timedTodos.filter { it.at != null && it.at > now }.minByOrNull { requireNotNull(it.at) }
        val dueLead = HomeHero.dueLead(scheduled, dueTodo?.item, now)
        val examLead = examLead(scheduled, exam, now)
        val lead = listOfNotNull(dueLead, examLead, seatLead(scheduled, seat, now)).minByOrNull { requireNotNull(it.startAt) }
            ?: scheduled?.takeIf { it.title != HomeHero.NOTHING_TITLE }

        val leadTodo = dueTodo?.takeIf { lead === dueLead && dueLead != null }
        val leadExam = exam?.takeIf { lead === examLead && examLead != null }
        val (urgent, routine) = HomeHero.splitNotices(notices)
        val dated = (timedTodos.filter { it != leadTodo } + exams.filter { it != leadExam }.map { HeadItem.Exam(it) })
            .sortedBy { it.sortKey() }
        val rest = urgent.map { HeadItem.Notice(it, urgent = true) } +
            dated +
            routine.map { HeadItem.Notice(it, urgent = false) }

        val line = rest.firstOrNull { it is HeadItem.Notice && it.urgent }
            ?: dated.firstOrNull { it.isPressing(now) }
            // 大卡里考场那一行已经很挤，开考时的天气写在它下面
            ?: leadExam?.weather?.let { HeadItem.Hint(it) }
            ?: care?.let { HeadItem.Hint(it.text(), it) }
            ?: hint?.takeIf { it.isNotBlank() }?.let { HeadItem.Hint(it) }
            ?: dated.firstOrNull()
            ?: askName
            ?: rest.firstOrNull()
            ?: HeadItem.Tip.takeIf { hasTip }
            ?: HeadItem.Empty.takeIf { lead == null && scheduled != null }
        return HomeHeadline(lead, line, rest, more = rest.count { it != line })
    }

    /** 考试比 [scheduled] 先到时顶上大卡，规则同 [HomeHero.dueLead]；只有日期的考试当天零点就算到，不拿它比钟点。 */
    private fun examLead(scheduled: HomeNextUp?, exam: HomeExam?, now: LocalDateTime): HomeNextUp? {
        if (scheduled == null || exam == null || !exam.hasClock || exam.startAt <= now) return null
        val minutes = exam.startAt.minutesFromEpoch() - now.minutesFromEpoch()
        if (minutes > HomeHero.LOOKAHEAD_DAYS * 24L * 60L) return null
        val earlier = scheduled.title == HomeHero.NOTHING_TITLE || scheduled.startAt?.let { it > exam.startAt } == true
        if (!earlier) return null
        val strings = HomeStrings.current
        val day = HomeHero.dateLabel(exam.startAt.date, now.date)
        return HomeNextUp(
            icon = HomeHero.EXAM_ICON,
            title = exam.title,
            timeLabel = HomeHero.clock(exam.startAt.hour * 60 + exam.startAt.minute),
            timeCaption = if (exam.startAt.date == now.date) strings.headlineExamStartsToday else strings.headlineExamStartsOn(day),
            eta = HomeHero.eta(minutes),
            detail = exam.place,
            startAt = exam.startAt,
            route = AppRoute.Schedule,
        )
    }

    /**
     * 自习的教室比 [scheduled] 先有课时顶上大卡，规则同 [HomeHero.dueLead]。
     * 后面都没课、没拿到课表的没有时间可说，不显示；自己的课同时或更早开始也不显示，反正要走。
     */
    private fun seatLead(scheduled: HomeNextUp?, seat: StudySeat?, now: LocalDateTime): HomeNextUp? {
        if (scheduled == null || seat == null || !StudySeatRules.isCurrent(seat, now)) return null
        val until = seat.untilMinute ?: return null
        val at = LocalDateTime(now.date, LocalTime(until / 60, until % 60))
        val earlier = scheduled.title == HomeHero.NOTHING_TITLE || scheduled.startAt?.let { it > at } == true
        if (!earlier) return null
        val strings = HomeStrings.current
        return HomeNextUp(
            icon = HomeIcons.of(AppRoute.EmptyRoom),
            title = seat.room,
            timeLabel = HomeHero.clock(until),
            timeCaption = strings.headlineSeatClassAt,
            eta = HomeHero.eta(at.minutesFromEpoch() - now.minutesFromEpoch()),
            detail = strings.headlineSeatDetail,
            startAt = at,
            route = AppRoute.EmptyRoom,
        )
    }

    /** 今天之内截止（含已经逾期还没办的），或明天以内的考试。 */
    private fun HeadItem.isPressing(now: LocalDateTime): Boolean = when (this) {
        is HeadItem.Todo -> at != null && at.date <= now.date
        is HeadItem.Exam -> exam.startAt.date.toEpochDays() - now.date.toEpochDays() <= 1
        else -> false
    }

    /** 没有时间的排在有时间的后面。 */
    private fun HeadItem.sortKey(): Long = when (this) {
        is HeadItem.Todo -> at?.minutesFromEpoch() ?: Long.MAX_VALUE
        is HeadItem.Exam -> exam.startAt.minutesFromEpoch()
        else -> Long.MAX_VALUE
    }

    /** 右侧那一小段时间：「今天 23:59」「明天 08:00」「3 天后」「已逾期」。 */
    fun whenText(at: LocalDateTime?, now: LocalDateTime, hasClock: Boolean = true): String? {
        if (at == null) return null
        if (hasClock && at <= now) return HomeStrings.current.headTodoOverdue
        val days = at.date.toEpochDays() - now.date.toEpochDays()
        val day = HomeHero.dateLabel(at.date, now.date)
        return when {
            days in 0..2 && hasClock -> "$day ${HomeHero.clock(at.hour * 60 + at.minute)}"
            else -> day
        }
    }

    /**
     * 待办自己当主角时标题下面那句：来源和截止。null = 没什么可写。
     * 「没设截止时间」只对用户自己建的说；学校和各系统的待办改不了截止，没给就不写。
     */
    fun todoNote(todo: HeadItem.Todo, now: LocalDateTime): String? {
        val strings = HomeStrings.current
        val time = whenText(todo.at, now)?.let { if (todo.at != null && todo.at <= now) it else strings.headDueAt(it) }
            ?: strings.headNoDeadline.takeIf { todo.item.category == InboxCategories.SELF }
        return listOfNotNull(todo.item.source.takeIf { it.isNotBlank() }, time).joinToString(" · ").ifEmpty { null }
    }

}

internal fun InboxItem.deadline(): LocalDateTime? =
    expiresAt.takeIf { it > 0 }?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(CampusTimeZone) }

/** 「距 1970 的分钟数」（commonMain 的 `LocalDateTime` 没有不带时区的 `toEpochSeconds`）。 */
internal fun LocalDateTime.minutesFromEpoch(): Long = date.toEpochDays() * 24L * 60L + hour * 60L + minute

/** 落盘的考试格还原成 [HomeExam]；旧版本存的没有开考时刻，返回 null，等下次刷新。 */
internal fun HomeStat.toExam(): HomeExam? {
    val raw = startAt ?: return null
    val at = runCatching { LocalDateTime.parse(raw) }.getOrNull()
    val day = at?.date ?: runCatching { LocalDate.parse(raw) }.getOrNull() ?: return null
    val strings = HomeStrings.current
    // detail 是「还有 3 天 · 09:00 · 主楼B-205 · 座 37」：第一段是倒计时，扎堆时第二段才是；钟点之后是考场座号
    val parts = detail.orEmpty().split(" · ")
    val clustered = parts.first().startsWith("近 ") || "exams in " in parts.first() // l10n-ignore
    return HomeExam(
        title = value.ifBlank { strings.headExamLabel },
        startAt = at ?: LocalDateTime(day, LocalTime(0, 0)),
        hasClock = at != null,
        label = parts.first().ifBlank { strings.headExamLabel },
        place = parts.drop(if (clustered) 2 else 1)
            .drop(if (at != null) 1 else 0)
            .joinToString(" · ").ifBlank { null },
    )
}

/** 考试表里最近的一场。 */
internal fun homeExam(next: ExamCountdown.Next, label: String): HomeExam {
    val strings = HomeStrings.current
    val clock = ExamCountdown.startTimeOf(next.exam)
    return HomeExam(
        title = next.exam.courseName.ifBlank { strings.headExamLabel },
        startAt = LocalDateTime(next.date, clock ?: LocalTime(0, 0)),
        hasClock = clock != null,
        label = label,
        place = listOfNotNull(
            next.exam.location.takeIf { it.isNotBlank() },
            next.exam.seatNumber.takeIf { it.isNotBlank() }?.let { strings.examSeat(it) },
        ).joinToString(" · ").ifBlank { null },
    )
}
