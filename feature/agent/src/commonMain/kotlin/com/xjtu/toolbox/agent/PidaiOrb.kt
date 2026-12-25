package com.xjtu.toolbox.agent

import com.xjtu.toolbox.ui.effect.StreamingText
import com.xjtu.toolbox.ui.overlay.elementAnchor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.layout.fillMaxSize
import com.xjtu.toolbox.ui.components.LocalPageSettling
import com.xjtu.toolbox.ui.components.LocalPageVisible
import kotlin.math.roundToInt

/**
 * 小岱本人（#557）：站在底栏上沿，或扒在子页的屏幕边上，身后没有圆盘。点一下打开小岱，按住说话、松手发，
 * 往上滑取消。闲着时隔一阵会在栏上踱个来回；姿势、摇晃、压扁都由 [motion] 给。
 *
 * 按住时头顶浮出一枚胶囊：在听画实时波形，滑到取消区变红「松手取消」，转写中是三点跳动。
 *
 * @param shown 0..1 的在场程度（首页搜索打开时收起），只在绘制阶段读。
 */
@Composable
fun PidaiOrb(
    /** null = 这一端没有语音，按多久都是点。 */
    voice: AgentVoiceInput?,
    onTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: (cancel: Boolean) -> Unit,
    onBoundsChange: (Rect) -> Unit,
    modifier: Modifier = Modifier,
    /** 放在侧栏最底下，不是站在栏的上沿。 */
    inRail: Boolean = false,
    shown: () -> Float = { 1f },
    /** 整只的淡出（子页滚动时缩到边上变淡）。 */
    fade: () -> Float = { 1f },
    /** 底栏那只的元素锚点（见 `ElementAnchor`）：子页上的那只接手时这只整只藏起、同一帧换手（#952）。 */
    anchor: com.xjtu.toolbox.ui.overlay.ElementAnchor? = null,
    motion: PidaiMotion = remember { PidaiMotion() },
    /** 闲着时踱步。侧栏里没有地方走，扒在边上的也不走。 */
    strolls: Boolean = false,
    /** 额外歪多少度，扒在边上时用。 */
    lean: () -> Float = { 0f },
    /** 腾空几成，跳着换地方时用。 */
    air: () -> Float = { 0f },
    /** 见 [PidaiNavButton]。 */
    onPokeAt: (Offset) -> Unit = {},
    onCombo: () -> Unit = {},
    nudge: Int = 0,
) {
    val style = pidaiNavAppearance()
    val plain = PidaiAppearanceHost.plain
    motion.glide = (style.cast as? com.xjtu.toolbox.agent.bot.cast.RigCast)?.glides == true
    val gaze = rememberPidaiGaze()
    val haptics = LocalHapticFeedback.current
    var armed by remember { mutableStateOf(false) }
    // 语音是全局一份，底栏那只和子页那只都看得到：只有被按住的那只显示胶囊和波纹
    var mine by remember { mutableStateOf(false) }
    val voicePhase = voice?.phase ?: VoicePhase.IDLE
    LaunchedEffect(voicePhase) { if (voicePhase == VoicePhase.IDLE) mine = false }
    val phase = if (mine) voicePhase else VoicePhase.IDLE
    val bubble = ProactiveBubbleHost.message?.id
    val excited = bubble != null
    val thinking = AgentThinkingHost.isThinking
    val currentShown by rememberUpdatedState(shown)
    val currentFade by rememberUpdatedState(fade)
    val currentLean by rememberUpdatedState(lean)
    val currentAir by rememberUpdatedState(air)

    // 新气泡冒出来的那一下蹦一下
    LaunchedEffect(bubble) { if (bubble != null && !plain) motion.land() }
    val density = LocalDensity.current
    val visible = LocalPageVisible.current.value && !LocalPageSettling.current.value
    val idle = strolls && visible && !plain && !excited && !thinking && voicePhase == VoicePhase.IDLE
    // 踱到一半换成侧栏（平板转屏）：侧栏里没地方走，直接站回原位
    LaunchedEffect(inRail) { if (inRail) motion.resetWalk() }
    LaunchedEffect(idle) {
        if (!idle) return@LaunchedEffect
        val stride = with(density) { STRIDE.toPx() }
        delay(STROLL_SETTLE_MS)
        motion.walkHome(stride)
        while (true) {
            delay((STROLL_GAP_MIN_MS..STROLL_GAP_MAX_MS).random())
            motion.stroll(STROLL_STEPS.random(), stride)
        }
    }

    val figure = remember(plain, style.cast, style.shape) { if (plain) PLAIN_FIGURE else figureOf(style) }
    // 脚底在占的方块里的高度：站在栏上时按它对齐，落地以它为支点
    val feetInBox = 0.5f + figure.feet / PERCH_BOX
    val sink = PERCH_BOX * (1f - feetInBox)
    Box(
        modifier
            .offset { IntOffset(motion.walkX.roundToInt(), 0) }
            // 报出去的位置和身子总差同样的一截（下面的 [sink]）：侧栏那只和别处那只换手时才对得上
            .then(if (inRail) Modifier.padding(top = 12.dp, bottom = 16.dp).offset(y = -sink) else Modifier)
            .then(if (anchor != null) Modifier.elementAnchor(anchor) else Modifier)
            .onGloballyPositioned { onBoundsChange(it.boundsInRoot()) }
            .offset(y = sink)
            .size(PERCH_BOX),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val k = currentShown()
                alpha = k * currentFade()
                scaleX = 0.6f + 0.4f * k
                scaleY = 0.6f + 0.4f * k
            },
            contentAlignment = Alignment.Center,
        ) {
            // 声波纹画在小岱后面，滑到取消区变红
            if (phase != VoicePhase.IDLE) {
                val hue = if (armed) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary
                VoiceRipples(phase, level = { voice?.level ?: 0f }, color = hue, modifier = Modifier.size(FIGURE_WIDTH + 8.dp))
            }
            PidaiNavButton(
                onClick = onTap,
                onPokeAt = onPokeAt,
                onCombo = onCombo,
                nudge = nudge,
                excited = excited,
                thinking = thinking,
                diameter = figure.diameter,
                paper = MiuixTheme.colorScheme.surface,
                ink = style.ink,
                cast = style.cast,
                shape = style.shape,
                gaze = gaze.look,
                stance = motion.stance,
                aim = { motion.aim },
                gait = { motion.gait },
                outline = MiuixTheme.colorScheme.surface,
                voicePhase = phase,
                voiceLevel = { voice?.level ?: 0f },
                onHoldStart = if (voice == null) null else {
                    {
                        armed = false
                        mine = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onHoldStart()
                    }
                },
                onHoldMove = { now ->
                    armed = now
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                onHoldEnd = { cancel ->
                    armed = false
                    onHoldEnd(cancel)
                    // 没开起来（缺 Key、没授权）就不算这只的
                    if (voicePhase == VoicePhase.IDLE) mine = false
                },
                modifier = Modifier.fillMaxSize().then(gaze.track).graphicsLayer {
                    with(motion) { pose(feetInBox, FIGURE_WIDTH.toPx(), currentLean(), currentAir()) }
                },
            )
            // 这一页点开先出专属面板（不是对话）：头顶挂一颗小星标
            val marked = com.xjtu.toolbox.ui.components.PidaiPageContext.panel() != null && phase == VoicePhase.IDLE
            val mark by animateFloatAsState(if (marked) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 420f), label = "panelMark")
            if (mark > 0.01f) {
                // 扒在右边时右半身在屏幕外，星标挂到露着的左边
                val side = if (motion.edge > 0f) -1 else 1
                PanelMark(Modifier.offset(x = (18 * side).dp, y = (-20).dp).graphicsLayer { scaleX = mark; scaleY = mark; alpha = mark.coerceAtMost(1f) })
            }
            if (phase != VoicePhase.IDLE) {
                // 弹窗比胶囊大一圈：投影画在这圈留白里，不然会被弹窗边界齐齐切断
                val bleed = with(LocalDensity.current) { VoiceCapsuleBleed.roundToPx() }
                Popup(
                    popupPositionProvider = remember(bleed) { AboveAnchor(bleed) },
                    properties = PopupProperties(focusable = false, clippingEnabled = false),
                ) {
                    Box(Modifier.padding(VoiceCapsuleBleed)) {
                        VoiceCapsule(phase = phase, armed = armed, level = { voice?.level ?: 0f })
                    }
                }
            }
        }
    }
}

