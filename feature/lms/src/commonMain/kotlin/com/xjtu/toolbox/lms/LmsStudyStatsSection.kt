package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.lms.l10n.LmsStrings
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CancellationException

@Composable
internal fun LmsStudyStatsSection(source: LmsSource, courseId: Int) {
    val stats = source.studyStats ?: return
    if (courseId <= 0) return
    val strings = LmsStrings.current
    key(stats, courseId) {
        LearningRecordCard {
            StatsResult(strings.statsPersonal, { stats.studentStats(courseId) }) { record ->
                val hasSummary = record.completeness != null || record.courseAverage != null || record.studentCount != null
                if (hasSummary) {
                    StatTiles(
                        listOf(
                            StatItem(strings.statsCompleteness, record.completeness ?: "—"),
                            StatItem(strings.statsColAverage, record.courseAverage ?: "—"),
                            StatItem(strings.statsStudentCount, record.studentCount?.toString() ?: "—"),
                        ),
                        plain = true,
                    )
                }
                val student = record.student
                val course = record.course
                val rows = listOf(
                    Triple(strings.statsMetricAttendance, student.attendance, course.attendance),
                    Triple(strings.statsMetricHomework, student.homework, course.homework),
                    Triple(strings.statsMetricForum, student.forum, course.forum),
                    Triple(strings.statsMetricInteraction, student.interaction, course.interaction),
                    Triple(strings.statsMetricExam, student.exam, course.exam),
                ).filter { (_, mine, average) -> mine != null || average != null }
                if (rows.isNotEmpty()) {
                    if (hasSummary) SectionDivider(0.dp, 0.dp)
                    ComparisonRow(strings.statsColMetric, strings.statsColMine, strings.statsColAverage, header = true)
                    rows.forEach { (name, mine, average) -> ComparisonRow(name, mine, average) }
                }
            }
            SectionDivider(0.dp, 0.dp)
            StatsResult(strings.statsCourseCompleteness, { stats.myCompleteness(courseId) }) { CourseProgress(it) }
        }
        Text(
            strings.statsDashFootnote,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
    }
}

@Composable
private fun CourseProgress(value: String) {
    val strings = LmsStrings.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(strings.statsCoursePageProgress, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
        Text(value, Modifier.weight(1f), textAlign = TextAlign.End, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
    }
    // 课程页可能只给完成项数或无单位的旧版数值，只为明确的百分比绘制进度条。
    val percent = value.substringBefore('·').trim()
    if (percent.endsWith('%') || percent.endsWith('％')) {
        percent.dropLast(1).trim().toFloatOrNull()?.takeIf { it in 0f..100f }?.let {
            ProgressLine(it / 100f, Modifier.fillMaxWidth().padding(bottom = 4.dp), height = 4.dp)
        }
    }
}

@Composable
private fun ComparisonRow(label: String, mine: String?, average: String?, header: Boolean = false) {
    val colors = DzhzTheme.colors
    val style = if (header) DzhzTheme.type.note else DzhzTheme.type.small
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), color = if (header) colors.muted else colors.ink, style = style)
        Text(
            mine ?: "—", Modifier.weight(1f), textAlign = TextAlign.End, style = style,
            color = if (header || mine == null) colors.muted else colors.accent,
            fontWeight = if (header || mine == null) FontWeight.Normal else FontWeight.SemiBold,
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
    val strings = LmsStrings.current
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
        current == null -> RecordLine(strings.loadingItem(label), DzhzTheme.colors.muted)
        current.isSuccess -> content(current.getOrThrow())
        else -> {
            val message = if (current.exceptionOrNull() is UnknownStudyStats) {
                strings.statsUnknownFormat(label)
            } else {
                strings.statsLoadFailed(label)
            }
            ErrorState(message, onRetry = { attempt++ }, compact = true)
        }
    }
}
