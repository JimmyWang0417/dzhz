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
    key(classroom, course, id, LocalPageVisible.current.value) {
        val material = activity.interactionMaterial
        LearningRecordCard {
            val summary = listOfNotNull(
                material?.subjectCount?.let { "共 $it 题" },
                if (material?.repeatAnswer == true) "可重复作答" else null,
                if (material?.requiresCorrectAnswer == true) "答对后继续播放" else null,
            )
            RecordTitle("视频互动")
            RecordLine(
                summary.joinToString(" · ").ifEmpty { "播放到题目时，视频会暂停等待作答。" },
                DzhzTheme.colors.muted,
            )
            val url = lmsInteractionUrl(activity)
            if (url != null && onOpenTask != null) {
                PillButton(
                    if (activity.isClosed) "回看互动教材" else "播放并作答",
                    onClick = { onOpenTask(LmsClassroomTask("互动教材", url)) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    primary = !activity.isClosed,
                )
            }
        }
        if (classroom != null) LearningRecordCard {
            RecordTitle("我的作答")
            // 只读本人记录。关闭播放器后重新读取，不预建答卷，不请求全班结果。
            RecordResult({ classroom.interactionSubmission(id) }) { record ->
                if (record == null) RecordLine("暂无作答记录", DzhzTheme.colors.muted)
                else InteractionSummary(record)
                val groups = material?.groups.orEmpty()
                if (groups.isNotEmpty()) RecordTitle("视频题组")
                groups.forEachIndexed { index, group ->
                    val count = group.answeredCount(record)
                    val total = group.subjectIds.size
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(group.timestamp, style = DzhzTheme.type.small, color = DzhzTheme.colors.accent)
                        Text(
                            "第 ${index + 1} 组", Modifier.weight(1f).padding(horizontal = 12.dp),
                            style = DzhzTheme.type.small, fontWeight = FontWeight.Medium,
                        )
                        Tag(
                            if (count == null) "$total 题" else "已答 $count/$total",
                            color = if (count == total) DzhzTheme.colors.accent else DzhzTheme.colors.muted,
                        )
                    }
                }
                if (!record?.answers.isNullOrEmpty()) {
                    var expanded by remember { mutableStateOf(false) }
                    io.github.dzhz.ui.lists.ExpandRow("作答明细", expanded, { expanded = !expanded }) {
                        record?.answers.orEmpty().forEach { answer ->
                            RecordTitle(answer.question)
                            RecordLine("我的选择 · ${answer.choices.joinToString("、")}")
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
    val duration = detail.durationSeconds
    val timing = when {
        detail.timed != true -> null
        duration == null -> "限时作答"
        duration % 60 == 0 -> "限时 ${duration / 60} 分钟"
        else -> "限时 ${duration / 60} 分 ${duration % 60} 秒"
    }
    val rules = listOfNotNull(
        detail.status, detail.subjectCount?.let { "$it 题" }, timing,
        if (detail.controlledBySubject == true) "老师逐题开放" else null,
    )
    detail.title?.let { RecordTitle(it) }
    if (rules.isNotEmpty()) RecordLine(rules.joinToString(" · "), DzhzTheme.colors.accent)
    detail.startAt?.let { RecordLine("开始 ${formatLmsTime(it)}", DzhzTheme.colors.muted) }
    detail.finishAt?.let { RecordLine("结束 ${formatLmsTime(it)}", DzhzTheme.colors.muted) }
    val task = classroomTask(courseId, LmsClassroomAction("classroom", activityId))
    if (onOpenTask != null && task != null) {
        PillButton(
            if (detail.status == "已结束") "查看试卷" else "进入随堂测试",
            { onOpenTask(task) }, Modifier.fillMaxWidth().padding(vertical = 6.dp),
            primary = detail.status != "已结束",
        )
    }
    RecordSection("我的测试结果", { classroom.classroomQuizResult(courseId, activityId) }) { result ->
        if (result == null) RecordLine("暂无测试结果", DzhzTheme.colors.muted)
        else if (result.answeredCount == null && result.score == null) RecordLine("测试结果尚未公布", DzhzTheme.colors.muted)
        else {
            result.answeredCount?.let { RecordLine("已作答 $it 题") }
            result.score?.let { RecordLine("得分 $it", DzhzTheme.colors.accent) }
        }
    }
}

@Composable
private fun InteractionSummary(record: LmsInteractionSubmission) {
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
    if (record.answers.size < (record.answeredCount ?: 0)) {
        RecordLine("部分选项缺少可显示的文字。", DzhzTheme.colors.muted)
    }
}
