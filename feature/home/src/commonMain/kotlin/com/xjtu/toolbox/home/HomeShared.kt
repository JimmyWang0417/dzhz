// 两种首页（经典布局 HomeClassicScreen、卡片组 HomeCardGroupScreen）共用的页面片段（#987）：
// 功能目录与配色、入口点击、入口行骨架、顶栏折叠进度、刊头段、头卡段（含外观对话框）、白卡纸面。
// 刊头、头卡本体等更底层的组件在 HomeEditorial.kt。
package com.xjtu.toolbox.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.HeroRowInk
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.tips.HomeTipRow
import com.xjtu.toolbox.tips.TipsStore
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.appCardShadow
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.components.rememberLiquidMood
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

// ── 功能目录、配色与点击 ──

/** 首页用的功能目录全量：图标配色按它在目录里的下标取，过滤会让配色挪位。 */
@Composable
internal fun rememberHomeCatalog(host: HomeHost): List<AppService> =
    remember(host.audience, host.extraServices) { AppServices.homeFor(host.audience) + host.extraServices }

/** 每个入口的配色。随应用主题变化，不能放进 remember。 */
@Composable
internal fun serviceTints(catalog: List<AppService>): Map<String, Color> =
    catalog.associate { it.route.id to serviceTint(it) }

/** 每个入口的两种打开方式，按入口建一次，卡面数据刷新时沿用同一组闭包。 */
internal class TileClicks(
    val open: () -> Unit,
    /** 一镜到底：把「从这一块出发」的矩形交给宿主，ROM 支持 SharedViewKit 时走系统转场，不支持就落回 [open]。 */
    val openFrom: (SeamlessCardSource) -> Unit,
) {
    companion object {
        fun of(host: HomeHost, service: AppService): TileClicks = TileClicks(
            open = { host.onRoute(service.route) },
            openFrom = { source -> host.onRouteSeamless(service.route, source) },
        )
    }
}

/**
 * 目录里每个入口的点击闭包，按目录建一次。
 *
 * 宿主每次重组都可能是新对象：闭包统一经它的最新值转一手，引用就固定下来，
 * 数据没变的卡才能跳过重组（[HomeServiceRow] 按值比较，里面的 lambda 也算在内）。
 */
@Composable
internal fun rememberTileClicks(host: HomeHost, catalog: List<AppService>): Map<String, TileClicks> {
    val current by rememberUpdatedState(host)
    return remember(catalog) {
        catalog.associate { service ->
            service.route.id to TileClicks(
                open = { current.onRoute(service.route) },
                openFrom = { source -> current.onRouteSeamless(service.route, source) },
            )
        }
    }
}

/** 入口行的骨架（名字、图标、配色、点击）；状态、明细、语气由各布局按自己的规则补。 */
internal fun serviceRow(service: AppService, color: Color?, click: TileClicks): HomeServiceRow = HomeServiceRow(
    key = service.route.id,
    icon = HomeIcons.of(service.route, service.iconName),
    title = service.title,
    subtitle = service.subtitle,
    color = color ?: Color.Unspecified,
    onClick = click.open,
    onSeamlessClick = click.openFrom,
    // 插件页没有状态可给：大字放页面标题，小字放插件名
    heroIsTitle = service.pluginPage,
)

// ── 顶栏折叠进度与刊头 ──

/**
 * 顶栏的折叠进度：刊头先让出一栏高度、再画在顶栏下面，所以滑完整个刊头才算折叠完成；
 * 没有刊头（或还没量到）时按一栏高算。刊头高度由 [HomeMastheadSection] 量好写回来。
 */
@Stable
internal class MastheadCollapse(private val scroll: ScrollState) {
    var mastheadPx by mutableIntStateOf(0)
    internal var barPx by mutableFloatStateOf(0f)
    internal var masthead by mutableStateOf(false)

    val progress: () -> Float = {
        val range = if (masthead && mastheadPx > 0) mastheadPx.toFloat().coerceAtLeast(barPx) else barPx
        (scroll.value / range).coerceIn(0f, 1f)
    }
}

@Composable
internal fun rememberMastheadCollapse(scroll: ScrollState, masthead: Boolean): MastheadCollapse {
    val barPx = with(LocalDensity.current) { BAR_HEIGHT.toPx() }
    val collapse = remember(scroll) { MastheadCollapse(scroll) }
    collapse.barPx = barPx
    collapse.masthead = masthead
    return collapse
}

/**
 * 滚动列最上面的刊头段：有顶栏时先让出顶栏那一排按钮的高度，刊头大字从它下面开始；
 * 不出刊头时只留那一栏。放在滚动 Column 里调用。[modifier] 加在刊头本体上。
 */
@Composable
internal fun HomeMastheadSection(
    host: HomeHost,
    honored: Set<HomeCard>,
    masthead: Boolean,
    collapsible: Boolean,
    collapse: MastheadCollapse,
    modifier: Modifier = Modifier,
) {
    if (masthead) {
        if (collapsible) Spacer(Modifier.height(BAR_HEIGHT))
        EditorialMasthead(
            greeting = Greeting.of(),
            name = host.greetingName,
            dateLabel = host.dateLabel + SolarTerms.today()?.let { " · $it" }.orEmpty(),
            weekNumber = if (HomeCard.WEEK_NUMBER in honored) host.weekNumber else 0,
            status = host.statusLine,
            channelBadge = host.channelBadge,
            onChannelBadgeTap = host.onChannelBadgeTap,
            modifier = Modifier.enterOnce(0).onSizeChanged { collapse.mastheadPx = it.height }.then(modifier),
        )
    } else if (collapsible) {
        Spacer(Modifier.height(BAR_HEIGHT))
    }
}

// ── 头卡 ──

/**
 * 刊头下面的头卡段：通知、小贴士并进头卡当一行，重要通知置顶，有通知时不出贴士（#969）。
 * [quick] 是经典布局的「常用功能」白卡，卡片组没有。[modifier] 加在整段外层。
 */
@Composable
internal fun HomeFrontSection(
    host: HomeHost,
    honored: Set<HomeCard>,
    masthead: Boolean,
    quick: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = if (masthead) 6.dp else 8.dp)
            .then(modifier),
    ) {
        val notices = host.bulletins.takeIf { HomeCard.BULLETIN_BAR in honored }.orEmpty()
        EditorialFrontPage(
            modifier = Modifier.enterOnce(0),
            host = host,
            inbox = host.inbox.takeIf { HomeCard.INBOX in honored },
            quick = quick,
            notices = notices,
            tips = notices.isEmpty() && HomeCard.TIPS in honored,
        )
    }
}

/** 头卡只放时间相关的信息；所有功能及其状态统一放在下面的服务区 / 卡片组里。 */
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
    // 必须处理的通知排在最上面，其余的和贴士垫底（#969）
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

/** 经典布局的白卡纸面：白色卡面、细描边与柔和投影；[tinted] 为今日安排的蓝色底。 */
@Composable
internal fun Modifier.editorialPaper(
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
