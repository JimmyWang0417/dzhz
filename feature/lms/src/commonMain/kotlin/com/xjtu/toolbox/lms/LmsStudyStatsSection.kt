package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.lms.l10n.LmsStrings
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.motion.AnimatedBar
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
                            StatItem(
                                strings.statsCompleteness,
                                record.completeness ?: "—",
                                color = if (record.completeness != null) DzhzTheme.colors.accent else androidx.compose.ui.graphics.Color.Unspecified,
                            ),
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
    val ratio = parsePercentRatio(value.substringBefore('·').trim())
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(strings.statsCoursePageProgress, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
        Text(
            value,
            Modifier.weight(1f),
            textAlign = TextAlign.End,
            style = DzhzTheme.type.small,
            fontWeight = FontWeight.SemiBold,
            color = if (ratio != null) DzhzTheme.colors.accent else DzhzTheme.colors.ink,
        )
    }
    // 课程页可能只给完成项数或无单位的旧版数值，只为明确的百分比绘制进度条。
    ratio?.let {
        ProgressLine(it, Modifier.fillMaxWidth().padding(bottom = 4.dp), height = 6.dp)
    }
}

private fun parsePercentRatio(raw: String?): Float? {
    val trimmed = raw?.trim() ?: return null
    if (!trimmed.endsWith('%') && !trimmed.endsWith('％')) return null
    return trimmed.dropLast(1).trim().toFloatOrNull()?.takeIf { it in 0f..100f }?.div(100f)
}

@Composable
private fun ComparisonRow(label: String, mine: String?, average: String?, header: Boolean = false) {
    val style = if (header) DzhzTheme.type.note else DzhzTheme.type.small
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ComparisonLabelCell(label, header, style)
            ComparisonMineCell(mine, header, style)
            ComparisonAverageCell(average, header, style)
        }
        if (!header) ComparisonBars(mine, average)
    }
}

@Composable
private fun RowScope.ComparisonLabelCell(label: String, header: Boolean, style: TextStyle) {
    val colors = DzhzTheme.colors
    Text(label, Modifier.weight(1f), color = if (header) colors.muted else colors.ink, style = style)
}

@Composable
private fun RowScope.ComparisonMineCell(value: String?, header: Boolean, style: TextStyle) {
    val colors = DzhzTheme.colors
    val active = isActiveComparisonValue(value, header)
    Text(
        value ?: "—",
        Modifier.weight(1f),
        textAlign = TextAlign.End,
        style = style,
        color = if (active) colors.accent else colors.muted,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
    )
}

@Composable
private fun RowScope.ComparisonAverageCell(value: String?, header: Boolean, style: TextStyle) {
    val colors = DzhzTheme.colors
    val active = isActiveComparisonValue(value, header)
    Text(
        value ?: "—",
        Modifier.weight(1f),
        textAlign = TextAlign.End,
        style = style,
        color = if (active) colors.ink else colors.muted,
    )
}

private fun isActiveComparisonValue(value: String?, header: Boolean): Boolean = !header && value != null

@Composable
private fun ComparisonBars(mine: String?, average: String?) {
    val mineRatio = parsePercentRatio(mine)
    val avgRatio = parsePercentRatio(average)
    if (mineRatio == null && avgRatio == null) return
    val colors = DzhzTheme.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        mineRatio?.let { AnimatedBar(it, colors.accent, height = 4.dp) }
        avgRatio?.let { AnimatedBar(it, colors.muted.copy(alpha = 0.45f), height = 4.dp) }
    }
}

/** 两个接口分开加载、重试，任一失败仍然可以查看另一项。 */
@Composable
private fun <T> StatsResult(label: String, load: suspend () -> T, content: @Composable (T) -> Unit) {
    val strings = LmsStrings.current
    val colors = DzhzTheme.colors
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
        current == null -> Row(
            Modifier.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LoadingArc(size = 16.dp, color = colors.accent)
            Text(strings.loadingItem(label), color = colors.muted, style = DzhzTheme.type.small)
        }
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
