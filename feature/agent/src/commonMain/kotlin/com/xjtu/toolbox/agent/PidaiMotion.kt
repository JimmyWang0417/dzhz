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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 小岱的身体：站在哪、歪多少、压扁多少，以及此刻该摆的姿势（[stance]）。规则和桌宠的通行做法一样：
 * - 以脚底为准，脚下总得有东西：底栏的上沿或屏幕的侧边；
 * - 走路时位移由步子推出来（[gait]），落脚的那一段不动，只走整步，所以脚不打滑；一直有脚着地的（[glide]）匀速走；
 * - 踱步走走停停，停下来会左右张望；
 * - 被打断就停在原地，闲下来再自己走回去，不会瞬移；
 * - 被拎起时手抓着的那一点不动，身子一直正着、不转，只在上下甩时抻长或缩短；
 * - 换地方一律是跳：抛物线（[hopArc]）过去，落地压扁再弹起。
 *
 * 位移、歪倒、压扁对所有角色都一样，统一在这里做；角色只画自己的表情和手脚。别的地方（如督学页）要放一只小岱，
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

    /** 停下来张望的方向，同 [facing]。 */
    private var peer by mutableFloatStateOf(0f)

    /** 一直有脚踩着地的角色匀速走，它的脚按这个速度往后退；一步一蹦的按 [gait] 一顿一顿地走。 */
    var glide = false

    /** 正被拎着。 */
    var held by mutableStateOf(false)
        private set

    /** 扒在哪一边探头：-1 左边、1 右边、0 没有扒着。 */
    var edge by mutableFloatStateOf(0f)

    /** 外面指定的姿势，排在被拎起之后、踱步和探头之前；null = 不指定。 */
    var cue: PidaiBeat? by mutableStateOf(null)

    /** 手在哪、身子坠在多高（像素），上下的差就是抻长的幅度。松手后手停在最后的地方，身子自己弹回来。 */
    private var hand = Offset.Zero
    private var handSpeed = Offset.Zero
    private var body = 0f
    private var bodySpeed = 0f
    private var sag by mutableFloatStateOf(0f)

    /** 拎起来放大几倍。 */
    private var zoom by mutableFloatStateOf(1f)

    /** 手抓在画布里的多高（0..1），抻长时这一点不动。 */
    private var grip by mutableFloatStateOf(HEAD)

    /** 正蹬着：刚被拎起来的一小会儿，和被使劲晃的时候。 */
    private var kicking by mutableStateOf(false)
    private val flat = Animatable(0f)

    /** 此刻的姿势；null = 没有特别的姿势，照常待命。 */
    val stance: PidaiBeat?
        get() = when {
            held -> if (kicking) PidaiBeat.STRUGGLE else PidaiBeat.DANGLE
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
            peer != 0f -> Offset(peer * 0.7f, -0.15f)
            edge != 0f -> Offset(-edge * 0.7f, 0f)
            else -> null
        }

    /** 往左踱 [steps] 步，张望一会儿，再走回原位；路长时半道上也会停下来看看。系统关了动画时不走。 */
    suspend fun stroll(steps: Int, stride: Float) {
        if (currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f) return
        val halfway = if (steps >= 6 && Random.nextFloat() < 0.6f) (steps * (0.35f + 0.3f * Random.nextFloat())).roundToInt() else 0
        // 半道那一停随机放在去程或回程，不是每趟都一样
        val outbound = Random.nextBoolean()
        if (halfway > 0 && outbound) {
            walkTo(-halfway * stride, stride)
            lookAround(brief = true)
        }
        walkTo(-steps * stride, stride)
        lookAround(brief = false)
        if (halfway > 0 && !outbound) {
            walkTo(-halfway * stride, stride)
            lookAround(brief = true)
        }
        walkTo(0f, stride)
    }

    /** 站住了四处看看：先愣一下，看一边，有时再看另一边。 */
    private suspend fun lookAround(brief: Boolean) {
        try {
            delay(Random.nextLong(250, 700))
            peer = if (Random.nextBoolean()) 1f else -1f
            delay(Random.nextLong(500, if (brief) 900 else 1_500))
            if (!brief || Random.nextFloat() < 0.4f) {
                peer = -peer
                delay(Random.nextLong(450, 1_100))
            }
            peer = 0f
            delay(Random.nextLong(200, 600))
        } finally {
            peer = 0f
        }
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
            if (glide) {
                // 起身、转过去的时候脚已经在动，身子晚一点跟上
                walking = true
                delay(RISE_MS)
                val speed = stride / STEP_MS
                val total = abs(distance) / speed + RAMP_MS
                animate(0f, total, animationSpec = tween(total.roundToInt(), easing = LinearEasing)) { t, _ ->
                    val gone = (speed * ramped(t, total)).coerceAtMost(abs(distance))
                    gait = gone / stride
                    walkX = from + facing * gone
                }
                walkX = x
                return
            }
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

    /** 匀速走了 [t] 毫秒等于走了多久：头尾各 [RAMP_MS] 慢慢起步、慢慢停。 */
    private fun ramped(t: Float, total: Float): Float = when {
        t < RAMP_MS -> t * t / (2f * RAMP_MS)
        t > total - RAMP_MS -> total - RAMP_MS - (total - t).let { it * it / (2f * RAMP_MS) }
        else -> t - RAMP_MS / 2f
    }

    /** 走到第 [gait] 步时身体该在第几步：抬脚的那一段往前送，落脚的那一段不动。 */
    private fun planted(gait: Float): Float {
        val n = gait.toInt()
        val u = ((gait - n - STEP_GROUND) / (1f - 2 * STEP_GROUND)).coerceIn(0f, 1f)
        return n + u * u * (3f - 2f * u)
    }

    /**
     * 被拎起来，抓在 [at]（画布里的高度，0..1）。一直算到松手后弹停为止，下一次拎起前取消上一次的。
     * 左右拖只是跟着走，不转；上下加速、急停时身子像挂在弹簧上，抻长一点再弹回来。蹬几下就不蹬了，使劲晃才又蹬。
     */
    suspend fun grab(at: Float = HEAD) {
        held = true
        val gripTo = at.coerceIn(HEAD, 0.9f)
        // 身子还抻着时换抓的地方，慢慢挪过去，不然会跳一下
        if (abs(sag) < 1f) grip = gripTo
        // 上一次还没弹完的接着弹
        body -= hand.y
        hand = Offset.Zero
        handSpeed = Offset.Zero
        var kick = KICK_SECONDS
        kicking = true
        var last = 0L
        var seen = hand
        while (true) {
            val time = withFrameNanos { it }
            val dt = if (last == 0L) 0f else ((time - last) / 1e9f).coerceAtMost(0.05f)
            last = time
            if (dt <= 0f) continue
            grip += (gripTo - grip) * (dt / (dt + 0.05f))
            val before = handSpeed
            // 触摸点一格一格地来，速度抹平一点再用
            handSpeed += ((hand - seen) / dt - handSpeed) * (dt / (dt + 0.02f))
            val steps = (dt / 0.004f).toInt() + 1
            val h = dt / steps
            repeat(steps) { i ->
                // 手在这一帧里是匀着挪过来的，不是一下跳到位
                val at = seen.y + (hand.y - seen.y) * ((i + 1f) / steps)
                bodySpeed += ((at - body) * PULL + (handSpeed.y - bodySpeed) * DRAG) * h
                body += bodySpeed * h
            }
            seen = hand
            sag = hand.y - body
            zoom += ((if (held) LIFTED else 1f) - zoom) * (dt / (dt + 0.07f))
            kick = if ((handSpeed - before).getDistance() / dt > SHAKE) KICK_SECONDS else kick - dt
            kicking = held && kick > 0f
            if (!held && abs(sag) < 0.3f && abs(bodySpeed) < 3f && zoom < 1.005f) break
        }
        body = hand.y
        bodySpeed = 0f
        sag = 0f
        zoom = 1f
    }

    /** 手挪了 [delta] 像素。 */
    fun drag(delta: Offset) {
        hand += delta
    }

    /** 松手，剩下的弹动自己停。 */
    fun release() {
        held = false
        kicking = false
    }

    /** 被戳歪了多少度，顺时针为正。 */
    private val tip = Animatable(0f)

    /** 被戳在 [at]（身上的位置，-1..1，右、下为正）：戳左边往右歪、戳右边往左歪，戳中间和头顶是按扁。 */
    suspend fun shove(at: Offset) = coroutineScope {
        launch { land(depth = 0.24f * (1f - abs(at.x)).coerceIn(0f, 1f)) }
        tip.animateTo(0f, spring(dampingRatio = 0.28f, stiffness = 240f), initialVelocity = -SHOVE * at.x.coerceIn(-1f, 1f))
    }

    /** 最近一次落地的序号。 */
    private var landing = 0

    /** 飞出去：看着去的那边（-1 左、1 右），到了传 0。 */
    fun head(direction: Float) {
        facing = direction
    }

    /** 落地：压扁一下再弹回来；[onWall] 是撞在侧边上，往横里压。中途被取消就直接复原，不留着压扁的样子；被下一次落地接管的不管。 */
    suspend fun land(onWall: Boolean = false, depth: Float = 0.26f) {
        val mine = ++landing
        try {
            flat.animateTo(if (onWall) -0.16f else depth, tween(70, easing = FastOutSlowInEasing))
            flat.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 420f))
        } catch (e: CancellationException) {
            withContext(NonCancellable) { if (mine == landing) flat.snapTo(0f) }
            throw e
        }
    }

    /**
     * 把歪倒、抻长和压扁画出来，在图层阶段读。[feet] 是脚底在画布里的高度（0..1）。支点固定在脚底，抻长时手抓着的
     * 那一点靠位移补回来：换支点的话，身子还歪着时（扒在边上）每换一次就跳一下。
     * [reach] 是头到脚多长（像素）；[lean] 是额外歪多少度（扒在边上时往里探）；[air] 是腾空几成，腾空时身子抻长。
     */
    fun GraphicsLayerScope.pose(feet: Float, reach: Float, lean: Float = 0f, air: Float = 0f) {
        // 竖着甩：往上提时坠着抻长，往下按时缩短
        val stretch = (-sag / reach * 0.5f).coerceIn(-0.16f, 0.22f)
        val drop = if (size.isSpecified) (feet - grip) * size.height else 0f
        transformOrigin = TransformOrigin(0.5f, feet)
        rotationZ = lean + tip.value
        // 抓着的那一点不动
        translationY = drop * ((1f + stretch) * zoom - 1f)
        val f = flat.value - 0.12f * air - stretch
        scaleX = (1f + 0.6f * f) * zoom
        scaleY = (1f - f) * zoom
    }

    companion object {
        /** 走一步用多久、一步里首尾各有几成时间双脚着地。 */
        private const val STEP_MS = 300
        private const val STEP_GROUND = 0.18f
        private const val TURN_MS = 220L
        private const val RISE_MS = 200L
        private const val RAMP_MS = 160f

        /** 拎在手里放大多少，免得全被手指挡住。 */
        private const val LIFTED = 1.3f

        /** 戳在最边上时歪倒的初速（度每秒），最多歪十几度。 */
        private const val SHOVE = 330f

        /** 拎着时身子往回坠的劲、和手之间的阻尼：约 0.55 秒弹一个来回，两三下停。 */
        private const val PULL = 130f
        private const val DRAG = 5.5f

        /** 蹬多久；手的加速度（像素每秒方）过了多少算使劲晃。 */
        private const val KICK_SECONDS = 0.9f
        private const val SHAKE = 45_000f

        /** 头顶在画布里的高度，拎得再高也算抓在这里。 */
        private const val HEAD = 0.12f

        /** 跳到 [t]（0..1）时离地几成：抛物线，两头着地。 */
        fun hopArc(t: Float): Float = (4f * t * (1f - t)).coerceIn(0f, 1f)
    }
}

