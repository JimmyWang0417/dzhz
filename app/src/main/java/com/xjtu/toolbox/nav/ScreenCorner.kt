package com.xjtu.toolbox.nav

import android.content.Context
import android.view.Display
import android.view.RoundedCorner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity

/**
 * 物理屏幕圆角（px）：页面退后缩小、从格子放大到全屏时，四角要和它接上（#976）。
 *
 * 不用 miuix-nav 的 `rememberNavSystemCornerRadius`：它在组合时读一次 `View.rootWindowInsets`，
 * 首帧窗口还没分发 insets 时是 null，之后也不会重读，就一直停在兜底资源值上（部分 ROM 上不准甚至是 0）。
 * 这里改从 [Display] 同步读：不依赖窗口有没有 attach，首帧就准，不用监听也不用等帧。
 * 四个角取最大值（有的屏上下圆角不一样，取大的不会露出屏幕外的直角）。
 */
@Composable
internal fun rememberScreenCornerPx(): Float {
    val context = LocalContext.current
    val density = LocalDensity.current
    return remember(context, density) { screenCornerPx(context).toFloat() }
}

private fun screenCornerPx(context: Context): Int =
    displayCornerPx(context) ?: resourceCornerPx(context) ?: 0

private fun displayCornerPx(context: Context): Int? {
    // 不是和显示器关联的 Context（理论上 Activity 里不会）会抛异常：当作读不到
    val display = runCatching { context.display }.getOrNull() ?: return null
    return CORNERS.maxOf { display.getRoundedCorner(it)?.radius ?: 0 }.takeIf { it > 0 }
}

/** 系统没给 RoundedCorner 时退回框架资源：先底部、再通用。 */
private fun resourceCornerPx(context: Context): Int? {
    val res = context.resources
    for (name in arrayOf("rounded_corner_radius_bottom", "rounded_corner_radius")) {
        @Suppress("DiscouragedApi")
        val id = res.getIdentifier(name, "dimen", "android")
        if (id != 0) res.getDimensionPixelSize(id).takeIf { it > 0 }?.let { return it }
    }
    return null
}

private val CORNERS = intArrayOf(
    RoundedCorner.POSITION_TOP_LEFT,
    RoundedCorner.POSITION_TOP_RIGHT,
    RoundedCorner.POSITION_BOTTOM_RIGHT,
    RoundedCorner.POSITION_BOTTOM_LEFT,
)
