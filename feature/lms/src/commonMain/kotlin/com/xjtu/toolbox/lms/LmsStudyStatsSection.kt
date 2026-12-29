package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CancellationException

@Composable
internal fun LmsStudyStatsSection(source: LmsSource, courseId: Int) {
    val stats = source.studyStats ?: return
    if (courseId <= 0) return
    key(stats, courseId) {
        LearningRecordCard {
            StatsResult("个人统计", { stats.studentStats(courseId) }) { record ->
                StatsLine("个人完成度", record.completeness)
                StatsLine("平均完成度", record.courseAverage)
                StatsLine("班级人数", record.studentCount?.toString())
                val student = record.student
                val course = record.course
                if (student != LmsStudyRatios() || course != LmsStudyRatios()) {
                    ComparisonRow("指标", "本人", "课程平均", header = true)
                    ComparisonRow("到课", student.attendance, course.attendance)
                    ComparisonRow("作业", student.homework, course.homework)
                    ComparisonRow("讨论", student.forum, course.forum)
                    ComparisonRow("互动", student.interaction, course.interaction)
                    ComparisonRow("测试", student.exam, course.exam)
                }
            }
            StatsResult("课程完成度", { stats.myCompleteness(courseId) }) { value ->
                StatsLine("课程页进度", value)
            }
        }
        Text(
            "— 表示学堂未提供该项数据。",
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
    }
}

@Composable
private fun StatsLine(name: String, value: String?) = FieldRow(name, value ?: "—", Modifier.padding(vertical = 4.dp))

@Composable
private fun ComparisonRow(label: String, mine: String?, average: String?, header: Boolean = false) {
    val colors = DzhzTheme.colors
    val style = if (header) DzhzTheme.type.note else DzhzTheme.type.small
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), color = colors.muted, style = style)
        Text(
            mine ?: "—", Modifier.weight(1f), textAlign = TextAlign.End, style = style,
            color = if (header || mine == null) colors.muted else colors.accent,
        )
        Text(
            average ?: "—", Modifier.weight(1f), textAlign = TextAlign.End, style = style,
            color = if (header || average == null) colors.muted else colors.ink,
        )
    }
}

/** 两个接口分开加载、重试，任一失败仍然可以查看另一项。 */
@Composable
private fun <T> StatsResult(label: String, load: suspend () -> T, content: @Composable (T) -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember(attempt) { mutableStateOf<Result<T>?>(null) }
    LaunchedEffect(attempt) {
        result = try {
            Result.success(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    val current = result
    when {
        current == null -> RecordLine("正在加载$label…", DzhzTheme.colors.muted)
        current.isSuccess -> content(current.getOrThrow())
        else -> {
            val reason = if (current.exceptionOrNull() is UnknownStudyStats) "格式无法识别" else "加载失败"
            ErrorState("$label$reason", onRetry = { attempt++ }, compact = true)
        }
    }
}
