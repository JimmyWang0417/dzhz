package com.xjtu.toolbox.shell

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.nav.RecedingPage
import io.github.dzhz.ui.page.tabSwipeZone
import androidx.compose.foundation.background
import io.github.dzhz.ui.background.PageWallpaperHost
import io.github.dzhz.ui.background.PageWallpaper
import io.github.dzhz.ui.background.rememberWallpaperBackdrop
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.glass.LocalGlassPageBackdrop
import io.github.dzhz.ui.glass.rememberGlassPageBackdrop

/**
 * 一页和它自己的顶栏：两者同在页面容器里，切页、放大、淡出时是一个整体，也不必各算一份变换。
 *
 * 玻璃风格下内容铺到顶栏下面，并按这一页见过的最高顶栏留白；顶栏折叠多少就把内容上移多少，
 * 这样折叠时内容不用逐帧重组。壁纸层不跟着动：它钉在屏幕上，折叠期间几何不变，
 * 课程卡的玻璃采样（快照 + 按坐标取块）才不会对着旧位置糊（#846）。
 * 顶栏采样的是这一页自己的内容层。
 * 经典风格下内容排在顶栏之下；[ownTopBar] 的页例外，两种风格都从屏幕顶边画起（见 [ShellTab.drawsOwnTopBar]）。
 * 没有顶栏时 [statusTop] 就是顶部要让出的高度。
 *
 * 顶栏与页面在同一个组合里（不用子组合）：页面才能随 [ShellTabHost] 分段预组合，不必等测量时一次做完。
 * 留白在组合里读 [BarHeights.stable]，页面记下自己组合时用的是哪个值（[BarHeights.composed]）。
 * 量到的顶栏高与它不同（第一次量、顶栏后来变高）时，这一帧把页面整体错开差值来摆，内容位置照样对；
 * 下一帧页面按新值重组，错开归零。预估取 [seed]（壳里上一页量到的顶栏高）。
 *
 * 玻璃风格下这一页正文同时录一份 COUI 采样源（Android 才有），通过 [LocalGlassPageBackdrop]
 * 交给这一页的顶栏画渐变模糊；经典风格不录也不提供，顶栏保持实色。
 */
