package com.xjtu.toolbox.nav

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.tanh

/**
 * 卡片 ↔ 整页的内容交接：全部按「窗口长到了几成」排，不按时间。
 * 窗口怎么动见 [CardMotion]。
 */
object CardZoom {
    // 卡面始终铺满窗口、跟着窗口一起长大或缩回，和下面的页面交叉淡化。
    // 打开：长到一成就开始露页面，六成时卡面已退完。返回：缩到四成以下卡面才浮出来，到原位时已全是卡片。

    /** 卡面垫的页面底色铺了几成：贴近卡片时没有，只有卡面自己的玻璃，和原处那张对得上。 */
    fun fillAlpha(grown: Float, popping: Boolean = false): Float =
        if (popping) smooth(grown / 0.01f) else smooth(grown / 0.05f)

    /** 页面这一层的透明度：底色铺满之后才垫到下面，之前不能从透明的卡面里透出来。 */
    fun pageAlpha(grown: Float, popping: Boolean = false): Float =
        if (popping) smooth((grown - 0.01f) / 0.03f) else smooth((grown - 0.05f) / 0.04f)

    /** 卡面（连同它的底色）盖在页面上的透明度。 */
    fun veilAlpha(grown: Float, popping: Boolean = false): Float =
        if (popping) 1f - smoother((grown - 0.04f) / 0.34f) else 1f - smoother((grown - 0.1f) / 0.5f)

    /** 按下的压暗还剩几成：打开的头一小段里退掉。 */
    fun pressLeft(grown: Float, popping: Boolean = false): Float =
        if (popping) 0f else 1f - smooth(grown / 0.08f)

    private fun smooth(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 两头比 [smooth] 更缓的过渡。 */
    private fun smoother(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * t * (t * (t * 6f - 15f) + 10f)
    }
}

/**
 * 卡片窗口的运动：中心 X、中心 Y、宽、高各是一根真弹簧（照 MIUI 桌面 / AOSP Launcher3 的 RectFSpringAnim），
 * 按帧步进，带速度。
 *
 * - 目标每帧现给：返回时追的是原卡片此刻的真实位置，首页滚走了它整块跟着走；
 * - 中途换向（打开到一半就返回）从当前位置、带着当前速度折回去，不跳；
 * - 卡住的帧只按一小步算，画面恢复后接着演，不会一下跳到后面去。
 *
 * 打开时位置比大小快：先被抛向屏幕中央，再在路上铺开。返回时大小比位置快：先收成一块，再甩回原位，
 * 落地略过冲再回正。横向走得远时途中往上抬一点，轨迹是一道弧。
 */
class CardMotion(start: Rect) {
    private var cx = start.center.x
    private var cy = start.center.y
    private var w = start.width
    private var h = start.height
    private var vx = 0f
    private var vy = 0f
    private var vw = 0f
    private var vh = 0f

    private var mode = Mode.Open
    private var target = start
    private var lastNanos = Long.MIN_VALUE

    // 这一程出发时离目标多远（带方向）：算弧线抬多高、哪一侧算冲过头
    private var spanX = 0f
    private var spanY = 0f
    private var sideW = 0f
    private var sideH = 0f
    private var spanW = 0f

    enum class Mode { Open, Pop, Held }

    /** 这一帧窗口画在哪。 */
    val rect: Rect
        get() {
            var x = cx
            var y = cy
            var width = w
            var height = h
            if (mode == Mode.Pop) {
                // 冲过头的那一段按卡片自己的大小封顶：行程再长，回弹的量也只和卡片有关
                val drift = minOf(target.width, target.height) * POP_DRIFT
                x = target.center.x + capped(cx - target.center.x, -sign(spanX), drift)
                y = target.center.y + capped(cy - target.center.y, -sign(spanY), drift)
                width = target.width + capped(w - target.width, -sideW, target.width * POP_SQUASH)
                height = target.height + capped(h - target.height, -sideH, target.height * POP_SQUASH)
            }
            // 纵向走到半程时抬得最高，两端落回直线
            if (abs(spanY) > 1f) {
                val along = (1f - (cy - target.center.y) / spanY).coerceIn(0f, 1f)
                y -= abs(spanX) * ARC * 4f * along * (1f - along)
            }
            return Rect(x - width / 2f, y - height / 2f, x + width / 2f, y + height / 2f)
        }

    /** 窗口宽度从 [anchor] 长到 [full] 的几成。 */
    fun grown(anchor: Rect, full: Size): Float {
        val room = full.width - anchor.width
        return if (room <= 1f) 0f else ((rect.width - anchor.width) / room).coerceIn(0f, 1f)
    }

    /** 已经停在目标上了。 */
    val settled: Boolean
        get() = abs(cx - target.center.x) < 0.5f && abs(cy - target.center.y) < 0.5f &&
            abs(w - target.width) < 0.5f && abs(h - target.height) < 0.5f &&
            abs(vx) + abs(vy) + abs(vw) + abs(vh) < 20f

