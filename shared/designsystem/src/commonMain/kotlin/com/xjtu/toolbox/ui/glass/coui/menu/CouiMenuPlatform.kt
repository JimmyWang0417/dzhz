package com.xjtu.toolbox.ui.glass.coui.menu

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.window.PopupProperties

/** 菜单摆位置时要问宿主窗口的几件事。 */
internal interface CouiHostWindow {
    /** 此刻能放东西的那块（窗口坐标）：扣掉系统栏和输入法。拿不到（视图没挂上、区域为空）时为 null。 */
    val visibleFrame: IntRect?

    /** 弹窗里的 [coordinates] 左上角落在宿主窗口的哪里。 */
    fun originOf(coordinates: LayoutCoordinates): IntOffset
}

@Composable
internal expect fun rememberCouiHostWindow(): CouiHostWindow

/** 读屏正开着触摸浏览：手指划过是在找东西，滑选要让位。 */
@Composable
internal expect fun rememberTouchExploration(): () -> Boolean

/** 展开时保留调用方的输入配置; 收起动画保留窗口, 但立即释放触摸和焦点。 */
internal expect fun PopupProperties.withMenuInput(expanded: Boolean): PopupProperties

/** 菜单压到屏幕边时不让系统的返回手势抢走；调用方关掉了、或没有这种手势的端什么都不做。 */
internal expect fun Modifier.menuGestureExclusion(properties: PopupProperties): Modifier

/**
 * 图层是不是先按自己的大小画成一张图、再交给滤镜。
 *
 * 安卓是。Skia 各端不是：滤镜按最后上屏的那一块取输入，着色器往这块外面取样只能取到黑的。
 */
internal expect val couiLayersAreRasterized: Boolean
