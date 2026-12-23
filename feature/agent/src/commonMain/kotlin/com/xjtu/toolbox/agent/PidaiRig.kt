package com.xjtu.toolbox.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.exp

/**
 * 外部骨骼角色的接入层（#1121）：角色由素材文件里的状态机驱动，App 只往里写属性。
 *
 * 渲染器由各端按角色 id 注入 [PidaiRigHost]，默认为空。加载好之前、加载失败或缺属性时显示角色自己的静态图；
 * 这一端没有渲染器时 [BloubBotIcon] 画经典小岱。公共代码不依赖任何具体运行时。
 */
object PidaiRigHost {
    var renderers by mutableStateOf<Map<String, PidaiRigRenderer>>(emptyMap())
}

/** 一种外部角色的画法。 */
interface PidaiRigRenderer {
    /**
     * 第一帧画出来后调一次 [onReady]，在那之前调用方会一直显示 [Still]；素材不可用时调 [onFailed]，
     * 之后调用方不再组合它。
     */
    @Composable
    fun Render(inputs: PidaiRigInputs, modifier: Modifier, onReady: () -> Unit, onFailed: () -> Unit)

    /** 待命姿势的静态图，和动起来时同一个取景。缩略图也用它。 */
    @Composable
    fun Still(modifier: Modifier)
}

/** [BloubBotIcon] 收到的实时状态。函数型的几项不是 State，只能在帧循环里读。 */
class PidaiRigInputs(
    val beat: () -> PidaiBeat,
    val gaze: () -> Offset?,
    val glance: () -> PidaiGlance?,
    val pokeSerial: () -> Int,
    val kickSerial: () -> Int,
    val voiceLevel: () -> Float,
    /** 姿势自己看的方向，没有 [gaze] 和 [glance] 时才用。 */
    val aim: () -> Offset? = { null },
)

/** 素材必须提供的属性。改这里要同步改 `tools/pidai-rive/make_riv.py` 和素材。 */
object PidaiRigContract {
    enum class Kind { NUMBER, TRIGGER }

    /** 节拍编号，见 [code]。 */
    const val BEAT = "beat"

    /** 视线，-1..1，右、下为正。 */
    const val GAZE_X = "gazeX"
    const val GAZE_Y = "gazeY"

    /** 倾听时的音量，0..1；其他节拍为 0。 */
    const val VOICE = "voice"

    /** 每戳一下触发一次，连戳要能重播。 */
    const val POKE = "poke"

    /** 彩蛋播放中又被戳。 */
    const val KICK = "kick"

    /** 待命和探头时眨眼。由 App 定时触发，待命姿势本身应当静止，状态机才能停帧。 */
    const val BLINK = "blink"

    /** 踱步往哪边走、扒在哪边：右 1、左 -1。左右姿势不一样的角色才用，素材里可以没有。 */
    const val SIDE = "side"

    val properties: Map<String, Kind> = mapOf(
        BEAT to Kind.NUMBER,
        GAZE_X to Kind.NUMBER,
        GAZE_Y to Kind.NUMBER,
        VOICE to Kind.NUMBER,
        POKE to Kind.TRIGGER,
        KICK to Kind.TRIGGER,
        BLINK to Kind.TRIGGER,
    )

    /** 素材里缺少或类型不对的属性；空表示可用。[found] 里认不出的类型传 null。 */
    fun missing(found: Map<String, Kind?>): Set<String> =
        properties.filter { (name, kind) -> found[name] != kind }.keys

    /** 写死编号而不用 ordinal：枚举以后调整顺序，已发布的素材仍然对得上。 */
    fun code(beat: PidaiBeat): Int = when (beat) {
        PidaiBeat.REST -> 0
        PidaiBeat.IDLE -> 1
        PidaiBeat.ALERT -> 2
        PidaiBeat.TAP -> 3
        PidaiBeat.COMET -> 4
        PidaiBeat.THINKING -> 5
        PidaiBeat.LISTEN -> 6
        PidaiBeat.TRANSCRIBE -> 7
        PidaiBeat.WALK -> 8
        PidaiBeat.STRUGGLE -> 9
        PidaiBeat.PEEK -> 10
        PidaiBeat.DANGLE -> 11
    }
}

/** 属性写到哪去。 */
interface PidaiRigSink {
    fun number(name: String, value: Float)
    fun fire(name: String)
}

/**
 * 把小岱的状态翻成属性写入。只在值真的变了时才写：状态机停帧之后，任何一次写入都会把它重新叫醒。
 *
 * 每份素材实例配一个，换实例要新建，这样全部属性会重发一遍。
 */
