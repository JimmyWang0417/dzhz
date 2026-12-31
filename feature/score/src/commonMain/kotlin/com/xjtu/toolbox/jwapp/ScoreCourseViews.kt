package com.xjtu.toolbox.jwapp

import io.github.dzhz.ui.media.TouchChart
import io.github.dzhz.ui.media.ChartPoint
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.LocalContentColor
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.motion.SkeletonBlock
import io.github.dzhz.ui.motion.SegmentedBar
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.ExpandBody
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.PillButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.controls.AppCheckbox
import io.github.dzhz.ui.surface.SolidCard
import com.xjtu.toolbox.ui.PrivateThings
import io.github.dzhz.ui.effect.PrivateContent
import io.github.dzhz.ui.input.appSinkFeedback
import io.github.dzhz.ui.input.appCombinedClickable
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.score.ScoreCalculator
import com.xjtu.toolbox.score.l10n.ScoreStrings
import com.xjtu.toolbox.score.l10n.ScoreStringsTable
import com.xjtu.toolbox.util.formatFixed

/** 分数的字色分档：不及格红、90 以上主题色、其余正文色。 */
@Composable
private fun scoreColor(scoreItem: ScoreItem): Color {
    // 按显示的那个分数上色：精确成绩有时没带数值，补进来是 0，不能拿它判断；等级制才退回数值
    val value = scoreItem.score.trim().toDoubleOrNull() ?: scoreItem.scoreValue
    return when {
        !ScoreCalculator.isPassed(scoreItem) -> DzhzTheme.colors.danger
        value != null && value >= 90 -> DzhzTheme.colors.accent
        else -> DzhzTheme.colors.ink
    }
}

/** 分数下面那一小行：没过写原因，过了写绩点。 */
private fun scoreSubline(scoreItem: ScoreItem, strings: ScoreStringsTable): String? {
    if (!ScoreCalculator.isPassed(scoreItem)) return scoreItem.specificReason ?: strings.scoreFailed
    return ScoreCalculator.courseGpa(scoreItem)?.let { strings.scoreGpaValue(formatFixed(it, 1)) }
}

private fun scoreMeta(scoreItem: ScoreItem, strings: ScoreStringsTable): String = buildList {
    add(strings.scoreCreditsValue(scoreItem.coursePoint.toString()))
    scoreItem.courseGroup?.let { add(it.localizedLabel(strings)) }
        ?: scoreItem.majorFlag?.takeIf { it.isNotBlank() }?.let { add(localizeMajorFlag(it, strings)) }
    if (scoreItem.examProp.isNotEmpty() && scoreItem.examProp != "初修") add(localizeExamProp(scoreItem.examProp, strings)) // l10n-ignore
    if (scoreItem.examType.isNotEmpty()) add(localizeExamType(scoreItem.examType, strings))
}.joinToString(" · ")

private fun localizeMajorFlag(raw: String, strings: ScoreStringsTable): String = when (raw) {
    "必修" -> strings.scoreMajorRequired // l10n-ignore
    "选修" -> strings.scoreMajorElective // l10n-ignore
    "限选" -> strings.scoreMajorLimitedElective // l10n-ignore
    "任选" -> strings.scoreMajorFreeElective // l10n-ignore
    "公选" -> strings.scoreMajorPublicElective // l10n-ignore
    else -> raw
}

private fun localizeExamProp(raw: String, strings: ScoreStringsTable): String = when (raw) {
    "重修" -> strings.scoreExamPropRetake // l10n-ignore
    "补考" -> strings.scoreExamPropMakeup // l10n-ignore
    "缓考" -> strings.scoreExamPropDeferred // l10n-ignore
    "旷考" -> strings.scoreExamPropAbsent // l10n-ignore
    "免修" -> strings.scoreExamPropExempt // l10n-ignore
    else -> raw
}

private fun localizeExamType(raw: String, strings: ScoreStringsTable): String = when (raw) {
    "闭卷" -> strings.scoreExamTypeClosedBook // l10n-ignore
    "开卷" -> strings.scoreExamTypeOpenBook // l10n-ignore
    "考查" -> strings.scoreExamTypeAssessment // l10n-ignore
    "考试" -> strings.scoreExamTypeExam // l10n-ignore
    "实验" -> strings.scoreExamTypeLab // l10n-ignore
    "论文" -> strings.scoreExamTypePaper // l10n-ignore
    "口试" -> strings.scoreExamTypeOral // l10n-ignore
    "答辩" -> strings.scoreExamTypeDefense // l10n-ignore
    "其他" -> strings.scoreExamTypeOther // l10n-ignore
    else -> raw
}

/**
 * 一个学期一块面板：上沿是学期名、门数、学分、学期 GPA（和兜底的「报表」胶囊），
 * 面板里一门门课用细线分开。选课算 GPA 时学期名旁边多一个整学期勾选框。
 */
