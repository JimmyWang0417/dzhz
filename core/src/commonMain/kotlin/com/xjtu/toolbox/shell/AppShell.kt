package com.xjtu.toolbox.shell

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.page.AppPageScaffold
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.trace
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.HomeLayoutRevision
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.LocalSystemWallpaperAvailable
import io.github.dzhz.ui.adaptive.LocalBottomBarHidden
import io.github.dzhz.ui.adaptive.isWideLayout
import io.github.dzhz.ui.glass.GlassSideBarWidth
import io.github.dzhz.ui.glass.LocalGlassBarBackdrop
import io.github.dzhz.ui.glass.rememberGlassBarBackdrop
import io.github.dzhz.ui.nav.RecedingContent
import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.page.SideDock
import io.github.dzhz.ui.page.SinkingDock
import io.github.dzhz.ui.page.rememberDockState
import io.github.dzhz.ui.page.sideDockInsets
import io.github.dzhz.ui.skin.LocalSkinTone

/** 主界面有没有被压栈打开的页盖着：导航栏据此退场、回来。桌面和网页没有压栈导航，用默认值。 */
class ShellCover(
    /** 上面有页。返回时一出栈就是 false，不等它缩完，导航栏跟着一起回来。 */
    val covered: () -> Boolean = { false },
    /** 返回手势拖着时上面那页让开了几成。 */
    val peek: () -> Float = { 0f },
)

val LocalShellCover = staticCompositionLocalOf { ShellCover() }

