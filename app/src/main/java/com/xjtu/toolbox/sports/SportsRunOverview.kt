package com.xjtu.toolbox.sports

import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.lists.LegendItem
import io.github.dzhz.ui.lists.Legend
import io.github.dzhz.ui.media.RingPart
import io.github.dzhz.ui.media.RingChart
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.SectionDivider
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.schedule.TermWeeks
import io.github.dzhz.ui.controls.PillButton
import com.xjtu.toolbox.ui.rememberCampusNow
import io.github.dzhz.ui.theme.SemanticColors
import kotlinx.datetime.LocalDate
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.rememberElementAnchor
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

@Composable
internal fun SportsRunDashboard(
    page: SportsPage.Run,
    today: LocalDate = rememberCampusNow().date,
    onRecords: (() -> Unit)? = null,
    onLoadMore: (() -> Unit)? = null,
    loading: Boolean = false,
) {
    val score = page.score ?: return
    if (score.fields.any { it.value.trim() == "免跑" }) { // l10n-ignore
        SportsCard { RunInformationFields(listOf(SportsField(AppStrings.current.sportsOvSchoolScore, AppStrings.current.sportsOvExempt))) }
        return
    }
    val counts = score.runCounts
    if (counts == null) {
        SportsCard {
            Text(AppStrings.current.sportsOvIncompleteAb, style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted)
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
            RunCardHeader(AppStrings.current.sportsOvTermProgress)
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
                    forecast.week < 1 -> AppStrings.current.sportsOvNotStarted
                    forecast.week > 14 -> AppStrings.current.sportsOvEnded
                    else -> AppStrings.current.sportsOvWeekNum(forecast.week)
                }
                val thisWeek = when {
                    week in 1..14 && weeks?.complete == true -> AppStrings.current.sportsOvWeekCounted(observed)
                    week in 1..14 && observed > 0 -> AppStrings.current.sportsOvWeekRead(observed)
                    else -> ""
                }
                SectionDivider(0.dp, 0.dp)
                Text(AppStrings.current.sportsOvDeadline(timing, thisWeek, forecast.deadline), style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted)
            }
        }
        if (start != null && forecast != null && weeks != null) {
            SportsCard { RunWeekCalendar(weeks, start, forecast.week) }
            if (!weeks.complete || weeks.outsidePeriodRecords > 0)
                SportsCard { RunRecordCheck(page, weeks, onRecords, onLoadMore, loading) }
        } else {
            SportsCard {
                Text(page.calendarError ?: AppStrings.current.sportsOvMissingTermStart, style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted)
            }
        }
    }
}

@Composable
private fun SportsRunRing(counts: SportsRunCounts) {
    val primary = DzhzTheme.colors.accent
    val secondary = SemanticColors.current.success.foreground
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RingChart(
            listOf(RingPart(counts.normal.toFloat(), primary, AppStrings.current.sportsOvTypeA), RingPart(counts.b * 0.5f, secondary, AppStrings.current.sportsOvTypeB)),
            "乐跑环形统计，A类${counts.normal}次，B类${counts.b}次，${sportsPoints(counts.points)}分，目标40分", // l10n-ignore
            total = maxOf(40f, counts.points.toFloat()), title = "目标 40 分", size = 144.dp, format = { "${sportsPoints(it.toDouble())} 分" }, // l10n-ignore
        )
        Legend(listOf(LegendItem("A 类 ${counts.normal} 次", primary), LegendItem("B 类 ${counts.b} 次", secondary))) // l10n-ignore
    }
}

