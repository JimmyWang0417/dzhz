package com.xjtu.toolbox.sports

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.fitness.SportsField
import com.xjtu.toolbox.fitness.SportsInformation
import com.xjtu.toolbox.fitness.SportsRunCounts
import com.xjtu.toolbox.fitness.SportsRunForecast
import com.xjtu.toolbox.fitness.SportsRunKind
import com.xjtu.toolbox.fitness.SportsRunOutlook
import com.xjtu.toolbox.fitness.SportsRunRecord
import com.xjtu.toolbox.fitness.SportsRunWeeks
import com.xjtu.toolbox.fitness.sportsRunDate
import com.xjtu.toolbox.fitness.sportsRunForecast
import com.xjtu.toolbox.fitness.sportsRunWeeks
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.todayOnCampus
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.lists.ExpandArrow
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.lists.Legend
import io.github.dzhz.ui.lists.LegendItem
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.media.MiniBar
import io.github.dzhz.ui.media.MiniBars
import io.github.dzhz.ui.media.RingChart
import io.github.dzhz.ui.media.RingPart
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.morphSource
import io.github.dzhz.ui.overlay.rememberElementAnchor
import io.github.dzhz.ui.overlay.rememberMorphSharedText
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.SemanticColors
import kotlinx.datetime.LocalDate

internal fun LazyListScope.sportsRunContent(
    page: CampusSportsPageData.Run,
    target: CampusSportsDest.Run,
    controller: CampusSportsController,
    kind: SportsRunKind?,
    onKind: (SportsRunKind?) -> Unit,
    month: String,
    onMonth: (String) -> Unit,
    overviewExtras: (@Composable () -> Unit)? = null,
) {
    val s = CampusStrings.current
    if (page.term.isBlank()) {
        item("run-no-terms") { EmptyState(s.campusSportsRunNoTerms) }
        return
    }
    if (!target.records) {
        sportsRunOverview(page, target, controller, overviewExtras)
    } else {
        sportsRunRecords(page, target, controller, kind, onKind, month, onMonth)
    }
}

private fun LazyListScope.sportsRunOverview(
    page: CampusSportsPageData.Run,
    target: CampusSportsDest.Run,
    controller: CampusSportsController,
    overviewExtras: (@Composable () -> Unit)?,
) {
    val s = CampusStrings.current
    page.scoreError?.let { message ->
        item("run-score-error") {
            RunQueryNotice(s.campusSportsRunScoreStale, message) { controller.load(refresh = true) }
        }
    }
    page.score?.let { score ->
        item("run-dashboard") {
            SportsRunDashboard(
                page = page,
                onRecords = { controller.open(target.copy(term = page.term, records = true), replace = true) },
                onLoadMore = if (page.records?.hasMore == true) controller::moreRecords else null,
                loading = controller.stateFor(target).loading,
            )
        }
        if (score.fields.isNotEmpty()) {
            item("run-school-score") {
                var expanded by rememberSaveable(page.term) { mutableStateOf(false) }
                SolidCard(Modifier.fillMaxWidth()) {
                    ExpandRow(
                        title = s.campusSportsRunSchoolStats,
                        expanded = expanded,
                        onToggle = { expanded = !expanded },
                        trailing = {
                            Text(
                                if (expanded) s.campusSportsRunCollapse else s.campusSportsRunExpand,
                                style = DzhzTheme.type.note,
                                color = DzhzTheme.colors.muted,
                            )
                        },
                    ) {
                        Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                            RunInformationFields(score.fields)
                        }
                    }
                }
            }
        }
    }
    page.recordsError?.let { message ->
        item("run-records-err-ov") {
            RunQueryNotice(
                title = if (page.records == null) s.campusSportsRunRecordsUnavail else s.campusSportsRunRecordsCheck,
                message = message,
                onRetry = { controller.load(refresh = true) },
            )
        }
    }
    if (overviewExtras != null) {
        item("run-overview-extras") {
            overviewExtras()
        }
    }
}

