package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.lms.l10n.LmsStrings
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.page.LocalPageVisible
import io.github.dzhz.ui.theme.DzhzTheme

/** 学堂 H5 的互动教材和随堂测试分别由 InteractiveMaterial 和 Quiz 页面处理。 */
internal fun lmsInteractionUrl(activity: LmsActivity): String? {
    if (activity.id <= 0 || activity.courseId <= 0) return null
    val path = when (activity.type) {
        LmsActivityType.INTERACTION -> "interactive-material"
        LmsActivityType.CLASSROOM -> "quiz"
        else -> return null
    }
    return "$LMS_H5_BASE_URL/course/${activity.courseId}/$path/${activity.id}/info"
}

@Composable
internal fun LmsInteractionSubmissionView(
    activity: LmsActivity,
    classroom: LmsClassroomSource?,
    onOpenTask: ((LmsClassroomTask) -> Unit)?,
) {
    if (activity.id <= 0 || activity.courseId <= 0) return
    val course = activity.courseId
    val id = activity.id
    if (activity.type == LmsActivityType.CLASSROOM) {
        if (classroom != null) key(classroom, course, id) {
            LearningRecordCard {
                RecordResult({ classroom.classroomQuizDetail(course, id) }) {
                    ClassroomQuizInfo(it, classroom, course, id, onOpenTask)
                }
            }
        }
        return
    }
    if (activity.type != LmsActivityType.INTERACTION) return
    val strings = LmsStrings.current
    key(classroom, course, id, LocalPageVisible.current.value) {
        val material = activity.interactionMaterial
        LearningRecordCard {
            val summary = listOfNotNull(
                material?.subjectCount?.let { strings.interactionTotalQuestions(it) },
                if (material?.repeatAnswer == true) strings.interactionRepeatAnswer else null,
                if (material?.requiresCorrectAnswer == true) strings.interactionRequireCorrect else null,
            )
            RecordTitle(strings.interactionVideoTitle)
            RecordLine(
                summary.joinToString(" · ").ifEmpty { strings.interactionVideoDesc },
                DzhzTheme.colors.muted,
            )
            val url = lmsInteractionUrl(activity)
            if (url != null && onOpenTask != null) {
                PillButton(
                    if (activity.isClosed) strings.interactionReview else strings.interactionPlayAndAnswer,
                    onClick = { onOpenTask(LmsClassroomTask(strings.activityTypeInteraction, url)) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    primary = !activity.isClosed,
                )
            }
        }
        if (classroom != null) LearningRecordCard {
            RecordTitle(strings.interactionMyAnswers)
            // 只读本人记录。关闭播放器后重新读取，不预建答卷，不请求全班结果。
            RecordResult({ classroom.interactionSubmission(id) }) { record ->
                if (record == null) RecordLine(strings.interactionNoRecords, DzhzTheme.colors.muted)
                else InteractionSummary(record)
                val groups = material?.groups.orEmpty()
                if (groups.isNotEmpty()) RecordTitle(strings.interactionVideoGroups)
                groups.forEachIndexed { index, group ->
                    val count = group.answeredCount(record)
                    val total = group.subjectIds.size
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(group.timestamp, style = DzhzTheme.type.small, color = DzhzTheme.colors.accent)
                        Text(
                            strings.interactionGroupIndex(index + 1), Modifier.weight(1f).padding(horizontal = 12.dp),
                            style = DzhzTheme.type.small, fontWeight = FontWeight.Medium,
                        )
                        Tag(
                            if (count == null) strings.quizQuestionCount(total) else strings.interactionAnsweredRatio(count, total),
                            color = if (count == total) DzhzTheme.colors.accent else DzhzTheme.colors.muted,
                        )
                    }
                }
                if (!record?.answers.isNullOrEmpty()) {
                    var expanded by remember { mutableStateOf(false) }
                    io.github.dzhz.ui.lists.ExpandRow(strings.interactionAnswerDetails, expanded, { expanded = !expanded }) {
                        record?.answers.orEmpty().forEach { answer ->
                            RecordTitle(answer.question)
                            RecordLine(strings.interactionMyChoice(answer.choices.joinToString(strings.interactionListSep)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ClassroomQuizInfo(
    detail: LmsClassroomQuizDetail,
    classroom: LmsClassroomSource,
    courseId: Int,
    activityId: Int,
    onOpenTask: ((LmsClassroomTask) -> Unit)?,
) {
    val strings = LmsStrings.current
    val duration = detail.durationSeconds
    val timing = when {
        detail.timed != true -> null
        duration == null -> strings.quizTimed
        duration % 60 == 0 -> strings.quizTimedMinutes(duration / 60)
        else -> strings.quizTimedMinSec(duration / 60, duration % 60)
    }
    val rules = listOfNotNull(
        detail.status, detail.subjectCount?.let { strings.quizQuestionCount(it) }, timing,
        if (detail.controlledBySubject == true) strings.quizTeacherPaced else null,
    )
    detail.title?.let { RecordTitle(it) }
    if (rules.isNotEmpty()) RecordLine(rules.joinToString(" · "), DzhzTheme.colors.accent)
    detail.startAt?.let { RecordLine(strings.quizStartAt(formatLmsTime(it)), DzhzTheme.colors.muted) }
    detail.finishAt?.let { RecordLine(strings.quizFinishAt(formatLmsTime(it)), DzhzTheme.colors.muted) }
    val task = classroomTask(courseId, LmsClassroomAction("classroom", activityId))
    if (onOpenTask != null && task != null) {
        val isFinished = detail.status == strings.quizStatusFinished
        PillButton(
            if (isFinished) strings.quizViewPaper else strings.quizEnter,
            { onOpenTask(task) }, Modifier.fillMaxWidth().padding(vertical = 6.dp),
            primary = !isFinished,
        )
    }
    RecordSection(strings.quizMyResult, { classroom.classroomQuizResult(courseId, activityId) }) { result ->
        if (result == null) RecordLine(strings.quizNoResult, DzhzTheme.colors.muted)
        else if (result.answeredCount == null && result.score == null) RecordLine(strings.quizResultUnpublished, DzhzTheme.colors.muted)
        else {
            result.answeredCount?.let { RecordLine(strings.quizAnsweredCount(it)) }
            result.score?.let { RecordLine(strings.scoreLabel(it), DzhzTheme.colors.accent) }
        }
    }
}

@Composable
private fun InteractionSummary(record: LmsInteractionSubmission) {
    val strings = LmsStrings.current
    val status = when {
        record.valid == false -> strings.interactionStatusInvalid
        record.finished -> strings.interactionStatusFinished
        else -> strings.interactionStatusUnfinished
    }
    val progress = record.answeredCount?.let { count ->
        val total = record.subjectCount?.let { "/$it" }.orEmpty()
        strings.interactionAnsweredTotal(count, total)
    }
    RecordLine(listOfNotNull(status, progress).joinToString(" · "))
    if (record.finished && record.valid != false) record.score?.let { RecordLine(strings.scoreLabel(it)) }
    record.recordedAt?.let { RecordLine(strings.interactionRecordedAt(formatLmsTime(it)), DzhzTheme.colors.muted) }
    if (record.answers.size < (record.answeredCount ?: 0)) {
        RecordLine(strings.interactionMissingOptionText, DzhzTheme.colors.muted)
    }
}
