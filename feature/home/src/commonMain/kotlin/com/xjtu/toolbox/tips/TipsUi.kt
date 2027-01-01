package com.xjtu.toolbox.tips

import io.github.dzhz.ui.surface.bleed
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.bulletin.BulletinHistoryScreen
import com.xjtu.toolbox.bulletin.BulletinHistorySource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.CardPager
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberReportedScrollState

/**
 * 首页「接下来」弹层里的小贴士：和公告条同一副卡面，标签用中性色。默认收起只露标题，点开看正文和「去试试」。
 * 今天没有该出的（关了、今天刚关过一条、全看完了）就什么都不画，连 [bottomGap] 也不留。
 */
@Composable
fun HomeTipPanel(
    onRoute: (AppRoute) -> Unit,
    bottomGap: Dp,
    openableRouteIds: Set<String>? = null,
    agentEnabled: Boolean = true,
) {
    // 记住的键要带上「这一端能打开哪些页面」与当前语言：切形态或切语言时重新计算
    val tip = remember(TipsStore.revision, openableRouteIds, agentEnabled, com.xjtu.toolbox.l10n.AppLocale.current) {
        TipsStore.today(openableRouteIds = openableRouteIds, agentEnabled = agentEnabled)
    } ?: return
    Column {
        SolidCard(Modifier.fillMaxWidth()) { TipRows(tip, onRoute) }
        Spacer(Modifier.height(bottomGap))
    }
}

@Composable
private fun TipRows(tip: Tip, onRoute: (AppRoute) -> Unit) {
    val strings = HomeStrings.current
    var expanded by remember(tip.id) { mutableStateOf(false) }
    val muted = DzhzTheme.colors.muted
    ExpandRow(
        expanded, { expanded = !expanded },
        header = {
            Text("💡", style = DzhzTheme.type.small)
            Column(Modifier.weight(1f)) {
                Text(
                    strings.tipsPanelKind(tip.kind.label),
                    style = DzhzTheme.type.note,
                    color = muted,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    tip.title,
                    style = DzhzTheme.type.small,
                    fontWeight = FontWeight.Bold,
                    color = DzhzTheme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AppIconButton(onClick = { TipsStore.dismiss(tip) }) {
                Icon(Icons.Default.Close, contentDescription = strings.tipsDismissA11y, tint = muted, modifier = Modifier.size(16.dp))
            }
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 44.dp, end = 16.dp, bottom = 14.dp)) {
            Text(tip.body, style = DzhzTheme.type.note, color = muted)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                tip.route?.let { route -> TipAction(strings.tipsTryIt) { tip.open(route, onRoute) } }
                Spacer(Modifier.weight(1f))
                TipAction(strings.tipsMore, primary = false) { onRoute(AppRoute.Tips) }
            }
        }
    }
}

@Composable
private fun TipAction(text: String, primary: Boolean = true, tone: androidx.compose.ui.graphics.Color? = null, onClick: () -> Unit) {
    TextLink(text, onClick, Modifier.bleed(10.dp), chevron = primary, color = tone ?: if (primary) DzhzTheme.colors.accent else DzhzTheme.colors.muted)
}

/** 「小贴士与常见问题」：全部小贴士按类分组，顶上是首页开关。 */
@Composable
fun TipsScreen(
    onBack: () -> Unit,
    onRoute: (AppRoute) -> Unit,
    openableRouteIds: Set<String>? = null,
    history: BulletinHistorySource? = null,
) {
    var showingHistory by rememberSaveable { mutableStateOf(false) }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    if (history != null && showingHistory) {
        BulletinHistoryScreen(history, onBack = { showingHistory = false }, onRoute)
        return
    }
    val strings = HomeStrings.current
    val agentEnabled = com.xjtu.toolbox.settings.SettingsStore().agentEnabled
    val revision = TipsStore.revision
    val enabled = remember(revision) { TipsStore.enabled }
    val dismissed = remember(revision) { TipsStore.dismissedCount }
    PageScaffold(
        title = strings.tipsScreenTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberReportedScrollState(scrollBehavior)),
        ) {
            Spacer(Modifier.height(page.top))
            val featured = remember(openableRouteIds, agentEnabled, com.xjtu.toolbox.l10n.AppLocale.current) {
                Tips.all.filter { it.route != null && it.shownOn(openableRouteIds, agentEnabled) }.take(5)
            }
            if (featured.isNotEmpty()) {
                CardPager(
                    pageCount = featured.size,
                    height = 168.dp * LocalDensity.current.fontScale.coerceAtLeast(1f),
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp),
                ) { index ->
                    val tip = featured[index]
                    Column(
                        Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.Lightbulb, contentDescription = null, modifier = Modifier.size(16.dp), tint = DzhzTheme.colors.muted)
                                Text(
                                    strings.tipsPanelKind(tip.kind.label),
                                    style = DzhzTheme.type.note,
                                    color = DzhzTheme.colors.muted,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Text(
                                tip.title,
                                style = DzhzTheme.type.body,
                                fontWeight = FontWeight.Bold,
                                color = DzhzTheme.colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                tip.body,
                                style = DzhzTheme.type.small,
                                color = DzhzTheme.colors.muted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        tip.route?.let { route -> TipAction(strings.tipsTryIt) { tip.open(route, onRoute) } }
                    }
                }
            }
            SettingsCard {
                SwitchPreference(
                    title = strings.tipsShowOnHomeTitle,
                    summary = strings.tipsShowOnHomeSummary,
                    checked = enabled,
                    onCheckedChange = { TipsStore.enabled = it },
                )
                if (dismissed > 0) {
                    ArrowPreference(title = strings.tipsRestoreDismissed(dismissed), onClick = TipsStore::restore)
                }
            }
            if (history != null) {
                Spacer(Modifier.height(12.dp))
                SettingsCard {
                    ArrowPreference(title = strings.bulletinHistoryTitle, summary = strings.tipsHistorySummary, onClick = { showingHistory = true })
                }
            }
            TipKind.entries.forEach { kind ->
                val items = Tips.all.filter {
                    it.kind == kind && it.shownOn(openableRouteIds, agentEnabled)
                }
                if (items.isEmpty()) return@forEach
                SmallTitle(kind.label)
                SettingsCard {
                    Column {
                        items.forEach { tip ->
                            var open by rememberSaveable(tip.id) { mutableStateOf(false) }
                            ExpandRow(tip.title, open, { open = !open }) {
                                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                                    Text(tip.body, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
                                    tip.route?.let { route -> TipAction(strings.tipsTryIt) { tip.open(route, onRoute) } }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 「去试试」：讲小岱设置的那几条先挂上「打开设置」的请求，进小岱页就直接是设置页。 */
private fun Tip.open(route: AppRoute, onRoute: (AppRoute) -> Unit) {
    if (agentSettings) com.xjtu.toolbox.nav.AgentSettingsRequest.request()
    onRoute(route)
}