@Composable
internal fun SportsRunDashboard(
    page: CampusSportsPageData.Run,
    today: LocalDate = todayOnCampus(),
    onRecords: (() -> Unit)? = null,
    onLoadMore: (() -> Unit)? = null,
    loading: Boolean = false,
) {
    val s = CampusStrings.current
    val score = page.score ?: return
    if (score.fields.any { it.value.trim() == "免跑" }) { // l10n-ignore
        SportsCard { RunInformationFields(listOf(SportsField(s.campusSportsOvSchoolScore, s.campusSportsOvExempt))) }
        return
    }
    val counts = score.runCounts
    if (counts == null) {
        SportsCard {
            Text(s.campusSportsOvIncompleteAb, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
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
    val forecast = start?.let {
        sportsRunForecast(it, today, counts, if (weeks?.complete == true) observed else null, observed)
    }
    val largeFont = LocalDensity.current.fontScale > 1.3f

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SportsCard {
            RunCardHeader(s.campusSportsOvTermProgress)
            BoxWithConstraints {
                if (maxWidth < 280.dp || largeFont) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        SportsRunRing(counts)
                        RunOutlook(forecast, counts)
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SportsRunRing(counts)
                        Column(Modifier.weight(1f)) { RunOutlook(forecast, counts) }
                    }
                }
            }
            if (forecast != null) {
                val timing = when {
                    forecast.week < 1 -> s.campusSportsOvNotStarted
                    forecast.week > 14 -> s.campusSportsOvEnded
                    else -> s.campusSportsOvWeekNum(forecast.week)
                }
                val thisWeek = when {
                    week in 1..14 && weeks?.complete == true -> s.campusSportsOvWeekCounted(observed)
                    week in 1..14 && observed > 0 -> s.campusSportsOvWeekRead(observed)
                    else -> ""
                }
                SectionDivider(0.dp, 0.dp)
                Text(
                    s.campusSportsOvDeadline(timing, thisWeek, forecast.deadline),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
        }
        if (start != null && forecast != null && weeks != null) {
            SportsCard { RunWeekCalendar(weeks, start, forecast.week) }
            if (!weeks.complete || weeks.outsidePeriodRecords > 0) {
                SportsCard { RunRecordCheck(page, weeks, onRecords, onLoadMore, loading) }
            }
        } else {
            SportsCard {
                Text(
                    page.calendarError ?: s.campusSportsOvMissingTermStart,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
        }
    }
}

@Composable
private fun SportsRunRing(counts: SportsRunCounts) {
    val s = CampusStrings.current
    val primary = DzhzTheme.colors.accent
    val secondary = SemanticColors.current.success.foreground
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RingChart(
            parts = listOf(
                RingPart(counts.normal.toFloat(), primary, s.campusSportsOvTypeA),
                RingPart(counts.b * 0.5f, secondary, s.campusSportsOvTypeB),
            ),
            description = s.campusSportsOvRingCd(counts.normal, counts.b, campusSportsPoints(counts.points)),
            total = maxOf(40f, counts.points.toFloat()),
            title = s.campusSportsOvTargetTitle,
            size = 144.dp,
            format = { s.campusSportsOvPtsValue(campusSportsPoints(it.toDouble())) },
        )
        Legend(
            listOf(
                LegendItem(s.campusSportsOvLegendA(counts.normal), primary),
                LegendItem(s.campusSportsOvLegendB(counts.b), secondary),
            ),
        )
    }
}

@Composable
private fun RunOutlook(forecast: SportsRunForecast?, counts: SportsRunCounts) {
    val s = CampusStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val label = when {
            counts.points >= 40 -> s.campusSportsOvStatusAchieved
            forecast == null -> s.campusSportsOvStatusNoCalendar
            forecast.outlook == SportsRunOutlook.POSSIBLE -> s.campusSportsOvStatusPossible
            forecast.outlook == SportsRunOutlook.CHECK_THIS_WEEK -> s.campusSportsOvStatusCheckWeek
            else -> s.campusSportsOvStatusImpossible
        }
        val tone = when {
            counts.points >= 40 -> SemanticColors.current.success.foreground
            forecast?.outlook == SportsRunOutlook.IMPOSSIBLE -> SemanticColors.current.danger.foreground
            forecast?.outlook == SportsRunOutlook.CHECK_THIS_WEEK -> SemanticColors.current.warning.foreground
            else -> DzhzTheme.colors.accent
        }
        Tag(label, color = tone)
        if (counts.points < 40) {
            RunStat(s.campusSportsOvDeficit, s.campusSportsOvPtsValue(campusSportsPoints(40 - counts.points)))
            if (forecast != null) {
                RunStat(
                    s.campusSportsOvRemainingRuns,
                    if (forecast.remainingMin == forecast.remainingMax) {
                        s.campusSportsOvRemainingExact(forecast.remainingMax)
                    } else {
                        s.campusSportsOvRemainingRange(forecast.remainingMin, forecast.remainingMax)
                    },
                )
                RunStat(s.campusSportsOvMaxPts, s.campusSportsOvPtsValue(campusSportsPoints(forecast.maximumPoints)))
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
private fun RunWeekCalendar(value: SportsRunWeeks, start: LocalDate, currentWeek: Int) {
    val s = CampusStrings.current
    var selected by rememberSaveable(start.toString(), currentWeek) { mutableIntStateOf(currentWeek.coerceIn(1, 14)) }
    val primary = DzhzTheme.colors.accent
    val bColor = SemanticColors.current.success.foreground
    val summary = DzhzTheme.colors.muted
    val fontScale = LocalDensity.current.fontScale

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(s.campusSportsDashWeeklyTitle, Modifier.weight(1f), style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
            Text(s.campusSportsDashWeeklySub, style = DzhzTheme.type.note, color = summary)
        }
        Legend(listOf(LegendItem(s.campusSportsDashLegendA, primary), LegendItem(s.campusSportsDashLegendB, bColor)))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = (maxWidth / (40.dp * fontScale.coerceAtLeast(1f))).toInt().coerceIn(3, 7)
            MiniBars(
                bars = value.weeks.map { week ->
                    val known = value.complete || week.number in value.observedWeeks
                    MiniBar(
                        parts = listOf(week.a.toFloat() to primary, week.b.toFloat() to bColor),
                        label = "${week.number}",
                        known = known,
                        note = if (known) {
                            s.campusSportsDashWeekCd(week.number, if (value.complete) "" else s.campusSportsDashReadPrefix, week.a, week.b)
                        } else {
                            s.campusSportsDashWeekSyncCd(week.number)
                        },
                    )
                },
                max = value.weeks.maxOf { it.a + it.b }.coerceAtLeast(3).toFloat(),
                columns = columns,
                isPicked = { value.weeks[it].number == selected },
                onPick = { selected = value.weeks[it].number },
            )
        }
        SectionDivider(0.dp, 0.dp, Modifier.padding(top = 2.dp))
        val week = value.weeks[selected - 1]
        Text(
            s.campusSportsDashWeekRange(selected, TermWeeks.dateOf(start, selected, 1), TermWeeks.dateOf(start, selected, 7)),
            style = DzhzTheme.type.small,
        )
        Text(
            if (value.complete || selected in value.observedWeeks) {
                s.campusSportsDashWeekSummary(
                    if (value.complete) "" else s.campusSportsDashReadPrefix,
                    week.a,
                    week.b,
                    campusSportsPoints(week.a + week.b * 0.5),
                )
            } else {
                s.campusSportsDashWeekPending
            },
            style = DzhzTheme.type.note,
            color = summary,
        )
    }
}

@Composable
private fun RunRecordCheck(
    page: CampusSportsPageData.Run,
    weeks: SportsRunWeeks,
    onRecords: (() -> Unit)?,
    onLoadMore: (() -> Unit)?,
    loading: Boolean,
) {
    val s = CampusStrings.current
    val common = CommonStrings.current
    var show by remember(page) { mutableStateOf(false) }
    val reason = when {
        page.scoreError != null -> page.scoreError
        page.records == null -> s.campusSportsOvCheckReadFailed
        page.recordsError != null -> s.campusSportsOvCheckIncompleteUpdate
        page.records.hasMore -> s.campusSportsOvCheckIncompleteLoad
        weeks.unparsedRecords > 0 -> s.campusSportsOvCheckUnparsed(weeks.unparsedRecords)
        page.score?.runCounts?.let { it.normal != weeks.totalA || it.b != weeks.totalB } == true ->
            s.campusSportsOvCheckMismatch(weeks.totalA, weeks.totalB)
        else -> s.campusSportsOvCheckOutside(weeks.outsidePeriodRecords)
    }
    val anchor = rememberElementAnchor()
    RunCardHeader(s.campusSportsOvReconcileTitle, s.campusSportsOvReconcileView, anchor = anchor) { show = true }
    Text(reason, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
    RoundDialog(show = show, title = s.campusSportsOvReconcileTitle, anchor = anchor, onDismissRequest = { show = false }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.weight(1f, fill = false).heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(reason, style = DzhzTheme.type.small)
                Text(s.campusSportsOvWeekOneLabel(page.start?.toString().orEmpty()), style = DzhzTheme.type.small)
                page.records?.items.orEmpty().filter { row ->
                    row.count == null || row.kind == null || page.start?.let { sportsRunDate(row.monthLabel, row.dayLabel, it) } == null
                }.forEach { row ->
                    Text(
                        s.campusSportsQKindCount(row.kind?.name.orEmpty(), row.count ?: 0) +
                            " · ${row.monthLabel} ${row.dayLabel}\n" +
                            row.fields.joinToString(" · ") { "${it.label}: ${it.value}" },
                        style = DzhzTheme.type.small,
                    )
                }
            }
            if (onLoadMore != null) {
                PillButton(
                    s.campusSportsRunLoadMore,
                    onClick = { show = false; onLoadMore() },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton(common.close, onClick = { show = false }, modifier = Modifier.weight(1f))
                if (onRecords != null) {
                    PillButton(
                        s.campusSportsOvViewRecords,
                        onClick = { show = false; onRecords() },
                        modifier = Modifier.weight(1f),
                        primary = onLoadMore == null,
                    )
                }
            }
        }
    }
}

private fun LazyListScope.sportsRunRecords(
    page: CampusSportsPageData.Run,
    target: CampusSportsDest.Run,
    controller: CampusSportsController,
    kind: SportsRunKind?,
    onKind: (SportsRunKind?) -> Unit,
    month: String,
    onMonth: (String) -> Unit,
) {
    val s = CampusStrings.current
    if (page.score != null) {
        page.scoreError?.let { message ->
            item("run-rec-cached") { RunQueryNotice(s.campusSportsRunUsingCached, message) { controller.load(refresh = true) } }
        }
    }
    page.recordsError?.let { message ->
        item("run-rec-err") { RunQueryNotice(s.campusSportsRunCheckRecords, message) { controller.load(refresh = true) } }
    }
    page.records?.let { records ->
        val otherLabel = s.campusSportsRunOtherRecords
        val allGroups = runRecordGroups(records.items, null, "", page.start, otherLabel)
        val groups = runRecordGroups(records.items, kind, month, page.start, otherLabel)
        item("run-record-filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SportsFilters(
                    tabs = listOf(s.campusSportsRunFilterAll, s.campusSportsRunFilterA, s.campusSportsRunFilterB),
                    selectedTabIndex = when (kind) {
                        null -> 0
                        SportsRunKind.A -> 1
                        SportsRunKind.B -> 2
                    },
                ) {
                    onKind(
                        when (it) {
                            1 -> SportsRunKind.A
                            2 -> SportsRunKind.B
                            else -> null
                        },
                    )
                }
                Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        s.campusSportsRunRecordsCount(groups.sumOf { it.second.size }),
                        Modifier.weight(1f),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                    RunOptionPicker(
                        label = month.ifBlank { s.campusSportsRunAllMonths },
                        title = s.campusSportsRunPickMonth,
                        options = listOf("" to s.campusSportsRunAllMonths) + allGroups.map { it.first to it.first },
                        selected = month,
                        onSelect = onMonth,
                    )
                }
            }
        }
        if (groups.isEmpty()) {
            item("run-record-empty") {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyState(if (records.items.isEmpty()) s.campusSportsRunEmptyTerm else s.campusSportsRunEmptyFilter)
                    if (kind != null || month.isNotBlank()) {
                        TextLink(
                            s.campusSportsRunClearFilter,
                            onClick = { onKind(null); onMonth("") },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = TextLinkDefaults.TouchPadding,
                        )
                    }
                }
            }
        }
        groups.forEach { (label, rows) ->
            item("run-month-$label") {
                RunMonthCard(label, rows) { controller.open(CampusSportsDest.RunRecord(it)) }
            }
        }
        if (records.hasMore) {
            item("run-record-more") {
                val state = controller.stateFor(target)
                TextLink(
                    text = if (state.loadingMore) s.campusSportsRunLoadingMore else s.campusSportsRunLoadMore,
                    onClick = controller::moreRecords,
                    enabled = controller.destination == target && !state.loading,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = TextLinkDefaults.TouchPadding,
                )
            }
        }
    }
    if (page.records == null && page.recordsError == null) {
        item("run-no-records") { EmptyState(s.campusSportsRunNoRecords) }
    }
}

