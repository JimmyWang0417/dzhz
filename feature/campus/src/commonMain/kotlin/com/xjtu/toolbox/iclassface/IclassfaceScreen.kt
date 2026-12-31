package com.xjtu.toolbox.iclassface

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.todayOnCampus
import io.github.dzhz.ui.LocalUiWords
import io.github.dzhz.ui.controls.AppDatePickerDialog
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.DayStrip
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.SoftIcons
import io.github.dzhz.ui.controls.StripDay
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.lists.Station
import io.github.dzhz.ui.lists.StationLine
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.SemanticColors
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number

/**
 * 人脸识别签到查询页。
 *
 * 定位：考勤系统接口完备但上课高峰期常卡死，这里作为独立的快速通道，
 * 只回答一个问题——「今天刷没刷上卡」，不做课程级考勤统计（那是考勤系统的事）。
 * 与本科/研究生考勤登录流程完全独立，互不影响。
 *
 *  1. `site`（`SiteSession`）+ `IclassfaceApi(site)` → 注入的 [source] 端口
 *     （`:data` 的 `AppIclassfaceSource` 包住 `IclassfaceApi`）；
 *  2. `LocalAppLoginState.handleAuthExpired(...)` → `:shared:navigation` 的 [LocalAuthExpiry]
 *     （见 `auth/AuthExpiry.kt`；`:app` 注入的就是同一个 `handleAuthExpired`，行为不变）；
 *  3. 会话失效由 `:core` 的标记接口 [SessionExpiredFailure] 认领（`:app` 的
 *     `AuthExpiredException` 实现了它）—— `catch` 抓不了接口，先抓 `Exception` 再判；
 *  4. `java.time.LocalDate` → `kotlinx.datetime.LocalDate`（`commonMain` 没有前者；
 *     「今天」按学校时区 [todayOnCampus] 算，不跟本机时区走）；
 *  5. `AppDatePickerDialog` 的边界转换（`toKx()` / `toJavaTime()`）不再需要 ——
 *     那个组件本来收/吐的就是 `kotlinx.datetime.LocalDate`。
 */