@Composable
private fun RunOutlook(forecast: SportsRunForecast?, counts: SportsRunCounts) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val label = when {
            counts.points >= 40 -> "已达标" // l10n-ignore
            forecast == null -> "待获取日程" // l10n-ignore
            forecast.outlook == SportsRunOutlook.POSSIBLE -> "仍可达标" // l10n-ignore
            forecast.outlook == SportsRunOutlook.CHECK_THIS_WEEK -> "需核对本周记录" // l10n-ignore
            // 不是名额：学校按周、按天限跑的次数，剩下能跑的次数不够凑满分数（#939）
            else -> "剩余次数不够达标" // l10n-ignore
        }
        val tone = when {
            counts.points >= 40 -> SemanticColors.current.success.foreground
            forecast?.outlook == SportsRunOutlook.IMPOSSIBLE -> SemanticColors.current.danger.foreground
            forecast?.outlook == SportsRunOutlook.CHECK_THIS_WEEK -> SemanticColors.current.warning.foreground
            else -> DzhzTheme.colors.accent
        }
        Tag(label, color = tone)
        if (counts.points < 40) {
            RunStat("还差", "${sportsPoints(40 - counts.points)} 分") // l10n-ignore
            if (forecast != null) {
                RunStat("剩余可跑次数", if (forecast.remainingMin == forecast.remainingMax) AppStrings.current.sportsOvRemainingExact(forecast.remainingMax) // l10n-ignore
                    else AppStrings.current.sportsOvRemainingRange(forecast.remainingMin, forecast.remainingMax))
                RunStat(AppStrings.current.sportsOvMaxPts, AppStrings.current.sportsOvPtsValue(sportsPoints(forecast.maximumPoints)))
            }
        }
    }
}

@Composable
private fun RunStat(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        Text(value, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun RunRecordCheck(
    page: SportsPage.Run, weeks: SportsRunWeeks, onRecords: (() -> Unit)?, onLoadMore: (() -> Unit)?, loading: Boolean,
) {
    var show by remember(page) { mutableStateOf(false) }
    val reason = when {
        page.scoreError != null -> page.scoreError
        page.records == null -> AppStrings.current.sportsOvCheckReadFailed
        page.recordsError != null -> AppStrings.current.sportsOvCheckIncompleteUpdate
        page.records.hasMore -> AppStrings.current.sportsOvCheckIncompleteLoad
        weeks.unparsedRecords > 0 -> AppStrings.current.sportsOvCheckUnparsed(weeks.unparsedRecords)
        page.score?.runCounts?.let { it.normal != weeks.totalA || it.b != weeks.totalB } == true ->
            AppStrings.current.sportsOvCheckMismatch(weeks.totalA, weeks.totalB)
        else -> AppStrings.current.sportsOvCheckOutside(weeks.outsidePeriodRecords)
    }
    // 「记录校对」对话框从这一行标题长出来，标题一路飞成对话框标题；关掉时缩回去
    val anchor = rememberElementAnchor()
    RunCardHeader(AppStrings.current.sportsOvReconcileTitle, AppStrings.current.sportsOvReconcileView, anchor = anchor) { show = true }
    Text(reason, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
    RoundDialog(show = show, title = AppStrings.current.sportsOvReconcileTitle, anchor = anchor, onDismissRequest = { show = false }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f, fill = false).heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(reason, style = DzhzTheme.type.small)
                Text(AppStrings.current.sportsOvWeek1Label(page.start?.toString().orEmpty()), style = DzhzTheme.type.small)
                page.records?.items.orEmpty().filter { row ->
                    row.count == null || row.kind == null || page.start?.let { sportsRunDate(row.monthLabel, row.dayLabel, it) } == null
                }.forEach { row ->
                    Text("${row.kind?.name.orEmpty()} 类 · ${row.monthLabel} ${row.dayLabel}\n" + // l10n-ignore
                        row.fields.joinToString(" · ") { "${it.label}：${it.value}" }, style = DzhzTheme.type.small)
                }
            }
            if (onLoadMore != null) PillButton(AppStrings.current.sportsRunLoadMore, { show = false; onLoadMore() },
                enabled = !loading, modifier = Modifier.fillMaxWidth(), primary = true)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                PillButton(CommonStrings.current.close, { show = false }, modifier = Modifier.weight(1f))
                if (onRecords != null) PillButton(AppStrings.current.sportsOvViewRecords, { show = false; onRecords() },
                    modifier = Modifier.weight(1f), primary = onLoadMore == null)
            }
        }
    }
}
