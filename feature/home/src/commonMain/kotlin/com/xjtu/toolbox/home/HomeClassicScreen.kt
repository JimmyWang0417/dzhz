package com.xjtu.toolbox.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
import androidx.compose.ui.layout.positionInRoot
import com.xjtu.toolbox.ui.components.HeroAppearance
import com.xjtu.toolbox.ui.components.HeroAppearanceDialog
import com.xjtu.toolbox.ui.components.HeroAppearanceRevision
import com.xjtu.toolbox.ui.components.HeroCustomBackground
import com.xjtu.toolbox.ui.components.HeroCustomScrim
import com.xjtu.toolbox.ui.components.HeroForestBackground
import com.xjtu.toolbox.ui.components.HeroForestScrim
import com.xjtu.toolbox.ui.components.HeroPixelBackground
import com.xjtu.toolbox.ui.components.HeroPixelScrim
import com.xjtu.toolbox.ui.components.LiquidBackground
import com.xjtu.toolbox.ui.components.appCardShadow
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.components.rememberLiquidMood
import com.xjtu.toolbox.ui.components.tabTitleSwipe
import com.xjtu.toolbox.ui.isWideLayout
import com.xjtu.toolbox.ui.theme.Editorial
import com.xjtu.toolbox.bulletin.HeroRowInk
import com.xjtu.toolbox.ui.theme.EditorialRule
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.theme.serviceColor
import com.xjtu.toolbox.ui.theme.serviceColorOverride
import kotlin.math.abs
import kotlinx.datetime.LocalDateTime
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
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

/**
 * 首页头卡的液体底：只留圆角裁切，不描边也不投影。
 * 着色器本体由 [LiquidBackground] 画，这一层只负责形状。
 */
@Composable
internal fun Modifier.liquidPaper(radius: Dp = EDITORIAL_RADIUS): Modifier =
    squircleClip(radius)

/** 刊头：问候与名字合成一行大字（与操作钮同高），下行日期、教学周与连接状态。 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun EditorialMasthead(
    greeting: String,
    name: String,
    dateLabel: String,
    weekNumber: Int,
    status: HomeStatusLine?,
    /** 预览频道版本 Badge（副标题那颗）；null = 不画。 */
    channelBadge: HomeChannelBadge?,
    onChannelBadgeTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val headline = if (name.isBlank()) greeting else "$greeting，$name"
    Row(
        modifier.fillMaxWidth()
            // 首页没有顶栏，整页唯一像「标题」的就是这行问候：左右划换模块落在它身上
            // （内容区里那些横划各有各的主人，见 `Modifier.tabTitleSwipe` 的说明）。
            // 走统一入口：只有首页作为底栏上的一格时才挂
            .tabTitleSwipe()
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            // 40dp 是 30sp/38sp 刊头在 1x 下的行高；字号放大后行高要跟着长，
            // 否则「晚上好」的顶会被这一行切掉（#622）
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    headline,
                    style = Editorial.masthead.copy(fontSize = 30.sp, lineHeight = 38.sp),
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            // 右侧状态行先分宽度（固定在首行），左侧日期 / 教学周 / Badge 用剩余宽度自动换行：
            // 大字号窄屏下状态不再被挤成 0 宽（#723 讨论）
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 20.dp),
                verticalAlignment = Alignment.Top,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(dateLabel, fontSize = 12.sp, color = muted, maxLines = 1)
                    if (weekNumber in 1..MAX_TEACHING_WEEK) {
                        Text(
                            "第 $weekNumber 周",
                            fontSize = 12.sp,
                            color = if (LocalIsDarkTheme.current) lerp(HomeSeal.Red, ink, 0.35f) else HomeSeal.Red,
                            maxLines = 1,
                        )
                    }
                    if (channelBadge != null) {
                        HomeChannelBadgePill(channelBadge, onChannelBadgeTap)
                    }
                }
                if (status != null) {
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier.heightIn(min = 20.dp).align(Alignment.Top),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        HeroStatusLine(status)
                    }
                }
            }
        }
    }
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

/** 头卡的外观与配色：设置页与首页各读一份，靠 revision / 深浅模式在别处改完之后重新读盘。 */
internal class HeroLook(
    val store: SettingsStore,
    val dark: Boolean,
    val appearance: HeroAppearance,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val rule: Color,
)

