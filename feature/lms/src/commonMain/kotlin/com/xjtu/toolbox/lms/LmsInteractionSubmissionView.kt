package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    onOpenUrl: ((String) -> Unit)?,
) {
    val url = lmsInteractionUrl(activity)
    if (url != null && onOpenUrl != null) {
        PillButton(
            if (activity.isClosed) "在学堂查看" else "在学堂作答",
            onClick = { onOpenUrl(url) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            primary = !activity.isClosed,
        )
    }
    if (activity.type != LmsActivityType.INTERACTION || activity.id <= 0 || classroom == null) return
    // 从学堂网页返回后，展开时重新取数。查看记录不创建答卷，也不请求全班记录。
    key(classroom, activity.id, LocalPageVisible.current.value) {
        LearningRecordCard {
            RecordSection("我的作答", { classroom.interactionSubmission(activity.id) }) { record ->
                if (record == null) RecordLine("暂无作答记录") else InteractionAnswers(record)
            }
        }
    }
}

@Composable
private fun InteractionAnswers(record: LmsInteractionSubmission) {
    val status = when {
        record.valid == false -> "记录已失效"
        record.finished -> "已完成"
        else -> "未完成"
    }
    val progress = record.answeredCount?.let { count ->
        val total = record.subjectCount?.let { "/$it" }.orEmpty()
        "已作答 $count$total 题"
    }
    RecordLine(listOfNotNull(status, progress).joinToString(" · "))
    if (record.finished && record.valid != false) record.score?.let { RecordLine("得分 $it") }
    record.recordedAt?.let { RecordLine("记录时间 ${formatLmsTime(it)}", DzhzTheme.colors.muted) }
    for (answer in record.answers) {
        RecordTitle(answer.question)
        RecordLine("我的选择 · ${answer.choices.joinToString("、")}")
    }
    if (record.answers.size < (record.answeredCount ?: 0)) {
        RecordLine("部分选项无法显示，请在学堂查看。", DzhzTheme.colors.muted)
    }
}
