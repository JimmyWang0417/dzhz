package com.xjtu.toolbox.nav

import io.github.dzhz.ui.nav.ExpandOrigins
import io.github.dzhz.ui.nav.ZoomOrigin
import io.github.dzhz.ui.nav.ZoomPress
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp

/**
 * 一次「卡片 → 页面」无缝转场的源信息。
 *
 * 只描述几何：卡片在**窗口坐标系**里的矩形 + 圆角。真正的截图与动画由宿主（Android 端）负责：
 * - ROM 支持金标联盟 SharedViewKit 时，宿主用 [boundsInWindow] 截一张 Bitmap 交给 KIT；
 * - 不支持时走 [ExpandOrigins] 的 Compose 转场，矩形与快照也用它。
 *
 * 放进 `:shared:navigation` 是为了让 `:feature:*`（commonMain）与 `:app` 共用同一个类型，
 * 又不把 Android 类型带进共享层。
 */
data class SeamlessCardSource(
    /** 卡片在窗口里的矩形（px 浮点，Compose `boundsInWindow()` 的值）。 */
    val boundsInWindow: Rect,
    /** 卡片圆角；宿主按屏幕密度换算成 px。 */
    val cornerRadius: Dp,
)

/**
 * 「从这一块打开某页」的应用级入口：Android 端在 ROM 支持一镜到底、页面能独立托管、会话就绪时
 * 走系统级转场，否则照常压路由。没有提供（桌面、Web、一镜到底的独立宿主里）时为 null。
 */
val LocalSeamlessOpener = staticCompositionLocalOf<((AppRoute, SeamlessCardSource?) -> Unit)?> { null }

/** 这一块此刻在窗口里的样子；已经脱离布局时为 null。 */
fun ZoomOrigin.cardSource(): SeamlessCardSource? = boundsInWindow()?.let { SeamlessCardSource(it, cornerRadius) }

/**
 * 从这一块打开 [route]：先登记放大转场的起点（走 KIT 时会被清掉，回落时正好用上），再交给 [LocalSeamlessOpener]；
 * 这一端没有它、或者这一块已经脱离布局时调 [fallback]（各页原来的打开方式）。
 */
class SeamlessOpen internal constructor(private val opener: ((AppRoute, SeamlessCardSource?) -> Unit)?) {
    operator fun invoke(zoom: ZoomOrigin, route: AppRoute, press: ZoomPress = ZoomPress.None, fallback: () -> Unit) =
        zoom.open(route, press) {
            val source = zoom.cardSource()
            if (opener != null && source != null) opener(route, source) else fallback()
        }
}

/** 用法：`val seamless = rememberSeamlessOpen()`，点击时 `seamless(zoom, route) { 普通跳转 }`。 */
@Composable
fun rememberSeamlessOpen(): SeamlessOpen {
    val opener = LocalSeamlessOpener.current
    return remember(opener) { SeamlessOpen(opener) }
}
