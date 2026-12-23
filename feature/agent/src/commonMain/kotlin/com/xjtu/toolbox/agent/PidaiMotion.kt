package com.xjtu.toolbox.agent

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * 小岱的身体：站在哪、歪多少、压扁多少，以及此刻该摆的姿势（[stance]）。规则和桌宠的通行做法一样：
 * - 以脚底为准，脚下总得有东西：底栏的上沿或屏幕的侧边；
 * - 走路时位移由步子推出来（[gait]），落脚的那一段不动，只走整步，所以脚不打滑；
 * - 被打断就停在原地，闲下来再自己走回去，不会瞬移；
 * - 被拎起时手抓着头，脚用弹簧跟在后面，荡起来就是一个摆；
 * - 换地方一律是跳：抛物线（[hopArc]）过去，落地压扁再弹起。
 *
 * 位移、摇晃、压扁对所有角色都一样，统一在这里做；角色只画自己的表情和手脚。别的地方（如督学页）要放一只小岱，
 * 也拿一份就行：把 [stance]、[gait]、[aim] 交给画小岱的组件，外层挂 [walkX] 和 [pose]，要它摆某个姿势时设 [cue]。
 */
@Stable
class PidaiMotion {
    /** 离开原位多远（像素），负为往左。在布局阶段读。 */
    var walkX by mutableFloatStateOf(0f)
        private set

    /** 走了几步，整数时双脚着地。角色按它迈步。 */
    var gait by mutableFloatStateOf(0f)
        private set

    /** 面朝哪边：-1 左、1 右、0 正对着你。 */
    private var facing by mutableFloatStateOf(0f)
    private var walking by mutableStateOf(false)

    /** 正被拎着。 */
    var held by mutableStateOf(false)
        private set

    /** 扒在哪一边探头：-1 左边、1 右边、0 没有扒着。 */
    var edge by mutableFloatStateOf(0f)

    /** 外面指定的姿势，排在被拎起之后、踱步和探头之前；null = 不指定。 */
    var cue: PidaiBeat? by mutableStateOf(null)

    /** 手和脚的横向位置（像素），两者的差就是荡开的幅度。 */
    private var hand by mutableFloatStateOf(0f)
    private val foot = Animatable(0f)
    private val flat = Animatable(0f)

    /** 此刻的姿势；null = 没有特别的姿势，照常待命。 */
    val stance: PidaiBeat?
        get() = when {
            held -> PidaiBeat.STRUGGLE
            cue != null -> cue
            walking -> PidaiBeat.WALK
            edge != 0f -> PidaiBeat.PEEK
            else -> null
        }

    /** 这个姿势自己看向哪边：踱步看前面，扒在边上看页面里侧。 */
    val aim: Offset?
        get() = when {
            held -> null
            facing != 0f -> Offset(facing * 0.8f, 0f)
            edge != 0f -> Offset(-edge * 0.7f, 0f)
            else -> null
        }

    /** 往左踱 [steps] 步，站着看看，再走回原位。系统关了动画时不走。 */
    suspend fun stroll(steps: Int, stride: Float) {
        if (currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f) return
        walkTo(-steps * stride, stride)
        delay(PAUSE_MS)
        walkTo(0f, stride)
    }

    /** 直接站回原位：换到没地方走的栏（侧栏）时用。 */
    fun resetWalk() {
        walkX = 0f
    }

    /** 上次踱步走到半路被打断的，先走回原位。 */
    suspend fun walkHome(stride: Float) = walkTo(0f, stride)

    /** 转过去、走到 [x]、转回来。步幅微调成走整步正好到。 */
    private suspend fun walkTo(x: Float, stride: Float) {
        val from = walkX
        val distance = x - from
        if (abs(distance) < 1f) return
        val steps = (abs(distance) / stride).roundToInt().coerceAtLeast(1)
        try {
            facing = if (distance < 0f) -1f else 1f
            delay(TURN_MS)
            walking = true
            animate(0f, steps.toFloat(), animationSpec = tween(steps * STEP_MS, easing = LinearEasing)) { value, _ ->
                gait = value
                walkX = from + distance * planted(value) / steps
            }
        } finally {
            walking = false
            facing = 0f
        }
    }

    /** 走到第 [gait] 步时身体该在第几步：抬脚的那一段往前送，落脚的那一段不动。 */
    private fun planted(gait: Float): Float {
        val n = gait.toInt()
        val u = ((gait - n - STEP_GROUND) / (1f - 2 * STEP_GROUND)).coerceIn(0f, 1f)
        return n + u * u * (3f - 2f * u)
    }

    suspend fun grab() {
        held = true
        hand = 0f
        foot.snapTo(0f)
    }

    /** 手横着挪了 [dx] 像素：脚用弹簧追，连着调用时速度接着算。 */
    suspend fun drag(dx: Float) {
        hand += dx
        foot.animateTo(hand, spring(dampingRatio = 0.35f, stiffness = 90f))
    }

    /** 松手，剩下的摆动自己停。 */
    fun release() {
        held = false
    }

    /** 最近一次落地的序号。 */
    private var landing = 0

    /** 落地：压扁一下再弹回来。中途被取消就直接复原，不留着压扁的样子；被下一次落地接管的不管。 */
    suspend fun land() {
        val mine = ++landing
        try {
            flat.animateTo(0.26f, tween(70, easing = FastOutSlowInEasing))
            flat.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 420f))
        } catch (e: CancellationException) {
            withContext(NonCancellable) { if (mine == landing) flat.snapTo(0f) }
            throw e
        }
    }

    /**
     * 把摇晃和压扁画出来，在图层阶段读。[feet] 是脚底在画布里的高度（0..1），落地以脚底为支点，被拎着时以头顶为支点荡。
     * [reach] 是头到脚多长（像素）；[lean] 是额外歪多少度（扒在边上时往里探）；[air] 是腾空几成，腾空时身子抻长。
     */
    fun GraphicsLayerScope.pose(feet: Float, reach: Float, lean: Float = 0f, air: Float = 0f) {
        val swing = hand - foot.value
        transformOrigin = TransformOrigin(0.5f, if (held || abs(swing) > 1f) 0.12f else feet)
        rotationZ = DEGREES * atan2(swing, reach).coerceIn(-MAX_SWING, MAX_SWING) + lean
        val f = flat.value - 0.12f * air
        scaleX = 1f + 0.6f * f
        scaleY = 1f - f
    }

    companion object {
        /** 走一步用多久、一步里首尾各有几成时间双脚着地。 */
        private const val STEP_MS = 300
        private const val STEP_GROUND = 0.18f
        private const val TURN_MS = 220L
        private const val PAUSE_MS = 1_100L
        private const val MAX_SWING = 0.8f
        private const val DEGREES = 57.29578f

        /** 跳到 [t]（0..1）时离地几成：抛物线，两头着地。 */
        fun hopArc(t: Float): Float = (4f * t * (1f - t)).coerceIn(0f, 1f)
    }
}
