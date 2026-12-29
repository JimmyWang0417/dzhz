package com.xjtu.toolbox.notification

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsNotification
import com.xjtu.toolbox.lms.LmsNotificationGroups
import com.xjtu.toolbox.lms.remaining
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import kotlinx.datetime.LocalDateTime
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** 一条要送到系统通知的提醒。[tag] 区分是哪一类，[key] 相同的后来者覆盖先来者。 */
data class ReminderMessage(
    val tag: String,
    val title: String,
    val text: String,
    val route: AppRoute,
    val lines: List<String> = emptyList(),
    val key: String = tag,
    val inboxId: String? = null,
    val inboxIds: List<String> = emptyList(),
    val recipient: String? = null,
) {
    companion object {
        const val SCHEDULE = "schedule"
        const val EXAM = "exam"
        const val EXAM_CHANGE = "exam_change"
        const val LMS = "lms"
        const val LMS_MESSAGE = "lms_message"
        const val GRADE = "grade"
        const val CAMPUS_CARD = "campus_card"
        const val NOTICE = "notice"
        const val TODO = "todo"
        const val TERM_REPORT = "term_report"
        const val YEAR_REPORT = "year_report"
    }
}

/** 各类提醒的判定（纯函数，单测直接喂数据）。 */
object ReminderRules {
    /** 同组多条进消息列表，单条优先直达公告或活动。 */
    fun lmsMessageRoute(items: List<LmsNotification>): AppRoute.Lms {
        val inbox = AppRoute.Lms(messages = true)
        val item = items.singleOrNull() ?: return inbox
        val course = item.courseId.takeIf { it > 0 }
        if (LmsNotificationGroups.of(item.type) == LmsNotificationGroups.BULLETIN) {
            val id = item.bulletinId?.takeIf { it > 0 } ?: return course?.let { AppRoute.Lms(it) } ?: inbox
            if (course == null && item.courseName.isNotBlank()) return inbox
            return AppRoute.Lms(course, bulletinId = id)
        }
        return if (course == null) inbox else AppRoute.Lms(course, item.activityId?.takeIf {
            it != 0 && it != Int.MIN_VALUE
        })
    }

    /** 作业距截止还有这么久就提醒。 */
    const val LMS_AHEAD_HOURS = 48L

    /** 考试提前几天开始提醒。与屁岱气泡的口径一致，别一个说三天一个说一周。 */
    const val EXAM_AHEAD_DAYS = 3

    /**
     * 该提醒的作业：没交、截止还没到、落进 [LMS_AHEAD_HOURS] 小时窗口、没提醒过。
     * 返回（去重 id，通知里那一行），按截止先后。已过截止的不发：那时候提醒除了添堵没有别的用。
     */
    fun lmsFresh(due: List<LmsDue>, now: Instant, seen: (String) -> Boolean): List<Pair<String, String>> {
        val horizon = now + LMS_AHEAD_HOURS.hours
        return due.asSequence()
            .filter { !it.submitted }
            .mapNotNull { d -> runCatching { Instant.parse(d.deadline) }.getOrNull()?.let { it to d } }
            .filter { (deadline, _) -> deadline >= now && deadline <= horizon }
            .sortedBy { it.first }
            .map { (deadline, d) -> "${d.courseId}-${d.activityId}-$deadline" to "[${d.courseName}] ${d.title} · ${remaining(now, deadline)}" }
            .filterNot { seen(it.first) }
            .toList()
    }

    /** 考试的去重 id：课程名 + 日期，改期算新的一场。 */
    fun examId(exam: ExamItem) = "${exam.courseName}|${exam.examDate}"

    /** 该提醒的考试：[EXAM_AHEAD_DAYS] 天内、没考完、没提醒过的都算，不只最近那一场（一天考两门时另一场也要提醒）。 */
    fun dueExams(exams: List<ExamItem>, now: LocalDateTime, seen: (id: String) -> Boolean): List<ExamCountdown.Next> =
        ExamCountdown.upcoming(exams, now).filter { it.daysLeft <= EXAM_AHEAD_DAYS && !seen(examId(it.exam)) }