@Composable
fun IclassfaceScreen(
    /** 本端的取数（Android / 桌面 = `:data` 的 `AppIclassfaceSource`；Web 还没有这条链）。 */
    source: IclassfaceSource,
    onBack: () -> Unit,
    /** 当前日期（校园时区）；默认实时读取，测试可注入固定日期。 */
    today: () -> LocalDate = ::todayOnCampus,
) {
    val authExpiry = LocalAuthExpiry.current
    val scope = rememberCoroutineScope()
    val strings = CampusStrings.current

    var selectedDate by remember { mutableStateOf(today()) }
    var showDatePicker by remember { mutableStateOf(false) }
    var records by remember { mutableStateOf<List<CheckinRecord>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val requests = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }

    fun load(date: LocalDate, silent: Boolean = false) {
        if (silent) isRefreshing = true else loading = true
        error = null
        // 只认最近一次：旧日期的结果晚到，不能当成新日期的
        requests[0]?.cancel()
        requests[0] = scope.launch {
            try {
                records = source.fetchRecords(date)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SessionExpiredFailure) {
                    authExpiry.onAuthExpired(AppRoute.Iclassface, hasContent = { records.isNotEmpty() }, onBack)
                } else {
                    error = com.xjtu.toolbox.error.FriendlyError.of(e, strings.actionQuery)
                    // 同一天刷新失败：列表留着，说一声没刷新成
                    if (records.isNotEmpty()) com.xjtu.toolbox.platform.showBriefMessage(error.orEmpty())
                }
            }
            loading = false
            isRefreshing = false
        }
    }

    /** 换日期：上一天的记录先收起来，这一天没查到时才不会拿它顶着。 */
    fun changeDate(date: LocalDate) {
        if (date == selectedDate) return
        selectedDate = date
        records = emptyList()
        load(date)
    }

    LaunchedEffect(Unit) { load(selectedDate) }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val todayDate = today()
    val isToday = selectedDate == todayDate
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    PageScaffold(
        title = strings.iclassfaceTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        AppDatePickerDialog(
            show = showDatePicker,
            title = strings.iclassfacePickDateTitle,
            date = selectedDate,
            minDate = todayDate.minus(3, DateTimeUnit.YEAR),
            maxDate = todayDate,
            onDismiss = { showDatePicker = false },
            onConfirm = {
                showDatePicker = false
                changeDate(it)
            },
            today = today,
        )
        DropRefresh(
            refreshing = isRefreshing,
            onRefresh = { load(selectedDate, silent = true) },
            scrollBehavior = scrollBehavior,
            topPadding = page.top,
            modifier = Modifier.fillMaxSize(),
        ) {
            val shownRecords = records
            PageList(
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = page.top + 12.dp,
                    bottom = 16.dp + navBottom,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "date_switch") {
                    DateSwitchRow(
                        date = selectedDate,
                        today = todayDate,
                        onDateChange = ::changeDate,
                        onPickDate = { showDatePicker = true },
                    )
                }
                // 还在查、没查到，日期都能换
                if (loading) {
                    item(key = "checkin_loading") { SkeletonList(Modifier.fillMaxWidth()) }
                    return@PageList
                }
                val failure = error
                if (failure != null && shownRecords.isEmpty()) {
                    item(key = "checkin_error") {
                        ErrorState(
                            message = failure,
                            onRetry = { load(selectedDate) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        )
                    }
                    return@PageList
                }
                if (shownRecords.isEmpty()) {
                    item(key = "checkin_empty") {
                        EmptyState(
                            title = if (isToday) strings.iclassfaceEmptyToday else strings.iclassfaceEmptyOther,
                        )
                    }
                } else {
                    item(key = "checkin_status") {
                        StatusHero(
                            isToday = isToday,
                            latestTime = shownRecords.first().time,
                            count = shownRecords.size,
                        )
                    }
                    item(key = "checkin_records") {
                        SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                            StationLine(
                                stations = shownRecords.map { record ->
                                    Station(
                                        name = record.location.ifBlank { record.type },
                                        time = record.time,
                                        note = if (record.location.isNotBlank()) record.type else "",
                                    )
                                },
                                at = 0f,
                                color = SemanticColors.current.success.foreground,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 日期条：顶部展示当前年月和月历选日按钮，下方整宽排开最近 14 天，避免按钮挤压日期条或圆点与月份字重叠。
 */
@Composable
private fun DateSwitchRow(
    date: LocalDate,
    today: LocalDate,
    onDateChange: (LocalDate) -> Unit,
    onPickDate: () -> Unit,
) {
    val strings = CampusStrings.current
    val dates = LocalUiWords.current.dates
    val recent = remember(today) { (13 downTo 0).map { today.minus(it, DateTimeUnit.DAY) } }
    val days = if (date in recent) recent else listOf(date) + recent
    val monthLabel = "${date.year}-${date.month.number.toString().padStart(2, '0')}"
    SolidCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                monthLabel,
                Modifier.weight(1f),
                style = DzhzTheme.type.small,
                fontWeight = FontWeight.SemiBold,
                color = DzhzTheme.colors.ink,
            )
            AppIconButton(onClick = onPickDate) {
                Icon(
                    Icons.Default.CalendarMonth,
                    contentDescription = strings.iclassfacePickEarlierDesc,
                    tint = DzhzTheme.colors.accent,
                )
            }
        }
        DayStrip(
            days = days.map {
                StripDay(
                    top = if (it == today) strings.dayToday else dates.weekdays[it.dayOfWeek.isoDayNumber - 1],
                    day = "${it.day}",
                    bottom = if (it != today && it.day == 1) dates.month(it.month) else "",
                )
            },
            selected = days.indexOf(date),
            onSelect = { if (days[it] != date) onDateChange(days[it]) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            today = days.indexOf(today),
        )
    }
}

@Composable
private fun StatusHero(isToday: Boolean, latestTime: String, count: Int) {
    val strings = CampusStrings.current
    val success = SemanticColors.current.success.foreground
    SolidCard(Modifier.fillMaxWidth()) {
        ListRow(
            title = if (isToday) strings.iclassfaceCheckedToday else strings.iclassfaceCheckedOther,
            note = strings.iclassfaceLatestTime(latestTime),
            leading = { IconTile(SoftIcons.Check.duo, success, size = 44.dp) },
            trailing = { Tag(strings.iclassfaceRecordCount(count), color = success) },
        )
    }
}
