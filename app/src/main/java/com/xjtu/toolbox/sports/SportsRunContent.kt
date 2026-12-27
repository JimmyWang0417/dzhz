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

internal fun LazyListScope.sportsRun(
    page: SportsPage.Run, target: SportsDestination.Run, vm: CampusSportsViewModel,
    kind: SportsRunKind?, onKind: (SportsRunKind?) -> Unit, month: String, onMonth: (String) -> Unit,
) {
    if (page.term.isBlank()) {
        item { EmptyState("暂无乐跑学期") }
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
        RunQueryNotice("成绩暂未更新", message, { vm.load(refresh = true) })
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
                    "学校统计", expanded, { expanded = !expanded },
                    trailing = { Text(if (expanded) "收起" else "展开", style = DzhzTheme.type.note, color = DzhzTheme.colors.muted) },
                ) {
                    Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { RunInformationFields(score.fields) }
                }
            }
        }
    }
    page.recordsError?.let { message -> item {
        RunQueryNotice(if (page.records == null) "乐跑记录暂不可用" else "乐跑记录待核对",
            message, { vm.load(refresh = true) })
    } }
}

private fun LazyListScope.sportsRunRecords(
    page: SportsPage.Run, vm: CampusSportsViewModel, kind: SportsRunKind?, onKind: (SportsRunKind?) -> Unit,
    month: String, onMonth: (String) -> Unit,
) {
    if (page.score != null) page.scoreError?.let { message -> item {
        RunQueryNotice("暂用上次记录", message, { vm.load(refresh = true) })
    } }
    page.recordsError?.let { message -> item {
        RunQueryNotice("记录待核对", message, { vm.load(refresh = true) })
    } }
    page.records?.let { records ->
        val allGroups = runRecordGroups(records.items, null, "", page.start)
        val groups = runRecordGroups(records.items, kind, month, page.start)
        item("run-record-filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SportsFilters(listOf("全部", "A 类记录", "B 类记录"),
                    when (kind) { null -> 0; SportsRunKind.A -> 1; SportsRunKind.B -> 2 }) {
                    onKind(when (it) { 1 -> SportsRunKind.A; 2 -> SportsRunKind.B; else -> null })
                }
                Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${groups.sumOf { it.second.size }} 条记录", Modifier.weight(1f),
                        style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                    RunOptionPicker(month.ifBlank { "全部月份" }, "选择月份",
                        listOf("" to "全部月份") + allGroups.map { it.first to it.first }, month, onMonth)
                }
            }
        }
        if (groups.isEmpty()) item("run-record-empty") {
            EmptyState(if (records.items.isEmpty()) "该学期暂无乐跑记录" else "没有符合筛选的记录")
            if (kind != null || month.isNotBlank()) TextLink("清除筛选", { onKind(null); onMonth("") },
                modifier = Modifier.fillMaxWidth(), contentPadding = TextLinkDefaults.TouchPadding)
        }
        groups.forEach { (label, rows) ->
            item("run-month-$label") { RunMonthCard(label, rows) { vm.open(SportsDestination.RunRecord(it)) } }
        }
        if (records.hasMore) item("run-record-more") {
            TextLink(if (vm.state.loadingMore) "正在加载更多…" else "加载更多记录", vm::moreRecords,
                enabled = !vm.state.loading, modifier = Modifier.fillMaxWidth(),
                contentPadding = TextLinkDefaults.TouchPadding)
        }
    }
    if (page.records == null && page.recordsError == null) item { EmptyState("暂无可用记录") }
}

/** Keep A/B entries together by month and date; unclassified entries only appear in All. */
internal fun runRecordGroups(
    records: List<SportsRunRecord>, kind: SportsRunKind?, month: String, start: LocalDate?,
): List<Pair<String, List<SportsRunRecord>>> = records
    .filter { kind == null || it.kind == kind }
    .sortedByDescending { runRecordOrder(it, start) }
    .groupBy { it.monthLabel.ifBlank { "其他记录" } }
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
        Regex("""(?<!\d)(\d{4})(?:年|[-/.])""").find(label)?.groupValues?.get(1)?.toIntOrNull()
    }.firstOrNull() ?: 0
    val weekday = """[(（]?(?:星期|周)[一二三四五六日天1-7][)）]?"""
    val day = record.dayLabel.trim()
        .replace(Regex("""\s+$weekday\s*$|^$weekday\s*"""), "").trim()
        .replace(Regex("""\s+\d{1,2}:\d{2}(?::\d{2})?\s*$"""), "").trim()
        .replace(Regex("""\s*$weekday\s*$"""), "").trim()
    return RunRecordOrder(year, shortNumber(record.monthLabel, 12), shortNumber(day, 31))
}
