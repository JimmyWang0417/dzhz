package com.xjtu.toolbox.sports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.fitness.*
import top.yukonga.miuix.kmp.basic.*
import com.xjtu.toolbox.ui.components.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun LazyListScope.sportsFitnessStandards(
    sex: FitnessStandardSex,
    year: FitnessStandardYear,
    onSex: (FitnessStandardSex) -> Unit,
    onYear: (FitnessStandardYear) -> Unit,
) {
        item { SportsHero("体测分数构成", "100 + 20", "标准分 100 分 · 附加分最多 20 分") }
        item { SportsCard {
            val primary = MiuixTheme.colorScheme.primary
            val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
            Text("各项目权重", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.SemiBold)
            FITNESS_STANDARD_WEIGHTS.forEach { (name, weight) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(name, Modifier.weight(1f), style = MiuixTheme.textStyles.body2)
                        Text("$weight%", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold)
                    }
                    Canvas(Modifier.fillMaxWidth().height(7.dp).semantics { contentDescription = "$name，权重百分之$weight" }) {
                        drawRoundRect(primary.copy(alpha = .10f), cornerRadius = CornerRadius(size.height / 2))
                        drawRoundRect(primary, size = size.copy(width = size.width * weight / 20f), cornerRadius = CornerRadius(size.height / 2))
                    }
                }
            }
            Text("标准分为各单项得分乘以权重后的总和。全部项目均为必测项。", style = MiuixTheme.textStyles.footnote1, color = summary)
        } }
        item { SportsCard {
            val primary = MiuixTheme.colorScheme.primary
            val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
            Text("体测等级", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.SemiBold)
            val error = MiuixTheme.colorScheme.error
            Canvas(Modifier.fillMaxWidth().height(12.dp).semantics { contentDescription = "60分及格，80分良好，90分优秀" }) {
                val ranges = listOf(60f to error.copy(alpha = .65f), 20f to primary.copy(alpha = .4f),
                    10f to primary.copy(alpha = .7f), 30f to primary)
                var x = 0f
                ranges.forEach { (width, color) ->
                    val px = size.width * width / 120f
                    drawRect(color, Offset(x, 0f), Size(px, size.height))
                    x += px
                }
            }
            listOf("优秀" to "90 分及以上", "良好" to "80–89.9 分", "及格" to "60–79.9 分", "不及格" to "低于 60 分").forEach { (label, range) ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(label, Modifier.weight(1f), style = MiuixTheme.textStyles.body2)
                    Text(range, style = MiuixTheme.textStyles.body2)
                }
            }
            Text("达到良好及以上可参与评优评奖；不及格者本学年可补测一次。", style = MiuixTheme.textStyles.footnote1, color = summary)
        } }
        item { SportsSectionTitle("大学生加分指标") }
        item { SportsFilters(listOf("男生", "女生"), sex.ordinal) { onSex(FitnessStandardSex.entries[it]) } }
        item { SportsFilters(listOf("大一 / 大二", "大三 / 大四"), year.ordinal) { onYear(FitnessStandardYear.entries[it]) } }
        val strength = if (sex == FitnessStandardSex.MALE) "引体向上" else "1 分钟仰卧起坐"
        val run = if (sex == FitnessStandardSex.MALE) "1000 米跑" else "800 米跑"
        item { SportsCard {
            val primary = MiuixTheme.colorScheme.primary
            Text("达到门槛即可获得对应附加分", style = MiuixTheme.textStyles.body2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("加分", Modifier.width(42.dp), style = MiuixTheme.textStyles.footnote1)
                Text("$strength（次）", Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1)
                Text("$run（分:秒）", Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1)
            }
            fitnessBonusThresholds(sex, year).asReversed().forEach { row ->
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("+${row.bonus}", Modifier.width(42.dp), color = primary, fontWeight = FontWeight.SemiBold)
                    Text("≥ ${row.repetitions}", Modifier.weight(1f), style = MiuixTheme.textStyles.body2)
                    Text("≤ ${sportsMinutes(row.runSeconds)}", Modifier.weight(1f), style = MiuixTheme.textStyles.body2)
                }
            }
        } }
        item { FitnessBonusCalculator(sex, year, strength, run) }
        item { SportsCard {
            Text("毕业成绩", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.SemiBold)
            Text("前三学年平均分 × 50% + 大四分数 × 50%", style = MiuixTheme.textStyles.body2)
            Text("毕业体测成绩低于 50 分者按结业或肄业处理。实际毕业分数可在「毕业分数」中查看学校返回的结果。",
                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        } }
}

@Composable
private fun FitnessBonusCalculator(sex: FitnessStandardSex, year: FitnessStandardYear, strength: String, run: String) {
    var base by rememberSaveable(sex, year) { mutableStateOf("") }
    var repetitions by rememberSaveable(sex, year) { mutableStateOf("") }
    var time by rememberSaveable(sex, year) { mutableStateOf("") }
    val baseValue = base.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val repValue = repetitions.toIntOrNull()?.takeIf { it in 0..10_000 }
    val seconds = sportsRunSeconds(time)
    val valid = (base.isBlank() || baseValue != null) && (repetitions.isBlank() || repValue != null) && (time.isBlank() || seconds != null)
    val bonus = fitnessExtraPoints(sex, year, repValue, seconds)
    SportsCard {
        Text("附加分试算", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.SemiBold)
        TextField(base, { base = it }, label = "标准分（0–100，可选）", singleLine = true, modifier = Modifier.fillMaxWidth())
        TextField(repetitions, { repetitions = it }, label = "$strength 次数", singleLine = true, modifier = Modifier.fillMaxWidth())
        TextField(time, { time = it }, label = "$run 用时，如 3:13", singleLine = true, modifier = Modifier.fillMaxWidth())
        if (!valid) Text("请检查分数、次数及分:秒格式；秒数须小于 60。", color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1)
        else if (repetitions.isNotBlank() || time.isNotBlank()) {
            Text("力量 +${bonus.first} · 耐力 +${bonus.second} · 附加分合计 ${bonus.first + bonus.second}",
                style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold)
            baseValue?.let {
                val total = it + bonus.first + bonus.second
                Text("试算总分 ${sportsPoints(total)} · ${fitnessStandardGrade(total)}", color = MiuixTheme.colorScheme.primary)
            }
        }
        Text("标准分需按各单项成绩与权重计算后填写；上方表格为附加分标准。",
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

internal fun sportsMinutes(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
internal fun sportsRunSeconds(raw: String): Int? {
    val match = Regex("""^(\d{1,2})[:：](\d{1,2})$""").matchEntire(raw.trim()) ?: return null
    val minutes = match.groupValues[1].toInt()
    val seconds = match.groupValues[2].toInt()
    return (minutes * 60 + seconds).takeIf { seconds < 60 && it > 0 }
}
internal fun sportsPoints(value: Double) = if (value % 1 == 0.0) value.toLong().toString() else value.toString()
