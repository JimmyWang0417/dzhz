package com.xjtu.toolbox.sports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.fitness.FitnessStandardSex
import com.xjtu.toolbox.fitness.FitnessStandardYear
import com.xjtu.toolbox.fitness.fitnessBonusThresholds
import com.xjtu.toolbox.fitness.fitnessExtraPoints
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.SemanticColors

internal fun LazyListScope.sportsFitnessStandards(
    sex: FitnessStandardSex,
    year: FitnessStandardYear,
    onSex: (FitnessStandardSex) -> Unit,
    onYear: (FitnessStandardYear) -> Unit,
) {
    item("std-hero") {
        val s = CampusStrings.current
        SportsHero(s.campusSportsStdHeroTitle, "100 + 20", s.campusSportsStdHeroSub)
    }
    item("std-weights") {
        val s = CampusStrings.current
        val primary = DzhzTheme.colors.accent
        val summary = DzhzTheme.colors.muted
        val weights = listOf(
            s.campusSportsStdItemBmi to 15,
            s.campusSportsStdItemVital to 15,
            s.campusSportsStdItemSprint to 20,
            s.campusSportsStdItemSitReach to 10,
            s.campusSportsStdItemLongJump to 10,
            s.campusSportsStdItemStrength to 10,
            s.campusSportsStdItemEndurance to 20,
        )
        SportsCard {
            Text(s.campusSportsStdWeightsTitle, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
            weights.forEach { (name, weight) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(name, Modifier.weight(1f), style = DzhzTheme.type.small)
                        Text("$weight%", style = DzhzTheme.type.small, fontWeight = FontWeight.SemiBold)
                    }
                    Canvas(
                        Modifier.fillMaxWidth().height(7.dp).semantics {
                            contentDescription = s.campusSportsStdWeightCd(name, weight)
                        },
                    ) {
                        drawRoundRect(primary.copy(alpha = 0.10f), cornerRadius = CornerRadius(size.height / 2))
                        drawRoundRect(primary, size = size.copy(width = size.width * weight / 20f), cornerRadius = CornerRadius(size.height / 2))
                    }
                }
            }
            Text(s.campusSportsStdWeightsNote, style = DzhzTheme.type.note, color = summary)
        }
    }
    item("std-grades") {
        val s = CampusStrings.current
        val primary = DzhzTheme.colors.accent
        val tones = SemanticColors.current
        SportsCard {
            Text(s.campusSportsStdGradeTitle, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
            listOf(
                Triple(s.campusSportsStdGradeExc, s.campusSportsStdGradeExcRange, tones.success.foreground),
                Triple(s.campusSportsStdGradeGood, s.campusSportsStdGradeGoodRange, primary),
                Triple(s.campusSportsStdGradePass, s.campusSportsStdGradePassRange, tones.warning.foreground),
                Triple(s.campusSportsStdGradeFail, s.campusSportsStdGradeFailRange, DzhzTheme.colors.danger),
            ).forEach { (label, range, color) ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(color)
                    Text(label, Modifier.weight(1f), style = DzhzTheme.type.small)
                    Text(range, style = DzhzTheme.type.small)
                }
            }
            Text(s.campusSportsStdGradeNote, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        }
    }
    item("std-bonus-title") {
        SportsSectionTitle(CampusStrings.current.campusSportsStdBonusTitle)
    }
    item("std-sex") {
        val s = CampusStrings.current
        SportsFilters(listOf(s.campusSportsStdMale, s.campusSportsStdFemale), sex.ordinal) {
            onSex(FitnessStandardSex.entries[it])
        }
    }
    item("std-year") {
        val s = CampusStrings.current
        SportsFilters(listOf(s.campusSportsStdLowerYears, s.campusSportsStdUpperYears), year.ordinal) {
            onYear(FitnessStandardYear.entries[it])
        }
    }
    item("std-bonus-table") {
        val s = CampusStrings.current
        val primary = DzhzTheme.colors.accent
        val strength = if (sex == FitnessStandardSex.MALE) s.campusSportsStdPullup else s.campusSportsStdSitup
        val run = if (sex == FitnessStandardSex.MALE) s.campusSportsStdRunMale else s.campusSportsStdRunFemale
        SportsCard {
            Text(s.campusSportsStdBonusHint, style = DzhzTheme.type.small)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.campusSportsStdBonusCol, Modifier.width(42.dp), style = DzhzTheme.type.note)
                Text(s.campusSportsStdStrengthCol(strength), Modifier.weight(1f), style = DzhzTheme.type.note)
                Text(s.campusSportsStdRunCol(run), Modifier.weight(1f), style = DzhzTheme.type.note)
            }
            fitnessBonusThresholds(sex, year).asReversed().forEach { row ->
                SectionDivider(0.dp, 0.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("+${row.bonus}", Modifier.width(42.dp), color = primary, fontWeight = FontWeight.SemiBold)
                    Text("≥ ${row.repetitions}", Modifier.weight(1f), style = DzhzTheme.type.small)
                    Text("≤ ${campusSportsMinutes(row.runSeconds)}", Modifier.weight(1f), style = DzhzTheme.type.small)
                }
            }
        }
    }
    item("std-calc") {
        val s = CampusStrings.current
        val strength = if (sex == FitnessStandardSex.MALE) s.campusSportsStdPullup else s.campusSportsStdSitup
        val run = if (sex == FitnessStandardSex.MALE) s.campusSportsStdRunMale else s.campusSportsStdRunFemale
        FitnessBonusCalculator(sex, year, strength, run)
    }
    item("std-grad") {
        val s = CampusStrings.current
        SportsCard {
            Text(s.campusSportsStdGradTitle, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
            Text(s.campusSportsStdGradFormula, style = DzhzTheme.type.small)
            Text(s.campusSportsStdGradNote, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        }
    }
}

@Composable
private fun FitnessBonusCalculator(
    sex: FitnessStandardSex,
    year: FitnessStandardYear,
    strength: String,
    run: String,
) {
    val s = CampusStrings.current
    var base by rememberSaveable(sex, year) { mutableStateOf("") }
    var repetitions by rememberSaveable(sex, year) { mutableStateOf("") }
    var time by rememberSaveable(sex, year) { mutableStateOf("") }
    val baseValue = base.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val repValue = repetitions.toIntOrNull()?.takeIf { it in 0..10_000 }
    val seconds = campusSportsRunSeconds(time)
    val valid = (base.isBlank() || baseValue != null) &&
        (repetitions.isBlank() || repValue != null) &&
        (time.isBlank() || seconds != null)
    val bonus = fitnessExtraPoints(sex, year, repValue, seconds)

    SportsCard {
        Text(s.campusSportsStdCalcTitle, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
        TextField(base, { base = it }, label = s.campusSportsStdCalcBase, singleLine = true, modifier = Modifier.fillMaxWidth())
        TextField(repetitions, { repetitions = it }, label = s.campusSportsStdCalcReps(strength), singleLine = true, modifier = Modifier.fillMaxWidth())
        TextField(time, { time = it }, label = s.campusSportsStdCalcTime(run), singleLine = true, modifier = Modifier.fillMaxWidth())
        if (!valid) {
            Text(s.campusSportsStdCalcInvalid, color = DzhzTheme.colors.danger, style = DzhzTheme.type.note)
        } else if (repetitions.isNotBlank() || time.isNotBlank()) {
            Text(
                s.campusSportsStdCalcBonusLine(bonus.first, bonus.second, bonus.first + bonus.second),
                style = DzhzTheme.type.small,
                fontWeight = FontWeight.SemiBold,
            )
            baseValue?.let {
                val total = it + bonus.first + bonus.second
                val grade = localizedStandardGrade(total, s)
                Text(s.campusSportsStdCalcTotalLine(campusSportsPoints(total), grade), color = DzhzTheme.colors.accent)
            }
        }
        Text(s.campusSportsStdCalcNote, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
    }
}

private fun localizedStandardGrade(score: Double, s: CampusStringsTable): String = when {
    !score.isFinite() || score < 0 || score > 120 -> s.campusSportsStdGradeInvalid
    score >= 90 -> s.campusSportsStdGradeExc
    score >= 80 -> s.campusSportsStdGradeGood
    score >= 60 -> s.campusSportsStdGradePass
    else -> s.campusSportsStdGradeFail
}

internal fun campusSportsMinutes(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

internal fun campusSportsRunSeconds(raw: String): Int? {
    val match = Regex("""^(\d{1,2})[:：](\d{1,2})$""").matchEntire(raw.trim()) ?: return null
    val minutes = match.groupValues[1].toInt()
    val seconds = match.groupValues[2].toInt()
    return (minutes * 60 + seconds).takeIf { seconds < 60 && it > 0 }
}

internal fun campusSportsPoints(value: Double): String = if (value % 1 == 0.0) value.toLong().toString() else value.toString()
