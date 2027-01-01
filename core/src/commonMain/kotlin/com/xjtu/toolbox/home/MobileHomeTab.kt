package com.xjtu.toolbox.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.card.runwayDays
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.main.HomeTabFrame
import com.xjtu.toolbox.main.SiteLoginHost
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.HomeSettingsSheet
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.score.formatTwoDecimals

/** 手机首页：画法在 `:feature:home` 的 [HomeScreen]，数据由各端的 [HomeHost] 给，这里接上搜索、右上角圆钮和「主页设置」抽屉。 */
@Composable
fun MobileHomeTab(
    host: HomeHost,
    /** 「主页设置」抽屉的开关（首页编辑态里点「设置」）。 */
    showSettingsSheet: MutableState<Boolean>,
    frame: HomeTabFrame,
) {
    HomeSettingsSheet(
        showSettingsSheet.value,
        onDismiss = { showSettingsSheet.value = false },
        showTips = true,
    )
    HomeScreen(
        host = host,
        // 首页不要顶栏，也就没有大标题的展开折叠
        scrollBehavior = null,
        extraBottomPadding = frame.insets.bottomBarReserve,
        contentTopPadding = frame.insets.contentTopPadding,
        sideInsets = frame.insets.sides,
        topActions = frame.topActions,
        topBarSearch = frame.searchBar,
        searching = frame.searching,
        searchContent = { top -> frame.searchResults(top, host) },
    )
}

/**
 * 头部那一行连接状态，要放在右上角插画旁边，写短：「校外 · 12/14 就绪」。走不走 WebVPN、哪些子系统没连上，点开看明细。
 *
 * 写「怎么连」而不只是「在哪」：手动指定了连接模式的直接写模式；自动检测在校外又开着「全部经 WebVPN」的，
 * 写成全经网关（这时 App 里所有站点都走网关，和只有部分站点走网关的普通校外不一样）。
 */
fun homeConnectionStatus(
    hasNetwork: Boolean,
    /** 设置里的连接模式，见 [SettingsStore.NETWORK_AUTO] 等。 */
    networkMode: String,
    /** null = 还没测出来。 */
    onCampus: Boolean?,
    allSitesViaWebVpn: Boolean,
    restoring: Boolean,
    login: SiteLoginHost,
): HomeStatusLine {
    val strings = CoreStrings.current
    val (label, tone) = when {
        !hasNetwork -> strings.homeNetOffline to HomeTone.ALERT
        networkMode == SettingsStore.NETWORK_VPN -> strings.homeNetForceVpn to HomeTone.ACCENT
        networkMode == SettingsStore.NETWORK_DIRECT -> strings.homeNetForceDirect to HomeTone.NORMAL
        onCampus == true -> strings.homeNetCampus to HomeTone.NORMAL
        onCampus == false && allSitesViaWebVpn -> strings.homeNetAllVpn to HomeTone.ACCENT
        onCampus == false -> strings.homeNetOffCampus to HomeTone.ACCENT
        else -> strings.homeNetDetecting to HomeTone.MUTED
    }
    val subsystems = LoginType.entries.map { HomeSubsystem(it.label, login.hasLogin(it)) }
    val ready = subsystems.count { it.ready }
    return HomeStatusLine(
        subsystems = subsystems,
        label = label,
        detail = when {
            restoring -> strings.homeStatusConnecting
            ready > 0 -> strings.homeStatusReady(ready, subsystems.size)
            else -> strings.homeStatusDisconnected
        },
        tone = tone,
    )
}

/**
 * 速览那一排：校园卡余额，有考试时再加一格。
 *
 * @param balance 上次查到的余额，负数 = 没查到过
 * @param dailyRate 平均每天花多少，不大于 0 = 算不出来
 */
fun homeGlances(balance: Float, dailyRate: Float, exam: HomeStat?): List<HomeGlanceItem> {
    val strings = CoreStrings.current
    val runway = runwayDays(balance.toDouble(), dailyRate.takeIf { it > 0f }?.toDouble())
    // 有日均时按「还够几天」判断，没有才退回按金额
    val low = if (runway != null) runway <= 3 else balance in 0f..30f
    return buildList {
        add(
            HomeGlanceItem(
                icon = Icons.Default.CreditCard,
                label = if (low) strings.homeCardBalanceLow else strings.homeCardBalance,
                value = if (balance >= 0f) "¥${formatTwoDecimals(balance.toDouble())}" else "—",
                caption = runway?.let { if (it <= 2) strings.homeCardRunwayUnder3 else strings.homeCardRunwayDays(it) },
                number = balance.takeIf { it >= 0f }?.toDouble(),
                tone = if (low) HomeTone.ALERT else HomeTone.NORMAL,
                route = AppRoute.CampusCard,
            ),
        )
        if (exam != null) {
            add(
                HomeGlanceItem(
                    icon = Icons.AutoMirrored.Filled.EventNote,
                    label = exam.detail?.substringBefore(" · ")?.ifBlank { null } ?: strings.homeNextExam,
                    value = exam.value,
                    // 考试速览格多一行：时间、考场、座号
                    caption = exam.detail?.substringAfter(" · ", "")?.ifBlank { null },
                    tone = HomeTone.ACCENT,
                    route = AppRoute.Schedule,
                ),
            )
        }
    }
}