/** 小岱占的方块，也是可以点的范围。 */
val PERCH_BOX = 60.dp

/** 身子看得见的宽度。 */
private val FIGURE_WIDTH = 48.dp

/** 画布画多大（[diameter]），脚底在中心下面多少（[feet]）。 */
private class Figure(val diameter: Dp, val feet: Dp)

private val PLAIN_FIGURE = Figure(40.dp, 20.dp)

/** 经典小岱的形状有宽有窄，按看得见的宽度统一成 [FIGURE_WIDTH]；脚底取轮廓的最低点。 */
private fun figureOf(style: PidaiNavStyle): Figure {
    val cast = style.cast
    if (cast != null) return Figure(CAST_CANVAS, CAST_CANVAS * (cast.floor / (2 * SKETCH_HALF)).toFloat())
    val radii = style.shape
    fun reach(axis: (Double) -> Double) =
        radii?.indices?.maxOf { radii[it] * axis(it * 2 * kotlin.math.PI / radii.size) } ?: 1.0
    val half = 100 * maxOf(reach { kotlin.math.cos(it) }, reach { -kotlin.math.cos(it) })
    val unit = FIGURE_WIDTH / 2 / half.toFloat()
    return Figure(unit * (2 * SKETCH_HALF).toFloat(), unit * (100 * reach { kotlin.math.sin(it) }).toFloat())
}

