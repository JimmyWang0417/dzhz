package com.xjtu.toolbox.jwapp

import com.xjtu.toolbox.ui.effect.PrivacyKind
import com.xjtu.toolbox.ui.effect.PrivateContent
import com.xjtu.toolbox.ui.input.appSinkFeedback
import com.xjtu.toolbox.ui.input.appCombinedClickable
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.score.ScoreCalculator
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.util.formatFixed
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CheckboxDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 分数的字色分档：不及格红、90 以上主题色、80 以上主题次色、其余正文色。 */
@Composable
private fun scoreColor(scoreItem: ScoreItem): Color {
    val passed = ScoreCalculator.isPassed(scoreItem)
    // 跨模块取不到 smart cast（ScoreItem 在 :core，public API property 不能自动转非空）⇒ 落成本地 val
    val value = scoreItem.scoreValue
    return when {
        !passed -> MiuixTheme.colorScheme.error
        value != null && value >= 90 -> MiuixTheme.colorScheme.primary
        value != null && value >= 80 -> MiuixTheme.colorScheme.primaryVariant
        value == null -> MiuixTheme.colorScheme.primary
        else -> MiuixTheme.colorScheme.onSurface
    }
}

/** 分数下面那一小行：没过写原因，过了写绩点。 */
private fun scoreSubline(scoreItem: ScoreItem): String? {
    if (!ScoreCalculator.isPassed(scoreItem)) return scoreItem.specificReason ?: "未通过"
    return ScoreCalculator.courseGpa(scoreItem)?.let { "绩点 ${formatFixed(it, 1)}" }
}

