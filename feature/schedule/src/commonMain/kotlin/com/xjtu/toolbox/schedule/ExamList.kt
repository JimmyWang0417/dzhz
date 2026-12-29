package com.xjtu.toolbox.schedule

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/**
 * 排好序的考试列表：未结束的在前（正序，日期待定的排最后），已结束的单独收着，
 * 供调用方做成「已结束 N 场 ▾」的折叠行。
 */
data class ExamListData(val active: List<ExamItem>, val ended: List<ExamItem>) {
    val total: Int get() = active.size + ended.size
}

/**
 * 纯函数，方便单测。逻辑：
 * - 按 `课程名_日期_时间` 去重（教务偶尔会给同一场考试发两条一模一样的记录）；
 * - 未结束（TODAY/SOON/LATER）按日期正序，UNDATED 排在它们后面；
 * - 已结束单独放一边，按日期倒序——最近考完的排最上面。
 */
fun sortExamsForList(exams: List<ExamItem>, now: LocalDateTime = nowOnCampus()): ExamListData {
    val distinct = exams.distinctBy { "${it.courseName}_${it.examDate}_${it.examTime}" }
    val phased = distinct.map { it to ExamCountdown.phaseOf(it, now) }
    val ended = phased.filter { it.second == ExamCountdown.ExamPhase.ENDED }
        .map { it.first }
        // `?: LocalDate(1, 1, 1)` 是 `java.time.LocalDate.MIN` 的跨端替身（kotlinx 那个是 internal）。
        // 这一支其实到不了：能判成 `ENDED` 的场次，日期必然解析得出来。
        .sortedByDescending { ExamCountdown.parseDate(it.examDate) ?: LocalDate(1, 1, 1) }
    val dated = phased
        .filter { it.second != ExamCountdown.ExamPhase.ENDED && it.second != ExamCountdown.ExamPhase.UNDATED }
        .map { it.first }
        .sortedBy { ExamCountdown.parseDate(it.examDate) }
    val undated = phased.filter { it.second == ExamCountdown.ExamPhase.UNDATED }.map { it.first }
    return ExamListData(active = dated + undated, ended = ended)
}

/**
 * 插进调用方自己的 LazyColumn（学期栏、考试列表弹窗各有一个）。
 *
 * 展开状态由调用方用 `rememberSaveable` 持有并传进来——两处列表各记各的，
 * 弹窗关掉重开不必记住，学期栏切 tab 回来却该记住。
 */
fun LazyListScope.examListItems(
    data: ExamListData,
    endedExpanded: Boolean,
    onToggleEnded: () -> Unit,
    now: LocalDateTime = nowOnCampus(),
    /** 直接排在日程页上，不在弹窗里。 */
    onPage: Boolean = false,
) {
    items(data.active, key = { "exam_active_${it.courseName}_${it.examDate}_${it.examTime}" }) { exam ->
        ExamCard(exam, now, onPage = onPage)
    }
    if (data.ended.isNotEmpty()) {
        // 已考完的整段是**一张卡**：卡头是「已考完的考试 · N 场」，展开后考试逐行排在同一张卡里，
        // 细分隔线隔开。以前卡头一张卡、每场考试又各一张卡，展开是一串碎片。
        item(key = "exam_ended_group") {
            ExamEndedGroup(
                exams = data.ended,
                expanded = endedExpanded,
                onToggle = onToggleEnded,
                now = now,
            )
        }
    }
}

@Composable
private fun ExamEndedGroup(
    exams: List<ExamItem>,
    expanded: Boolean,
    onToggle: () -> Unit,
    now: LocalDateTime,
) {
    SolidCard(Modifier.fillMaxWidth()) {
        EndedToggleRow(ScheduleStrings.current.examEndedGroup(exams.size), expanded = expanded, onToggle = onToggle) {
            exams.forEach { exam ->
                ExamCard(exam, now, inGroup = true)
            }
        }
    }
}

/**
 * 已结束的一组收起来的卡头（已考完的考试、学期栏里已结束的课）。[label] 写明是什么结束了，
 * 展开的条目接在它下面同一张卡里。
 */
@Composable
internal fun EndedToggleRow(label: String, expanded: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    // 卡头本身不是一张卡，外面由调用方的 SolidCard 包住
    ExpandRow(
        label, expanded, onToggle,
        leading = {
            Icon(Icons.Default.TaskAlt, contentDescription = null, tint = DzhzTheme.colors.muted, modifier = Modifier.size(20.dp))
        },
        content = content,
    )
}
