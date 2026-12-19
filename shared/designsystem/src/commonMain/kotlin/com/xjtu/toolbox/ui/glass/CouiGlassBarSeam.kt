package com.xjtu.toolbox.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * 页面内容的采样源。Android 由 COUI 的 `CouiBackdrop` 实现（GraphicsLayer 录制 + 逐帧重绘），
 * Skia 使用 LayerBackdrop。没有采样后端时 [rememberCouiGlassBarBackdrop] 返回 null。
 */
interface CouiGlassBarBackdrop {
    /** 把采样层挂到页面内容节点上。同一子树只能挂一次。 */
    fun recordInto(modifier: Modifier): Modifier

    /**
     * 把这层采样源当普通面板采样用（[CouiGlassPanel] 的 `pageBackdrop`）。
     * 平台后端可以返回同一采样层，或当前登记的正文层。
     */
    fun asPageBackdrop(): CouiPageBackdrop?

    /** 让 [page]（一页的正文采样层）顶替整块内容给底栏采；见 [SampleForGlassBar]。 */
    fun samplePage(page: CouiPageBackdrop) {}

    fun stopSamplingPage(page: CouiPageBackdrop) {}

    /**
     * 采样前先铺的底色，只进采样、不上屏：页面后面铺的底色不在顶替的正文层里，采样时补上。
     * 和 [CouiPageBackdrop.setBase] 是同一件事、同一个实现（#992）。
     */
    fun setBase(color: androidx.compose.ui.graphics.Color) {}
}

/**
 * 这一页可见时，底栏只采它的正文层 [page]，不采包着所有页面和顶栏的那一整层。
 *
 * 整层里顶栏的模糊、顶栏按钮又各自引用了一遍页面，底栏每采一次就把它们全带上，
 * 渲染线程每帧要把同一棵页面图层树多走好几遍；底栏底下只有正文，采正文层就够。
 * [active] 为 false（页面不可见、或有东西画在正文层外面又会经过底栏，比如拖着的卡片）时不顶替。
 */
@Composable
fun SampleForGlassBar(page: CouiPageBackdrop?, active: Boolean = true) {
    val bar = LocalCouiGlassBarBackdrop.current
    if (bar == null || page == null || !active) return
    androidx.compose.runtime.DisposableEffect(bar, page) {
        bar.samplePage(page)
        onDispose { bar.stopSamplingPage(page) }
    }
}

/**
 * 当前平台是否有玻璃底栏绘制后端。
 *
 * AGSL 管线整包移植在 androidMain/coui：COUI-Kit 0.0.1-alpha10 的浮层材质、边缘光、内发光、
 * 轮廓光、阴影与焦散、融球、弹簧与跟手光，外加 `NavigationBar` 本体（三主体底栏）。
 * 页面采样层由 [rememberCouiGlassBarBackdrop] 挂在内容节点上，底栏按 `CouiFloatingSurface` 的
 * bounds 采样。鸿蒙使用 Skia 采样。没有后端时玻璃底栏不画（宿主应改走经典底栏，见 `glassNavStyle`）。
 */
val couiGlassBarSupported: Boolean get() = couiGlassBarPlatformSupported()

expect fun couiGlassBarPlatformSupported(): Boolean

/** 页面背后的采样源；没有绘制后端的平台返回 null。 */
@Composable
fun rememberCouiGlassBarBackdrop(): CouiGlassBarBackdrop? {
    if (!couiGlassBarSupported) return null
    val shell = rememberCouiPageBackdrop() ?: return null
    return remember(shell) { shell.createBarBackdrop() }
}

/**
 * 整条 COUI 底栏：Android 的 actual 是 COUI-Kit `NavigationBar` 的移植——`CouiFloatingRenderer`
 * 材质与融球、Skia 材质滤镜、网格投影、`CouiTouchMotion` 拖动形变与 `CouiPressMotion` 按压，
 * 手势规则照原厂；格子排法是本 App 的（选中格展开出文字，底下一枚药丸跟着滑）。
 *
 * 只在 [couiGlassBarSupported] 为真且 [backdrop] 非 null 时由 `GlassBottomTabs` 调用；
 * 其它平台的 actual 是空实现，永远不会到达。
 *
 * @param tabs 底栏各格
 * @param selectedIndex 选中格序号，-1 = 一格都不高亮（移植时放宽的宿主接缝，原厂不允许 -1）
 * @param accessory 胶囊右边的圆形附件，见 [GlassBarAccessory]
 */
@Composable
expect fun CouiGlassBottomBar(
    backdrop: CouiGlassBarBackdrop,
    tabs: List<GlassTab>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accessory: (@Composable () -> Unit)? = null,
)

/** 供宿主把采样源一路传到底栏；null 时玻璃底栏不画。 */
val LocalCouiGlassBarBackdrop = staticCompositionLocalOf<CouiGlassBarBackdrop?> { null }