    /**
     * 走到 [nowNanos]。[to] 是此刻的目标，[next] 是这一帧的走法；走法一换（打开改返回、松手）就重新记这一程的起点，
     * 位置和速度原样接着用。
     */
    fun advance(nowNanos: Long, to: Rect, next: Mode) {
        if (lastNanos == Long.MIN_VALUE || next != mode) {
            val first = lastNanos == Long.MIN_VALUE
            mode = next
            spanX = cx - to.center.x
            spanY = cy - to.center.y
            sideW = sign(w - to.width)
            sideH = sign(h - to.height)
            spanW = w - to.width
            // 打开的出手：从静止起步的弹簧第一帧几乎不动，给一个朝目标的初速
            if (first && next == Mode.Open) {
                vx = OPEN_KICK_MOVE * OPEN.x * (to.center.x - cx)
                vy = OPEN_KICK_MOVE * OPEN.y * (to.center.y - cy)
                vw = OPEN_KICK_SIZE * OPEN.w * (to.width - w)
                vh = OPEN_KICK_SIZE * OPEN.h * (to.height - h)
            }
            if (first) lastNanos = nowNanos
        }
        // 返回途中原卡片挪了（首页在滚）：已经收回几成，就跟着挪几成。快落地时整块跟着走，
        // 弹簧只管剩下那点距离，不是等目标跑了再慢半拍去追
        if (mode == Mode.Pop && abs(spanW) > 1f) {
            val follow = 1f - ((w - to.width) / spanW).coerceIn(0f, 1f)
            cx += (to.center.x - target.center.x) * follow
            cy += (to.center.y - target.center.y) * follow
        }
        target = to
        // 卡住的帧只算一小步；再按系统动画时长缩放折算
        var left = SystemMotion.scaled(((nowNanos - lastNanos) / 1e9f).coerceIn(0f, MAX_FRAME_SECONDS))
        lastNanos = nowNanos
        val spec = when (mode) {
            Mode.Open -> OPEN
            Mode.Pop -> POP
            Mode.Held -> HELD
        }
        while (left > 0f) {
            val dt = minOf(left, STEP_SECONDS)
            left -= dt
            vx += (-spec.x * spec.x * (cx - to.center.x) - 2f * spec.dx * spec.x * vx) * dt
            vy += (-spec.y * spec.y * (cy - to.center.y) - 2f * spec.dy * spec.y * vy) * dt
            vw += (-spec.w * spec.w * (w - to.width) - 2f * spec.ds * spec.w * vw) * dt
            vh += (-spec.h * spec.h * (h - to.height) - 2f * spec.ds * spec.h * vh) * dt
            cx += vx * dt
            cy += vy * dt
            w += vw * dt
            h += vh * dt
        }
        // 打开不过冲：到了就停住，不让窗口比屏幕还大
        if (mode == Mode.Open) {
            if ((w - to.width) * sideW < 0f) { w = to.width; vw = 0f }
            if ((h - to.height) * sideH < 0f) { h = to.height; vh = 0f }
        }
    }

    /** 往 [side] 那一侧偏出去的量按 [cap] 软封顶（越过越难再过），另一侧原样。 */
    private fun capped(offset: Float, side: Float, cap: Float): Float {
        val over = offset * side
        return if (over <= 0f || cap <= 0f) offset else side * cap * tanh(over / cap)
    }

    /** 各属性弹簧的角频率（弧度 / 秒）与阻尼比。 */
    private class Spec(val x: Float, val y: Float, val w: Float, val h: Float, val dx: Float, val dy: Float, val ds: Float)

    companion object {
        // 打开：临界阻尼，位置明显领先于大小
        private val OPEN = Spec(x = 28f, y = 21f, w = 18f, h = 16f, dx = 1f, dy = 1f, ds = 1f)

        // 返回：先收小、再落位；纵向阻尼最小，落位时有一下回摆
        private val POP = Spec(x = 18.5f, y = 15.5f, w = 21.5f, h = 21.5f, dx = 0.86f, dy = 0.72f, ds = 0.8f)

        // 手指按着：紧跟
        private val HELD = Spec(x = 45f, y = 45f, w = 45f, h = 45f, dx = 1f, dy = 1f, ds = 1f)

        /** 打开的初速（占 ω 的比例）。位置给得足，是出手那一下。 */
        private const val OPEN_KICK_MOVE = 0.55f
        private const val OPEN_KICK_SIZE = 0.25f

        /** 横向走多远，途中就往上抬起它的这么多。 */
        private const val ARC = 0.16f

        /** 落地时最多缩到原件的 96%，位置最多冲过原位「短边的 6%」。 */
        const val POP_SQUASH = 0.04f
        const val POP_DRIFT = 0.06f

        private const val STEP_SECONDS = 0.004f
        private const val MAX_FRAME_SECONDS = 0.034f
    }
}