@Composable
internal fun rememberHeroLook(): HeroLook {
    val store = remember { SettingsStore() }
    val dark = LocalIsDarkTheme.current
    val appearance = remember(HeroAppearanceRevision.current, dark) { HeroAppearance.read(store, dark) }
    // 纯色模式没挑过色时铺的就是主题色，所以字色也得按「实际那个底」算
    val ink = appearance.contentColorOn(MiuixTheme.colorScheme.primary)
    return HeroLook(
        store, dark, appearance, ink,
        muted = ink.copy(alpha = 0.78f),
        accent = if (ink == Color.White) LiquidCardAccent else ink.copy(alpha = 0.8f),
        rule = ink.copy(alpha = 0.18f),
    )
}

/**
 * 头卡里的次要信息合成一行小字：考试和待办各占一段、各自可点（长按设置卡片外观）。
 * 「下一项」才是头卡的主角，这两样以前各占一整行、中间再隔横线，把主角挤小了。
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun HeroGlanceLine(
    exam: HomeGlanceItem?,
    inbox: HomeInboxSummary?,
    look: HeroLook,
    onExam: () -> Unit,
    onInbox: () -> Unit,
    onLongClick: () -> Unit,
) {
    if (exam == null && inbox == null) return
    // 点待办那段打开收纳页：ROM 支持时从这一段一镜到底
    val origin = com.xjtu.toolbox.nav.rememberSeamlessOrigin(0.dp)
    val small = TextStyle(fontSize = com.xjtu.toolbox.ui.theme.AppFontSize.Footnote, lineHeight = 16.sp)
    @Composable
    fun Segment(label: String, text: String, modifier: Modifier, onClick: () -> Unit) = Row(
        modifier
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = SinkFeedback(),
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = "设置卡片外观",
            )
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = small, color = look.muted)
        Spacer(Modifier.width(6.dp))
        Text(text, style = small, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        exam?.let {
            Segment(it.label, it.value, Modifier.weight(1f, fill = false), onExam)
        }
        if (exam != null && inbox != null) {
            Text("·", style = small, color = look.muted, modifier = Modifier.padding(horizontal = 8.dp))
        }
        inbox?.let { summary ->
            val text = listOfNotNull(
                summary.nextTodo,
                summary.todoCount.takeIf { it > 0 }?.let { "$it 项" },
            ).joinToString(" · ").ifEmpty { "去收纳里看看" }
            Segment("待办", text, Modifier.weight(1f, fill = false).then(origin.modifier)) {
                origin.open(AppRoute.Inbox, onInbox)
            }
        }
    }
}

/**
 * 头卡正文（经典布局与卡片组布局共用）：要紧公告 → 下一项（放大）→ 考试与待办一行小字 → 普通公告 / 小贴士。
 * 行与行之间用留白分开，不画横线；普通公告多于一条时只露第一条，其余折成「还有 N 条公告」。
 */
