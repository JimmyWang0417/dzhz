package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.core.l10n.CoreStrings
import io.github.xjtudzhz.pinyin.matchesSearch
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.controls.AppFilterChip
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.overlay.MenuMorph
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.glassTop
import io.github.dzhz.ui.glass.tabContentPadding
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.nav.ExpandOrigins
import io.github.dzhz.ui.nav.rememberZoomOrigin

/** web 插件徽章色。 */
private val WebBadgeColor = Color(0xFF3B82F6)

/** dex 插件徽章色（要压过橙色的对比度，深色下也看得清）。 */
private val DexBadgeColor = Color(0xFFF97316)

/** 类型徽章、市场图标块共用的颜色：web 蓝、dex 橙、网页界面扩展绿。 */
fun typeColor(isWeb: Boolean, isWebUi: Boolean): Color =
    if (isWebUi) Color(0xFF15803D) else if (isWeb) WebBadgeColor else DexBadgeColor

/** 在线市场的排序方式。 */
private enum class MarketSort {
    Hot, New, Name;

    val label: String
        get() = when (this) {
            Hot -> CoreStrings.current.pluginsSortHot
            New -> CoreStrings.current.pluginsSortNew
            Name -> CoreStrings.current.pluginsSortName
        }
}

// ── 在线市场 ────────────────────────────────────────────────────────────────

