package com.xjtu.toolbox.sports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.ui.theme.SemanticColors
import kotlinx.datetime.LocalDate
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun RunWeekCalendar(value: SportsRunWeeks, start: LocalDate, currentWeek: Int) {
    var selected by rememberSaveable(start.toString(), currentWeek) { mutableIntStateOf(currentWeek.coerceIn(1, 14)) }
    val primary = MiuixTheme.colorScheme.primary
    val bColor = SemanticColors.current.success.foreground
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val fontScale = LocalDensity.current.fontScale
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("每周计次", Modifier.weight(1f), style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold)
            Text("14 周 · 每周 4 次", style = MiuixTheme.textStyles.footnote1, color = summary)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RunCalendarLegend(primary, "A 类 · 1 分 / 次")
            RunCalendarLegend(bColor, "B 类 · 0.5 分 / 次")
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = (maxWidth / (40.dp * fontScale.coerceAtLeast(1f))).toInt().coerceIn(3, 7)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                value.weeks.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { week ->
                            val known = value.complete || week.number in value.observedWeeks
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                                .background(if (selected == week.number) primary.copy(alpha = .08f) else Color.Transparent)
                                .border(1.dp, if (selected == week.number) primary.copy(alpha = .5f) else Color.Transparent, RoundedCornerShape(8.dp))
                                .clickable { selected = week.number }.padding(horizontal = 6.dp, vertical = 8.dp)
                                .semantics {
                                    this.selected = selected == week.number
                                    contentDescription = "第${week.number}周，" + if (known) {
                                        "${if (value.complete) "" else "已读取"}A类${week.a}次，B类${week.b}次"
                                    } else "记录待同步"
                                },
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Canvas(Modifier.fillMaxWidth().height(52.dp)) {
                                    val unit = size.height / 4
                                    drawRect(primary.copy(alpha = .07f))
                                    if (known) {
                                        val a = week.a.coerceIn(0, 4)
                                        val b = week.b.coerceIn(0, 4 - a)
                                        drawRect(primary, Offset(0f, size.height - a * unit), Size(size.width, a * unit))
                                        drawRect(bColor, Offset(0f, size.height - (a + b) * unit), Size(size.width, b * unit))
                                    }
                                    for (tick in 1..3) {
                                        drawLine(summary.copy(alpha = .14f), Offset(0f, tick * unit), Offset(size.width, tick * unit))
                                    }
                                }
                                Text("${week.number}", style = MiuixTheme.textStyles.footnote2)
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 2.dp))
        val week = value.weeks[selected - 1]
        Text("第 $selected 周 · ${TermWeeks.dateOf(start, selected, 1)} 至 ${TermWeeks.dateOf(start, selected, 7)}", style = MiuixTheme.textStyles.body2)
        Text(if (value.complete || selected in value.observedWeeks) {
            "${if (value.complete) "" else "已读取 "}A 类 ${week.a} 次 · B 类 ${week.b} 次 · ${sportsPoints(week.a + week.b * .5)} 分"
        } else "该周记录待同步", style = MiuixTheme.textStyles.footnote1, color = summary)
    }
}

@Composable
private fun RunCalendarLegend(color: Color, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
