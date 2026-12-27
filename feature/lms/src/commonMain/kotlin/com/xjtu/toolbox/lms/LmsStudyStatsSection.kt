package com.xjtu.toolbox.lms

import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException

@Composable
internal fun LmsStudyStatsSection(source: LmsSource, courseId: Int) {
    val stats = source.studyStats ?: return
    if (courseId <= 0) return
    key(stats, courseId) {
        LearningRecordCard {
            StatsResult("个人统计", { stats.studentStats(courseId) }) { record ->
                StatsLine("个人完成度", record.completeness)
                StatsLine("作业比例", record.homeworkRatio)
                StatsLine("考试比例", record.examRatio)
                StatsLine("课程平均", record.courseAverage)
                StatsLine("班级人数", record.studentCount?.toString())
            }
            StatsResult("课程完成度", { stats.myCompleteness(courseId) }) { value ->
                StatsLine("课程页显示的个人完成度", value)
            }
        }
        Text(
            "数值和单位按学堂原样显示，— 表示未提供。",
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
    }
}

@Composable
private fun StatsLine(name: String, value: String?) = FieldRow(name, value ?: "—")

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