@Composable
fun MarketTab(
    cached: (String) -> MarketIndex?,
    loadCatalog: suspend (Boolean) -> PluginCatalog.Loaded,
    formatCount: (Long) -> String,
    demo: Boolean,
    /** 已装插件 id → versionCode，用来标「已安装 / 可更新」。 */
    installed: Map<String, Int>,
    /** 插件设置面板关一次加一：地址或 Wi-Fi 开关可能变了，重拉目录。 */
    settingsRevision: Int,
    onOpenSettings: () -> Unit,
    onOpenEntry: (MarketEntry) -> Unit,
    modifier: Modifier,
    glassTop: androidx.compose.ui.unit.Dp,
    scrollBehavior: io.github.dzhz.ui.glass.GlassTopBarScrollBehavior?,
) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var sort by remember { mutableStateOf(MarketSort.Hot) }
    var types by remember { mutableStateOf(setOf("dex", "web", "web-ui")) }
    var tags by remember { mutableStateOf(emptySet<String>()) }
    var openMenu by remember { mutableStateOf<String?>(null) }

    var index by remember { mutableStateOf(if (demo) null else cached(PluginCatalogSettings.url)) }
    var staleReason by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }

    fun load(force: Boolean) {
        if (demo) return
        scope.launch {
            loading = true
            runCatching { loadCatalog(force) }
                .onSuccess {
                    index = it.index
                    staleReason = it.staleReason
                    loadError = null
                }
                .onFailure { loadError = it.message ?: CoreStrings.current.pluginMarketLoadFailed }
            loading = false
            refreshing = false
        }
    }
    LaunchedEffect(settingsRevision) { load(force = settingsRevision > 0) }

    val entries = if (demo) demoMarket() else index?.entries.orEmpty()
    val allTags = if (demo) DemoTags else index?.tags.orEmpty()

    val shown = entries
        .filter { entry -> entry.type in types }
        .filter { entry -> tags.isEmpty() || entry.tags.any { it in tags } }
        .filter { entry ->
            query.isBlank() ||
                entry.name.matchesSearch(query) ||
                entry.summary.contains(query, ignoreCase = true)
        }
        .let { list ->
            when (sort) {
                MarketSort.Hot -> list
                MarketSort.New -> list.reversed()
                MarketSort.Name -> list.sortedBy { it.name }
            }
        }
    val featured = entries.filter { it.featured }

    val listState = rememberLazyListState()
    ReportScrollPosition(listState, scrollBehavior)
    // 搜索筛选区固定是第一项，目录到位后提示条、精选都插在它下面，不会把人停着的首项顶出视口（#740）

    DropRefresh(
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            if (demo) refreshing = false else load(force = true)
        },
        scrollBehavior = scrollBehavior,
        topPadding = glassTop,
        modifier = modifier,
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = tabContentPadding(PaddingValues(top = glassTop, bottom = 24.dp)),
        ) {
            item(key = "filters") {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    SearchField(
                        query = query,
                        onQueryChange = { query = it },
                        label = CoreStrings.current.pluginsSearchLabel,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 排序：单选
                        Box {
                            AppFilterChip(
                                selected = sort != MarketSort.Hot,
                                onClick = { openMenu = "sort" },
                                label = CoreStrings.current.pluginsSortLabel(sort.label),
                                trailingIcon = { ChipArrow() },
                            )
                            AppDropdownMenu(
                                expanded = openMenu == "sort",
                                onDismissRequest = { openMenu = null },
                                morph = MenuMorph.FromTab,
                            ) {
                                MarketSort.entries.forEach { option ->
                                    option(option.label, option == sort) {
                                        sort = option
                                        openMenu = null
                                    }
                                }
                            }
                        }
                        // 插件类型多选
                        Box {
                            AppFilterChip(
                                selected = types.size != 3,
                                onClick = { openMenu = "type" },
                                label = CoreStrings.current.pluginsTypeLabel,
                                trailingIcon = { ChipArrow() },
                            )
                            AppDropdownMenu(
                                expanded = openMenu == "type",
                                onDismissRequest = { openMenu = null },
                                morph = MenuMorph.FromTab,
                            ) {
                                listOf("dex" to CoreStrings.current.pluginsTypeDexName, "web" to CoreStrings.current.pluginsTypeWebName, "web-ui" to CoreStrings.current.pluginsTypeWebuiName).forEach { (value, label) ->
                                    check(label, value in types) {
                                        types = if (value in types) types - value else types + value
                                    }
                                }
                            }
                        }
                        // 标签：索引根下 tags 数组，多选
                        Box {
                            AppFilterChip(
                                selected = tags.isNotEmpty(),
                                onClick = { if (allTags.isNotEmpty()) openMenu = "tag" },
                                label = if (tags.isEmpty()) CoreStrings.current.pluginsTagLabel else CoreStrings.current.pluginsTagCountLabel(tags.size),
                                trailingIcon = { ChipArrow() },
                            )
                            AppDropdownMenu(
                                expanded = openMenu == "tag",
                                onDismissRequest = { openMenu = null },
                                morph = MenuMorph.FromTab,
                            ) {
                                allTags.forEach { tag ->
                                    check(tag, tag in tags) {
                                        tags = if (tag in tags) tags - tag else tags + tag
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 这次请求失败，显示的是上一份目录
            val stale = staleReason
            if (stale != null && entries.isNotEmpty()) {
                item(key = "stale") {
                    Text(
                        text = loadError ?: stale,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier
                            .animateItem()
                            .padding(start = 16.dp, end = 16.dp, top = 10.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            // 精选只在随便逛的时候出现：一搜一筛就该直接看结果
            val browsing = query.isBlank() && tags.isEmpty() && types.size == 3
            if (browsing && featured.isNotEmpty()) {
                item(key = "featured") {
                    Column(Modifier.animateItem().padding(top = 18.dp)) {
                        MarketSectionHeader(CoreStrings.current.pluginsFeatured)
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                        ) {
                            items(featured, key = { it.id }) { entry ->
                                FeaturedCard(
                                    entry = entry,
                                    formatCount = formatCount,
                                    status = marketStatus(entry, installed),
                                    onClick = { onOpenEntry(entry) },
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                }
            }

            if (entries.isEmpty() && loading) {
                item(key = "loading") { LoadingState(message = CoreStrings.current.pluginsCatalogLoading, modifier = Modifier.animateItem()) }
            } else if (shown.isEmpty()) {
                item(key = "empty") {
                    Column(Modifier.animateItem().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        val error = loadError
                        EmptyState(
                            title = when {
                                error != null && entries.isEmpty() -> CoreStrings.current.pluginsCatalogLoadErrorTitle
                                entries.isEmpty() -> CoreStrings.current.pluginsMarketEmptyTitle
                                else -> CoreStrings.current.pluginsFilterEmptyTitle
                            },
                            subtitle = when {
                                error != null && entries.isEmpty() -> error
                                entries.isEmpty() -> CoreStrings.current.mobilePluginMarketCatalogEmpty
                                else -> CoreStrings.current.mobilePluginMarketTryDifferentKeywordFewerFilters
                            },
                        )
                        if (entries.isEmpty()) {
                            Row {
                                if (error != null) TextLink(text = CoreStrings.current.retry, onClick = { load(force = true) })
                                TextLink(text = CoreStrings.current.pluginSettingsLink, onClick = onOpenSettings, chevron = true)
                            }
                        }
                    }
                }
            } else {
                item(key = "allHeader") {
                    MarketSectionHeader(
                        title = if (browsing) CoreStrings.current.pluginsAllPlugins else CoreStrings.current.pluginsSearchResults,
                        trailing = CoreStrings.current.pluginsCountLabel(shown.size),
                        modifier = Modifier.animateItem().padding(top = 18.dp),
                    )
                }
                itemsIndexed(shown, key = { _, it -> it.id }) { index, entry ->
                    MarketRow(
                        entry = entry,
                        formatCount = formatCount,
                        status = marketStatus(entry, installed),
                        onClick = { onOpenEntry(entry) },
                        modifier = Modifier
                            .animateItem()
                            .enterOnce()
                            .padding(horizontal = 16.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

/** 插件列表、市场里可点的卡片：与社区帖子卡同一套圆角、底色和下沉按压。 */
@Composable
fun PressCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    insideMargin: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    /**
     * 点开去的那一页的 [AppRoute.id]：给了就做「一镜到底」——那一页从这张卡放大出来，返回时缩回这张卡
     * （[ExpandOrigins]，同首页格子、教材书封）。卡片已经脱离布局时什么都不记，退回普通平移。
     */
    zoomTo: String? = null,
    content: @Composable () -> Unit,
) {
    val origin = rememberZoomOrigin(PressCardCorner)
    Card(
        // 挂在外边距之后：起点就是卡片本身的矩形
        modifier = if (zoomTo != null) modifier.then(origin.modifier) else modifier,
        cornerRadius = PressCardCorner,
        insideMargin = insideMargin,
        colors = CardDefaults.defaultColors(color = AppCardColor),
        pressFeedbackType = PressFeedbackType.Sink,
        showIndication = true,
        onClick = {
            // 上一张卡还在飞就不登记：两次转场抢同一份状态会互相顶掉，这次退回普通平移
            if (zoomTo != null && !ExpandOrigins.busy) origin.open(zoomTo, open = onClick) else onClick()
        },
    ) { content() }
}

private val PressCardCorner = 16.dp

/** 胶囊尾巴上的下拉箭头。 */
@Composable
private fun ChipArrow() {
    Icon(
        Icons.Default.KeyboardArrowDown,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
    )
}

/** 市场里的分区标题：左边名字，右边可选一句补充（数量）。 */
@Composable
private fun MarketSectionHeader(title: String, trailing: String? = null, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = title,
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(text = trailing, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

/** 插件图标块：声明了图标名就用首页那套语义图标，否则写名字首字；底色跟类型徽章同色。 */
@Composable
private fun MarketIcon(entry: MarketEntry, size: Dp) = PluginTile(entry.name, entry.iconName, entry.isWeb, entry.isWebUi, size)

@Composable
fun PluginTile(name: String, iconName: String, isWeb: Boolean, isWebUi: Boolean, size: Dp) {
    val color = typeColor(isWeb, isWebUi)
    val icon = remember(iconName) { iconName.takeIf { it.isNotBlank() }?.let(com.xjtu.toolbox.home.HomeIcons::semantic) }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(color.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(size * 0.5f))
        } else {
            Text(
                text = name.trim().take(1).ifBlank { "?" },
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.SemiBold,
                color = color,
            )
        }
    }
}

/** 右侧「获取 / 更新 / 已安装」：点整张卡都是打开安装流程，这里告诉你点了会发生什么。 */
@Composable
private fun MarketAction(status: MarketStatus) {
    val cs = MiuixTheme.colorScheme
    val (text, fg, bg) = when (status) {
        MarketStatus.NotInstalled -> Triple(CoreStrings.current.mobilePluginMarketGet, cs.primary, cs.primary.copy(alpha = 0.12f))
        MarketStatus.Updatable -> Triple(CoreStrings.current.pluginsActionUpdate, cs.onPrimary, cs.primary)
        MarketStatus.Installed -> Triple(CoreStrings.current.pluginsTabInstalled, cs.onSurfaceVariantSummary, cs.onSurface.copy(alpha = 0.06f))
    }
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        fontWeight = FontWeight.Medium,
        color = fg,
        maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

fun MarketEntry.downloadCountLabel(formatCount: (Long) -> String): String? =
    downloadCount?.let { CoreStrings.current.pluginsDownloadCount(formatCount(it)) }

/** 横滑精选卡：图标 + 名字作者，两行简介，底下类型与操作。 */
@Composable
private fun FeaturedCard(
    formatCount: (Long) -> String,
    entry: MarketEntry,
    status: MarketStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PressCard(
        onClick = onClick,
        modifier = modifier.width(240.dp).height(156.dp),
        insideMargin = PaddingValues(14.dp),
        zoomTo = AppRoute.PluginDetail(entry.id).id,
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MarketIcon(entry, 40.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = entry.name,
                        style = MiuixTheme.textStyles.body1,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOfNotNull(entry.downloadCountLabel(formatCount), entry.author.takeIf { it.isNotBlank() }).joinToString(" · "),
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = entry.summary,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TypeBadge(isWeb = entry.isWeb, isWebUi = entry.isWebUi)
                Spacer(Modifier.weight(1f))
                MarketAction(status)
            }
        }
    }
}

/** 列表里的一项：图标，名字与类型、两行简介、作者和版本，右边操作。 */
@Composable
private fun MarketRow(formatCount: (Long) -> String, entry: MarketEntry, status: MarketStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PressCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        zoomTo = AppRoute.PluginDetail(entry.id).id,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MarketIcon(entry, 46.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = entry.name,
                        style = MiuixTheme.textStyles.body1,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    TypeBadge(isWeb = entry.isWeb, isWebUi = entry.isWebUi)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = entry.summary,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = listOfNotNull(entry.downloadCountLabel(formatCount), entry.author, entry.version)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            MarketAction(status)
        }
    }
}

/** 市场条目相对本机的状态。 */
private enum class MarketStatus { NotInstalled, Installed, Updatable }

private fun marketStatus(entry: MarketEntry, installed: Map<String, Int>): MarketStatus {
    val have = installed[entry.id] ?: return MarketStatus.NotInstalled
    return if (entry.versionCode > have) MarketStatus.Updatable else MarketStatus.Installed
}


private val DemoTags: List<String> = listOf("课表", "通知", "学习", "生活", "工具") // l10n-ignore — 插件目录示例数据

fun demoMarket(): List<MarketEntry> = listOf(
    MarketEntry(
        id = "com.example.notice.digest",
        name = "通知摘要", // l10n-ignore — 插件目录示例数据
        summary = "把一周的校园通知压成五条，睡前推一次。", // l10n-ignore — 插件目录示例数据
        isWeb = false,
        version = "1.4.0",
        author = "Hz6826",
        tags = listOf("学习", "通知"), // l10n-ignore — 插件目录示例数据
        featured = true,
    ),
    MarketEntry(
        id = "com.example.emptyroom.map",
        name = "空教室地图", // l10n-ignore — 插件目录示例数据
        summary = "按楼栋画一张热力图，一眼看出哪层还有空教室。", // l10n-ignore — 插件目录示例数据
        isWeb = true,
        version = "0.8.2",
        author = "Xu Guochao",
        tags = listOf("学习", "课表"), // l10n-ignore — 插件目录示例数据
        featured = true,
    ),
    MarketEntry(
        id = "com.example.canteen.menu",
        name = "食堂今日菜单", // l10n-ignore — 插件目录示例数据
        summary = "四个食堂的菜单和排队提示。", // l10n-ignore — 插件目录示例数据
        isWeb = true,
        version = "2.1.0",
        author = "Triangle-GitHub",
        tags = listOf("生活"), // l10n-ignore — 插件目录示例数据
        featured = true,
    ),
    MarketEntry(
        id = "com.example.lms.reminder",
        name = "作业截止提醒", // l10n-ignore — 插件目录示例数据
        summary = "思源学堂作业截止前一天提醒，已经交过的不吵。", // l10n-ignore — 插件目录示例数据
        isWeb = false,
        version = "1.0.3",
        author = "Xu Guochao",
        tags = listOf("学习", "通知"), // l10n-ignore — 插件目录示例数据
    ),
    MarketEntry(
        id = "com.example.bus.live",
        name = "校车实时位置", // l10n-ignore — 插件目录示例数据
        summary = "校车开到哪了，还有几分钟到站。", // l10n-ignore — 插件目录示例数据
        isWeb = true,
        version = "1.2.1",
        author = "Triangle-GitHub",
        tags = listOf("生活"), // l10n-ignore — 插件目录示例数据
    ),
)

/** 徽章固定宽度：两个徽章左边对齐、右边也齐，说明文字才不会跳。 */
private val BadgeWidth = 44.dp

/** 类型徽章：web 蓝、dex 橙，宽度固定，两个徽章左右都对齐。 */
@Composable
fun TypeBadge(isWeb: Boolean, isWebUi: Boolean = false) {
    val color = typeColor(isWeb, isWebUi)
    Box(
        Modifier
            .width(BadgeWidth)
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (isWebUi) "UI" else if (isWeb) "web" else "dex",
            style = MiuixTheme.textStyles.footnote2,
            color = color,
            maxLines = 1,
        )
    }
}
