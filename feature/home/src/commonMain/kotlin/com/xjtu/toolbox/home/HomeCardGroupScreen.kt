package com.xjtu.toolbox.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.GapNote
import io.github.dzhz.ui.board.BOARD_BAR_HEIGHT
import io.github.dzhz.ui.board.BoardScaffold
import io.github.dzhz.ui.board.BoardSearchLayer
import io.github.dzhz.ui.board.CardFace
import io.github.dzhz.ui.board.rememberBoard
import io.github.dzhz.ui.board.rememberBoardLook
import io.github.dzhz.ui.glass.rememberGlassPageBackdrop
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.glass.wallpaperGlassHasDetail
import io.github.dzhz.ui.nav.RecedingContent
import com.xjtu.toolbox.platform.showBriefMessage

/**
 * 首页「卡片组」布局：头图、问好、大卡，下面是可以摆弄的卡片板。
 *
 * 拖拽、改大小、分组、编辑态都在组件库的 [BoardScaffold] 里；这里给它内容：每个功能的卡面、
 * 存着的布局、背景、顶栏和「添加功能」菜单。经典分类卡见 [HomeClassicScreen]，入口分派在 [HomeScreen]。
 */
@Composable
fun HomeCardGroupScreen(
    host: HomeHost,
    modifier: Modifier = Modifier,
    scrollBehavior: GlassTopBarScrollBehavior? = null,
    /** 悬浮底栏的总占位高度：底栏浮在内容之上，页面末尾得自己留出来。 */
    extraBottomPadding: Dp = 0.dp,
    /** 页面顶边到内容的留白（状态栏，玻璃风格下还有壳的顶栏）：顶栏和模糊带从屏幕顶边画起。 */
    contentTopPadding: Dp = 0.dp,
    /** 左右和底边给宽屏的导航让开多少：背景和头图照样铺满，内容和顶栏让。 */
    sideInsets: PaddingValues = PaddingValues(0.dp),
    /** 顶栏右上角那一排圆钮（`:app` 是搜索、通知）。null = 这一端没有顶栏。 */
    topActions: (@Composable () -> Unit)? = null,
    /** 顶栏中段的可展开搜索（`:app` 是 COUI 搜索组件）；null = 没有。 */
    topBarSearch: (@Composable () -> Unit)? = null,
    /** 搜索展开态与搜索结果内容层（`:app` 提供）；null = 没有。 */
    searching: Boolean = false,
    searchContent: (@Composable (topPadding: Dp) -> Unit)? = null,
    /** 两套首页共用的滚动位置（见 HomeScreen）：切换布局时不跳回顶部。 */
    scrollState: ScrollState = rememberScrollState(),
) {
    val strings = HomeStrings.current
    val honored = host.honoredCards
    val catalog = rememberHomeCatalog(host)
    val layoutStore = remember { HomeLayoutStore() }
    val revision = HomeLayoutRevision.current
    val load = { layoutStore.load(host.audience, host.quickRoutes, host.extraServices, host.openableRouteIds) }
    val stored = remember(revision, host.audience, host.quickRoutes, host.extraServices, host.openableRouteIds, com.xjtu.toolbox.l10n.AppLocale.current) { load() }
    val agentEnabled = host.agentEnabled
    val shownRoutes = remember(catalog, host.openableRouteIds, agentEnabled) {
        val openable = host.openableRouteIds
        catalog.asSequence()
            .filter { agentEnabled || it.route != AppRoute.Agent }
            .map { it.route.id }
            .filter { openable == null || it in openable }
            .toSet()
    }
    // 补位只用在没动过的默认布局上，用户摆过或导入的按原样显示
    val customized = remember(revision) { layoutStore.saved != null }
    val quickVisible = HomeCard.QUICK_ACTIONS in honored
    val board = rememberBoard(
        stored, onSave = layoutStore::save, shown = shownRoutes, scroll = scrollState,
        grid = layoutStore.grid, fit = host.fitCardGroups && !customized,
        visible = { HomeCard.SERVICE_GRID in honored && (it.id != HomeLayoutDefaults.QUICK_GROUP || quickVisible) },
    )
    // 「恢复默认分组和布局」、导入布局：不退出编辑态，手上的草稿换成新的那份。
    // 只看这一个信号，不看普通的 revision：那个在改背景、开关网格时也会动，会冲掉正摆着的草稿
    val resetRevision = HomeLayoutResetRevision.current
    LaunchedEffect(resetRevision) { if (resetRevision != 0 && board.editing.on) board.editing.draft = load() }

    val background = rememberHomeBackground(layoutStore, revision)
    val refraction = remember(revision) { layoutStore.liquidRefraction }
    val look = rememberBoardLook(
        wallpaper = background.isPicture, detail = wallpaperGlassHasDetail(background.blur), refraction = refraction,
        corner = remember(revision) { layoutStore.cardCorner }.dp,
    )
    val faces = rememberCardFaces(host, catalog, honored)
    val head = rememberHomeHead(host, scrollState, refraction, page = look)
    val refresh = rememberHomeRefresh(host)

    // 有宿主给的按钮才有折叠顶栏（桌面、Web 的壳有自己的顶栏）
    val collapsible = topActions != null
    val page = rememberGlassPageBackdrop().takeIf { collapsible }
    val latest by rememberUpdatedState(host)
    // 取码的入口按账号换一个：大卡据此当场收起上一个人的码
    val paymentCode: suspend () -> String? = remember(host.paymentAccount) { { latest.paymentCode() } }
    BoardScaffold(
        board, faces, look, modifier,
        sideInsets = sideInsets,
        // 平时没有顶栏的端，进了编辑态也有：不算上它，底下的卡片会把保存那一下抢走
        topInset = if (collapsible || board.editShown) contentTopPadding + BOARD_BAR_HEIGHT else 0.dp,
        enabled = !searching,
        page = page,
        scrollModifier = if (scrollBehavior != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier,
        pull = { content ->
            HomePullRefresh(refresh, head, contentTopPadding, if (collapsible) BOARD_BAR_HEIGHT else 0.dp, content)
            BoardSearchLayer(searching, contentTopPadding + BOARD_BAR_HEIGHT, searchContent)
        },
        background = { HomeWallpaper(background, Modifier.matchParentSize()) },
        head = head.head, headAnimated = !head.showAppearance,
        headContent = { width ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                HeadSection(host, head, contentTopPadding, hasBar = collapsible, contentMaxWidth = width)
                HomeTranslationBanner(host, Modifier.padding(sideInsets).widthIn(max = width).padding(start = 16.dp, end = 16.dp, top = SECTION_GAP))
            }
        },
        tail = {
            host.gapNote?.let { note ->
                Spacer(Modifier.height(SECTION_GAP))
                GapNote(note)
            }
            Spacer(Modifier.height(SECTION_GAP + extraBottomPadding + 8.dp))
        },
        // 编辑态的顶栏不需要宿主给按钮：没有 topActions 的端也要画，否则进了编辑态就出不来
        bar = {
            if (collapsible || board.editShown) RecedingContent(Modifier.padding(sideInsets)) {
                HomeBar(
                    host, refresh, head, scrollState, page, contentTopPadding, topActions, topBarSearch, searching,
                    editing = board.editShown, onSaveEdit = board::saveAndQuitEdit,
                )
            }
            HomeHeadAppearance(host, head)
        },
        overlay = { face, radius, active, fade ->
            // 付款码大卡：用餐时段盖上二维码
            if (face.key == AppRoute.PaymentCode.id) PaymentCodeOverlay(paymentCode, radius, active, fade)
        },
        addMenu = { group ->
            // 全目录都列：组里已经有的功能照样可以再加一张
            TilePickerSheet(
                show = board.editing.addTo?.id == group.id,
                candidates = catalog,
                onDismiss = { board.editing.addTo = null },
                onPick = { service ->
                    board.update { it.addTile(group.id, service.route.id, it.nextTileId(group.id, service.route.id)) }
                    board.editing.addTo = null
                },
            )
        },
        onLastTile = { showBriefMessage(strings.cardGroupLastTile(it.title)) },
    )
}

