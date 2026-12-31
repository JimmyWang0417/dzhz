package com.xjtu.toolbox.home

import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.board.CardTintOverlay
import androidx.compose.foundation.layout.PaddingValues
import com.xjtu.toolbox.nav.cardSource
import io.github.dzhz.ui.board.BOARD_BAR_HEIGHT
import io.github.dzhz.ui.board.BoardSearchLayer
import io.github.dzhz.ui.head.HeadPicture
import io.github.dzhz.ui.nav.RecedingContent
import io.github.dzhz.ui.input.appSinkFeedback
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dzhz.ui.glass.rememberGlassPageBackdrop
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.navigation.l10n.NavigationStrings
import io.github.dzhz.ui.nav.rememberZoomOrigin
import io.github.dzhz.ui.nav.zoomOrigin
import com.xjtu.toolbox.settings.HomeLayoutRevision
import com.xjtu.toolbox.ui.components.GapNote
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.adaptive.isWideLayout
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.theme.serviceColor
import kotlin.math.abs
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.feedback.overScrollVertical

/**
 * 首页「经典分类卡」布局（回落用）：刊头 + 头卡 + 分类卡，功能按分类成群。
 *
 * 它原来是 dev 上的 `HomeScreen`，同时装着经典与小组件两条分支；小组件那套已经并进
 * [HomeCardGroupScreen]（见那边的说明），所以这里只剩经典这一条路。入口分派在 [HomeScreen]。
 */
