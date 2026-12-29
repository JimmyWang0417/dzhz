package com.xjtu.toolbox.sports

import androidx.compose.foundation.layout.Box
import io.github.dzhz.ui.overlay.AppDropdownMenu
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.ExpandArrow
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.controls.PillButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.fitness.*
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.theme.SemanticColors
import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.morphSource
import io.github.dzhz.ui.overlay.rememberElementAnchor
import io.github.dzhz.ui.overlay.rememberMorphSharedText
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

/**
 * 卡片标题行：左标题，右侧可点的展开/收起。
 * 给了 [anchor] 时这一行交出自己的样子：点开的对话框从这一行长出来，标题一路飞成对话框标题。
 */
@Composable
internal fun RunCardHeader(
    title: String, action: String? = null, anchor: ElementAnchor? = null, onAction: (() -> Unit)? = null,
) {
    val sharedTitle = rememberMorphSharedText(anchor)
    Row(Modifier.then(if (anchor != null) Modifier.morphSource(anchor, cornerRadius = 12.dp) else Modifier)
        .fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .then(if (onAction != null) Modifier.clickable(role = Role.Button, onClick = onAction) else Modifier),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).then(sharedTitle.modifier), style = DzhzTheme.type.body,
            fontWeight = FontWeight.SemiBold, onTextLayout = sharedTitle.onTextLayout)
        if (action != null) Text(action, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        if (onAction != null) ExpandArrow(false)
    }
}

/** 一个月的记录收在一张卡里：标题带 A/B 次数，下面逐条。 */
@Composable
internal fun RunMonthCard(label: String, rows: List<SportsRunRecord>, onDetail: (SportsRunRecord) -> Unit) {
    val summary = DzhzTheme.colors.muted
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                val a = rows.filter { it.kind == SportsRunKind.A }.sumOf { it.count ?: 0 }
                val b = rows.filter { it.kind == SportsRunKind.B }.sumOf { it.count ?: 0 }
                if (a > 0) RunCountBadge(SportsRunKind.A, a)
                if (b > 0) RunCountBadge(SportsRunKind.B, b)
                if (a == 0 && b == 0) Text(CoreStrings.current.sportsQRowsCount(rows.size), style = DzhzTheme.type.note, color = summary)
            }
            rows.forEach { record -> RunRecordItem(record) { onDetail(record) } }
        }
    }
}

@Composable
private fun RunCountBadge(kind: SportsRunKind, count: Int) {
    val color = runKindColor(kind)
    Tag(CoreStrings.current.sportsQKindCount(kind.name, count), color = color)
}

@Composable
private fun runKindColor(kind: SportsRunKind?) = when (kind) {
    SportsRunKind.A -> DzhzTheme.colors.accent
    SportsRunKind.B -> SemanticColors.current.success.foreground
    null -> DzhzTheme.colors.muted
}

@Composable
internal fun RunOptionPicker(
    label: String, title: String, options: List<Pair<String, String>>, selected: String,
    onSelect: (String) -> Unit, modifier: Modifier = Modifier, leadingCalendar: Boolean = false,
) {
    var show by remember { mutableStateOf(false) }
    Box(modifier) {
        PillButton({ show = true }, small = true, enabled = options.isNotEmpty(), onClickLabel = title) {
            if (leadingCalendar) Icon(Icons.Outlined.CalendarMonth, null, Modifier.size(17.dp))
            if (leadingCalendar) Spacer(Modifier.width(6.dp))
            Text(label, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(17.dp))
        }
        AppDropdownMenu(show, { show = false }) {
            options.forEach { (value, name) -> option(name, selected = value == selected) { if (selected != value) onSelect(value) } }
        }
    }
}

@Composable
internal fun RunQueryNotice(title: String, message: String, onRetry: () -> Unit) =
    NoticeBar(message, tone = NoticeTone.Warning, title = title, trailing = { PillButton(CommonStrings.current.retry, onRetry, small = true) })

@Composable
internal fun RunClassLabel(kind: SportsRunKind?, modifier: Modifier = Modifier) {
    val color = runKindColor(kind)
    IconTile(color, modifier, size = 36.dp) {
        Text(kind?.name ?: "—", style = DzhzTheme.type.small, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
internal fun RunRecordItem(record: SportsRunRecord, onDetail: () -> Unit) {
    var summary by remember(record) { mutableStateOf(false) }
    val remote = record.detailAvailable && record.id.isNotBlank() && record.year.isNotBlank()
    // 记录摘要从这一行长出来、关掉时缩回去。行本身没底色和圆角，底是所在月卡的；
    // 月卡上下各留了 8dp、上面还有标题行，行不贴卡片圆角，轮廓按直角给
    val anchor = rememberElementAnchor()
    ListRow(
        record.dayLabel.ifBlank { record.title },
        Modifier.morphSource(anchor, containerColor = AppCardColor),
        note = record.fields.filter { it.label != "类型" }.joinToString(" · ") { it.value }, // l10n-ignore
        leading = { RunClassLabel(record.kind) },
        chevron = true, titleLines = Int.MAX_VALUE, noteLines = Int.MAX_VALUE,
        onClick = { if (remote) onDetail() else summary = true },
    )
    RoundDialog(show = summary, title = CoreStrings.current.sportsQSummaryTitle, anchor = anchor, onDismissRequest = { summary = false }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                RunInformationFields(listOf(SportsField(CoreStrings.current.sportsQDateLabel,
                    record.title.ifBlank { "${record.monthLabel} ${record.dayLabel}".trim() })) + record.fields)
            }
            PillButton(CommonStrings.current.close, { summary = false }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
}

@Composable
internal fun RunInformationFields(fields: List<SportsField>, title: String = "") {
    val stacked = LocalDensity.current.fontScale > 1.3f
    // 名称和值都短的（次数、分数、时长）两两并排成网格，不再一项占一整行
    fun short(field: SportsField) = !stacked && field.label.length <= 6 && field.value.length <= 10 && '\n' !in field.value
    val rows = fields.fold(mutableListOf<MutableList<SportsField>>()) { acc, field ->
        val last = acc.lastOrNull()
        if (short(field) && last != null && last.size == 1 && short(last[0])) last += field else acc += mutableListOf(field)
        acc
    }
    SportsCard {
        if (title.isNotBlank()) Text(title, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
        rows.forEachIndexed { index, row ->
            val field = row.first()
            if (row.size == 2 || short(field)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { cell -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(cell.label, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                        Text(cell.value, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
                    } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            } else if (stacked || field.value.length > 24 || '\n' in field.value) {
                Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(field.label, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                    Text(field.value, style = DzhzTheme.type.small)
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(field.label, Modifier.weight(1f), style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.muted)
                    Text(field.value, Modifier.weight(1f), style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
                }
            }
        }
        if (fields.isEmpty()) Text(CoreStrings.current.sportsNoInfo, Modifier.padding(vertical = 16.dp),
            style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
    }
}

@Composable
internal fun RunInformation(information: SportsInformation, rules: Boolean) {
    val notes = information.fields.filter { it.label in setOf("跑步须知", "跑步提示") } // l10n-ignore
    val data = information.fields - notes.toSet()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        RunInformationFields(data, if (rules) CoreStrings.current.sportsQCountsAndProgress else CoreStrings.current.sportsQThisRun)
        notes.forEach { field ->
            SportsCard {
                Text(field.label, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                Text(field.value, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
            }
        }
    }
}
