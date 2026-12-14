package com.xjtu.toolbox.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.MotionDurationScale

/**
 * 系统的动画时长缩放（开发者选项里的「动画程序时长调整」）。
 *
 * Compose 自己的 tween / spring / Animatable 已经按它走；自己按真实时间推进的动画（卡片放大的弹簧、
 * 首页看板的弹簧、常驻背景循环）要把经过的时间按它折算，才和系统、和其余动画同快同慢。
 * 值由 [TrackSystemMotion] 从 Compose 的 [MotionDurationScale] 接进来；没接上的端（预览、测试）按 1。
 */
object SystemMotion {
    @kotlin.concurrent.Volatile
    private var source: MotionDurationScale? = null

    /** 1 = 正常，2 = 慢一倍，0 = 关掉动画。 */
    val scale: Float get() = source?.scaleFactor ?: 1f

    /** 过渡动画（弹簧积分）：真实经过的 [seconds] 折成动画时间；关掉动画时一下走到头。 */
    fun scaled(seconds: Float): Float = seconds / scale.coerceAtLeast(MIN_SCALE)

    /** 常驻循环每秒推进几秒：关掉动画时停住不转。 */
    val loopRate: Float get() = scale.let { if (it <= 0f) 0f else 1f / it }

    internal fun attach(scale: MotionDurationScale?) {
        source = scale
    }

    private const val MIN_SCALE = 0.01f
}

/** 挂在每个窗口的根上：把这一端 Compose 的动画时长缩放交给 [SystemMotion]。 */
@Composable
fun TrackSystemMotion() {
    LaunchedEffect(Unit) { SystemMotion.attach(coroutineContext[MotionDurationScale]) }
}