private fun runRecordGroups(
    records: List<SportsRunRecord>,
    kind: SportsRunKind?,
    month: String,
    start: LocalDate?,
    otherLabel: String,
): List<Pair<String, List<SportsRunRecord>>> = records
    .filter { kind == null || it.kind == kind }
    .sortedByDescending { runRecordOrder(it, start) }
    .groupBy { it.monthLabel.ifBlank { otherLabel } }
    .filterKeys { month.isBlank() || it == month }
    .map { it.key to it.value }

private data class RunRecordOrder(val year: Int, val month: Int, val day: Int) : Comparable<RunRecordOrder> {
    override fun compareTo(other: RunRecordOrder): Int =
        compareValuesBy(this, other, { it.year }, { it.month }, { it.day })
}

private fun runRecordOrder(record: SportsRunRecord, start: LocalDate?): RunRecordOrder {
    val date = start?.let { sportsRunDate(record.monthLabel, record.dayLabel, it) }
    if (date != null) return RunRecordOrder(date.year, date.month.ordinal + 1, date.day)
    fun shortNumber(text: String, maximum: Int): Int =
        Regex("""\d{1,4}""").findAll(text).mapNotNull { it.value.toIntOrNull() }
            .lastOrNull { it in 1..maximum } ?: -1
    val year = sequenceOf(record.monthLabel, record.dayLabel).mapNotNull { label ->
        Regex("""(?<!\d)(\d{4})(?:年|[-/.])""").find(label)?.groupValues?.get(1)?.toIntOrNull() // l10n-ignore
    }.firstOrNull() ?: 0
    val weekday = """[(（]?(?:星期|周)[一二三四五六日天1-7][)）]?""" // l10n-ignore
    val day = record.dayLabel.trim()
        .replace(Regex("""\s+$weekday\s*$|^$weekday\s*"""), "").trim()
        .replace(Regex("""\s+\d{1,2}:\d{2}(?::\d{2})?\s*$"""), "").trim()
        .replace(Regex("""\s*$weekday\s*$"""), "").trim()
    return RunRecordOrder(year, shortNumber(record.monthLabel, 12), shortNumber(day, 31))
}