@Composable
internal fun TermPanel(
    termName: String,
    scores: List<ScoreItem>,
    showGpa: Boolean,
    precision: Int,
    reportEntry: Boolean,
    onOpenReport: () -> Unit,
    selectMode: Boolean,
    selectedIds: Set<String>,
    onSelectTerm: (ids: Set<String>, pick: Boolean) -> Unit,
    /** 面板在屏幕上停留片刻后调用：静默预取这学期的分项。 */
    onPrefetch: (List<ScoreItem>) -> Unit,
    row: @Composable (ScoreItem) -> Unit,
) {
    // 快速划过的面板不触发：停一会儿才算「在看」
    LaunchedEffect(scores) {
        kotlinx.coroutines.delay(500)
        onPrefetch(scores)
    }
    val strings = ScoreStrings.current
    val termGpa = remember(scores, showGpa) { if (showGpa) ScoreCalculator.calculateGpaForCourses(scores) else null }
    val credits = remember(scores) { scores.sumOf { it.coursePoint } }
    val summary = DzhzTheme.colors.muted
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectMode) {
                val ids = remember(scores) { scores.map { it.id }.toSet() }
                val picked = ids.count { it in selectedIds }
                AppCheckbox(when (picked) {
                        0 -> ToggleableState.Off
                        ids.size -> ToggleableState.On
                        else -> ToggleableState.Indeterminate
                    }, { onSelectTerm(ids, picked < ids.size) })
                Spacer(Modifier.width(10.dp))
            }
            Text(
                termName,
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                strings.scoreTermSummary(scores.size, formatFixed(credits.toFloat(), 1)),
                style = DzhzTheme.type.note,
                color = summary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            termGpa?.let {
                Text("GPA ", style = DzhzTheme.type.note, color = summary)
                PrivateContent(PrivateThings.Amounts, strings.scorePrivateGpaSuffix(termName)) {
                    Text(formatFixed(it.gpa, precision), style = DzhzTheme.type.small, fontWeight = FontWeight.SemiBold)
                }
            }
            if (reportEntry) {
                Spacer(Modifier.width(8.dp))
                PillButton(strings.scoreReportButton, onOpenReport, small = true)
            }
        }
        SolidCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                scores.forEach { item ->
                    row(item)
                }
            }
        }
    }
}

/**
 * 面板里的一门课：左边课名与学分类别，右边分数和绩点；点一下在这一行下面展开分项，长按进选课算 GPA。
 *
 * 展开只长一次：分项多半已经在面板进屏时预取好（见 JwappScoreViewModel.prefetchDetails），手指一按下也会去拉；
 * 真没到时先占好「横条 + 两行」的位置，到了原地换上。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ScoreRow(
    scoreItem: ScoreItem,
    showCheckbox: Boolean,
    isSelected: Boolean,
    isFromReport: Boolean,
    isUnevaluated: Boolean,
    expanded: Boolean,
    detail: ScoreDetail?,
    isDetailLoading: Boolean,
    onPress: (() -> Unit)?,
    onRetry: () -> Unit,
    onClick: (() -> Unit)?,
    onLongPress: (() -> Unit)?,
) {
    val strings = ScoreStrings.current
    val primary = DzhzTheme.colors.accent
    val color = scoreColor(scoreItem)
    val meta = scoreMeta(scoreItem, strings)
    Column(
        Modifier
            .fillMaxWidth()
            .then(
                if (onPress == null) Modifier
                else Modifier.pointerInput(onPress) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        onPress()
                    }
                }
            )
            .appCombinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = appSinkFeedback(),
                enabled = onClick != null || onLongPress != null,
                onClick = { onClick?.invoke() },
                onLongClick = onLongPress,
            )
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showCheckbox) {
                AppCheckbox(isSelected, null)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        scoreItem.courseName,
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isFromReport) Tag(strings.scoreTagFromReport, color = primary)
                    if (isUnevaluated) {
                        Tag(strings.scoreTagHidden, color = DzhzTheme.colors.danger)
                    }
                }
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        meta,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            // 分数右对齐成一列，只用字色分档；遮住时颗粒不能跟着分档，否则看颜色就知道考得怎么样
            PrivateContent(PrivateThings.Amounts, strings.scorePrivateGradeSuffix(scoreItem.courseName)) {
                Column(Modifier.widthIn(min = 48.dp), horizontalAlignment = Alignment.End) {
                    Text(
                        scoreItem.score,
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.SemiBold,
                        color = color,
                        maxLines = 1,
                    )
                    scoreSubline(scoreItem, strings)?.let { sub ->
                        Text(
                            sub,
                            style = DzhzTheme.type.note,
                            color = if (ScoreCalculator.isPassed(scoreItem)) DzhzTheme.colors.muted else color,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        ExpandBody(expanded && !showCheckbox) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    // 万一数据晚到、项数和占位不同，余下的一点高度差在这里平滑补上
                    .animateContentSize(tween(240, easing = FastOutSlowInEasing))
            ) {
                when {
                    isFromReport -> Text(
                        strings.scoreReportNoDetail,
                        style = DzhzTheme.type.note,
                        color = primary,
                    )
                    detail != null && detail.itemList.isEmpty() -> Text(
                        strings.scoreNoDetail,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                    detail != null -> DetailBreakdown(detail.itemList)
                    isDetailLoading -> DetailSkeleton()
                    else -> TextLink(strings.scoreDetailRetry, onRetry)
                }
            }
        }
    }
}

/** 分项的配色：同一个主题色，越往后越淡。 */
private val SegmentAlphas = listOf(1f, 0.62f, 0.38f, 0.22f, 0.12f)

