package com.xjtu.toolbox.sports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.ui.rememberCampusNow
import com.xjtu.toolbox.ui.theme.SemanticColors
import kotlinx.datetime.LocalDate
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.overlay.MorphDialog
import com.xjtu.toolbox.ui.overlay.rememberElementAnchor

@Composable
internal fun SportsRunDashboard(
    page: SportsPage.Run,
    today: LocalDate = rememberCampusNow().date,
    onRecords: (() -> Unit)? = null,
    onLoadMore: (() -> Unit)? = null,
    loading: Boolean = false,
) {
    val score = page.score ?: return
    if (score.fields.any { it.value.trim() == "免跑" }) {
        SportsCard { RunInformationFields(listOf(SportsField("学校成绩", "免跑"))) }
        return
    }
    val counts = score.runCounts
    if (counts == null) {
        SportsCard {
            Text("学校未返回完整的 A / B 类次数，暂无法计算达标进度。", style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        return
    }
    val start = page.start
    val recordsVerified = page.records?.hasMore == false && page.recordsError == null && page.scoreError == null
    val weeks = remember(page.records, start, counts, recordsVerified) {
        start?.let {
            val parsed = sportsRunWeeks(page.records?.items, it, counts)
            if (recordsVerified) parsed else parsed.copy(complete = false)
        }
    }
    val week = start?.let { TermWeeks.weekOf(it, today) }
    val observed = weeks?.weeks?.getOrNull((week ?: 0) - 1)?.let { it.a + it.b } ?: 0
    val forecast = start?.let { sportsRunForecast(it, today, counts, if (weeks?.complete == true) observed else null, observed) }
    val largeFont = LocalDensity.current.fontScale > 1.3f
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SportsCard {
            RunCardHeader("学期进度")
            BoxWithConstraints {
                if (maxWidth < 280.dp || largeFont) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        SportsRunRing(counts)
                        RunOutlook(forecast, counts)
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        SportsRunRing(counts)
                        Column(Modifier.weight(1f)) { RunOutlook(forecast, counts) }
                    }
                }
            }
            if (forecast != null) {
                val timing = when {
                    forecast.week < 1 -> "学期尚未开始"
                    forecast.week > 14 -> "计次已截止"
                    else -> "第 ${forecast.week} 周"
                }
                val thisWeek = when {
                    week in 1..14 && weeks?.complete == true -> " · 本周已计入 $observed 次"
                    week in 1..14 && observed > 0 -> " · 本周已读取 $observed 次"
                    else -> ""
                }
                HorizontalDivider()
                Text("$timing$thisWeek · 截止 ${forecast.deadline}", style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        if (start != null && forecast != null && weeks != null) {
            SportsCard { RunWeekCalendar(weeks, start, forecast.week) }
            if (!weeks.complete || weeks.outsidePeriodRecords > 0)
                SportsCard { RunRecordCheck(page, weeks, onRecords, onLoadMore, loading) }
        } else {
            SportsCard {
                Text(page.calendarError ?: "日程尚未返回该学期起始时间，请刷新后重试。", style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
private fun SportsRunRing(counts: SportsRunCounts) {
    val primary = MiuixTheme.colorScheme.primary
    val secondary = SemanticColors.current.success.foreground
    val diameter = (144f * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)).dp
    Box(Modifier.size(diameter).semantics {
        contentDescription = "乐跑环形统计，A类${counts.normal}次，B类${counts.b}次，${sportsPoints(counts.points)}分，目标40分"
    }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 10.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            val top = Offset(inset, inset)
            val denominator = maxOf(40f, counts.points.toFloat())
            val a = (counts.normal / denominator).coerceIn(0f, 1f) * 360f
            val b = (counts.b * .5f / denominator * 360f).coerceIn(0f, 360f - a)
            drawArc(primary.copy(alpha = .08f), -90f, 360f, false, top, arcSize, style = Stroke(stroke))
            if (a > 0) drawArc(primary, -90f, a, false, top, arcSize, style = Stroke(stroke, cap = StrokeCap.Butt))
            if (b > 0) drawArc(secondary, -90f + a, b, false, top, arcSize, style = Stroke(stroke, cap = StrokeCap.Butt))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${sportsPoints(counts.points)} 分", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold)
            Text("A 类 ${counts.normal} 次", style = MiuixTheme.textStyles.footnote1, color = primary)
            Text("B 类 ${counts.b} 次", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Text("目标 40 分", style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
private fun RunOutlook(forecast: SportsRunForecast?, counts: SportsRunCounts) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val label = when {
            counts.points >= 40 -> "已达标"
            forecast == null -> "待获取日程"
            forecast.outlook == SportsRunOutlook.POSSIBLE -> "仍可达标"
            forecast.outlook == SportsRunOutlook.CHECK_THIS_WEEK -> "需核对本周记录"
            // 不是名额：学校按周、按天限跑的次数，剩下能跑的次数不够凑满分数（#939）
            else -> "剩余次数不够达标"
        }
        val tone = when {
            counts.points >= 40 -> SemanticColors.current.success.foreground
            forecast?.outlook == SportsRunOutlook.IMPOSSIBLE -> SemanticColors.current.danger.foreground
            forecast?.outlook == SportsRunOutlook.CHECK_THIS_WEEK -> SemanticColors.current.warning.foreground
            else -> MiuixTheme.colorScheme.primary
        }
        Text(label, style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.SemiBold, color = tone)
        if (counts.points < 40) {
            RunStat("还差", "${sportsPoints(40 - counts.points)} 分")
            if (forecast != null) {
                RunStat("剩余可跑次数", if (forecast.remainingMin == forecast.remainingMax) "${forecast.remainingMax} 次"
                    else "${forecast.remainingMin}–${forecast.remainingMax} 次")
                RunStat("最高可得", "${sportsPoints(forecast.maximumPoints)} 分")
            }
        }
    }
}

@Composable
private fun RunStat(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(value, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun RunRecordCheck(
    page: SportsPage.Run, weeks: SportsRunWeeks, onRecords: (() -> Unit)?, onLoadMore: (() -> Unit)?, loading: Boolean,
) {
    var show by remember(page) { mutableStateOf(false) }
    val reason = when {
        page.scoreError != null -> page.scoreError
        page.records == null -> "记录读取失败"
        page.recordsError != null -> "记录尚未更新完整"
        page.records.hasMore -> "记录尚未加载完整"
        weeks.unparsedRecords > 0 -> "${weeks.unparsedRecords} 条记录的日期或次数无法识别"
        page.score?.runCounts?.let { it.normal != weeks.totalA || it.b != weeks.totalB } == true ->
            "明细 A ${weeks.totalA} / B ${weeks.totalB} 次，与学校统计不一致"
        else -> "${weeks.outsidePeriodRecords} 条记录位于第 1–14 周以外"
    }
    // 「记录校对」对话框从这一行标题长出来，标题一路飞成对话框标题；关掉时缩回去
    val anchor = rememberElementAnchor()
    RunCardHeader("记录校对", "查看", anchor = anchor) { show = true }
    Text(reason, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    MorphDialog(show = show, title = "记录校对", anchor = anchor, onDismissRequest = { show = false }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f, fill = false).heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(reason, style = MiuixTheme.textStyles.body2)
                Text("日程第 1 周：${page.start}", style = MiuixTheme.textStyles.body2)
                page.records?.items.orEmpty().filter { row ->
                    row.count == null || row.kind == null || page.start?.let { sportsRunDate(row.monthLabel, row.dayLabel, it) } == null
                }.forEach { row ->
                    Text("${row.kind?.name.orEmpty()} 类 · ${row.monthLabel} ${row.dayLabel}\n" +
                        row.fields.joinToString(" · ") { "${it.label}：${it.value}" }, style = MiuixTheme.textStyles.body2)
                }
            }
            if (onLoadMore != null) TextButton("加载更多记录", { show = false; onLoadMore() },
                enabled = !loading, modifier = Modifier.fillMaxWidth())
            if (onRecords != null) TextButton("查看乐跑记录", { show = false; onRecords() }, modifier = Modifier.fillMaxWidth())
            TextButton("关闭", { show = false }, modifier = Modifier.fillMaxWidth())
        }
    }
}
