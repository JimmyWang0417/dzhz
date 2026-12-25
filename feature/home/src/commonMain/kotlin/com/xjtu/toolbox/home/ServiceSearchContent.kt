package com.xjtu.toolbox.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.RowDivider
import com.xjtu.toolbox.ui.theme.serviceColor
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 顶栏和搜索展开状态由宿主管理。两端共用同一份目录、快捷词、匹配和结果列表。 */
@Composable
fun ServiceSearchContent(
    query: String,
    onQueryChange: (String) -> Unit,
    onRoute: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
    /** 结果从顶栏下面开始排，滚动时能滑到顶栏的模糊下面。 */
    topPadding: Dp = 0.dp,
    /** 非空时只展示当前宿主能打开的入口。 */
    openable: Set<String>? = null,
    accountType: AccountType? = null,
    extraServices: List<AppService> = emptyList(),
    onAskAgent: ((String) -> Unit)? = null,
    onOpenUrl: (String) -> Unit = { onRoute(AppRoute.Browser(it)) },
    /** 由宿主将原始网址转换成 WebVPN 网址。未提供时隐藏这一项。 */
    onOpenWithWebVpn: ((String) -> Unit)? = null,
) {
    val results = remember(query, accountType, extraServices, openable) {
        GlobalSearchIndex.search(query, accountType, extraServices, openable)
    }
    val chips = remember(openable) { GlobalSearchIndex.quickChips(openable) }
    val askAgent = onAskAgent.takeIf { openable == null || AppRoute.Agent.id in openable }
    Column(
        modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        AnimatedContent(
            targetState = query.isBlank(),
            transitionSpec = {
                (fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 12 })
                    .togetherWith(fadeOut(tween(120)))
            },
            label = "searchBody",
            modifier = Modifier.fillMaxSize(),
        ) { blank ->
            if (blank) {
                SearchEmptyHints(
                    chips = chips,
                    onChip = onQueryChange,
                    onAskAgent = askAgent,
                    topPadding = topPadding,
                )
            } else {
                SearchResultList(
                    query = query,
                    results = results,
                    onNavigate = onRoute,
                    onAskAgent = askAgent,
                    onOpenUrl = onOpenUrl,
                    onOpenWithWebVpn = onOpenWithWebVpn,
                    topPadding = topPadding,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchEmptyHints(
    chips: List<String>,
    onChip: (String) -> Unit,
    onAskAgent: ((String) -> Unit)?,
    topPadding: Dp,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = topPadding + 20.dp)) {
        if (chips.isNotEmpty()) {
            SectionLabel("常用入口")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                chips.forEach { chip ->
                    Text(
                        chip,
                        style = MiuixTheme.textStyles.body2,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(AppCardColor)
                            .clickable { onChip(chip) }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
        }
        if (onAskAgent != null) {
            if (chips.isNotEmpty()) Spacer(Modifier.height(24.dp))
            SectionLabel("问小岱")
            ResultGroup {
                SearchResultRow(SearchIcon.Agent, "今天还有哪些课？", "", onClick = { onAskAgent("今天我还有哪些课？") })
                RowDivider(startInset = ROW_TEXT_INSET)
                SearchResultRow(SearchIcon.Agent, "帮我查空教室", "", onClick = { onAskAgent("帮我查空教室") })
            }
        } else if (chips.isEmpty()) {
            EmptyState("输入关键词搜索服务")
        }
    }
}

@Composable
private fun SearchResultList(
    query: String,
    results: List<SearchEntry>,
    onNavigate: (AppRoute) -> Unit,
    onAskAgent: ((String) -> Unit)?,
    onOpenUrl: (String) -> Unit,
    onOpenWithWebVpn: ((String) -> Unit)?,
    topPadding: Dp,
) {
    val url = remember(query) { searchUrlOf(query) }
    val screens = results.filterIsInstance<SearchEntry.Screen>()
    val prompts = results.filterIsInstance<SearchEntry.AgentPrompt>()

    // 末尾让出小白条和键盘，最后一条结果能滚到它们上面
    val bottomInset = WindowInsets.navigationBars.union(WindowInsets.ime).asPaddingValues().calculateBottomPadding()
    LazyColumn(contentPadding = PaddingValues(top = topPadding + 16.dp, bottom = 12.dp + bottomInset)) {
        if (url != null) {
            item(key = "url") {
                SectionLabel("网址")
                ResultGroup {
                    SearchResultRow(SearchIcon.Link, "直接访问", url, onClick = { onOpenUrl(url) })
                    if (onOpenWithWebVpn != null) {
                        RowDivider(startInset = ROW_TEXT_INSET)
                        SearchResultRow(SearchIcon.Link, "通过 WebVPN 访问", "校外访问校内网站", onClick = { onOpenWithWebVpn(url) })
                    }
                }
                Spacer(Modifier.height(SEARCH_GROUP_GAP))
            }
        }
        if (screens.isNotEmpty()) {
            item(key = "screens") {
                SectionLabel("功能")
                ResultGroup {
                    screens.forEachIndexed { i, entry ->
                        if (i > 0) RowDivider(startInset = ROW_TEXT_INSET)
                        SearchResultRow(SearchIcon.Route(entry.route), entry.title, entry.subtitle, onClick = { onNavigate(entry.route) })
                    }
                }
                Spacer(Modifier.height(SEARCH_GROUP_GAP))
            }
        }
        if (onAskAgent != null) {
            item(key = "agent") {
                SectionLabel("问小岱")
                ResultGroup {
                    prompts.forEach { entry ->
                        SearchResultRow(SearchIcon.Agent, entry.prompt, "", onClick = { onAskAgent(entry.prompt) })
                        RowDivider(startInset = ROW_TEXT_INSET)
                    }
                    SearchResultRow(SearchIcon.Agent, query, "用这句话提问", onClick = { onAskAgent(query) })
                }
            }
        } else if (url == null && screens.isEmpty()) {
            item(key = "empty") { EmptyState("没有匹配的服务") }
        }
    }
}

/** 结果行前面的图标：功能用它自己的图标和配色，网址与提问各一种。 */
private sealed interface SearchIcon {
    data class Route(val route: AppRoute) : SearchIcon
    data object Agent : SearchIcon
    data object Link : SearchIcon
}

/** 行内文字起点：16 边距 + 34 图标 + 12 间距。 */
private val ROW_TEXT_INSET = 62.dp
private val SEARCH_GROUP_GAP = 20.dp

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MiuixTheme.textStyles.footnote1,
        fontWeight = FontWeight.SemiBold,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
}

/** 一组结果收进一张卡，行间细线。 */
@Composable
private fun ResultGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(AppCardColor),
        content = content,
    )
}

@Composable
private fun SearchResultRow(
    icon: SearchIcon,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val primary = MiuixTheme.colorScheme.primary
    val (vector, tint) = when (icon) {
        is SearchIcon.Route -> HomeIcons.of(icon.route) to serviceColor(icon.route.id)
        SearchIcon.Agent -> Icons.Default.TravelExplore to primary
        SearchIcon.Link -> Icons.Default.Language to primary
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = if (icon == SearchIcon.Agent) "问小岱：$title" else title
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(tint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(vector, contentDescription = null, modifier = Modifier.size(19.dp), tint = tint)
        }
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            Icons.Outlined.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
        )
    }
}