@Composable
internal fun rememberCardFaces(host: HomeHost, catalog: List<AppService>, honored: Set<HomeCard>): Map<String, CardFace> {
    val colorByKey = serviceTints(catalog)
    // 功能状态就地附在组件里，不另设展示区。这一端打不开的入口直接不进 faces，它那些块就自然不画
    // （桌面、Web 各自声明能开哪些）。
    // 按宿主记住、状态变了才重算：卡面数据里带着点击闭包，每次重组都新建的话几十张卡永远「参数变了」，
    // 进出编辑态、页面露出这类与卡面无关的变化也会让每张卡整块重组。宿主换了（切账号）就整份重建。
    // 点击闭包按入口只建一次、经宿主的最新值转发（见 rememberTileClicks）：状态刷新时只有数据真变了的
    // 那几张卡参数不同，其余照旧跳过
    val clicks = rememberTileClicks(host, catalog)
    return remember(host, catalog, colorByKey, honored, clicks, AppLocale.current) {
        val all = derivedStateOf { buildFaces(host, catalog, colorByKey, honored, clicks) }
        HomeFaceMap(catalog, all)
    }
}

// BoardSection 在组内按入口读取卡面。把订阅留在这里，单项更新就不会使首页和其他组失效。
// 同一个入口可能出现多次；考勤还依赖刷卡记录，所以先算同一份完整结果，再按卡面值判等。
private class HomeFaceMap(
    catalog: List<AppService>,
    private val all: State<Map<String, CardFace>>,
) : AbstractMap<String, CardFace>() {
    private val byKey = catalog.associate { service ->
        val key = service.route.id
        key to derivedStateOf(structuralEqualityPolicy()) { all.value[key] }
    }

    override fun get(key: String): CardFace? = byKey[key]?.value
    override val entries get() = all.value.entries
}

