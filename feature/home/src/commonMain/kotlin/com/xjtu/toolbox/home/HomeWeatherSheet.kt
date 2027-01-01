package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.components.campusTitle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.ui.rememberCampusNow
import com.xjtu.toolbox.weather.CampusWeather
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.theme.DzhzTheme
import kotlin.time.Clock

@Composable
internal fun HomeWeatherSheet(weather: CampusWeather, day: HomeWeatherDay?, close: () -> Unit) {
    val strings = HomeStrings.current
    val now = rememberCampusNow()
    val rows = remember(weather, day, now.date, AppLocale.current) {
        weatherTimeline(weather, day, Clock.System.now())
    }
    BackHandler(enabled = true) { close() }
    RoundSheet(show = true, title = strings.weatherSheetTitle(campusTitle(weather.campus)), onDismissRequest = close) {
        if (rows.isEmpty()) {
            EmptyState(title = strings.weatherSheetEmpty, modifier = Modifier.fillMaxWidth())
        } else {
            if (rows.coursesWithoutForecast()) {
                Text(
                    strings.weatherNoForecastHint,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
            // 打开时从当前小时开始，仍允许回看今天较早的课程。
            val first = rows.indexOfFirst { it.date > now.date || it.minute >= now.hour * 60 }
                .takeIf { it >= 0 } ?: rows.lastIndex
            val state = rememberLazyListState(initialFirstVisibleItemIndex = first)
            LazyColumn(
                state = state,
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            ) {
                items(rows.size) { index ->
                    val row = rows[index]
                    if (index == 0 || row.date != rows[index - 1].date) {
                        Text(
                            "${HomeHero.dateLabel(row.date, now.date)} · ${L10nFormat.monthDay(row.date)}",
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                    WeatherLine(row)
                }
            }
        }
    }
}

@Composable
private fun WeatherLine(row: WeatherMoment) {
    val strings = HomeStrings.current
    val colors = DzhzTheme.colors
    val forecast = row.kind == WeatherMoment.Kind.FORECAST
    val marker = when {
        row.rain -> colors.danger
        forecast -> colors.muted
        else -> colors.accent
    }
    Row(Modifier.fillMaxWidth()) {
        Text(
            HomeHero.clock(row.minute),
            modifier = Modifier.width(64.dp).padding(top = 10.dp),
            style = DzhzTheme.type.note,
            color = marker,
        )
        Column(
            modifier = Modifier.weight(1f).drawBehind {
                val x = 5.dp.toPx()
                drawLine(marker.copy(alpha = 0.24f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                drawCircle(marker, (if (forecast) 2.dp else 4.dp).toPx(), Offset(x, 19.dp.toPx()))
            }.padding(start = 22.dp, top = 9.dp, bottom = 9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(row.title, style = if (forecast) DzhzTheme.type.note else DzhzTheme.type.body)
            if (row.detail.isNotBlank()) Text(row.detail, style = DzhzTheme.type.note, color = colors.muted)
            if (row.rain) Text(strings.weatherRainWarning, style = DzhzTheme.type.note, color = colors.danger)
        }
    }
}