@Composable
internal fun ShellBarPage(
    glass: Boolean,
    ownTopBar: Boolean,
    statusTop: Dp,
    bar: (@Composable () -> Unit)?,
    seed: BarHeightSeed,
    wallpaper: PageWallpaper?,
    solidBehindPage: Boolean,
    frostCards: Boolean,
    /** 见 [ShellTab.drawsOwnBackground]。 */
    ownBackground: Boolean,
    /** 左右和底边给竖向胶囊让开多少：壁纸照样铺满，只有顶栏和正文让。自己画背景的页自己让（见 [ShellPageInsets.sides]）。 */
    sides: PaddingValues,
    page: @Composable (contentTop: Dp) -> Unit,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    // 这一页正文的 COUI 采样源；经典风格、没有显卡加速（顶栏实色）都不建。
    // 采样父源挂宿主壁纸层：壁纸和遮罩先被叠加进采样，正文录在自己的子树里，顶栏本身不在采样源内。
    val wallpaperBackdrop = rememberWallpaperBackdrop(wallpaper)
    val couiPageBackdrop = if (glass && bar != null) rememberGlassPageBackdrop(wallpaperBackdrop) else null
    // 没有壁纸时页面底色画在采样层外面（见下面的 PageWallpaperHost 与 ShellTabHost），
    // 「我的」这类正文不透底的页录到的是透明像素：采样前补上底色（#980）
    val sampleBase = if (wallpaper == null) DzhzTheme.colors.page else androidx.compose.ui.graphics.Color.Transparent
    androidx.compose.runtime.SideEffect { couiPageBackdrop?.setBase(sampleBase) }
    io.github.dzhz.ui.glass.SampleForGlassBar(couiPageBackdrop, io.github.dzhz.ui.page.LocalPageVisible.current.value)
    val statusTopPx = with(density) { statusTop.roundToPx() }
    // 没有顶栏时留白就是状态栏高度，组合时就是准的；有顶栏时先按壳里记住的估
    val heights = remember { BarHeights(if (bar != null) maxOf(seed.withBar, statusTopPx) else statusTopPx) }
    val underTop = glass || ownTopBar
    val pageModifier = Modifier.fillMaxSize()
    val contentModifier = Modifier.fillMaxSize().then(couiPageBackdrop?.recordInto(Modifier) ?: Modifier)

    Layout(
        contents = listOf(
            {
                PageWallpaperHost(
                    wallpaper,
                    if (solidBehindPage && wallpaper == null) pageModifier.background(DzhzTheme.colors.page) else pageModifier,
                    frostCards = frostCards,
                    backdrop = wallpaperBackdrop,
                ) {
                    // 壁纸钉在屏幕上；顶栏折叠的上移由 [underCollapsingTop] 只落在正文这一层，
                    // 壁纸层的几何全程不变，玻璃卡片的采样快照才不会过期（#846）。
                    // 注意它在 [contentModifier]（含采样层）外面：上移是摆放位移，不能录进采样层里，
                    // 否则层内坐标就带上了折叠量，顶栏的模糊采样会跟着错位
                    val body: @Composable () -> Unit = {
                        if (underTop) {
                            val top = heights.stable
                            heights.composed = top
                            page(with(density) { top.toDp() })
                        } else {
                            page(0.dp)
                        }
                    }
                    Box(Modifier.underCollapsingTop(heights, underTop).then(contentModifier)) {
                        // 打开别的页时只有正文往后退，顶栏不动。在采样层里面退，顶栏糊的才和栏下面露出来的对得上。
                        // 自己画背景的页自己分背景和正文（见首页）
                        if (ownBackground) body()
                        else RecedingPage(Modifier.fillMaxSize()) { Box(Modifier.padding(sides).consumeWindowInsets(sides)) { body() } }
                    }
                }
            },
            {
                if (bar != null) {
                    CompositionLocalProvider(
                        LocalGlassPageBackdrop provides couiPageBackdrop,
                    ) {
                        // 顶栏上左右滑一律是换页
                        Box(Modifier.tabSwipeZone()) {
                            Box(Modifier.padding(start = sides.calculateStartPadding(direction), end = sides.calculateEndPadding(direction))) { bar() }
                        }
                    }
                }
            },
        ),
        modifier = Modifier.fillMaxSize(),
    ) { (pageMeasurables, barMeasurables), constraints ->
        val barPlaceables = barMeasurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val actual = maxOf(barPlaceables.maxOfOrNull { it.height } ?: 0, statusTopPx)
        heights.actual = actual
        // 第一次以量到的为准（预估可能偏高也可能偏低），之后只记见过的最高
        val stable = if (heights.measured) maxOf(heights.stable, actual) else actual
        heights.stable = stable
        heights.measured = true
        if (bar != null) seed.withBar = stable

        // 玻璃风格：壁纸层铺满全屏钉住（正文的上移在层内 underCollapsingTop 处理）；
        // 经典风格：页面照旧排在顶栏之下
        val pageTop = if (underTop) 0 else actual
        val pageHeight = (constraints.maxHeight - pageTop).coerceAtLeast(0)
        val pagePlaceables = pageMeasurables.map { it.measure(constraints.copy(minHeight = pageHeight, maxHeight = pageHeight)) }

        layout(constraints.maxWidth, constraints.maxHeight) {
            pagePlaceables.forEach { it.place(0, pageTop) }
            barPlaceables.forEach { it.place(0, 0) }
        }
    }
}

/**
 * 玻璃风格：正文按这一页见过的最高顶栏留白，顶栏折叠多少就把正文上移多少（测量时先多量出这段折叠量，
 * 上移后底部照样铺到屏幕底）。经典风格原样透传。
 * 壁纸层不加这个：它钉在屏幕上，课程卡玻璃采样才不会对着折叠前的旧快照取块（#846）。
 */
private fun Modifier.underCollapsingTop(heights: BarHeights, underTop: Boolean): Modifier =
    if (!underTop) this
    else layout { measurable, constraints ->
        val extra = (heights.stable - heights.actual).coerceAtLeast(0)
        val height = constraints.maxHeight + extra
        val placeable = measurable.measure(
            Constraints(minWidth = constraints.minWidth, maxWidth = constraints.maxWidth, minHeight = height, maxHeight = height),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            // 摆放阶段读 composed：页面按新顶栏高重组时这里随之归零（不读 stable，避免自触发重组）
            placeable.place(0, heights.actual - heights.composed)
        }
    }

/** 顶栏实际高度（只在布局阶段读）与这一页见过的最高值（px；页面留白在组合里读它）。 */
private class BarHeights(initialStable: Int) {
    var actual by mutableIntStateOf(0)
    var stable by mutableIntStateOf(initialStable)

    /** 页面最近一次组合时用的留白（px）：组合里写、摆放阶段读（组合里不读，不会自触发重组）。 */
    var composed by mutableIntStateOf(initialStable)
    var measured = false
}

/** 壳里上一页量到的顶栏高（px）：新页面组合时拿它估留白。各页签顶栏基本同高，估中了就不必空一帧。 */
internal class BarHeightSeed {
    var withBar = 0
}