@Composable
fun HomeClassicScreen(
    host: HomeHost,
    modifier: Modifier = Modifier,
    scrollBehavior: GlassTopBarScrollBehavior? = null,
    /** 悬浮底栏的总占位高度：底栏浮在内容之上，页面末尾得自己留出来。 */
    extraBottomPadding: Dp = 0.dp,
    /** 页面顶边到内容的留白（状态栏，玻璃风格下还有壳的顶栏）：顶栏和模糊带从屏幕顶边画起。 */
    contentTopPadding: Dp = 0.dp,
    /** 左右和底边给宽屏的导航让开多少：背景和头图照样铺满，内容和顶栏让。 */
    sideInsets: PaddingValues = PaddingValues(0.dp),
    /** 首页没有顶栏：消息、搜索这几个按钮由宿主给，放在页面最上面跟着内容一起滚。 */
    topActions: (@Composable () -> Unit)? = null,
    /** 顶栏中段的可展开搜索（`:app` 是 COUI 搜索组件）；null = 没有。 */
    topBarSearch: (@Composable () -> Unit)? = null,
    /** 搜索展开态与搜索结果内容层（`:app` 提供）；null = 没有。 */
    searching: Boolean = false,
    searchContent: (@Composable (topPadding: Dp) -> Unit)? = null,
    /** 两套首页共用的滚动位置（见 HomeScreen）：切换布局时不跳回顶部。 */
    scrollState: ScrollState = rememberScrollState(),
) {
    val honored = host.honoredCards
    val catalog = rememberHomeCatalog(host)
    val colorByKey = serviceTints(catalog)
    val clicks = rememberTileClicks(host, catalog)

    fun rowOf(service: AppService, stat: HomeStat?): HomeServiceRow {
        val id = service.route.id
        return serviceRow(service, colorByKey[id], clicks[id] ?: TileClicks.of(host, service)).copy(
            stat = stat?.value,
            statDetail = stat?.detail,
            lines = stat?.lines.orEmpty().ifEmpty { HomeCards.linesOf(id, emptyMap()) },
        )
    }

    val quickRows = host.quickRoutes.mapNotNull { route ->
        catalog.firstOrNull { it.route == route }?.let { rowOf(it, null) }
    }
    val quick: (@Composable (iconSize: Dp, contentColor: Color?) -> Unit)? =
        if (HomeCard.QUICK_ACTIONS in honored && (quickRows.isNotEmpty() || host.quickEditable)) {
            { iconSize, contentColor ->
                QuickActionsGrid(
                    pinned = quickRows,
                    all = catalog.filter { host.openableRouteIds?.contains(it.route.id) != false }
                        .filter { host.agentEnabled || it.route != AppRoute.Agent }
                        .map { rowOf(it, null) },
                    editable = host.quickEditable,
                    onChange = { keys -> host.onQuickRoutesChange(keys.mapNotNull { k -> catalog.firstOrNull { it.route.id == k }?.route }) },
                    iconSize = iconSize,
                    contentColor = contentColor,
                )
            }
        } else null
    val groups = HomeCards.groups(host.audience, host.stats, host.openableRouteIds, host.extraServices, host.agentEnabled)
    val layoutStore = remember { HomeLayoutStore() }
    val background = rememberHomeBackground(layoutStore, HomeLayoutRevision.current)

    // 功能状态就地附在分类行里，不另设展示区。
    fun indexRow(service: AppService, stat: String?, detail: String?): HomeServiceRow {
        val glance = host.glances.takeIf { HomeCard.GLANCE in honored }
            ?.firstOrNull { it.route?.id == service.route.id && it.route != AppRoute.Schedule }
        val value = if (HomeCard.CATEGORY_STATS in honored) {
            stat ?: glance?.let { g -> g.number?.let { yuanText(it.toFloat()) } ?: g.value }
                ?: host.stats[service.route.id]?.value
        } else null
        return rowOf(service, value?.let { HomeStat(it, detail ?: glance?.caption ?: host.stats[service.route.id]?.detail) })
            .let { row -> row.copy(tone = glance?.tone ?: HomeTone.NORMAL, lines = host.stats[service.route.id]?.lines?.takeIf { it.isNotEmpty() } ?: row.lines) }
    }

    val scroll = scrollState
    // 有宿主给的按钮才有折叠顶栏（桌面、Web 的壳有自己的顶栏）
    val collapsible = topActions != null
    val refraction = remember(HomeLayoutRevision.current) { layoutStore.liquidRefraction }
    val head = rememberHomeHead(host, scroll, refraction = refraction)
    val refresh = rememberHomeRefresh(host)
    // 顶栏的模糊带采这一页自己的滚动层：顶栏本身在壳的采样层里，采壳的层会采到自己
    val pageBackdrop = rememberGlassPageBackdrop()
    io.github.dzhz.ui.glass.SampleForGlassBar(pageBackdrop.takeIf { topActions != null }, io.github.dzhz.ui.page.LocalPageVisible.current.value)
    // 模糊带两种导航风格都画：首页顶栏是页面自己的，跟底栏用不用玻璃无关
    val glass = collapsible

    Box(modifier.fillMaxSize().then(head.head.rootModifier)) {
        // 壁纸和滚动内容一起录进顶栏的采样层，模糊带里也有壁纸
        Box(Modifier.matchParentSize().then(if (glass) (pageBackdrop?.recordInto(Modifier) ?: Modifier) else Modifier)) {
        HomeWallpaper(background, Modifier.matchParentSize())
        HeadPicture(head.head, animated = !head.showAppearance)
        // 打开别的页时只有内容往后退，壁纸和头图铺满不动（见 PageRecede）
        RecedingContent(Modifier.matchParentSize()) {
            // 下拉刷新（#950）：圈出在顶栏下面
            HomePullRefresh(refresh, head, contentTopPadding, if (topActions != null) BOARD_BAR_HEIGHT else 0.dp) {
            Column(
                head.head.pulledModifier
                    .fillMaxSize()
                    .then(if (scrollBehavior != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier)
                    .overScrollVertical()
                    .verticalScroll(scroll),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HeadSection(host, head, contentTopPadding, hasBar = collapsible, contentMaxWidth = ClassicMaxWidth, modifier = Modifier.padding(sideInsets))
                Column(Modifier.padding(sideInsets).widthIn(max = ClassicMaxWidth).fillMaxWidth()) {
                // 非简体中文界面：头卡下面邀请参与翻译校对
                HomeTranslationBanner(host, Modifier.padding(start = 16.dp, end = 16.dp, top = SECTION_GAP))
                // 常用功能独立成一张白卡，和下面的分类卡同一套纸面
                if (quick != null) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = SECTION_GAP).editorialPaper()) {
                        Box(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) { quick(40.dp, null) }
                    }
                }

                if (HomeCard.SERVICE_GRID in honored && groups.isNotEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    HomeIndexCard(
                        // 插件公开页接在内置功能后面：**同一类里分两段画**，第二段的标题就是那行
                        // 小标题「插件」。第一段空了（整类都是插件，理论上不会有）就不画。
                        sections = groups.flatMap { group ->
                            val (builtin, plugins) = group.rows.partition { !it.service.pluginPage }
                            val accent = serviceColor(HomeIcons.accentKey(group.category))
                            buildList {
                                if (builtin.isNotEmpty()) {
                                    add(
                                        IndexCategorySection(
                                            title = group.category.title,
                                            accent = accent,
                                            rows = builtin.map { indexRow(it.service, it.stat, it.statDetail) },
                                        ),
                                    )
                                }
                                if (plugins.isNotEmpty()) {
                                    add(
                                        IndexCategorySection(
                                            title = NavigationStrings.current.homeGroupPlugins,
                                            accent = serviceColor(PLUGIN_ACCENT_KEY),
                                            rows = plugins.map { indexRow(it.service, it.stat, it.statDetail) },
                                        ),
                                    )
                                }
                            }
                        },
                        modifier = Modifier.enterOnce(),
                    )
                }
                host.gapNote?.let { note ->
                    Spacer(Modifier.height(SECTION_GAP))
                    GapNote(note)
                }
                Spacer(Modifier.height(SECTION_GAP + extraBottomPadding + 8.dp))
                }
            }
            }
            if (topActions != null) BoardSearchLayer(searching, contentTopPadding + BOARD_BAR_HEIGHT, searchContent)
        }
        }
        if (topActions != null) {
            RecedingContent(Modifier.padding(sideInsets)) {
                HomeBar(host, refresh, head, scroll, if (glass) pageBackdrop else null, contentTopPadding, topActions, topBarSearch, searching)
            }
        }
        HomeHeadAppearance(host, head)
    }
}