/** 每个功能入口的卡面数据（状态、明细、配色、点击）；读宿主的状态与速览，放在 derivedStateOf 里算。 */
internal fun buildFaces(
    host: HomeHost,
    catalog: List<AppService>,
    colorByKey: Map<String, Color>,
    honored: Set<HomeCard>,
    clicks: Map<String, TileClicks>,
): Map<String, CardFace> {
    val openable = host.openableRouteIds
    val withStats = HomeCard.CATEGORY_STATS in honored
    val glances = host.glances.takeIf { HomeCard.GLANCE in honored }
    val stats = host.stats
    return catalog
        .filter { openable == null || it.route.id in openable }
        .associate { service ->
            val id = service.route.id
            val glance = glances?.firstOrNull { it.route?.id == id && it.route != AppRoute.Schedule }
            // 速览格没接的端（或校园卡、校历这类让给速览格的）照样取全量状态，大卡才有东西可放
            val stat = HomeCards.statOf(id, stats) ?: stats[id]?.takeIf { it.value.isNotBlank() }
            val value = if (withStats) {
                stat?.value ?: glance?.let { g -> g.number?.let { yuanText(it.toFloat()) } ?: g.value }
            } else null
            val shown = value?.let { HomeStat(it, stat?.detail ?: glance?.caption) }
            val click = clicks.getValue(id)
            id to serviceRow(service, colorByKey[id], click).copy(
                stat = shown?.value,
                statDetail = shown?.detail,
                onLink = host::onOpenLink,
                tone = glance?.tone ?: HomeTone.NORMAL,
                lines = if (withStats) HomeCards.linesOf(id, stats) else emptyList(),
            ).toFace(click.openCard)
        }
}