/** 角色的画布：比能点的范围大一圈，蹦跳和头顶的东西画在余量里。 */
private val CAST_CANVAS = 72.dp

/** 画布半边长（引擎单位），与 BloubBotIcon、CastIcon 的缩放一致。 */
private const val SKETCH_HALF = 122.0

/** 踱步的步幅、一趟走几步。最远一百多 dp，最窄的手机上也不会走出底栏。 */
private val STRIDE = 11.dp
private val STROLL_STEPS = 5..11

/** 刚闲下来先站一会儿；两次踱步之间隔多久。 */
private const val STROLL_SETTLE_MS = 1_500L
private const val STROLL_GAP_MIN_MS = 18_000L
private const val STROLL_GAP_MAX_MS = 40_000L

/** 小岱头顶那颗小星标：主色小圆、白星，外圈一道底色描边和身体分开。 */
@Composable
private fun PanelMark(modifier: Modifier) {
    val primary = MiuixTheme.colorScheme.primary
    Box(
        modifier
            .size(16.dp)
            .border(1.5.dp, MiuixTheme.colorScheme.surface, androidx.compose.foundation.shape.CircleShape)
            .padding(1.5.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(primary),
        contentAlignment = Alignment.Center,
    ) {
        top.yukonga.miuix.kmp.basic.Icon(
            androidx.compose.material.icons.Icons.Filled.AutoAwesome,
            contentDescription = "这一页有小岱面板",
            tint = androidx.compose.ui.graphics.Color.White,
            modifier = Modifier.size(9.dp),
        )
    }
}

/** 语音胶囊四周给投影留的余量。 */
private val VoiceCapsuleBleed = 28.dp

/** 浮在球上方：水平居中于球，但胶囊本体夹在屏幕左右 4% 以内（球贴着右边）。[bleed] 是内容四周的投影留白，不算进定位。 */
private class AboveAnchor(private val bleed: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val margin = (windowSize.width * 0.04f).toInt() - bleed
        val x = (anchorBounds.center.x - popupContentSize.width / 2)
            .coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
        val y = anchorBounds.top - popupContentSize.height + bleed - (anchorBounds.height * 0.25f).toInt()
        return IntOffset(x, y.coerceAtLeast(-bleed))
    }
}