@Composable
private fun RunCardHeader(
    title: String,
    action: String? = null,
    anchor: ElementAnchor? = null,
    onAction: (() -> Unit)? = null,
) {
    val sharedTitle = rememberMorphSharedText(anchor)
    Row(
        Modifier
            .then(if (anchor != null) Modifier.morphSource(anchor, cornerRadius = 12.dp) else Modifier)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(if (onAction != null) Modifier.clickable(role = Role.Button, onClick = onAction) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            Modifier.weight(1f).then(sharedTitle.modifier),
            style = DzhzTheme.type.body,
            fontWeight = FontWeight.SemiBold,
            onTextLayout = sharedTitle.onTextLayout,
        )
        if (action != null) Text(action, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        if (onAction != null) ExpandArrow(false)
    }
}

@Composable
private fun RunMonthCard(label: String, rows: List<SportsRunRecord>, onDetail: (SportsRunRecord) -> Unit) {
    val s = CampusStrings.current
    val summary = DzhzTheme.colors.muted
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, Modifier.weight(1f), style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                val a = rows.filter { it.kind == SportsRunKind.A }.sumOf { it.count ?: 0 }
                val b = rows.filter { it.kind == SportsRunKind.B }.sumOf { it.count ?: 0 }
                if (a > 0) Tag(s.campusSportsQKindCount(SportsRunKind.A.name, a), color = runKindColor(SportsRunKind.A))
                if (b > 0) Tag(s.campusSportsQKindCount(SportsRunKind.B.name, b), color = runKindColor(SportsRunKind.B))
                if (a == 0 && b == 0) Text(s.campusSportsQRowsCount(rows.size), style = DzhzTheme.type.note, color = summary)
            }
            rows.forEach { record -> RunRecordItem(record) { onDetail(record) } }
        }
    }
}