class PidaiRigDriver(
    private val sink: PidaiRigSink,
    /** 素材有没有 [PidaiRigContract.SIDE]。 */
    private val sided: Boolean = false,
    /** 离下一次眨眼多少秒。 */
    private val blinkGap: () -> Float = { 2.4f + kotlin.random.Random.nextFloat() * 3.2f },
) {
    private var beat: PidaiBeat? = null
    private var side = 0f
    private var gazeX = 0f
    private var gazeY = 0f
    private var voice = 0f
    private var pokes = 0
    private var kicks = 0
    private var glance: Int? = null
    private var glanceLeft = 0f
    private var blinkIn = 0f

    /**
     * 推进 [dt] 秒。返回 true 表示还有属性在变化，下一帧要接着调；false 时可以放慢轮询。
     */
    fun step(dt: Float, inputs: PidaiRigInputs): Boolean {
        val nowBeat = inputs.beat()
        val nowPokes = inputs.pokeSerial()
        val nowKicks = inputs.kickSerial()
        val nowGlance = inputs.glance()
        val first = beat == null
        if (first) {
            // 组合进来之前就发生过的戳和瞟眼不补播
            pokes = nowPokes
            kicks = nowKicks
            glance = nowGlance?.serial
            blinkIn = blinkGap()
            sink.number(PidaiRigContract.GAZE_X, 0f)
            sink.number(PidaiRigContract.GAZE_Y, 0f)
            sink.number(PidaiRigContract.VOICE, 0f)
        }
        // 身子朝哪边只听姿势的，不听视线：视线会被手指引走，走着走着身子就翻过去倒着走了。
        // 踱步时看着前面，扒在边上时总是朝里看、墙在反方向。先于节拍写，一换过去就是对的那一边；其他时候留着不动
        val toward = if (!sided) 0f else when (nowBeat) {
            PidaiBeat.WALK -> inputs.aim()?.x ?: 0f
            PidaiBeat.PEEK -> -(inputs.aim()?.x ?: 0f)
            else -> 0f
        }
        if (toward * side < 0f || toward != 0f && side == 0f) {
            side = if (toward > 0f) 1f else -1f
            sink.number(PidaiRigContract.SIDE, side)
        }
        if (nowBeat != beat) {
            beat = nowBeat
            sink.number(PidaiRigContract.BEAT, PidaiRigContract.code(nowBeat).toFloat())
        }
        if (nowPokes != pokes) {
            pokes = nowPokes
            sink.fire(PidaiRigContract.POKE)
        }
        if (nowKicks != kicks) {
            kicks = nowKicks
            sink.fire(PidaiRigContract.KICK)
        }

        if (nowGlance != null && nowGlance.serial != glance) {
            glance = nowGlance.serial
            glanceLeft = GLANCE_SECONDS.toFloat()
        }
        val target = inputs.gaze() ?: nowGlance?.takeIf { glanceLeft > 0f }?.let { Offset(it.dx, it.dy) } ?: inputs.aim()
        glanceLeft = (glanceLeft - dt).coerceAtLeast(0f)
        val x = follow(gazeX, unit(target?.x), dt, GAZE_TAU)
        val y = follow(gazeY, unit(target?.y), dt, GAZE_TAU)
        val level = if (nowBeat == PidaiBeat.LISTEN) unit(inputs.voiceLevel()).coerceAtLeast(0f) else 0f
        val v = follow(voice, level, dt, VOICE_TAU)
        if (x != gazeX) sink.number(PidaiRigContract.GAZE_X, x)
        if (y != gazeY) sink.number(PidaiRigContract.GAZE_Y, y)
        if (v != voice) sink.number(PidaiRigContract.VOICE, v)
        gazeX = x
        gazeY = y
        voice = v

        if (nowBeat.quiet) {
            blinkIn -= dt
            if (blinkIn <= 0f) {
                blinkIn = blinkGap()
                sink.fire(PidaiRigContract.BLINK)
            }
        }
        return nowBeat == PidaiBeat.LISTEN || x != unit(target?.x) || y != unit(target?.y) || v != level
    }

    /** 原样重写一个属性，让已经停帧的状态机再画一帧，角色的样子不变。 */
    fun repaint() = sink.number(PidaiRigContract.VOICE, voice)

    private fun unit(value: Float?): Float = if (value == null || value.isNaN()) 0f else value.coerceIn(-1f, 1f)

    /** 指数趋近；差得足够小就直接落到目标值，之后不再有写入。 */
    private fun follow(from: Float, to: Float, dt: Float, tau: Float): Float {
        val next = from + (to - from) * (1f - exp(-dt.coerceAtLeast(0f) / tau))
        return if (abs(to - next) < SNAP) to else next
    }

    private companion object {
        const val GAZE_TAU = 0.09f
        const val VOICE_TAU = 0.05f
        const val SNAP = 0.01f
    }
}