@Composable
internal fun HeroBriefing(
    host: HomeHost,
    look: HeroLook,
    nextUp: HomeNextUp?,
    exam: HomeGlanceItem?,
    inbox: HomeInboxSummary?,
    onConfigure: () -> Unit,
    urgent: List<com.xjtu.toolbox.bulletin.Bulletin> = emptyList(),
    routine: List<com.xjtu.toolbox.bulletin.Bulletin> = emptyList(),
    tip: (@Composable () -> Unit)? = null,
) {
    val rowInk = remember(look.ink, look.muted, look.rule) { HeroRowInk(look.ink, look.muted, look.rule) }
    val notices: @Composable (List<com.xjtu.toolbox.bulletin.Bulletin>) -> Unit = { list ->
        com.xjtu.toolbox.bulletin.BulletinNoticePanel(
            bulletins = list,
            onTap = host::onBulletinTap,
            // 「查看详情」走一镜到底：面板自己登记起点矩形，宿主决定走 KIT 还是 Compose 放大
            onDetail = host::onBulletinDetail,
            onDismiss = host::onBulletinDismiss,
            embedded = rowInk,
        )
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        if (urgent.isNotEmpty()) notices(urgent)
        nextUp?.let {
            EditorialNextUpLead(it, look.ink, look.muted, look.accent, onLongClick = onConfigure) {
                it.route?.let(host::onRoute) ?: host.onProfile()
            }
        }
        HeroGlanceLine(
            exam, inbox, look,
            onExam = { host.onRoute(AppRoute.Schedule) },
            onInbox = { host.onRoute(AppRoute.Inbox) },
            onLongClick = onConfigure,
        )
        when {
            routine.size > 1 -> {
                var all by remember { mutableStateOf(false) }
                notices(if (all) routine else routine.take(1))
                if (!all) {
                    Text(
                        "还有 ${routine.size - 1} 条公告",
                        style = TextStyle(fontSize = com.xjtu.toolbox.ui.theme.AppFontSize.Footnote, lineHeight = 16.sp),
                        color = look.muted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = SinkFeedback(),
                            ) { all = true }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
            routine.isNotEmpty() -> notices(routine)
            tip != null -> tip()
        }
    }
}

/** 头卡「设置卡片外观」弹窗：应用后落盘，并可转去主页设置。 */
@Composable
internal fun HeroAppearanceDialogHost(
    host: HomeHost,
    look: HeroLook,
    nextStartAt: LocalDateTime?,
    examSoon: Boolean,
    onDismiss: () -> Unit,
) {
    HeroAppearanceDialog(
        current = look.appearance,
        nextStartAt = nextStartAt,
        examSoon = examSoon,
        onDismiss = onDismiss,
        onApply = {
            it.save(look.store, look.dark)
            onDismiss()
        },
        // 经典布局没有长按进主页设置的入口，从这里转过去（#434）：这边立刻关，那边立刻开
        onOpenHomeSettings = if (host.hasHomeSettings) {
            {
                onDismiss()
                host.onOpenHomeSettings()
            }
        } else {
            null
        },
    )
}

/** 头卡的背景（含承字的暗色罩）；小组件的玻璃壁纸也用它，两处始终同款。 */
@Composable
internal fun HeroWallpaper(
    appearance: HeroAppearance,
    mood: com.xjtu.toolbox.ui.components.LiquidMood,
    animated: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        when (appearance.background) {
            "solid" -> Box(Modifier.matchParentSize().background(appearance.solidColorOn(MiuixTheme.colorScheme.primary)))
            "forest" -> {
                HeroForestBackground(Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(HeroForestScrim))
            }
            "pixel" -> {
                HeroPixelBackground(Modifier.matchParentSize(), animated = animated)
                Box(Modifier.matchParentSize().background(HeroPixelScrim))
            }
            "custom" -> {
                HeroCustomBackground(
                    imageData = appearance.imageData,
                    modifier = Modifier.matchParentSize(),
                    blur = appearance.imageBlur,
                    brightness = appearance.imageBrightness,
                )
                Box(Modifier.matchParentSize().background(HeroCustomScrim))
            }
            else -> {
                LiquidBackground(
                    colors = mood.colors, seed = mood.seed, speed = mood.speed, crease = mood.crease,
                    animated = mood.animated && animated,
                    modifier = Modifier.matchParentSize(),
                )
                Box(Modifier.matchParentSize().background(LiquidCardScrim))
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun EditorialNextUpLead(
    nextUp: HomeNextUp,
    ink: Color,
    muted: Color,
    accent: Color,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
) {
    val timeLabel = nextUp.timeLabel

    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = SinkFeedback(),
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = "设置卡片外观",
            )
            .padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(5.dp)
                    .background(
                        if (timeLabel != null) accent else muted.copy(alpha = 0.45f),
                        CircleShape,
                    )
            )
            Spacer(Modifier.width(7.dp))
            Text(
                if (timeLabel != null) "接下来" else "我的日程",
                style = Editorial.kicker.copy(fontSize = 11.sp, letterSpacing = 1.6.sp),
                color = muted,
                modifier = Modifier.weight(1f),
            )
            if (!nextUp.eta.isNullOrBlank()) {
                Text(
                    nextUp.eta,
                    style = TextStyle(
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        letterSpacing = 0.5.sp,
                    ),
                    color = ink,
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = muted.copy(alpha = 0.6f),
                modifier = Modifier.size(16.dp),
            )
        }

        Spacer(Modifier.height(10.dp))

        if (timeLabel != null) {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        timeLabel,
                        style = Editorial.figure.copy(
                            fontSize = com.xjtu.toolbox.ui.theme.AppFontSize.Display,
                            lineHeight = 38.sp,
                            fontWeight = FontWeight.Normal,
                        ),
                        color = ink,
                    )
                    if (!nextUp.timeCaption.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            nextUp.timeCaption,
                            style = MiuixTheme.textStyles.footnote2,
                            color = muted,
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Box(
                    Modifier
                        .width(0.6.dp)
                        .fillMaxHeight()
                        .padding(vertical = 2.dp)
                        .background(ink.copy(alpha = 0.18f))
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        nextUp.title,
                        style = TextStyle(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = com.xjtu.toolbox.ui.theme.AppFontSize.Title,
                            lineHeight = 26.sp,
                            letterSpacing = 0.4.sp,
                        ),
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!nextUp.detail.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            nextUp.detail,
                            style = MiuixTheme.textStyles.footnote1,
                            color = muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    nextUp.icon,
                    contentDescription = null,
                    tint = muted.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        nextUp.title,
                        style = TextStyle(
                            fontWeight = FontWeight.Medium,
                            fontSize = 16.sp,
                            lineHeight = 22.sp,
                            letterSpacing = 0.4.sp,
                        ),
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!nextUp.detail.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            nextUp.detail,
                            style = MiuixTheme.textStyles.footnote2,
                            color = muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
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

/** 首页服务条目。 */
@androidx.compose.runtime.Immutable
internal data class HomeServiceRow(
    val key: String,
    val icon: ImageVector,
    val title: String,
    val subtitle: String = "",
    val color: Color,
    val onClick: () -> Unit,
    /** 这一块的几何起点交给宿主：ROM 支持 SharedViewKit 时走独立 Activity 的系统转场。 */
    val onSeamlessClick: ((SeamlessCardSource) -> Unit)? = null,
    val stat: String? = null,
    val statDetail: String? = null,
    val tone: HomeTone = HomeTone.NORMAL,
    /** 大尺寸小组件里列的明细（最近几笔、今天的课……）。 */
    val lines: List<HomeLine> = emptyList(),
    /** 点明细里带链接的一条（网址、`tel:`、`app:`、`agent:`）；null = 明细不可点。 */
    val onLink: ((String) -> Unit)? = null,
    /**
     * 卡片上那行大字用 [title] 而不是 [subtitle]。
     *
     * 内置功能是「小字名字 + 大字状态/说明」；插件页没有状态可给，大字就该是**页面标题**，
     * 小字写插件名（见 `HomeTileBoard` 的 TileHero）。
     */
    val heroIsTitle: Boolean = false,
) {
    /**
     * 卡片上那行小字。内置功能放名字；插件页放插件名——大字已经让给页面标题了，
     * 小字再写一遍页面名就成了「文字与样式 / 文字与样式」。
     */
    val labelText: String get() = if (heroIsTitle) subtitle else title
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

/**
 * 一个入口的配色：插件页自己声明了 `iconColor` 就用它，否则按路由取默认
 * （插件 dex 橙 / web 蓝，内置功能各有一色）。
 */
@Composable
internal fun serviceTint(service: AppService): Color =
    serviceColorOverride(service.colorHex) ?: serviceColor(service.route.id)

/** 首页各卡之间统一的间距。 */
internal val SECTION_GAP = 14.dp

/** 液体卡上承托白字的暗色罩：顶部稍重、中间最透、底部再压回来。 */
internal val LiquidCardScrim = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.34f),
    0.45f to Color.Black.copy(alpha = 0.22f),
    1f to Color.Black.copy(alpha = 0.38f),
)

/** 液体卡上的发丝线：白线，比主题描边亮一档。 */

/** 液体卡上的暖色点缀，只用在小圆点和考试图标上，不承字。 */
internal val LiquidCardAccent = Color(0xFFFFB4A6)

/** 杂志版式的卡片圆角。 */
internal val EDITORIAL_RADIUS = 24.dp

/** 教学周超过这个数就不显示（假期或学期没对上）。 */
internal const val MAX_TEACHING_WEEK = 25

/** `¥42.50` —— 自己拼两位小数。 */
internal fun yuanText(value: Float): String {
    val cents = (value * 100 + 0.5).toLong()
    return "¥${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
}