/** 共享壳：顶栏 + 当前页 + 底栏或竖向胶囊 + 壳级插槽，各端同一份。 */
@Composable
fun AppShell(
    nav: ShellNavState,
    page: @Composable (ShellPage, ShellPageInsets) -> Unit,
    pageHost: ShellPageHost = ShellPageHost.VISITED_TABS,
    contentWindowInsets: WindowInsets,
    /** 界面风格是不是玻璃；「经典」时底栏用经典的，竖向胶囊画实底。 */
    glassStyle: Boolean,
    bottomInset: Dp,
    tabArt: ShellTabArt = ShellTabArt.None,
    rootModifier: Modifier = Modifier,
    /** 竖向胶囊停在右边，否则左边。 */
    sideOnRight: Boolean = false,
    /** 把屏幕隔开的折痕、铰链，窗口坐标。 */
    fold: Rect? = null,
    snackbarHost: @Composable () -> Unit = {},
    topBar: (@Composable (ShellTab?, ShellHandles) -> Unit)? = null,
    barBubble: (@Composable (ShellHandles) -> Unit)? = null,
    /** 常驻附件（小岱）：站在底栏上沿，或从竖向胶囊后面探出来，见 [ShellBarAccessoryForm]。 */
    barAccessory: (@Composable (ShellBarAccessoryForm) -> Unit)? = null,
    /** 栏本体的位置：栏要变成别的东西（小岱的输入框）时，接手的一方从这里取。 */
    barAnchor: ElementAnchor? = null,
    /** 竖向胶囊旁边的浮层（气泡）。 */
    sideOverlay: (@Composable (ShellHandles) -> Unit)? = null,
    overlays: (@Composable (ShellHandles) -> Unit)? = null,
    sheets: (@Composable () -> Unit)? = null,
    showNavigation: Boolean = true,
    onBack: (() -> Unit)? = null,
    restoring: Boolean = false,
    restoreStep: String = "",
) {
    if (onBack != null) io.github.dzhz.ui.platform.BackHandler(onBack = onBack)
    val wallpaper = rememberSharedPageWallpaper()
    val settings = remember { SettingsStore() }
    val systemAvailable = LocalSystemWallpaperAvailable.current
    val systemHome = remember(HomeLayoutRevision.current, systemAvailable) { systemAvailable && settings.homeBackground == "system" }
    // 搜索、编辑首页时整条收起
    val chromeHidden = remember { mutableStateOf(false) }
    val surface = DzhzTheme.colors.page
    val glass = if (glassStyle) rememberGlassBarBackdrop() else null
    // 和 ShellTabHost 铺的底色一致
    glass?.setBase(if (systemHome) Color.Transparent else surface)
    val form = shellForm(isWideLayout())
    val side = showNavigation && form == ShellForm.SIDE_BAR
    val sides = if (side) sideDockInsets(sideOnRight, GlassSideBarWidth, beside = if (barAccessory != null) PEEK_WIDTH else 0.dp, fold = fold, content = contentWindowInsets) else PaddingValues(0.dp)
    val reserve = if (!showNavigation || chromeHidden.value) 0.dp else form.bottomReserve(bottomInset)
    val handles = ShellHandles(glassBarPresent = showNavigation && form == ShellForm.GLASS_BAR)
    val cover = LocalShellCover.current
    val away = cover.covered() || chromeHidden.value
    val dock = rememberDockState()

    CompositionLocalProvider(LocalGlassBarBackdrop provides glass, LocalBottomBarHidden provides chromeHidden) {
        Box(Modifier.fillMaxSize().then(rootModifier)) {
            AppPageScaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = if (systemHome) Color.Transparent else surface,
                contentWindowInsets = if (side) WindowInsets(0) else contentWindowInsets,
                snackbarHost = snackbarHost,
            ) { padding ->
                val direction = LocalLayoutDirection.current
                val barSeed = remember { BarHeightSeed() }
                // 顶部留白归每一页（见 ShellBarPage），这一层只垫左右和底。
                // 垫了多少就声明消费多少，页面里的 imePadding 才不会重复算
                val handled = PaddingValues(
                    start = padding.calculateStartPadding(direction),
                    end = padding.calculateEndPadding(direction),
                    bottom = padding.calculateBottomPadding(),
                )
                Box(Modifier.fillMaxSize().padding(handled).consumeWindowInsets(handled)) {
                    ShellTabHost(
                        nav = nav,
                        pageHost = pageHost,
                        // 底栏形态才滑；竖着排的，左右滑对不上。栏收起来时用户在忙别的，也不滑
                        animated = !side,
                        swipeEnabled = !side && !chromeHidden.value,
                        // 跟随系统壁纸时底下露出的就是壁纸本身，两页一起变淡没问题
                        overWallpaper = !systemHome && (wallpaper != null || settings.homeBackground == "image"),
                        solidBackdrop = !systemHome,
                        modifier = glass?.recordInto(Modifier) ?: Modifier,
                    ) { p ->
                        val ownBackground = p.tab?.drawsOwnBackground == true
                        val home = p.target == ShellTarget.App(AppRoute.Main)
                        // 首页头卡和卡片板共用一块连续的内容区。其他页有自己的分栏布局。
                        val pageSides = if (home && side && fold != null) {
                            sides.avoidVerticalHinge(fold, LocalWindowInfo.current.containerSize, LocalDensity.current, direction)
                        } else sides
                        ShellBarPage(
                            glass = glassStyle,
                            ownTopBar = p.tab?.drawsOwnTopBar == true,
                            statusTop = contentWindowInsets.asPaddingValues().calculateTopPadding(),
                            bar = topBar?.takeIf { p.tab?.drawsOwnTopBar != true }?.let { bar -> { bar(p.tab, handles) } },
                            seed = barSeed,
                            wallpaper = wallpaper.forRoute((p.target as? ShellTarget.App)?.route, onBar = true),
                            ownBackground = ownBackground,
                            frostCards = p.target == ShellTarget.App(AppRoute.Schedule),
                            solidBehindPage = systemHome && !home,
                            sides = pageSides,
                        ) { contentTop ->
                            // 性能探针：这一格的组合耗时（录 trace 时按格 id 归账）
                            trace("xjtu:compose:tab:${p.tab?.id}") {
                                page(
                                    p,
                                    ShellPageInsets(
                                        contentTopPadding = contentTop,
                                        bottomBarReserve = reserve,
                                        // 撤销条落在底栏上方约 12dp：底栏的预留按上限算，比实际上沿高约 8dp，只再空 4dp
                                        messageClearance = if (reserve > 0.dp) reserve + 4.dp else padding.calculateBottomPadding() + 12.dp,
                                        sides = if (ownBackground) pageSides else PaddingValues(0.dp),
                                    ),
                                )
                            }
                        }
                    }

                    ShellRestoreBanner(
                        visible = restoring,
                        step = restoreStep,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(sides).padding(bottom = reserve),
                    )

                    // 栏画在页面上面、弹层下面
                    if (showNavigation && form == ShellForm.GLASS_BAR) {
                        SinkingDock(
                            away, Modifier.align(Alignment.BottomCenter), dock, cover.peek,
                            perch = { if (barAccessory != null) StandingAccessory(dock) { barAccessory(ShellBarAccessoryForm.GLASS) } },
                        ) {
                            ShellGlassBar(
                                nav,
                                // 主题把选中块铺成实色，上面的字跟着换
                                selectedColor = LocalSkinTone.current?.onAccent ?: DzhzTheme.colors.accent,
                                unselectedColor = DzhzTheme.colors.ink,
                                tabArt, barAnchor,
                            )
                        }
                        if (!away) Box(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 20.dp)
                                // 小岱整只站在栏上，气泡从它头顶起；没有小岱时贴着栏
                                .offset(y = if (barAccessory != null) -(reserve + PERCH_HEIGHT) else -(reserve - 8.dp)),
                        ) { barBubble?.invoke(handles) }
                    }
                    if (side) {
                        SideDock(
                            away, sideOnRight, state = dock, fold = fold, peek = cover.peek,
                            perch = { if (barAccessory != null) PeekingAccessory(dock, sideOnRight) { barAccessory(ShellBarAccessoryForm.SIDE) } },
                        ) { ShellSideBar(nav, glass?.asPageBackdrop(), tabArt, barAnchor) }
                        if (!away) sideOverlay?.invoke(handles)
                    }

                    sheets?.invoke()
                }
            }

            // 盖满整屏的浮层（搜索）放在最外层，不放进 Scaffold 的内容区：
            // 放在里面时，Scaffold 把底栏画在内容之上，小白条那条被主界面盖住。
            overlays?.invoke(handles)
        }
    }
}

/**
 * 共享壳算给当前页的那几格留白 —— 页自己拿去补（壳不知道页面内部怎么排版）。
 * 按值相等：壳重组时留白没变，页面插槽就能跳过。
 */
data class ShellPageInsets(
    /** 玻璃风格下这一页顶栏的稳定最大高度（没有顶栏时是状态栏高度）；经典风格恒为 0。 */
    val contentTopPadding: Dp,
    /** 浮在上面的底栏一共占掉多少（滚动内容末尾要留出来）。见 [bottomReserve]。 */
    val bottomBarReserve: Dp,
    /** 全 App 短提示要离屏幕底边多高才不压住底栏（浮空底栏或经典底栏都算）。 */
    val messageClearance: Dp = 0.dp,
    /** 正文为侧栏、系统栏和首页的实体铰链留白。只有自己画背景的页（[ShellTab.drawsOwnBackground]）才非零，其余的页壳已经让过了。 */
    val sides: PaddingValues = PaddingValues(0.dp),
)

/** 共享壳交给端上插槽的那几样把手（按值相等，理由同 [ShellPageInsets]）。 */
data class ShellHandles(
    /** 玻璃胶囊底栏在场（决定气泡该不该用 COUI 材质）。 */
    val glassBarPresent: Boolean,
)
