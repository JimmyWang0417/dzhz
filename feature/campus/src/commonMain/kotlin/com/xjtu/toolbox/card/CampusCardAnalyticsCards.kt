package com.xjtu.toolbox.card

import io.github.dzhz.ui.media.MiniBars
import com.xjtu.toolbox.campus.l10n.CampusStrings
import io.github.dzhz.ui.media.MiniBar
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.NamePlate
import io.github.dzhz.ui.lists.RankRow
import io.github.dzhz.ui.lists.PodiumPlace
import io.github.dzhz.ui.lists.Podium
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.motion.HeroMesh
import io.github.dzhz.ui.motion.RollingNumberText
import io.github.dzhz.ui.surface.appCardShadow
import io.github.dzhz.ui.motion.rememberRevealProgress

/** 分析页各卡统一的标题行：主题色小方块图标 + 标题 + 右侧一句小字。 */
@Composable
internal fun AnalyticsHeader(icon: ImageVector, title: String, trailing: String? = null) {
    val tint = DzhzTheme.colors.accent
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, tint, size = 28.dp)
        Spacer(Modifier.width(10.dp))
        Text(title, style = DzhzTheme.type.small.strong, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        trailing?.let {
            Text(it, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        }
    }
}

/**
 * 分析页的头卡：区间总支出滚动出来，下面三格在校天数 / 日均 / 每顿，再往下是吃饭画像标签，
 * 一个接一个弹出来。底色是和「我的」页头卡同一套流动网格。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpendingHeroCard(
    totalSpend: Double,
    activeDays: Int,
    perMeal: Double?,
    tags: List<Pair<String, String>>,
    rangeLabel: String,
) {
    val shape = ContinuousRoundedShape(Corners.Card)
    val strings = CampusStrings.current
    val primary = DzhzTheme.colors.accent
    val summary = DzhzTheme.colors.muted
    SolidCard(Modifier.fillMaxWidth().appCardShadow(shape = shape, strong = true)) {
Box(Modifier.fillMaxWidth()) {
        HeroMesh(base = AppCardColor, accent = primary, modifier = Modifier.matchParentSize())
        Column(Modifier.padding(20.dp)) {
            Text(
                if (rangeLabel.isNotEmpty()) strings.cardHeroTotalSpendRange(rangeLabel) else strings.cardHeroTotalSpend,
                style = DzhzTheme.type.note, color = summary,
            )
            Spacer(Modifier.height(2.dp))
            RollingNumberText(
                value = totalSpend,
                format = { "¥" + money0(it) },
                style = DzhzTheme.type.large,
                fontWeight = FontWeight.Bold,
                color = DzhzTheme.colors.ink,
                durationMillis = 800,
            )
            val facts = buildList {
                if (activeDays > 0) {
                    add(strings.cardHeroCampus to strings.cardHeroDays(activeDays))
                    add(strings.cardStatCampusDaily to "¥" + money1(totalSpend / activeDays))
                }
                perMeal?.let { add(strings.cardHeroPerMeal to "¥" + money1(it)) }
            }
            if (facts.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                StatTiles(facts.map { (label, value) -> StatItem(label, value) }, plain = true)
            }
            if (tags.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    tags.forEachIndexed { i, (emoji, text) -> PersonaChip(emoji, text, i, primary) }
                }
            }
        }
    }
}
}

@Composable
private fun PersonaChip(emoji: String, text: String, index: Int, tint: Color) {
    val pop = rememberRevealProgress(text, 250L + index * 110L, tween(420, easing = FastOutSlowInEasing))
    NamePlate(
        text,
        Modifier.graphicsLayer {
            val v = pop.value
            alpha = v.coerceIn(0f, 1f)
            scaleX = 0.6f + 0.4f * v
            scaleY = 0.6f + 0.4f * v
        },
        color = tint, leading = { Text(emoji, fontSize = TextSizes.Small) },
    )
}

/**
 * 一天的饭点：24 根柱子是各钟点刷卡吃饭的笔数，按饭点上色，从左往右依次长起来；
 * 下面四格是各餐的均价与天数（替换了原来那张四根横条的「用餐分析」）。
 */
@Composable
internal fun MealRhythmCard(hourly: List<Int>, mealStats: Map<String, MealTimeStats>) {
    if (hourly.size != 24 || hourly.all { it == 0 }) return
    val strings = CampusStrings.current
    val palette = campusCardPalette()
    val mealColors = linkedMapOf(
        "早餐" to (palette[3] to strings.cardMealBreakfast), // l10n-ignore
        "午餐" to (palette[7] to strings.cardMealLunch), // l10n-ignore
        "晚餐" to (palette[2] to strings.cardMealDinner), // l10n-ignore
        "夜宵" to (palette[4] to strings.cardMealSupper), // l10n-ignore
    )
    val max = hourly.max().toFloat()
    val peak = hourly.indices.maxBy { hourly[it] }
    val idle = DzhzTheme.colors.muted
    var picked by remember(hourly) { mutableIntStateOf(-1) }

    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            AnalyticsHeader(Icons.Default.Schedule, strings.cardRhythmTitle, if (picked >= 0) strings.cardRhythmPicked(picked, hourly[picked]) else strings.cardRhythmPeak(peak))
            Spacer(Modifier.height(16.dp))
            MiniBars(
                hourly.mapIndexed { h, n -> MiniBar(listOf(n.toFloat() to (mealSlotOf(h)?.let { mealColors[it]?.first } ?: idle)), if (h % 6 == 0) "$h" else "", strings.cardRhythmBarDesc(h, n)) },
                max, height = 92.dp, isPicked = { it == picked }, onPick = { picked = if (it == picked) -1 else it },
            )
            val present = mealColors.keys.filter { mealStats[it] != null }
            if (present.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                StatTiles(present.map { name ->
                    val (color, label) = mealColors.getValue(name)
                    mealStats.getValue(name).let { StatItem(strings.cardRhythmSlotDays(label, it.count), "¥" + money1(it.avgAmount), color) }
                }, plain = true)
            }
        }
    }
}

/** 消费排行：前三上领奖台（二、一、三的站位），第四第五名跟在下面。 */
@Composable
internal fun TopMerchantsCard(monthlyStats: List<MonthlyStats>) {
    val merchants = remember(monthlyStats) {
        monthlyStats.flatMap { it.topMerchants }
            .groupBy { it.name }
            .map { (name, s) -> MerchantStat(name, s.sumOf { it.totalAmount }, s.sumOf { it.count }) }
            .sortedByDescending { it.totalAmount }
            .take(5)
    }
    if (merchants.isEmpty()) return
    val summary = DzhzTheme.colors.muted

    val strings = CampusStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            AnalyticsHeader(Icons.Default.EmojiEvents, strings.cardTopMerchantsTitle, strings.cardTopMerchantsByAmount)
            Spacer(Modifier.height(16.dp))
            val onPodium = if (merchants.size >= 3) 3 else 0
            if (onPodium == 3) {
                Podium(merchants.take(3).map { PodiumPlace(it.name, "¥" + money0(it.totalAmount), strings.cardTopMerchantsCount(it.count)) })
            }
            merchants.drop(onPodium).forEachIndexed { i, m ->
                RankRow(onPodium + i + 1, m.name, "¥" + money0(m.totalAmount), note = strings.cardTopMerchantsCount(m.count))
            }
        }
    }
}

