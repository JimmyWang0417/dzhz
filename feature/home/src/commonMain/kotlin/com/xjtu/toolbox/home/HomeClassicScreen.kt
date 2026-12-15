package com.xjtu.toolbox.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.glass.rememberCouiPageBackdrop
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.tips.HomeTipRow
import com.xjtu.toolbox.tips.TipsStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.nav.rememberZoomOrigin
import com.xjtu.toolbox.nav.zoomOrigin
import com.xjtu.toolbox.settings.HomeLayoutRevision
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.GapNote
import com.xjtu.toolbox.ui.components.appCardShadow
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.components.rememberLiquidMood
import com.xjtu.toolbox.ui.isWideLayout
import com.xjtu.toolbox.bulletin.HeroRowInk
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.theme.serviceColor
import kotlin.math.abs
import kotlinx.coroutines.launch
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.overScrollVertical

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
    scrollBehavior: CouiTopBarScrollBehavior? = null,
    /** 悬浮底栏的总占位高度：底栏浮在内容之上，页面末尾得自己留出来。 */
    extraBottomPadding: Dp = 0.dp,
    /** 页面顶边到内容的留白（状态栏，玻璃风格下还有壳的顶栏）：顶栏和模糊带从屏幕顶边画起。 */
    contentTopPadding: Dp = 0.dp,
    /** 壳把整页上移的量（见 `ShellPageInsets.contentTopShift`）；模糊带按它补回屏幕顶边。 */
    contentTopShift: () -> Dp = { 0.dp },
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
    // 用目录全量：图标配色按它在目录里的下标取，过滤会让配色挪位。
    val catalog = remember(host.audience, host.extraServices) {
        AppServices.homeFor(host.audience) + host.extraServices
    }
    // 配色随应用主题变化，不能放进 remember。
    val colorByKey = catalog.associate { it.route.id to serviceTint(it) }
    // 宿主每次重组都是新对象：回调统一经它的最新值转一手，引用固定下来，
    // 数据没变的格子才能跳过重组（HomeServiceRow 按值比较，里面的 lambda 也算在内）
    val currentHost by rememberUpdatedState(host)
    val openers = remember(catalog) { catalog.associate { s -> s.route.id to { currentHost.onRoute(s.route) } } }
    val seamlessOpeners = remember(catalog) {
        catalog.associate { s -> s.route.id to { source: SeamlessCardSource -> currentHost.onRouteSeamless(s.route, source) } }
    }
    // 一镜到底：命中某一行时把「从这一块出发」的矩形交给宿主（见 opensRow）

    fun rowOf(service: AppService, stat: HomeStat?): HomeServiceRow {
        val id = service.route.id
        return HomeServiceRow(
            key = service.route.id,
            icon = HomeIcons.of(service.route, service.iconName),
            title = service.title,
            subtitle = service.subtitle,
            color = colorByKey[id] ?: Color.Unspecified,
            onClick = openers[id] ?: { host.onRoute(service.route) },
            onSeamlessClick = seamlessOpeners[id] ?: { source -> host.onRouteSeamless(service.route, source) },
            stat = stat?.value,
            statDetail = stat?.detail,
            lines = stat?.lines.orEmpty().ifEmpty { HomeCards.linesOf(id, emptyMap()) },
            heroIsTitle = service.pluginPage,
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
                    all = catalog.filter { host.openableRouteIds?.contains(it.route.id) != false }.map { rowOf(it, null) },
                    editable = host.quickEditable,
                    onChange = { keys -> host.onQuickRoutesChange(keys.mapNotNull { k -> catalog.firstOrNull { it.route.id == k }?.route }) },
                    iconSize = iconSize,
                    contentColor = contentColor,
                )
            }
        } else null
    val groups = HomeCards.groups(host.audience, host.stats, host.openableRouteIds, host.extraServices)
    val layoutStore = remember { SettingsStore() }
    val background = remember(HomeLayoutRevision.current) { layoutStore.homeBackground }
    val wallpaper = remember(HomeLayoutRevision.current) { layoutStore.homeWallpaperImage.takeIf { background == "image" }.orEmpty() }
    val wallpaperBlur = remember(HomeLayoutRevision.current) { layoutStore.homeWallpaperBlur }
    val frontInbox = host.inbox.takeIf { HomeCard.INBOX in honored }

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
    val masthead = HomeCard.GREETING in honored
    val barPx = with(LocalDensity.current) { BAR_HEIGHT.toPx() }
    var mastheadPx by remember { mutableIntStateOf(0) }
    // 刊头先让出一栏高度、再画在顶栏下面，所以滑完整个刊头才算折叠完成
    val rangePx = if (masthead && mastheadPx > 0) mastheadPx.toFloat().coerceAtLeast(barPx) else barPx
    val progress = { (scroll.value / rangePx).coerceIn(0f, 1f) }
    // 顶栏的模糊带采这一页自己的滚动层：顶栏本身在壳的采样层里，采壳的层会采到自己
    val pageBackdrop = rememberCouiPageBackdrop()
    com.xjtu.toolbox.ui.glass.SampleForGlassBar(pageBackdrop.takeIf { topActions != null }, com.xjtu.toolbox.ui.components.LocalPageVisible.current.value)
    // 模糊带两种导航风格都画：首页顶栏是页面自己的，跟底栏用不用玻璃无关
    val glass = collapsible

    Box(modifier.fillMaxSize()) {
        // 壁纸和滚动内容一起录进顶栏的采样层，模糊带里也有壁纸
        Box(Modifier.matchParentSize().then(if (glass) (pageBackdrop?.recordInto(Modifier) ?: Modifier) else Modifier)) {
        HomeWallpaper(
            background, wallpaper,
            Modifier.matchParentSize(),
            blur = wallpaperBlur,
            opacity = remember(HomeLayoutRevision.current, com.xjtu.toolbox.home.HomeLayoutRevision.current) { HomeLayoutStore().backgroundOpacity },
        )
        // 下拉刷新（#950）：圈出在顶栏下面
        HomePullRefresh(host, contentTopPadding + if (topActions != null) BAR_HEIGHT else 0.dp) {
        Column(
            Modifier
                .fillMaxSize()
                .then(if (scrollBehavior != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier)
                .overScrollVertical()
                .verticalScroll(scroll)
        ) {
            Spacer(Modifier.height(contentTopPadding))
            if (masthead) {
                // 顶栏那一排按钮先占住最上面，刊头大字从它下面开始（对齐「小布记忆」的首屏）
                if (collapsible) Spacer(Modifier.height(BAR_HEIGHT))
                EditorialMasthead(
                    greeting = Greeting.of(),
                    name = host.greetingName,
                    dateLabel = host.dateLabel + SolarTerms.today()?.let { " · $it" }.orEmpty(),
                    weekNumber = if (HomeCard.WEEK_NUMBER in honored) host.weekNumber else 0,
                    status = host.statusLine,
                    channelBadge = host.channelBadge,
                    onChannelBadgeTap = host.onChannelBadgeTap,
                    modifier = Modifier.enterOnce(0).onSizeChanged { mastheadPx = it.height },
                )
            } else if (collapsible) {
                Spacer(Modifier.height(BAR_HEIGHT))
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = if (masthead) 6.dp else 8.dp)
            ) {
                // 通知、小贴士并进头卡（与卡片组布局一致）：重要通知置顶，有通知时不出贴士（#969）
                val notices = host.bulletins.takeIf { HomeCard.BULLETIN_BAR in honored }.orEmpty()
                EditorialFrontPage(
                    modifier = Modifier.enterOnce(0),
                    host = host,
                    inbox = frontInbox,
                    quick = quick?.let { { it(40.dp, null) } },
                    notices = notices,
                    tips = notices.isEmpty() && HomeCard.TIPS in honored,
                )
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
                                        title = "插件",
                                        accent = serviceColor(PLUGIN_ACCENT_KEY),
                                        rows = plugins.map { indexRow(it.service, it.stat, it.statDetail) },
                                    ),
                                )
                            }
                        }
                    },
                    modifier = Modifier.enterOnce(1),
                )
            }
            host.gapNote?.let { note ->
                Spacer(Modifier.height(SECTION_GAP))
                GapNote(note)
            }
            Spacer(Modifier.height(SECTION_GAP + extraBottomPadding + 8.dp))
        }
        }
        if (topActions != null) HomeSearchLayer(searching, contentTopPadding + BAR_HEIGHT, searchContent)
        }
        if (topActions != null) {
            val scope = rememberCoroutineScope()
            // 两套首页共用同一份顶栏（见 HomeTopBar）；经典版没有编辑态，只递宿主那排按钮。
            HomeTopBar(
                progress = progress,
                topInset = contentTopPadding,
                pageBackdrop = if (glass) pageBackdrop else null,
                onTapCollapsed = { scope.launch { scroll.animateScrollTo(0) } },
                actions = topActions,
                searchContent = topBarSearch,
                searching = searching,
                alignWithGreeting = masthead,
            )
        }
    }
}

