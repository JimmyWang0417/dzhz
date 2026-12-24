package com.xjtu.toolbox.ui.glass.coui

import kotlin.math.pow
import kotlin.math.roundToInt

/** 两个 ARGB 颜色之间插值，算法同安卓的 `ArgbEvaluator`：RGB 先换到线性光再插，中间色不发灰。 */
internal fun couiEvaluateArgb(fraction: Float, start: Int, end: Int): Int {
    fun channel(color: Int, shift: Int): Float = ((color ushr shift) and 0xFF) / 255f
    fun mix(shift: Int): Int {
        val from = channel(start, shift).pow(2.2f)
        val to = channel(end, shift).pow(2.2f)
        return ((from + fraction * (to - from)).pow(1f / 2.2f) * 255f).roundToInt()
    }
    val alpha = channel(start, 24)
    val a = ((alpha + fraction * (channel(end, 24) - alpha)) * 255f).roundToInt()
    return (a shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
}
