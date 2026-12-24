package com.xjtu.toolbox.agent.bot.cast

import com.xjtu.toolbox.agent.bot.Easings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Clawd：Anthropic 的橙色小方块，形象归 Anthropic。这里全是自己摆的方块，没有取用现成素材。
 * 身体 11×7 格，两只手、四条腿、两只竖条黑眼睛，没有嘴，情绪全靠蹦、挥手和眼睛：
 * - 微动：高兴得连蹦三下，双手乱挥，四周闪星星；
 * - 思考：原地急得直跺脚，头顶一个问号；
 * - 提醒：吓得弹起来，举着手左右张望；
 * - 被戳：一巴掌拍成饼，弹回来气得发抖冒烟；
 * - 彩蛋：翻两圈，落地晃悠，头顶一圈星星；
 * - 倾听：眯着眼跟着晃，头顶几根音量条；转写：抱着电脑狂敲，急得冒汗；
 * - 踱步：四条腿倒腾；被拎起：像螃蟹那样两只钳子轮着飞快地举起、伸出去，腿也往外伸；探头：隔几秒冲你挥挥手。
 */
object Clawd : CastCharacter("clawd", "Clawd") {
    override val microSec = 1.6
    override val pokeSec = 1.0
    override val comboSec = 2.4

    /** 一格多大。 */
    private const val U = 13.0

    override val floor = 70.0

    /** 身体中心离脚底几格。 */
    private const val MID = 5.5

    private const val BODY = 0xFFDE886D
    private const val INK = 0xFF000000
    private const val RED = 0xFFF0364B
    private const val STAR = 0xFFFFB300
    private const val DROP = 0xFF40A9F0
    private const val SCREEN = 0xFF7C8798
    private const val KEYS = 0xFF4A5160
    private const val STEAM = 0xFFA9B2C0
    private const val WHITE = 0xFFFFFFFF

    /** 以 (x, y) 为中心、以格为单位的方块。 */
    private fun Sketch.box(x: Double, y: Double, w: Double, h: Double, color: Long, alpha: Double = 1.0) {
        val l = (x - w / 2) * U
        val t = (y - h / 2) * U
        val r = (x + w / 2) * U
        val b = (y + h / 2) * U
        moveTo(l, t)
        lineTo(r, t)
        lineTo(r, b)
        lineTo(l, b)
        close()
        fill(color, alpha)
    }

    /** 一次蹦跳里 z（0..1）时刻离地多高 0..1：先蹲、再腾空、落地。 */
    private fun air(z: Double) = if (z < 0.2 || z > 0.78) 0.0 else sin(PI * (z - 0.2) / 0.58)

    /** 同一次蹦跳的压扁：起跳前、落地时蹲，腾空时抻长。 */
    private fun crouch(z: Double) = window(z, 0.0, 0.14, 0.2, 0.3) + window(z, 0.7, 0.82, 0.86, 1.0) - 0.45 * window(z, 0.28, 0.4, 0.5, 0.7)

