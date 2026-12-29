package com.xjtu.toolbox.emptyroom

import androidx.compose.ui.text.style.TextAlign
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.motion.SegmentedBar
import io.github.dzhz.ui.media.MiniBars
import io.github.dzhz.ui.media.MiniBar
import io.github.dzhz.ui.media.HeatGrid
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** 其它使用（没排课但有人）：琥珀色，和空闲的主色、上课中的错误色都分得开。 */
/** 「其它使用」（不是上课、但有人）：语义上的提醒色，跟随深浅主题。小岱的空闲教室卡同用这一个。 */
internal val IN_USE_COLOR: Color
    @androidx.compose.runtime.Composable get() = io.github.dzhz.ui.theme.SemanticColors.current.warning.foreground

/** 一栋楼每节的空闲间数。 */
internal class BuildingFree(val name: String, val total: Int, val free: List<Int>)

/** 节次滑条上方的柱子：每节有多少间空着，点一根就只看这一节。 */
@Composable
internal fun PeriodFreeBars(
    counts: List<Int>,
    selected: IntRange,
    current: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = DzhzTheme.colors.accent
    val strings = CampusStrings.current
    MiniBars(
        counts.mapIndexed { i, n -> MiniBar(listOf(n.toFloat() to primary), label = "$n", note = strings.emptyRoomPeriodBarNote(i + 1, if (i == current) strings.emptyRoomPeriodBarNow else "", n)) },
        max = (counts.maxOrNull() ?: 0).coerceAtLeast(1).toFloat(),
        modifier = modifier.fillMaxWidth(), height = 36.dp, isPicked = { it in selected }, onPick = onPick,
    )
}

/** 楼栋 × 节次的空闲热力图，默认收起；点一格只看那一节。 */
@Composable
internal fun BuildingHeatmap(
    buildings: List<BuildingFree>,
    selected: IntRange,
    current: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = CampusStrings.current
    var open by rememberSaveable { mutableStateOf(false) }
    val periods = buildings.firstOrNull()?.free?.size ?: 0
    SolidCard(modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        ExpandRow(strings.emptyRoomHeatmapTitle, open, { open = !open }, summary = if (open) strings.emptyRoomHeatmapSummary else null) {
            HeatGrid(
                buildings.map { it.name }, List(periods) { "${it + 1}" },
                value = { r, c -> buildings[r].let { b -> if (b.total > 0) b.free[c].toFloat() / b.total else 0f } },
                text = { r, c -> "${buildings[r].free[c]}" },
                picked = selected, marked = current, onPick = onPick,
            )
        }
    }
}

/**
 * 实时状态的分段条：空闲 / 其它使用 / 上课中按间数分段，点一段只看这一类，再点回到全部。
 * 平台没给状态的算进「全部」，画成灰段、不能点。
 */
@Composable
internal fun LiveStatusBar(
    free: Int,
    inUse: Int,
    inClass: Int,
    total: Int,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val strings = CampusStrings.current
    val kinds = listOf(
        Triple("空闲", free, DzhzTheme.colors.accent) to strings.emptyRoomFilterFree, // l10n-ignore
        Triple("其它使用", inUse, IN_USE_COLOR) to strings.emptyRoomFilterInUse, // l10n-ignore
        Triple("上课中", inClass, DzhzTheme.colors.danger) to strings.emptyRoomFilterInClass, // l10n-ignore
    )
    Column(Modifier.fillMaxWidth()) {
        StatTiles(kinds.map { (item, label) -> StatItem(label, "${item.second}", item.third) }, selected = kinds.indexOfFirst { it.first.first == selected }, plain = true) { onSelect(if (it < 0) "全部" else kinds[it].first.first) } // l10n-ignore
        Text(strings.emptyRoomLiveTotal(total), Modifier.fillMaxWidth(), DzhzTheme.colors.muted, style = DzhzTheme.type.note, textAlign = TextAlign.Center)
    }
}

/** 楼栋标题旁的小分段条，配色同 [LiveStatusBar]。 */
@Composable
internal fun LiveMiniBar(rooms: List<LiveRoom>, modifier: Modifier = Modifier) {
    if (rooms.isEmpty()) return
    val parts = listOf(
        rooms.count { it.isFree } to DzhzTheme.colors.accent,
        rooms.count { it.isInUse } to IN_USE_COLOR,
        rooms.count { it.isInClass } to DzhzTheme.colors.danger,
    )
    val rest = rooms.size - parts.sumOf { it.first }
    SegmentedBar((parts + (rest to DzhzTheme.colors.outline.copy(alpha = 0.3f))).filter { it.first > 0 }.map { (n, color) -> n.toFloat() to color }, modifier.width(48.dp), height = 5.dp)
}

/** 一天 11 节的分段处：第 4、8 节之后（上午 / 下午 / 晚上）。 */
internal val DaySlotBreaks: Set<Int> = setOf(3, 7)
