package com.xjtu.toolbox.sports

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.controls.TextLink
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.fitness.*
import io.github.dzhz.ui.feedback.EmptyState
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.core.l10n.CoreStrings

internal fun LazyListScope.sportsRun(
    page: SportsPage.Run, target: SportsDestination.Run, vm: CampusSportsViewModel,
    kind: SportsRunKind?, onKind: (SportsRunKind?) -> Unit, month: String, onMonth: (String) -> Unit,
) {
    if (page.term.isBlank()) {
        item { EmptyState(CoreStrings.current.sportsRunNoTerms) }
        return
    }
    if (!target.records) {
        sportsRunOverview(page, target, vm)
    } else {
        sportsRunRecords(page, vm, kind, onKind, month, onMonth)
    }
}

private fun LazyListScope.sportsRunOverview(page: SportsPage.Run, target: SportsDestination.Run, vm: CampusSportsViewModel) {
    page.scoreError?.let { message -> item {
        RunQueryNotice(CoreStrings.current.sportsRunScoreStale, message, { vm.load(refresh = true) })
    } }
    page.score?.let { score ->
        item("run-dashboard") {
            SportsRunDashboard(page, onRecords = {
                vm.open(target.copy(term = page.term, records = true), replace = true)
            }, onLoadMore = if (page.records?.hasMore == true) vm::moreRecords else null, loading = vm.state.loading)
        }
        if (score.fields.isNotEmpty()) item("run-school-score") {
            var expanded by rememberSaveable(page.term) { mutableStateOf(false) }
            SolidCard(Modifier.fillMaxWidth()) {
                ExpandRow(
                    CoreStrings.current.sportsRunSchoolStats, expanded, { expanded = !expanded },
                    trailing = { Text(if (expanded) CoreStrings.current.sportsRunCollapse else CoreStrings.current.sportsRunExpand, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted) },
                ) {
                    Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { RunInformationFields(score.fields) }
                }
            }
        }
    }
    page.recordsError?.let { message -> item {
        RunQueryNotice(if (page.records == null) CoreStrings.current.sportsRunRecordsUnavail else CoreStrings.current.sportsRunRecordsCheck,
            message, { vm.load(refresh = true) })
    } }
}

private fun LazyListScope.sportsRunRecords(
    page: SportsPage.Run, vm: CampusSportsViewModel, kind: SportsRunKind?, onKind: (SportsRunKind?) -> Unit,
    month: String, onMonth: (String) -> Unit,
) {
    if (page.score != null) page.scoreError?.let { message -> item {
        RunQueryNotice(CoreStrings.current.sportsRunUsingCached, message, { vm.load(refresh = true) })
    } }
    page.recordsError?.let { message -> item {
        RunQueryNotice(CoreStrings.current.sportsRunCheckRecords, message, { vm.load(refresh = true) })
    } }
    page.records?.let { records ->
        val allGroups = runRecordGroups(records.items, null, "", page.start)
        val groups = runRecordGroups(records.items, kind, month, page.start)
        item("run-record-filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SportsFilters(listOf(CoreStrings.current.sportsRunFilterAll, CoreStrings.current.sportsRunFilterA, CoreStrings.current.sportsRunFilterB),
                    when (kind) { null -> 0; SportsRunKind.A -> 1; SportsRunKind.B -> 2 }) {
                    onKind(when (it) { 1 -> SportsRunKind.A; 2 -> SportsRunKind.B; else -> null })
                }
                Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(CoreStrings.current.sportsRunRecordsCount(groups.sumOf { it.second.size }), Modifier.weight(1f),
                        style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                    RunOptionPicker(month.ifBlank { CoreStrings.current.sportsRunAllMonths }, CoreStrings.current.sportsRunPickMonth,
                        listOf("" to CoreStrings.current.sportsRunAllMonths) + allGroups.map { it.first to it.first }, month, onMonth)
                }
            }
        }
        if (groups.isEmpty()) item("run-record-empty") {
            EmptyState(if (records.items.isEmpty()) CoreStrings.current.sportsRunEmptyTerm else CoreStrings.current.sportsRunEmptyFilter)
            if (kind != null || month.isNotBlank()) TextLink(CoreStrings.current.sportsRunClearFilter, { onKind(null); onMonth("") },
                modifier = Modifier.fillMaxWidth(), contentPadding = TextLinkDefaults.TouchPadding)
        }
        groups.forEach { (label, rows) ->
            item("run-month-$label") { RunMonthCard(label, rows) { vm.open(SportsDestination.RunRecord(it)) } }
        }
        if (records.hasMore) item("run-record-more") {
            TextLink(if (vm.state.loadingMore) CoreStrings.current.sportsRunLoadingMore else CoreStrings.current.sportsRunLoadMore, vm::moreRecords,
                enabled = !vm.state.loading, modifier = Modifier.fillMaxWidth(),
                contentPadding = TextLinkDefaults.TouchPadding)
        }
    }
    if (page.records == null && page.recordsError == null) item { EmptyState(CoreStrings.current.sportsRunNoRecords) }
}

/** Keep A/B entries together by month and date; unclassified entries only appear in All. */
fun runRecordGroups(
    records: List<SportsRunRecord>, kind: SportsRunKind?, month: String, start: LocalDate?,
): List<Pair<String, List<SportsRunRecord>>> = records
    .filter { kind == null || it.kind == kind }
    .sortedByDescending { runRecordOrder(it, start) }
    .groupBy { it.monthLabel.ifBlank { CoreStrings.current.sportsRunOtherRecords } }
    .filterKeys { month.isBlank() || it == month }
    .map { it.key to it.value }

private data class RunRecordOrder(val year: Int, val month: Int, val day: Int) : Comparable<RunRecordOrder> {
    override fun compareTo(other: RunRecordOrder): Int =
        compareValuesBy(this, other, { it.year }, { it.month }, { it.day })
}

/** Calendar mapping is useful when available, but sorting must still work without the teaching calendar. */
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
