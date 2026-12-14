package com.xjtu.toolbox.ui.components

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/**
 * 按钮本身变成菜单的节奏：`AppDropdownMenu`（[MenuMorph.FromIcon]）和 Android 的 COUI 菜单共用。
 *
 * 展开：p 是时间进度，线性走 [OPEN_MS]。位置在前段走完，横向先于纵向，路径带弧线；
 * 尺寸两段叠加，前段随位移撑开，后段提前柔和接入，轻轻越过目标再落稳。
 * 收起不倒放展开（倒放会把位移全挤到最后一小段）：见 [closeRect]。桌面 / Web 的收起按
 * [AppDecelerate] 走 [CLOSE_MS]。
 */
internal object IconMenuMorph {
    const val OPEN_MS = 820
    const val CLOSE_MS = 600

    /** 内容从这个进度开始显出来。 */
    private const val CONTENT_IN = 0.07f

    /** 内容刚显出来时的模糊。 */
    val CONTENT_BLUR = 7.dp

    fun moveX(p: Float): Float = easeOut(p / 0.36f)
    fun moveY(p: Float): Float = easeOut(p / 0.44f)
    fun width(p: Float): Float = grow(p, firstShare = 0.72f)
    fun height(p: Float): Float = grow(p, firstShare = 0.58f)

    /** 面板此刻的矩形：中心从按钮走到菜单，宽高分开撑开。 */
    fun rect(p: Float, start: Rect, target: Rect): Rect {
        val cx = lerp(start.center.x, target.center.x, moveX(p))
        val cy = lerp(start.center.y, target.center.y, moveY(p))
        val w = lerp(start.width, target.width, width(p))
        val h = lerp(start.height, target.height, height(p))
        return Rect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    /** 菜单内容：按钮还小时先是一块干净的面板，撑开后才由模糊变清晰地显出来。 */
    fun contentAlpha(p: Float): Float = ((p - CONTENT_IN) / 0.14f).coerceIn(0f, 1f)

    /** 内容模糊占 [CONTENT_BLUR] 的比例。 */
    fun contentBlur(p: Float): Float = 1f - ((p - CONTENT_IN) / 0.2f).coerceIn(0f, 1f)

    /** 按钮的图标：在小面板上和内容交接（不与面板的出现 / 褪去同时发生）。 */
    fun iconAlpha(p: Float): Float = (1f - (p - 0.04f) / 0.08f).coerceIn(0f, 1f)

    private fun grow(p: Float, firstShare: Float): Float =
        firstShare * easeOut(p / 0.4f) + (1f - firstShare) * sizeSettle((p - 0.22f) / 0.78f)

    // 起步速度为 0，避免第二段突然加速；终点速度、加速度都为 0，回落后自然停住。
    // 第二段最高到 1.02214，乘上它在宽高中的份额后，面板的过冲不到 1%。
    private fun sizeSettle(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        val rest = 1f - t
        return 1f - rest * rest * rest * (1f + 3f * t - 8f * t * t)
    }

    private fun easeOut(x: Float): Float {
        val rest = 1f - x.coerceIn(0f, 1f)
        return 1f - rest * rest * rest
    }
}