    override fun draw(s: Sketch, p: CastPose) {
        val think = p.amt(Act.THINK); val tt = p.t(Act.THINK)
        val alert = p.amt(Act.ALERT); val ta = p.t(Act.ALERT)
        val tm = p.t(Act.MICRO); val micro = p.amt(Act.MICRO) * window(tm, 0.0, 0.08, 1.45, 1.6)
        val tp = p.t(Act.POKE); val poke = p.amt(Act.POKE) * (1 - ss(ramp(tp, 0.88, 1.0)))
        val tc = p.t(Act.COMBO); val combo = p.amt(Act.COMBO) * (1 - ss(ramp(tc, 2.2, 2.4)))
        val listen = p.amt(Act.LISTEN); val tl = p.t(Act.LISTEN)
        val scribe = p.amt(Act.TRANSCRIBE); val ts = p.t(Act.TRANSCRIBE)
        val walk = p.amt(Act.WALK)
        val fight = p.amt(Act.STRUGGLE); val tf = p.t(Act.STRUGGLE)
        // 挣扎：两只钳子轮着飞快地举，举到头就伸出去，放下时收回来；越挣越没劲。一拎就发力，不等淡入；身子不晃
        val vigor = (fight * 3).coerceAtMost(1.0) * (1 - 0.25 * ramp(tf, 0.2, 0.9))
        val clawL = vigor * reach(tf / CLAW)
        val clawR = vigor * reach(tf / CLAW + 0.5)
        val peek = p.amt(Act.PEEK); val tk = p.t(Act.PEEK) % 7.0

        val hop = (tm % HOP) / HOP
        val jolt = (ta % 0.5) / 0.5
        // 被拍成饼：压到底停一下，弹回来抖
        val slam = poke * window(tp, 0.0, 0.05, 0.2, 0.32)
        val rage = poke * window(tp, 0.42, 0.5, 0.85, 0.95)
        // 彩蛋：翻两圈（到 0.8 秒），落地晃悠
        val flip = Easings.easeInOutCubic(ramp(tc, 0.05, 0.8))
        val flying = combo * bump(ramp(tc, 0.05, 0.8))
        val daze = combo * window(tc, 0.85, 1.0, 2.0, 2.3)

        val hopUp = micro * air(hop) * 2.4 + alert * air(jolt) * 1.1 + flying * 1.2
        // 一步里抬脚多高：两对腿轮流，单数步抬一对、双数步抬另一对
        val beat = p.gait.toInt()
        val swing = bump((p.gait - beat - 0.18) / 0.64)
        val step = if (beat % 2 == 0) swing else -swing
        val stamp = sin(tt * 22)
        val lift = hopUp + walk * 0.3 * swing + think * 0.15 * abs(stamp)
        val flat = micro * 0.2 * crouch(hop) + alert * 0.16 * crouch(jolt) + 0.58 * slam -
            0.16 * poke * wobble(tp - 0.3, 18.0, 7.0) + combo * 0.35 * window(tc, 0.76, 0.84, 0.88, 1.0) +
            listen * (0.05 + 0.07 * p.voice) * abs(sin(tl * 6)) - 0.05 * maxOf(clawL, clawR) + 0.012 * p.breath * (1 - fight)
        val tilt = listen * 7 * sin(tl * 3) + walk * 4 * step + think * 3 * sin(tt * 3) + daze * 8 * sin((tc - 0.85) * 9)
        val shake = rage * 0.4 * sin(tp * 75)

        // 手抬多高（度），0 = 平伸
        val wave = peek * window(tk, 2.0, 2.3, 3.7, 4.0)
        val armL = micro * (58 + 24 * sin(tm * 38)) + alert * (66 + 16 * sin(ta * 42)) + listen * 30 * sin(tl * 3) -
            scribe * (24 + 18 * sin(ts * 47)) + rage * -28 + flying * 60 - daze * 25 + walk * 16 * step +
            fight * 8 + 66 * clawL + wave * (55 + 25 * sin(tk * 14))
        val armR = micro * (58 - 24 * sin(tm * 38)) + alert * (66 - 16 * sin(ta * 42)) - listen * 30 * sin(tl * 3) -
            scribe * (24 - 18 * sin(ts * 47)) + rage * -28 + flying * 60 - daze * 25 - walk * 16 * step +
            think * (62 + 10 * sin(tt * 25)) + fight * 8 + 66 * clawR + wave * (55 + 25 * sin(tk * 14))

        // 表情三选一：开心「^ ^」、挤眼「> <」、平时两根竖条。方块画风不做渐变，过半就换
        val squint = maxOf(slam, rage, flying, fight * window(tf % 1.2, 0.0, 0.05, 0.8, 0.85))
        val happy = maxOf(micro, listen)
        val glance = alert * (if ((ta % 0.8) < 0.4) -1.3 else 1.3)
        val lookX = p.lookX * 1.2 * (1 - alert) + glance + daze * 1.3 * sin((tc - 0.85) * 13) + think * 0.9 * sin(tt * 2.2)
        val lookY = p.lookY * 0.8 - think * 0.9 - alert * 0.6 + scribe * 0.4 + daze * 0.8 * cos((tc - 0.85) * 13) - peek * 0.2 - fight * 0.7

        s.group {
            translate(shake * U, floor - lift * U)
            // 翻跟头绕身体中心转
            translate(0.0, -MID * U)
            rotate(720 * flip * combo.let { if (it > 0) 1.0 else 0.0 })
            translate(0.0, MID * U)
            scale(1 + 0.45 * flat, 1 - flat)

            for (i in 0..3) {
                val odd = if (i % 2 == 0) 1.0 else -1.0
                val up = walk * 0.9 * max(0.0, odd * step) + think * 0.7 * max(0.0, odd * stamp)
                // 挣扎时对角的钳子和腿一起伸：伸长，并且往外撇
                val stretch = if (odd > 0) clawR else clawL
                box(LEGS[i] + (if (LEGS[i] < 0) -0.9 else 0.9) * stretch, -1.4 - up + 0.6 * stretch, 1.0, 2.8 + 1.2 * stretch, BODY)
            }
            translate(0.0, -MID * U)
            rotate(tilt)
            arm(-1.0, armL, scribe, clawL)
            arm(1.0, armR, scribe, clawR)
            box(0.0, 0.0, 11.0, 7.0, BODY)
            when {
                squint > 0.5 -> for (q in SIDES) {
                    box(q * 3.5, -1.5, 1.0, 1.0, INK)
                    box(q * 2.5, -0.5, 1.0, 1.0, INK)
                    box(q * 3.5, 0.5, 1.0, 1.0, INK)
                }
                happy > 0.5 -> for (q in SIDES) {
                    box(q * 3 - 1, 0.0, 1.0, 1.0, INK)
                    box(q * 3.0, -1.0, 1.0, 1.0, INK)
                    box(q * 3 + 1, 0.0, 1.0, 1.0, INK)
                }
                else -> for (i in 0..1) {
                    val open = max(0.12, p.eye[i] * (1 - 0.45 * scribe))
                    box(SIDES[i] * 3 + lookX, -0.5 + lookY, 1.0 + 0.2 * alert, 2.0 * open, INK)
                }
            }
            if (scribe > 0.01) {
                box(0.0, 4.4, 7.0, 0.6, KEYS, scribe)
                box(0.0, 3.0, 5.0, 2.4, SCREEN, scribe)
                box(0.0, 3.0, 0.9, 0.7, WHITE, scribe)
            }
            if (daze > 0.01) for (i in 0..3) {
                val a = tc * 7 + i * PI / 2
                sparkle(4.2 * cos(a), -5.0 + 0.7 * sin(a), 0.6, STAR, daze)
            }
        }

        // 不跟着身体转的东西
        s.group {
            translate(0.0, floor)
            if (micro > 0.01) for (i in 0..3) {
                val a = micro * window(tm - 0.1 - i * 0.34, 0.0, 0.06, 0.28, 0.36)
                sparkle(SPARK_X[i], SPARK_Y[i], 0.7, STAR, a)
            }
            if (alert > 0.01) {
                val top = -11.2 - 0.8 * air(jolt)
                box(0.0, top - 0.6, 1.0, 2.2, RED, alert)
                box(0.0, top + 1.4, 1.0, 0.9, RED, alert)
            }
            if (think > 0.01) {
                val y = -11.6 + 0.3 * sin(tt * 6)
                box(4.4, y - 1.6, 1.6, 0.8, DROP, think)
                box(5.6, y - 0.8, 0.8, 0.8, DROP, think)
                box(4.8, y, 0.8, 0.8, DROP, think)
                box(4.8, y + 1.6, 0.8, 0.8, DROP, think)
            }
            if (listen > 0.01) for (i in 0..4) {
                val h = 0.5 + 2.4 * p.voice * (0.55 + 0.45 * sin(tl * 13 + i * 1.9))
                box((i - 2) * 1.5, -10.2 - h / 2, 0.8, h, DROP, listen)
            }
            for (q in SIDES) {
                // 生气冒烟
                val puff = ramp(tp, 0.42, 0.92)
                val a = rage * (1 - puff)
                box(q * (6.8 + 1.2 * puff), -8.4 - 0.8 * puff, 1.0, 1.0, STEAM, a)
                box(q * (7.6 + 1.0 * puff), -7.6 - 0.4 * puff, 0.8, 0.8, STEAM, a)
                // 飙汗
                val sweat = max(scribe, fight)
                if (sweat > 0.01) for (k in 0..1) {
                    val u = ((if (fight > scribe) tf else ts) * 2.2 + k * 0.5 + (if (q > 0) 0.25 else 0.0)) % 1.0
                    box(q * (5.8 + 2.4 * u), -9.0 - 2.0 * u + 2.6 * u * u, 0.6, 1.0, DROP, sweat * bump(u))
                }
            }
        }
    }