    /** 一轮只发一条（考试提醒共用一个通知位，分开发会互相覆盖）；没有该提醒的返回 null。 */
    fun examMessage(due: List<ExamCountdown.Next>): ReminderMessage? {
        val first = due.firstOrNull() ?: return null
        if (due.size == 1) {
            return ReminderMessage(ReminderMessage.EXAM, "${first.exam.courseName}${first.label}", examDetail(first.exam), AppRoute.Schedule)
        }
        val lines = due.map { "${it.exam.courseName}：${examDetail(it.exam)}" }
        return ReminderMessage(ReminderMessage.EXAM, DataStrings.current.examReminderMultiTitle(due.size, first.label), lines.first(), AppRoute.Schedule, lines = lines)
    }

    fun examDetail(exam: ExamItem): String = listOfNotNull(
        exam.examDate.takeIf { it.isNotBlank() },
        exam.examTime.takeIf { it.isNotBlank() },
        exam.location.takeIf { it.isNotBlank() },
        exam.seatNumber.takeIf { it.isNotBlank() }?.let { DataStrings.current.examReminderSeat(it) },
    ).joinToString(" · ")

    /** 校园卡低余额检查的去重键（按账号隔离，充过值回到安全线以上后清除）。 */
    fun campusCardLowKey(account: String?): String = "low:${account.orEmpty()}"

    /** 与首页 Hero Card 保持一致的低余额口径：预计可用天数 ≤ 3 天，或样本不足时余额 ≤ 30 元。 */
    const val CAMPUS_CARD_LOW_RUNWAY_DAYS = 3
    const val CAMPUS_CARD_FALLBACK_THRESHOLD = 30.0

    /** 校园卡低余额判定：处于低余额且未提醒过 → 发通知；回到安全线以上且之前提醒过 → 重置状态。 */
    enum class CampusCardDecision { NOTIFY, RESET, NONE }

    fun campusCardLow(balance: Double, runwayDays: Int?): Boolean {
        if (!balance.isFinite() || balance < 0.0) return false
        return if (runwayDays != null) runwayDays <= CAMPUS_CARD_LOW_RUNWAY_DAYS else balance <= CAMPUS_CARD_FALLBACK_THRESHOLD
    }

    fun campusCardDecision(balance: Double, runwayDays: Int?, alreadyNotified: Boolean): CampusCardDecision {
        if (!balance.isFinite() || balance < 0.0) return CampusCardDecision.NONE
        val isLow = campusCardLow(balance, runwayDays)
        return when {
            isLow && !alreadyNotified -> CampusCardDecision.NOTIFY
            !isLow && alreadyNotified -> CampusCardDecision.RESET
            else -> CampusCardDecision.NONE
        }
    }

    /** 校园卡低余额通知正文（跨平台纯 Kotlin 两位小数格式化）。 */
    fun campusCardLowBody(balance: Double, runwayDays: Int?, pendingAmount: Double = 0.0): String {
        val s = DataStrings.current
        val reason = when {
            runwayDays == null -> s.cardLowReasonFallback(formatYuan(CAMPUS_CARD_FALLBACK_THRESHOLD))
            runwayDays <= 2 -> s.cardLowReasonUnder3Days
            else -> s.cardLowReasonDays(runwayDays)
        }
        val base = s.cardLowBody(formatYuan(balance), reason)
        return if (pendingAmount.isFinite() && pendingAmount >= 0.01) {
            s.cardLowPendingSuffix(base, formatYuan(pendingAmount))
        } else {
            base
        }
    }

    private fun formatYuan(amount: Double): String {
        val cents = (amount * 100.0).roundToLong()
        val sign = if (cents < 0) "-" else ""
        val absCents = abs(cents)
        val yuan = absCents / 100
        val frac = (absCents % 100).toString().padStart(2, '0')
        return "$sign$yuan.$frac"
    }
}
