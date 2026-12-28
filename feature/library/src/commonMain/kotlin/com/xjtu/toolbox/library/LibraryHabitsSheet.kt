package com.xjtu.toolbox.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.util.todayOnCampus
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.lists.RankRow
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.media.HeatGrid
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus

/** 「我的图书馆」：去过几天、常坐哪里、周几常去。点常坐的座位回到页面选中它。 */
@Composable
internal fun LibraryHabitsSheet(show: Boolean, cards: () -> List<LibraryCard>, onDismiss: () -> Unit, onSeat: (area: String, seat: String) -> Unit) {
    RoundSheet(show, onDismiss, title = "我的图书馆") {
        val all = remember { cards() }
        val today = remember { todayOnCampus() }
        var period by rememberSaveable { mutableIntStateOf(0) }
        val habits = remember(all, period) { LibraryHabits.of(all, today.minus(if (period == 0) 29 else LibraryLog.KEEP_DAYS, DateTimeUnit.DAY)) }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppSegmentedTabs(listOf("近 30 天", "全部"), period, { period = it })
            if (habits == null) {
                EmptyState(if (period == 0) "近 30 天没有预约记录" else "还没有预约记录", compact = true)
            } else {
                StatTiles(
                    listOfNotNull(
                        StatItem("去过", "${habits.days} 天"),
                        StatItem("预约", "${habits.bookings} 次"),
                        habits.missed.takeIf { it > 0 }?.let { StatItem("违约", "$it 次", DzhzTheme.colors.danger) },
                    ),
                )
                if (habits.seats.isNotEmpty()) {
                    SmallTitle("常坐的座位")
                    SolidCard(Modifier.fillMaxWidth()) {
                        habits.seats.take(TOP).forEachIndexed { i, seat ->
                            RankRow(i + 1, seat.seat, "${seat.times} 次", note = "${seat.area}，上次 ${seat.last.month.ordinal + 1} 月 ${seat.last.day} 日",
                                onClick = { onSeat(seat.area, seat.seat) })
                        }
                    }
                }
                if (habits.areas.size > 1) {
                    SmallTitle("常去的区域")
                    SolidCard(Modifier.fillMaxWidth()) {
                        habits.areas.take(TOP).forEachIndexed { i, (area, times) -> RankRow(i + 1, area, "$times 次") }
                    }
                }
                if (habits.days >= MIN_WEEKDAY_DAYS) {
                    SmallTitle("周几常去")
                    val most = habits.weekdays.max().coerceAtLeast(1)
                    HeatGrid(
                        rows = listOf("天数"), columns = listOf("一", "二", "三", "四", "五", "六", "日"),
                        value = { _, day -> habits.weekdays[day].toFloat() / most },
                        text = { _, day -> habits.weekdays[day].takeIf { it > 0 }?.toString().orEmpty() },
                    )
                }
            }
            Text(
                "根据本机保存的预约记录统计，最多保留 ${LibraryLog.KEEP_DAYS} 天，不会上传。",
                style = DzhzTheme.type.note, color = DzhzTheme.colors.muted,
            )
        }
    }
}

private const val TOP = 5

/** 去过这么多天以后，周几的分布才有意思。 */
private const val MIN_WEEKDAY_DAYS = 7