    /** 第 [turn] 圈里钳子举到几成（0..1）：猛地举上去伸直，停一下，很快收回来。 */
    private fun reach(turn: Double): Double = window(turn % 1.0, 0.0, 0.3, 0.5, 0.85)

    /** 一只手：从肩膀伸出去，[raise] 度往上抬；敲键盘时往中间收；挣扎时像螃蟹举钳子，边举边伸长，伸到头顶上面。 */
    private fun Sketch.arm(side: Double, raise: Double, typing: Double, claws: Double) = group {
        translate(side * (5.3 - 1.6 * typing) * U, (0.5 + 1.8 * typing - 2.6 * claws) * U)
        rotate(-side * raise)
        box(side * (1.0 + 1.0 * claws), 0.0, 2.2 + 2.0 * claws, 2.0, BODY)
    }

    /** 四个小方块摆成的星星。 */
    private fun Sketch.sparkle(x: Double, y: Double, size: Double, color: Long, alpha: Double) {
        if (alpha < 0.01) return
        box(x, y - size, size, size, color, alpha)
        box(x - size, y, size, size, color, alpha)
        box(x + size, y, size, size, color, alpha)
        box(x, y + size, size, size, color, alpha)
    }

    /** 蹦一下多久：1.6 秒正好三下。 */
    private const val HOP = 1.6 / 3

    /** 一只钳子举一次多久；两只错开半拍，看着是每秒六七下。 */
    private const val CLAW = 0.3
    private val SIDES = doubleArrayOf(-1.0, 1.0)
    private val LEGS = doubleArrayOf(-4.0, -2.0, 2.0, 4.0)
    private val SPARK_X = doubleArrayOf(-7.0, 7.2, -7.6, 7.4)
    private val SPARK_Y = doubleArrayOf(-11.0, -11.6, -4.0, -6.0)
}