/**
 * 松手后飞到边上的一程（像素）：带着松手时的速度出发，不先停一下；到的时候还有余速，由扒住边的那根弹簧接着用
 * （见 [arrival]）。甩得越慢越像跳过去，甩得快就是一条直线。
 */
class PidaiFlight(private val from: Offset, private val to: Offset, velocity: Offset, hop: Float) {
    private val span = to - from
    private val speed = velocity.getDistance()

    val seconds: Float = (span.getDistance() / speed.coerceAtLeast(CRUISE)).coerceIn(MIN_SECONDS, MAX_SECONDS)

    /** 起步的斜率不超过全程的 3 倍、也不往回：再大三次曲线就会冲过头再折返。 */
    private val start = Offset(slope(velocity.x, span.x), slope(velocity.y, span.y))
    private val rise = (hop * (1f - speed / FAST)).coerceAtLeast(0f)

    /** 到边上那一刻横向还剩多快（像素每秒）。 */
    val arrival: Float = END * span.x / seconds

    /** 飞到 [t]（0..1）时在哪。 */
    fun at(t: Float): Offset = Offset(
        hermite(from.x, to.x, start.x, END * span.x, t),
        hermite(from.y, to.y, start.y, 0f, t) - rise * PidaiMotion.hopArc(t),
    )

    private fun slope(velocity: Float, span: Float): Float {
        val m = velocity * seconds
        return if (span >= 0f) m.coerceIn(0f, 3f * span) else m.coerceIn(3f * span, 0f)
    }

    private fun hermite(a: Float, b: Float, m0: Float, m1: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * a + (t3 - 2 * t2 + t) * m0 + (3 * t2 - 2 * t3) * b + (t3 - t2) * m1
    }

    private companion object {
        /** 慢慢松手时按这个速度飞；快过 [FAST] 就不再往上跳。 */
        const val CRUISE = 1_600f
        const val FAST = 4_000f
        const val MIN_SECONDS = 0.24f
        const val MAX_SECONDS = 0.5f

        /** 到达时的斜率：还留着平均速度的这么多。 */
        const val END = 0.7f
    }
}