// ── 首页版式 ──

/** 宽屏上内容最宽这么多，再宽就居中。 */
private val ClassicMaxWidth = 980.dp

/** 「插件」那一段的配色键（与 `serviceColor` 里的插件色同一套）。 */
private const val PLUGIN_ACCENT_KEY = "plugin/"

private data class IndexCategorySection(
    val title: String,
    val accent: Color,
    val rows: List<HomeServiceRow>,
)

/** 分类容器承载完整入口；状态直接附在入口下方，避免与展示卡重复。 */
@Composable
private fun HomeIndexCard(
    sections: List<IndexCategorySection>,
    modifier: Modifier = Modifier,
) {
    val wide = isWideLayout()
    // 并排与否按卡片实际宽度定：导航占掉一截后每组不够 300dp，入口名会拆成一字一行（#1040）
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
    val sideBySide = wide && maxWidth >= IndexSectionMinWidth * 2 + 14.dp
    Column(Modifier.fillMaxWidth()) {
        if (sideBySide) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                balancedColumns(sections.size) { 2 + (sections[it].rows.size + 1) / 2 }.forEach { column ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        column.forEach { ServiceSection(sections[it]) }
                    }
                }
            }
        } else {
            sections.forEachIndexed { index, section ->
                ServiceSection(section)
                if (index < sections.lastIndex) Spacer(Modifier.height(14.dp))
            }
        }
    }
    }
}

/** 分类卡并排时每张至少的宽度：一排两个入口，标题还能放下四个字。 */
private val IndexSectionMinWidth = 300.dp

