package com.xjtu.toolbox.home

import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.schedule.ExamCountdown
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** Minimal non-UI test double for [HomeScheduleStats] without pulling Compose icons from HomeHeadline. */
internal data class HomeExam(
    val title: String,
    val startAt: LocalDateTime,
    val hasClock: Boolean,
    val label: String,
    val place: String?,
)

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