private fun scoreMeta(scoreItem: ScoreItem): String = buildList {
    add("${scoreItem.coursePoint} 学分")
    scoreItem.courseGroup?.let { add(it.shortLabel) }
        ?: scoreItem.majorFlag?.takeIf { it.isNotBlank() }?.let { add(it) }
    if (scoreItem.examProp.isNotEmpty() && scoreItem.examProp != "初修") add(scoreItem.examProp)
    if (scoreItem.examType.isNotEmpty()) add(scoreItem.examType)
}.joinToString(" · ")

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
    val termGpa = remember(scores, showGpa) { if (showGpa) ScoreCalculator.calculateGpaForCourses(scores) else null }
    val credits = remember(scores) { scores.sumOf { it.coursePoint } }
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectMode) {
                val ids = remember(scores) { scores.map { it.id }.toSet() }
                val picked = ids.count { it in selectedIds }
                Checkbox(
                    state = when (picked) {
                        0 -> ToggleableState.Off
                        ids.size -> ToggleableState.On
                        else -> ToggleableState.Indeterminate
                    },
                    onClick = { onSelectTerm(ids, picked < ids.size) },
                    colors = CheckboxDefaults.checkboxColors(checkedBackgroundColor = gpaSelectAccent()),
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(
                termName,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "${scores.size} 门 · ${formatFixed(credits.toFloat(), 1)} 学分",
                style = MiuixTheme.textStyles.footnote1,
                color = summary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            termGpa?.let {
                Text("GPA ", style = MiuixTheme.textStyles.footnote1, color = summary)
                PrivateContent(PrivacyKind.AMOUNTS, "${termName}GPA") {
                    Text(formatFixed(it.gpa, precision), style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold)
                }
            }
            if (reportEntry) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "报表",
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.10f))
                        .clickable(onClick = onOpenReport)
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.defaultColors(color = AppCardColor),
        ) {
            Column(Modifier.fillMaxWidth()) {
                scores.forEachIndexed { index, item ->
                    if (index > 0) {
                        Box(
                            Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(0.5.dp)
                                .background(MiuixTheme.colorScheme.dividerLine)
                        )
                    }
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
    val primary = MiuixTheme.colorScheme.primary
    val color = scoreColor(scoreItem)
    val meta = scoreMeta(scoreItem)
    Column(
        Modifier
            .fillMaxWidth()
            // 报表补上的成绩这一行铺主题色淡底，一眼和教务给的分开
            .background(if (isFromReport) lerp(AppCardColor, primary, 0.08f) else AppCardColor)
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
                Checkbox(
                    state = if (isSelected) ToggleableState.On else ToggleableState.Off,
                    onClick = onClick,
                    colors = CheckboxDefaults.checkboxColors(checkedBackgroundColor = gpaSelectAccent()),
                )
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        scoreItem.courseName,
                        style = MiuixTheme.textStyles.body1,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isFromReport) ScoreTag("报表补全", primary, primary.copy(alpha = 0.14f))
                    if (isUnevaluated) {
                        ScoreTag("看不到成绩", MiuixTheme.colorScheme.error, MiuixTheme.colorScheme.error.copy(alpha = 0.12f))
                    }
                }
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        meta,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            // 分数右对齐成一列，只用字色分档；遮住时颗粒不能跟着分档，否则看颜色就知道考得怎么样
            PrivateContent(PrivacyKind.AMOUNTS, "${scoreItem.courseName}成绩") {
                Column(Modifier.widthIn(min = 48.dp), horizontalAlignment = Alignment.End) {
                    Text(
                        scoreItem.score,
                        style = MiuixTheme.textStyles.title3,
                        fontWeight = FontWeight.SemiBold,
                        color = color,
                        maxLines = 1,
                    )
                    scoreSubline(scoreItem)?.let { sub ->
                        Text(
                            sub,
                            style = MiuixTheme.textStyles.footnote2,
                            color = if (ScoreCalculator.isPassed(scoreItem)) MiuixTheme.colorScheme.onSurfaceVariantSummary else color,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = expanded && !showCheckbox,
            enter = expandVertically(tween(300, easing = FastOutSlowInEasing), expandFrom = Alignment.Top) +
                fadeIn(tween(220, delayMillis = 60)),
            exit = shrinkVertically(tween(260, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Top) +
                fadeOut(tween(160)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    // 万一数据晚到、项数和占位不同，余下的一点高度差在这里平滑补上
                    .animateContentSize(tween(240, easing = FastOutSlowInEasing))
            ) {
                when {
                    isFromReport -> Text(
                        "教务暂不显示这门成绩（多为未评教），这里的分数取自成绩报表，没有分项。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = primary,
                    )
                    detail != null && detail.itemList.isEmpty() -> Text(
                        "这门课没有分项成绩",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    detail != null -> DetailBreakdown(detail.itemList)
                    isDetailLoading -> DetailSkeleton()
                    else -> Text(
                        "分项成绩没加载出来，点此重试",
                        style = MiuixTheme.textStyles.body2,
                        color = primary,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onRetry).padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}

/** 分项的配色：同一个主题色，越往后越淡。 */
private val SegmentAlphas = listOf(1f, 0.62f, 0.38f, 0.22f, 0.12f)

@Composable
private fun DetailBreakdown(items: List<ScoreDetailItem>) {
    val primary = MiuixTheme.colorScheme.primary
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Column {
        // 占比分段条：一眼看出平时、期末各占多少
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            items.forEachIndexed { i, item ->
                Box(
                    Modifier.weight(item.itemPercent.toFloat().coerceAtLeast(0.02f)).fillMaxHeight()
                        .background(primary.copy(alpha = SegmentAlphas[i % SegmentAlphas.size]))
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        items.forEachIndexed { i, item ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(primary.copy(alpha = SegmentAlphas[i % SegmentAlphas.size])))
                Spacer(Modifier.width(10.dp))
                Text(item.itemName, style = MiuixTheme.textStyles.body2, modifier = Modifier.weight(1f))
                Text(
                    formatFixed(item.itemPercent * 100, 0) + "%",
                    style = MiuixTheme.textStyles.footnote1,
                    color = summary,
                    modifier = Modifier.padding(end = 16.dp),
                )
                PrivateContent(PrivacyKind.AMOUNTS, "${item.itemName}成绩") {
                    Text(item.itemScore, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        // 按占比折算的算式：每一项都有分、占比加起来是 100% 才写，否则算式本身就是错的
        val values = items.map { it.itemScoreValue }
        val totalPercent = items.sumOf { it.itemPercent }
        if (items.size > 1 && values.all { it != null } && totalPercent in 0.99..1.01) {
            val sum = items.sumOf { it.itemScoreValue!! * it.itemPercent }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(MiuixTheme.colorScheme.dividerLine))
            Spacer(Modifier.height(8.dp))
            PrivateContent(PrivacyKind.AMOUNTS, "总评算式", color = summary) {
                Text(
                    items.joinToString(" + ") { "${trimNumber(it.itemScoreValue!!)}×${formatFixed(it.itemPercent * 100, 0)}%" } +
                        " ≈ ${formatFixed(sum, 1)}",
                    style = MiuixTheme.textStyles.footnote1,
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
    val block = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    Column {
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(block))
        Spacer(Modifier.height(10.dp))
        repeat(2) {
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(22.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(72.dp).height(14.dp).clip(RoundedCornerShape(4.dp)).background(block))
                Spacer(Modifier.weight(1f))
                Box(Modifier.width(36.dp).height(14.dp).clip(RoundedCornerShape(4.dp)).background(block))
            }
        }
    }
}

/**
 * 各学期 GPA 的走势细线（总览卡里，看全部学期时才有）：点是每学期，最后一个点标出数值。
 * [points] 按时间从早到晚。
 */
@Composable
internal fun GpaTrend(points: List<Pair<String, Double>>, precision: Int, textColor: Color) {
    if (points.size < 2) return
    val line = MiuixTheme.colorScheme.primary
    val values = points.map { it.second }
    val lo = values.min()
    val hi = values.max()
    val span = (hi - lo).takeIf { it > 0.05 } ?: 0.05
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            val pad = 5.dp.toPx()
            val w = size.width - pad * 2
            val h = size.height - pad * 2
            val offsets = values.mapIndexed { i, v ->
                Offset(pad + w * i / (values.size - 1), pad + h * (1f - ((v - lo) / span).toFloat()))
            }
            val path = Path().apply {
                moveTo(offsets.first().x, offsets.first().y)
                offsets.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, line.copy(alpha = 0.55f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            offsets.forEachIndexed { i, o ->
                val last = i == offsets.lastIndex
                drawCircle(line, radius = if (last) 4.dp.toPx() else 2.5.dp.toPx(), center = o)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
            Text(points.first().first, style = MiuixTheme.textStyles.footnote2, color = textColor.copy(alpha = 0.5f))
            Spacer(Modifier.weight(1f))
            val ink = textColor.copy(alpha = 0.7f)
            Text("${points.last().first} · ", style = MiuixTheme.textStyles.footnote2, color = ink)
            PrivateContent(PrivacyKind.AMOUNTS, "${points.last().first}GPA", color = ink) {
                Text(formatFixed(points.last().second, precision), style = MiuixTheme.textStyles.footnote2, color = ink)
            }
        }
    }
}

/** 总览卡底部的电子成绩单入口：跟着总览卡一起出场，不再单占一行。 */
@Composable
internal fun TranscriptFooter(onClick: () -> Unit, textColor: Color) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(textColor.copy(alpha = 0.12f)))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = appSinkFeedback(),
                    onClick = onClick,
                )
                .padding(top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Description,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("电子成绩单", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, color = textColor)
            Spacer(Modifier.width(8.dp))
            Text(
                "官方签章 PDF",
                style = MiuixTheme.textStyles.footnote1,
                color = textColor.copy(alpha = 0.5f),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = textColor.copy(alpha = 0.4f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