@Composable
private fun DetailBreakdown(items: List<ScoreDetailItem>) {
    val strings = ScoreStrings.current
    val primary = DzhzTheme.colors.accent
    val summary = DzhzTheme.colors.muted
    Column {
        // 占比分段条：一眼看出平时、期末各占多少
        SegmentedBar(
            items.mapIndexed { i, item -> item.itemPercent.toFloat().coerceAtLeast(0.02f) to primary.copy(alpha = SegmentAlphas[i % SegmentAlphas.size]) },
            height = 8.dp,
            trackColor = Color.Transparent,
        )
        Spacer(Modifier.height(10.dp))
        items.forEachIndexed { i, item ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(primary.copy(alpha = SegmentAlphas[i % SegmentAlphas.size]), size = 8.dp)
                Spacer(Modifier.width(10.dp))
                Text(item.itemName, style = DzhzTheme.type.small, modifier = Modifier.weight(1f))
                Text(
                    formatFixed(item.itemPercent * 100, 0) + "%",
                    style = DzhzTheme.type.note,
                    color = summary,
                    modifier = Modifier.padding(end = 16.dp),
                )
                PrivateContent(PrivateThings.Amounts, strings.scorePrivateGradeSuffix(item.itemName)) {
                    Text(item.itemScore, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        // 按占比折算的算式：每一项都有分、占比加起来是 100% 才写，否则算式本身就是错的
        val values = items.map { it.itemScoreValue }
        val totalPercent = items.sumOf { it.itemPercent }
        if (items.size > 1 && values.all { it != null } && totalPercent in 0.99..1.01) {
            val sum = items.sumOf { it.itemScoreValue!! * it.itemPercent }
            Spacer(Modifier.height(10.dp))
            SectionDivider(startInset = 0.dp, endInset = 0.dp)
            Spacer(Modifier.height(8.dp))
            PrivateContent(PrivateThings.Amounts, strings.scorePrivateFormula, color = summary) {
                Text(
                    items.joinToString(" + ") { "${trimNumber(it.itemScoreValue!!)}×${formatFixed(it.itemPercent * 100, 0)}%" } +
                        " ≈ ${formatFixed(sum, 1)}",
                    style = DzhzTheme.type.note,
                    color = summary,
                )
            }
        }
    }
}

private fun trimNumber(v: Double): String =
    if (v == kotlin.math.floor(v)) v.toLong().toString() else formatFixed(v, 1)

/** 分项加载时的占位：一条横条加两行，和最常见的「平时 + 期末」一样高。 */
@Composable
private fun DetailSkeleton() {
    Column {
        SkeletonBlock(Modifier.fillMaxWidth().height(8.dp), cornerRadius = 4.dp)
        Spacer(Modifier.height(10.dp))
        repeat(2) {
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(22.dp), verticalAlignment = Alignment.CenterVertically) {
                SkeletonBlock(Modifier.width(72.dp).height(14.dp), cornerRadius = 4.dp)
                Spacer(Modifier.weight(1f))
                SkeletonBlock(Modifier.width(36.dp).height(14.dp), cornerRadius = 4.dp)
            }
        }
    }
}

/** 各学期 GPA 的走势（总览卡里，看全部学期时才有）：按住横着划，看每学期的数。[points] 按时间从早到晚。 */
@Composable
internal fun GpaTrend(points: List<Pair<String, Double>>, precision: Int) {
    if (points.size < 2) return
    val strings = ScoreStrings.current
    val last = points.last()
    PrivateContent(PrivateThings.Amounts, strings.scorePrivateTrend) {
        TouchChart(
            strings.scoreGpaTrendTitle, "${last.first} ${formatFixed(last.second, precision)}", points.map { ChartPoint(it.first, it.second.toFloat()) },
            { formatFixed(it.toDouble(), precision) }, Modifier.fillMaxWidth().padding(top = 14.dp), height = 88.dp,
        )
    }
}

/** 总览卡底部的电子成绩单入口：跟着总览卡一起出场，不再单占一行。 */
@Composable
internal fun TranscriptFooter(onClick: () -> Unit, textColor: Color) {
    val strings = ScoreStrings.current
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        SectionDivider(startInset = 0.dp, endInset = 0.dp)
        // 在带色的卡上，标题、说明、箭头跟着卡的字色
        CompositionLocalProvider(LocalContentColor provides textColor) {
            ListRow(
                strings.transcriptTitle,
                note = strings.scoreTranscriptSubtitle,
                noteLines = 1,
                leading = { Icon(Icons.Default.Description, contentDescription = null, tint = DzhzTheme.colors.accent, modifier = Modifier.size(18.dp)) },
                chevron = true,
                contentPadding = PaddingValues(top = 8.dp),
                onClick = onClick,
            )
        }
    }
}