/** 按住说话时的胶囊：在听 = 波形 + 「正在听，上滑取消」；取消区 = 红色「松手取消」；转写 = 三点跳动。 */
@Composable
private fun VoiceCapsule(phase: VoicePhase, armed: Boolean, level: () -> Float) {
    val accent = MiuixTheme.colorScheme.primary
    val danger = MiuixTheme.colorScheme.error
    val tint by animateColorAsState(if (armed) danger else accent, tween(160), label = "voiceTint")
    // 最近一段的音量，画成从右往左滚的波形
    val history = remember { FloatArray(WAVE_BARS) }
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(phase) {
        if (phase != VoicePhase.RECORDING) return@LaunchedEffect
        history.fill(0f)
        while (true) {
            history.copyInto(history, 0, 1, WAVE_BARS)
            history[WAVE_BARS - 1] = level()
            frame++
            delay(55)
        }
    }
    Column(
        Modifier
            .shadow(12.dp, RoundedCornerShape(22.dp))
            .clip(RoundedCornerShape(22.dp))
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AnimatedContent(
            targetState = phase == VoicePhase.TRANSCRIBING,
            transitionSpec = { (fadeIn(tween(180)) + scaleIn(initialScale = 0.9f)) togetherWith (fadeOut(tween(120)) + scaleOut(targetScale = 0.9f)) },
            label = "voiceCapsule",
        ) { transcribing ->
            if (transcribing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TranscribingDots(accent)
                    StreamingText("正在转成文字…", style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.Medium), color = MiuixTheme.colorScheme.onSurface)
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Canvas(Modifier.width(168.dp).height(30.dp)) {
                        // 读一下帧号：波形每 55ms 往左滚一格时重画
                        if (frame < 0) return@Canvas
                        val gap = size.width / WAVE_BARS
                        val w = gap * 0.55f
                        for (i in 0 until WAVE_BARS) {
                            // 中间高两边低一点，没声音时留一条细线
                            val shape = 0.55f + 0.45f * kotlin.math.sin(kotlin.math.PI * (i + 0.5) / WAVE_BARS).toFloat()
                            val h = (size.height * (0.12f + 0.88f * history[i] * shape)).coerceAtLeast(3f)
                            drawRoundRect(
                                color = tint.copy(alpha = 0.35f + 0.65f * (i + 1f) / WAVE_BARS),
                                topLeft = Offset(i * gap + (gap - w) / 2, (size.height - h) / 2),
                                size = Size(w, h),
                                cornerRadius = CornerRadius(w / 2, w / 2),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (armed) "松手取消" else "正在听，上滑取消",
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = FontWeight.Medium,
                        color = if (armed) danger else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

/**
 * 按住说话时小岱身后的声波纹：在听时三圈往外扩，音量越大扩得越远越亮，贴着还有一圈
 * 跟着音量鼓起的光晕；转写中换成一段弧绕着转。画在小岱后面，不裁剪，波纹可以漫出底栏。
 */
@Composable
private fun VoiceRipples(phase: VoicePhase, level: () -> Float, color: Color, modifier: Modifier) {
    val loop = rememberInfiniteTransition(label = "voiceRipple")
    val wave by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "wave")
    val spin by loop.animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "spin")
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(240)) }
    Canvas(modifier) {
        val r0 = size.minDimension / 2
        val k = appear.value
        if (phase == VoicePhase.RECORDING) {
            val v = level().coerceIn(0f, 1f)
            drawCircle(color, r0 * (1.04f + 0.16f * v), alpha = k * (0.16f + 0.24f * v))
            for (i in 0 until 3) {
                val p = (wave + i / 3f) % 1f
                drawCircle(
                    color,
                    radius = r0 * (1.05f + p * (0.3f + 0.5f * v)),
                    alpha = k * (1f - p) * (0.3f + 0.6f * v),
                    style = Stroke(width = (2f + 2f * v).dp.toPx()),
                )
            }
        } else {
            val r = r0 + 5.dp.toPx()
            drawCircle(color, r, alpha = k * 0.14f, style = Stroke(width = 3.dp.toPx()))
            drawArc(
                color,
                startAngle = spin,
                sweepAngle = 110f,
                useCenter = false,
                topLeft = Offset(center.x - r, center.y - r),
                size = Size(2 * r, 2 * r),
                alpha = k,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
private fun TranscribingDots(color: androidx.compose.ui.graphics.Color) {
    val phase = com.xjtu.toolbox.ui.components.rememberLoopPhase(900)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        for (k in 0..2) {
            Box(
                Modifier
                    .size(7.dp)
                    .graphicsLayer { alpha = com.xjtu.toolbox.ui.components.breath(phase.value, low = 0.25f, offset = k * 0.18f) }
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

private const val WAVE_BARS = 24