@Composable
private fun runKindColor(kind: SportsRunKind?) = when (kind) {
    SportsRunKind.A -> DzhzTheme.colors.accent
    SportsRunKind.B -> SemanticColors.current.success.foreground
    null -> DzhzTheme.colors.muted
}

@Composable
private fun RunOptionPicker(
    label: String,
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var show by remember { mutableStateOf(false) }
    Box(modifier) {
        PillButton(onClick = { show = true }, small = true, enabled = options.isNotEmpty(), onClickLabel = title) {
            Icon(Icons.Outlined.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(2.dp))
            Icon(Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(16.dp))
        }
        AppDropdownMenu(show, { show = false }) {
            options.forEach { (value, name) ->
                option(name, selected = value == selected) {
                    if (selected != value) onSelect(value)
                }
            }
        }
    }
}

@Composable
private fun RunQueryNotice(title: String, message: String, onRetry: () -> Unit) {
    NoticeBar(
        text = message,
        tone = NoticeTone.Warning,
        title = title,
        trailing = { PillButton(CommonStrings.current.retry, onRetry, small = true) },
    )
}

@Composable
private fun RunRecordItem(record: SportsRunRecord, onDetail: () -> Unit) {
    val s = CampusStrings.current
    var summary by remember(record) { mutableStateOf(false) }
    val remote = record.detailAvailable && record.id.isNotBlank() && record.year.isNotBlank()
    val anchor = rememberElementAnchor()
    val color = runKindColor(record.kind)
    ListRow(
        title = record.dayLabel.ifBlank { record.title },
        modifier = Modifier.morphSource(anchor, containerColor = AppCardColor),
        note = record.fields.filter { it.label != "类型" }.joinToString(" · ") { it.value }, // l10n-ignore
        leading = {
            IconTile(color, size = 36.dp) {
                Text(record.kind?.name ?: "—", style = DzhzTheme.type.small, fontWeight = FontWeight.SemiBold, color = color)
            }
        },
        chevron = true,
        titleLines = Int.MAX_VALUE,
        noteLines = Int.MAX_VALUE,
        onClick = { if (remote) onDetail() else summary = true },
    )
    RoundDialog(show = summary, title = s.campusSportsQSummaryTitle, anchor = anchor, onDismissRequest = { summary = false }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                RunInformationFields(
                    listOf(
                        SportsField(
                            s.campusSportsQDateLabel,
                            record.title.ifBlank { "${record.monthLabel} ${record.dayLabel}".trim() },
                        ),
                    ) + record.fields,
                )
            }
            PillButton(CommonStrings.current.close, onClick = { summary = false }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
}

@Composable
internal fun RunInformationFields(fields: List<SportsField>, title: String = "") {
    val stacked = LocalDensity.current.fontScale > 1.3f
    fun short(field: SportsField) = !stacked && field.label.length <= 6 && field.value.length <= 10 && '\n' !in field.value
    val rows = fields.fold(mutableListOf<MutableList<SportsField>>()) { acc, field ->
        val last = acc.lastOrNull()
        if (short(field) && last != null && last.size == 1 && short(last[0])) last += field
        else acc += mutableListOf(field)
        acc
    }
    SportsCard {
        if (title.isNotBlank()) Text(title, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
        rows.forEach { row ->
            val field = row.first()
            if (row.size == 2 || short(field)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { cell ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(cell.label, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                            Text(cell.value, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            } else if (stacked || field.value.length > 24 || '\n' in field.value) {
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(field.label, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                    Text(field.value, style = DzhzTheme.type.small)
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(field.label, Modifier.weight(1f), style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
                    Text(field.value, Modifier.weight(1f), style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
                }
            }
        }
        if (fields.isEmpty()) {
            Text(CampusStrings.current.campusSportsNoInfo, Modifier.padding(vertical = 12.dp), style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
        }
    }
}

@Composable
internal fun RunInformation(information: SportsInformation, rules: Boolean) {
    val s = CampusStrings.current
    val notes = information.fields.filter { it.label in setOf("跑步须知", "跑步提示") } // l10n-ignore
    val data = information.fields - notes.toSet()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        RunInformationFields(data, if (rules) s.campusSportsQCountsAndProgress else s.campusSportsQThisRun)
        notes.forEach { field ->
            SportsCard {
                Text(field.label, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                Text(field.value, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
            }
        }
    }
}