@Composable
private fun ServiceSection(section: IndexCategorySection) {
    val dark = LocalIsDarkTheme.current
    val accent = if (dark) lerp(section.accent, Color.White, 0.3f) else section.accent
    val ink = DzhzTheme.colors.ink
    Column(
        Modifier.fillMaxWidth().editorialPaper()
            .drawBehind {
                drawRect(Brush.radialGradient(
                    listOf(accent.copy(alpha = if (dark) 0.09f else 0.055f), Color.Transparent),
                    center = Offset(size.width, 0f), radius = size.width * 0.9f,
                ))
            }.padding(12.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 5.dp, end = 5.dp, top = 5.dp, bottom = 15.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                // 分类卡只留标题：原来那行小字（如「支付场馆与校园服务」）按需求去掉
                Text(section.title, fontSize = TextSizes.Body, fontWeight = FontWeight.Bold, color = ink)
            }
        }
        section.rows.chunked(2).forEachIndexed { lineIndex, line ->
            if (lineIndex > 0) Spacer(Modifier.height(7.dp))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                line.forEach { IndexEntry(it, Modifier.weight(1f).fillMaxHeight()) }
                if (line.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun IndexEntry(row: HomeServiceRow, modifier: Modifier = Modifier) {
    val dark = LocalIsDarkTheme.current
    val ink = DzhzTheme.colors.ink
    val muted = DzhzTheme.colors.muted
    val tintColor = homeCardVividColor(row.key, row.color, dark)
    val iconColor = homeCardLabelColor(row.key, row.color, dark)
    // 原卡与转场快照画同一张卡面
    val face: @Composable (Modifier) -> Unit = { m ->
        SolidCard(m, color = AppInsetColor, corner = Corners.Block) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
                CardTintOverlay(
                    icon = row.icon,
                    color = tintColor,
                    dark = dark,
                    glass = false,
                    cornerRadius = Corners.Block,
                    useSquircle = true,
                    modifier = Modifier.matchParentSize(),
                )
                IndexEntryBody(
                    row, dark, ink, muted, iconColor,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                )
            }
        }
    }
    face(modifier.opensRow(row, Corners.Block) { m -> face(m) })
}

@Composable
private fun IndexEntryBody(
    row: HomeServiceRow,
    dark: Boolean,
    ink: Color,
    muted: Color,
    iconColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(row.title, fontSize = TextSizes.Small, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(3.dp))
        Text(row.stat ?: row.subtitle,
            fontSize = TextSizes.Note, lineHeight = 15.sp,
            fontWeight = if (row.stat != null) FontWeight.Medium else FontWeight.Normal,
            color = when {
                row.stat == null || row.tone == HomeTone.MUTED -> muted
                row.tone == HomeTone.ALERT -> DzhzTheme.colors.danger
                row.tone == HomeTone.ACCENT -> iconColor
                else -> lerp(row.color, ink, if (dark) 0.55f else 0.25f)
            },
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        row.statDetail?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(2.dp))
            Text(it, fontSize = TextSizes.Note, lineHeight = 14.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 宽屏分类分成高度接近的两列。 */
private fun balancedColumns(count: Int, weight: (Int) -> Int): List<List<Int>> {
    val w = List(count) { weight(it) }
    fun inRight(mask: Int, i: Int) = (mask shr i) and 1 == 1
    val best = (0 until (1 shl count) step 2).minByOrNull { mask ->
        abs(w.indices.sumOf { if (inRight(mask, it)) w[it] else -w[it] })
    } ?: 0
    return w.indices.partition { !inRight(best, it) }.toList()
}

/** 点开功能页，并让功能页从这一块放大出来。 */
@Composable
private fun Modifier.opensRow(
    row: HomeServiceRow,
    radius: Dp,
    snapshot: (@Composable (Modifier) -> Unit)? = null,
): Modifier {
    val shape = remember(radius) { ContinuousRoundedShape(radius) }
    val origin = rememberZoomOrigin(shape, face = snapshot)
    return this
        .zoomOrigin(origin)
        .clip(shape)
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = appSinkFeedback(),
            onClick = { origin.open(row.key) { origin.cardSource()?.let { row.onSeamlessClick?.invoke(it) } ?: row.onClick() } },
        )
}
