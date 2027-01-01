package com.xjtu.toolbox.library

import androidx.compose.foundation.layout.PaddingValues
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
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.library.l10n.LibraryStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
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
    val strings = LibraryStrings.current
    val common = CommonStrings.current
    RoundSheet(show, onDismiss, title = strings.myLibrary) {
        val all = remember { cards() }
        val today = remember { todayOnCampus() }
        var period by rememberSaveable { mutableIntStateOf(0) }
        val habits = remember(all, period) { LibraryHabits.of(all, today.minus(if (period == 0) 29 else LibraryLog.KEEP_DAYS, DateTimeUnit.DAY)) }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppSegmentedTabs(listOf(strings.periodLast30Days, common.all), period, { period = it })
            if (habits == null) {
                EmptyState(if (period == 0) strings.emptyHabits30Days else strings.emptyHabitsAll, compact = true)
            } else {
                StatTiles(
                    listOfNotNull(
                        StatItem(strings.statVisited, strings.statDaysValue(habits.days)),
                        StatItem(strings.statBookings, strings.statTimesValue(habits.bookings)),
                        habits.missed.takeIf { it > 0 }?.let { StatItem(strings.statMissed, strings.statTimesValue(it), DzhzTheme.colors.danger) },
                    ),
                )
                if (habits.seats.isNotEmpty()) {
                    SmallTitle(strings.frequentSeats)
                    SolidCard(Modifier.fillMaxWidth()) {
                        habits.seats.take(TOP).forEachIndexed { i, seat ->
                            RankRow(i + 1, seat.seat, strings.statTimesValue(seat.times), note = strings.frequentSeatNote(seat.area, L10nFormat.monthDay(seat.last)),
                                onClick = { onSeat(seat.area, seat.seat) })
                        }
                    }
                }
                if (habits.areas.size > 1) {
                    SmallTitle(strings.frequentAreas)
                    SolidCard(Modifier.fillMaxWidth()) {
                        habits.areas.take(TOP).forEachIndexed { i, (area, times) -> RankRow(i + 1, area, strings.statTimesValue(times)) }
                    }
                }
                if (habits.days >= MIN_WEEKDAY_DAYS) {
                    SmallTitle(strings.weekdayFrequency)
                    val most = habits.weekdays.max().coerceAtLeast(1)
                    SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
                        HeatGrid(
                            rows = listOf(strings.heatmapDaysRow),
                            columns = listOf(
                                strings.weekdayMon, strings.weekdayTue, strings.weekdayWed,
                                strings.weekdayThu, strings.weekdayFri, strings.weekdaySat, strings.weekdaySun,
                            ),
                            value = { _, day -> habits.weekdays[day].toFloat() / most },
                            text = { _, day -> habits.weekdays[day].takeIf { it > 0 }?.toString().orEmpty() },
                        )
                    }
                }
            }
            Text(
                strings.habitsLocalNote(LibraryLog.KEEP_DAYS),
                style = DzhzTheme.type.note, color = DzhzTheme.colors.muted,
            )
        }
    }
}

private const val TOP = 5

/** 去过这么多天以后，周几的分布才有意思。 */
private const val MIN_WEEKDAY_DAYS = 7