// ── 首页版式 ──

/** 「插件」那一段的配色键（与 `serviceColor` 里的插件色同一套）。 */
private const val PLUGIN_ACCENT_KEY = "plugin/"

/** 分类面板：白色卡面、细描边与柔和投影；今日安排使用蓝色底。 */
@Composable
private fun Modifier.editorialPaper(
    radius: Dp = EDITORIAL_RADIUS,
    tinted: Boolean = false,
): Modifier {
    val dark = LocalIsDarkTheme.current
    val base = AppCardColor
    val fill = when {
        dark && tinted -> lerp(base, Color(0xFFA0B9FB), 0.22f)
        dark -> base
        tinted -> Color(0xFFA0B9FB)
        else -> base
    }
    val border = MiuixTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.09f else 0.065f)
    return this
        .then(if (dark) Modifier else Modifier.appCardShadow(shape = RoundedCornerShape(radius)))
        .squircleClip(radius)
        .background(fill)
        .squircleBorder(0.6.dp, border, radius)
}

/** 今日安排只放时间相关的信息；所有功能及其状态统一放在下面的服务区。 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun EditorialFrontPage(
    modifier: Modifier = Modifier,
    host: HomeHost,
    inbox: HomeInboxSummary?,
    quick: (@Composable () -> Unit)?,
    notices: List<Bulletin> = emptyList(),
    tips: Boolean = false,
) {
    val tip = if (tips) {
        remember(TipsStore.revision, host.openableRouteIds) { TipsStore.today(openableRouteIds = host.openableRouteIds) }
    } else null
    val (urgent, routine) = HomeHero.splitNotices(notices)
    val scheduled = host.nextUp.takeIf { HomeCard.NEXT_UP in host.honoredCards }
    // 待办截止比下一节课 / 日程还早，就让它顶上「下一项」，待办那一行不再重复它
    val dueLead = HomeHero.dueLead(scheduled, inbox?.nextDue)
    val nextUp = dueLead ?: scheduled
    @Suppress("NAME_SHADOWING")
    val inbox = if (dueLead != null) inbox?.copy(nextTodo = null) else inbox
    val exam = host.glances.takeIf { HomeCard.GLANCE in host.honoredCards }
        ?.firstOrNull { it.route == AppRoute.Schedule }
    if (nextUp == null && inbox == null && exam == null && quick == null && notices.isEmpty() && tip == null) return

    val hasLead = nextUp != null || exam != null || inbox != null || notices.isNotEmpty() || tip != null
    val look = rememberHeroLook()
    var showAppearance by remember { mutableStateOf(false) }
    val configure = { showAppearance = true }
    val mood = rememberLiquidMood(nextUp?.startAt, examSoon = exam != null, appearance = look.appearance)
    Column(modifier.fillMaxWidth()) {
        if (hasLead) {
            Box(Modifier.fillMaxWidth().liquidPaper()) {
                HeroWallpaper(look.appearance, mood, animated = !showAppearance, modifier = Modifier.matchParentSize())
                HeroBriefing(
                    host, look, nextUp, exam, inbox,
                    onConfigure = configure,
                    urgent = urgent,
                    routine = routine,
                    tip = tip?.let { t -> { HomeTipRow(t, host::onRoute, remember(look) { HeroRowInk(look.ink, look.muted, look.rule) }) } },
                )
            }
        }
        // 常用功能独立成一张白卡，和下面的分类卡同一套纸面。
        if (quick != null) {
            if (hasLead) Spacer(Modifier.height(SECTION_GAP))
            Box(Modifier.fillMaxWidth().editorialPaper()) {
                Box(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) { quick() }
            }
        }
    }
    if (showAppearance) {
        HeroAppearanceDialogHost(host, look, nextUp?.startAt, examSoon = exam != null, onDismiss = { showAppearance = false })
    }
}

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
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (isWideLayout()) {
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

@Composable
private fun ServiceSection(section: IndexCategorySection) {
    val dark = LocalIsDarkTheme.current
    val accent = if (dark) lerp(section.accent, Color.White, 0.3f) else section.accent
    val ink = MiuixTheme.colorScheme.onSurface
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
            Box(Modifier.width(3.dp).height(28.dp).background(accent, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                // 分类卡只留标题：原来那行小字（如「支付场馆与校园服务」）按需求去掉
                Text(section.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ink)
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
    val ink = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val tile = if (dark) lerp(AppCardColor, Color.White, 0.045f)
        else lerp(AppCardColor, MiuixTheme.colorScheme.surface, 0.65f)
    val tintColor = homeCardVividColor(row.key, row.color, dark)
    val iconColor = homeCardLabelColor(row.key, row.color, dark)
    val hairline = homeCardHairline(ink, dark)
    val hairlineWidth = with(LocalDensity.current) { 1f.toDp() }
    val radius = 15.dp
    // 原卡与转场快照画同一张卡面
    val face: @Composable (Modifier) -> Unit = { m ->
        Box(
            m.squircleClip(radius).background(tile).squircleBorder(hairlineWidth, hairline, radius),
            contentAlignment = Alignment.CenterStart,
        ) {
            HomeCardTintOverlay(
                icon = row.icon,
                color = tintColor,
                dark = dark,
                glass = false,
                cornerRadius = radius,
                useSquircle = true,
                modifier = Modifier.matchParentSize(),
            )
            IndexEntryBody(
                row, dark, ink, muted, iconColor,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
            )
        }
    }
    face(modifier.opensRow(row, radius) { m -> face(m) })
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
        Text(row.title, fontSize = 13.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(3.dp))
        Text(row.stat ?: row.subtitle,
            fontSize = 11.sp, lineHeight = 15.sp,
            fontWeight = if (row.stat != null) FontWeight.Medium else FontWeight.Normal,
            color = when {
                row.stat == null || row.tone == HomeTone.MUTED -> muted
                row.tone == HomeTone.ALERT -> MiuixTheme.colorScheme.error
                row.tone == HomeTone.ACCENT -> iconColor
                else -> lerp(row.color, ink, if (dark) 0.55f else 0.25f)
            },
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        row.statDetail?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(2.dp))
            Text(it, fontSize = 10.5.sp, lineHeight = 14.sp, color = muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    radius: Dp = 12.dp,
    snapshot: (@Composable (Modifier) -> Unit)? = null,
): Modifier {
    val shape = RoundedCornerShape(radius)
    val origin = rememberZoomOrigin(shape, face = snapshot)
    val press = remember { MutableInteractionSource() }
    val openWhilePressed = rememberOpenWhilePressed(press)
    return this
        .zoomOrigin(origin)
        .clip(shape)
        .instantPress(press)
        .clickable(
            interactionSource = press,
            indication = SinkFeedback(),
            onClick = {
                openWhilePressed {
                    // 先登记 Compose 起点：KIT 走独立 Activity 时会被 KitOneTake 清掉，回落时正好用它做放大转场。
                    origin.open(row.key, seamless = row.onSeamlessClick, fallback = row.onClick)
                }
            },
        )
}

