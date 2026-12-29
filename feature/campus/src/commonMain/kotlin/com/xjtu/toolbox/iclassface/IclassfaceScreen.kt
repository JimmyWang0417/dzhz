package com.xjtu.toolbox.iclassface

import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.theme.SemanticColors
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.StripDay
import io.github.dzhz.ui.controls.DayStrip
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.rememberPageGlass
import io.github.dzhz.ui.glass.PageScaffold

import com.xjtu.toolbox.error.SessionExpiredFailure

import io.github.dzhz.ui.feedback.DropRefresh
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.campus.l10n.CampusStrings
import io.github.dzhz.ui.controls.AppDatePickerDialog
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.lists.stableLazyListKeys
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.util.weekdayZh
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.coroutines.launch
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior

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
) {
    val authExpiry = LocalAuthExpiry.current
    val scope = rememberCoroutineScope()
    val strings = CampusStrings.current

    var selectedDate by remember { mutableStateOf(todayOnCampus()) }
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
                    authExpiry.onAuthExpired(AppRoute.Iclassface, onBack)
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
    val isToday = selectedDate == todayOnCampus()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    val glass = rememberPageGlass()

    PageScaffold(
        title = strings.iclassfaceTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        val today = todayOnCampus()
        AppDatePickerDialog(
            show = showDatePicker,
            title = strings.iclassfacePickDateTitle,
            date = selectedDate,
            minDate = today.minus(3, DateTimeUnit.YEAR),
            maxDate = today,
            onDismiss = { showDatePicker = false },
            onConfirm = {
                showDatePicker = false
                changeDate(it)
            }
        )
        DropRefresh(
            refreshing = isRefreshing,
            onRefresh = { load(selectedDate, silent = true) },
            scrollBehavior = scrollBehavior,
            topPadding = page.top,
            modifier = Modifier.fillMaxSize(),
        ) {
        val shownRecords = records
        val recordKeys = remember(shownRecords) {
            shownRecords.stableLazyListKeys { "checkin:${it.time}:${it.type}:${it.location}" }
        }
        when {
            else -> PageList(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = page.top + 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "date_switch") {
                    DateSwitchRow(
                        date = selectedDate,
                        onDateChange = ::changeDate,
                        onPickDate = { showDatePicker = true }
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
                        ErrorState(message = failure, onRetry = { load(selectedDate) }, modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp))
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
                    item(key = "checkin_status") { StatusHero(isToday = isToday, latestTime = shownRecords.first().time) }
                    item(key = "checkin_records") {
                        SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 6.dp)) {
                            shownRecords.forEach { record -> ListRow(record.time, note = record.location, trailing = { Tag(record.type) }) }
                        }
                    }
                }
            }
        }
        }
    }
}

/**
 * 日期条：最近 14 天一字排开，最右边是今天，点哪天看哪天；再早的日子点末尾的日历图标，用系统月历选。
 *
 * 以前是左右箭头一天一天步进、中间一个日期点开三个下拉框（年 / 月 / 日）：想看上周三要连点好几下，
 * 又难看又难用。查签到基本只看最近几天，一排日期直接点最快。选中的日期在两周以外时，
 * 它自己排在最前面，免得选完了日期条上找不到。
 */
@Composable
private fun DateSwitchRow(
    date: LocalDate,
    onDateChange: (LocalDate) -> Unit,
    onPickDate: () -> Unit,
) {
    val strings = CampusStrings.current
    val today = remember { todayOnCampus() }
    val recent = remember(today) { (13 downTo 0).map { today.minus(it, DateTimeUnit.DAY) } }
    val days = if (date in recent) recent else listOf(date) + recent
    SolidCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DayStrip(
                days.map { StripDay(if (it == today) strings.dayToday else weekdayZh(it.dayOfWeek.isoDayNumber), "${it.dayOfMonth}", if (it.dayOfMonth == 1 || it == date) "${it.monthNumber}月" else "") }, // l10n-ignore
                days.indexOf(date), { if (days[it] != date) onDateChange(days[it]) }, Modifier.weight(1f), today = days.indexOf(today),
            )
            AppIconButton(onClick = onPickDate) {
                Icon(
                    Icons.Default.CalendarMonth,
                    contentDescription = strings.iclassfacePickEarlierDesc,
                    tint = DzhzTheme.colors.accent,
                )
            }
        }
    }
}

@Composable
private fun StatusHero(isToday: Boolean, latestTime: String) {
    val strings = CampusStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        ListRow(
            if (isToday) strings.iclassfaceCheckedToday else strings.iclassfaceCheckedOther, note = strings.iclassfaceLatestTime(latestTime),
            leading = { IconTile(Icons.Default.CheckCircle, SemanticColors.current.success.foreground) },
        )
    }
}
