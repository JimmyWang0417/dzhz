package com.xjtu.toolbox.agent

import com.xjtu.toolbox.ui.overlay.elementAnchor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.xjtu.toolbox.ui.glass.GlassBarAccessory
import com.xjtu.toolbox.ui.glass.LocalGlassBarAccessory
import com.xjtu.toolbox.ui.glass.coui.CouiBackdrop
import com.xjtu.toolbox.ui.glass.coui.CouiGlassOrb
import com.xjtu.toolbox.ui.glass.coui.couiEffectsSupported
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.xjtu.toolbox.shell.ShellBarAccessoryForm
import com.xjtu.toolbox.shell.mobileOrbDiameter
import com.xjtu.toolbox.ui.glass.GLASS_BAR_HEIGHT
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 底栏右边那颗小岱球（#557）：点一下打开小岱，按住说话、松手发，往上滑取消。
 *
 * 玻璃底栏旁它是一块真玻璃，主体由底栏和胶囊一起画（[LocalGlassBarAccessory]），按住说话时朝胶囊靠过去、
 * 两块融成一体；子页上给了 [backdrop] 就是同一种玻璃的独立圆（[CouiGlassOrb]）；悬浮胶囊旁、经典风格和
 * Android 15 以下拿不到采样或跑不了材质，是一颗带受光的实心圆盘；经典底栏里是最右那一格，侧栏里放在
 * 最底下，都不画圆盘。主体平时没有颜色，颜色只跟着状态出现（见 [rememberOrbBody]）。
 * 按住时球上方浮出一枚胶囊：在听画实时波形，滑到取消区变红「松手取消」，转写中是三点跳动。
 *
 * @param shown 0..1 的在场程度（首页搜索打开时收起），只在绘制阶段读。
 * @param backdrop 球底下那层页面的采样源；底栏旁的球不用给。
 */
@Composable
internal fun PidaiOrb(
    form: ShellBarAccessoryForm,
    voice: AgentVoiceInput?,
    onTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: (cancel: Boolean) -> Unit,
    onBoundsChange: (Rect) -> Unit,
    modifier: Modifier = Modifier,
    shown: () -> Float = { 1f },
    backdrop: CouiBackdrop? = null,
    /**
     * 整颗球的淡出（悬浮球滚动时缩到边上变淡）。玻璃与投影交给浮层渲染器按这个透明度画（着色器里算，不经离屏图），
     * 球面上的表情、光晕各自淡——都在圆里面，单独淡裁不到。不要在外面套图层透明度：
     * 半透明时整层会画进一张矩形离屏图，投影被裁在矩形边上，贴边时露出一道硬边。
     */
    fade: () -> Float = { 1f },
    /**
     * 底栏那颗球的元素锚点（见 `ElementAnchor`）：子页上的悬浮球接手时这颗整颗藏起、同一帧换手（#952）。
     * 玻璃是浮层渲染器画的、不在这颗球的图层里，所以玻璃的透明度也读锚点的「藏着」，不只是外层图层。
     */
    anchor: com.xjtu.toolbox.ui.overlay.ElementAnchor? = null,
) {
    val style = pidaiNavAppearance()
    val gaze = rememberPidaiGaze()
    val haptics = LocalHapticFeedback.current
    var armed by remember { mutableStateOf(false) }
    // 语音是全局一份，底栏球和子页悬浮球都看得到：只有被按住的那颗显示胶囊和波纹
    var mine by remember { mutableStateOf(false) }
    val voicePhase = voice?.phase ?: VoicePhase.IDLE
    LaunchedEffect(voicePhase) { if (voicePhase == VoicePhase.IDLE) mine = false }
    val phase = if (mine) voicePhase else VoicePhase.IDLE
    val barGlass = LocalGlassBarAccessory.current
    val ownGlass = remember { GlassBarAccessory() }.takeIf { barGlass == null && backdrop != null && couiEffectsSupported }
    val glass = barGlass ?: ownGlass
    val disc = glass == null && (form == ShellBarAccessoryForm.GLASS || form == ShellBarAccessoryForm.FLOATING)
    val excited = ProactiveBubbleHost.message != null
    val thinking = AgentThinkingHost.isThinking
    var pressed by remember { mutableStateOf(false) }
    val body = rememberOrbBody(phase, armed, pressed, thinking, excited) { voice?.level ?: 0f }
    val currentShown by rememberUpdatedState(shown)
    val currentFade by rememberUpdatedState(fade)
    if (glass != null) {
        DisposableEffect(glass, body) {
            glass.pull = body.pull
            glass.scale = { body.scale() * (0.6f + 0.4f * currentShown()) }
            glass.alpha = { if (anchor?.hidden == true) 0f else currentShown() * currentFade() }
            onDispose {}
        }
    }

    Box(
        modifier
            .then(if (anchor != null) Modifier.elementAnchor(anchor) else Modifier)
            .onGloballyPositioned { onBoundsChange(it.boundsInRoot()) }
            // 只看不吃：手势归里面的小岱，这里只为了让玻璃跟着按下去
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    pressed = true
                    waitForUpOrCancellation(PointerEventPass.Initial)
                    pressed = false
                }
            }
            .then(
                when (form) {
                    // 不能 fillMaxHeight：底栏的高度没封顶，会把整条栏撑成整屏
                    ShellBarAccessoryForm.CLASSIC -> Modifier.padding(horizontal = 14.dp)
                    ShellBarAccessoryForm.RAIL -> Modifier.padding(top = 12.dp, bottom = 16.dp)
                    else -> Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        // 带投影的两种主体（玻璃、圆盘）放在下面那层整体缩放 / 变淡外面，各自按 shown 画（#992）：
        // 投影画在主体边界外，套进半透明的整层就会被那张离屏图裁成矩形。玻璃的 scale / alpha 已经乘了 shown
        if (ownGlass != null && backdrop != null) CouiGlassOrb(backdrop, ownGlass, Modifier.size(GLASS_BAR_HEIGHT))
        if (disc) OrbDisc(body, fade = { currentShown() * currentFade() }, scale = { 0.6f + 0.4f * currentShown() })
        // 其余（表情、光晕、声波纹、星标）都在球的圆里面，整层变淡裁不到
        Box(
            Modifier.graphicsLayer {
                val k = currentShown()
                alpha = k
                scaleX = 0.6f + 0.4f * k
                scaleY = 0.6f + 0.4f * k
            },
            contentAlignment = Alignment.Center,
        ) {
        // 没有圆盘的两种栏：声波纹画在小岱后面
        if (phase != VoicePhase.IDLE && glass == null && !disc) {
            VoiceRipples(phase, level = { voice?.level ?: 0f }, color = MiuixTheme.colorScheme.primary, modifier = Modifier.size(46.dp))
        }
        if (glass != null || disc) OrbGlow(body, fade = { currentFade() })
        PidaiNavButton(
            onClick = onTap,
            excited = excited,
            thinking = thinking,
            diameter = form.mobileOrbDiameter,
            paper = MiuixTheme.colorScheme.surface,
            ink = style.ink,
            cast = style.cast,
            shape = style.shape,
            gaze = gaze.look,
            voicePhase = phase,
            voiceLevel = { voice?.level ?: 0f },
            onHoldStart = {
                armed = false
                mine = true
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onHoldStart()
            },
            onHoldMove = { now ->
                armed = now
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            },
            onHoldEnd = { cancel ->
                armed = false
                onHoldEnd(cancel)
                // 没开起来（缺 Key、没授权）就不算这颗的
                if (voicePhase == VoicePhase.IDLE) mine = false
            },
            modifier = Modifier.then(gaze.track).graphicsLayer { alpha = currentFade() },
        )
        // 这一页点开先出专属面板（不是对话）：球的右上角挂一颗小星标
        val marked = com.xjtu.toolbox.ui.components.PidaiPageContext.panel() != null && phase == VoicePhase.IDLE
        val mark by animateFloatAsState(if (marked) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 420f), label = "panelMark")
        if (mark > 0.01f) PanelMark(Modifier.offset(x = 14.dp, y = (-14).dp).graphicsLayer { scaleX = mark; scaleY = mark; alpha = mark.coerceAtMost(1f) })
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

/** 球右上角那颗小星标：主色小圆、白星，外圈一道底色描边和球分开。 */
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

/** 球的主体此刻怎么动、里面亮什么（[glow] 由 [OrbGlow] 画）；三样都只在绘制阶段读。 */
private class OrbBody(val pull: () -> Float, val scale: () -> Float, val glow: DrawScope.() -> Unit)

/**
 * 主体跟着状态走：平时无色；有提醒时底下漫上来一层呼吸的主色；思考 / 转写时一团光在里面绕圈；
 * 在听时边缘随音量亮起、整颗朝底栏胶囊靠过去；滑到取消区整体变红。新气泡冒出来的那一下球先鼓一口。
 */
@Composable
private fun rememberOrbBody(
    phase: VoicePhase,
    armed: Boolean,
    pressed: Boolean,
    thinking: Boolean,
    excited: Boolean,
    level: () -> Float,
): OrbBody {
    val hue = animateColorAsState(if (armed) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary, tween(160), label = "orbHue")
    val energy = animateFloatAsState(
        when {
            phase != VoicePhase.IDLE -> 1f
            thinking -> 0.85f
            excited -> 0.6f
            else -> 0f
        },
        tween(320), label = "orbEnergy",
    )
    val flowing = thinking || phase == VoicePhase.TRANSCRIBING
    val flow = animateFloatAsState(if (flowing) 1f else 0f, tween(320), label = "orbFlow")
    val pull = animateFloatAsState(if (phase == VoicePhase.RECORDING) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = 260f), label = "orbPull")
    val press = animateFloatAsState(if (pressed) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = 500f), label = "orbPress")
    val puff = remember { Animatable(0f) }
    val bubble = ProactiveBubbleHost.message?.id
    LaunchedEffect(bubble) {
        if (bubble == null) return@LaunchedEffect
        puff.snapTo(1f)
        puff.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = 300f))
    }
    // 上着色才转，平时不挂循环
    val loop by rememberUpdatedState(if (phase != VoicePhase.IDLE || thinking || excited) com.xjtu.toolbox.ui.components.rememberLoopPhase(2400) else null)
    val listening by rememberUpdatedState(phase == VoicePhase.RECORDING)
    val currentLevel by rememberUpdatedState(level)
    return remember {
        OrbBody(
            pull = { pull.value.coerceAtLeast(0f) },
            scale = { 1f - 0.07f * press.value + 0.1f * puff.value + if (listening) 0.05f * currentLevel() else 0f },
            glow = glow@{
                val k = energy.value
                if (k < 0.004f) return@glow
                val color = hue.value
                val r = size.minDimension / 2
                val t = loop?.value ?: 0f
                val volume = if (listening) currentLevel().coerceIn(0f, 1f) else 0f
                drawRect(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        1f to color.copy(alpha = k * (0.1f + 0.1f * com.xjtu.toolbox.ui.components.breath(t))),
                    ),
                )
                drawCircle(
                    Brush.radialGradient(0.5f to Color.Transparent, 1f to color.copy(alpha = k * (0.2f + 0.55f * volume)), center = center, radius = r),
                    radius = r,
                )
                val f = flow.value
                if (f > 0.004f) {
                    val angle = t * 2f * Math.PI.toFloat()
                    val at = center + Offset(kotlin.math.cos(angle), kotlin.math.sin(angle)) * (r * 0.5f)
                    drawCircle(
                        Brush.radialGradient(listOf(color.copy(alpha = 0.45f * f * k), Color.Transparent), center = at, radius = r * 0.85f),
                        radius = r * 0.85f,
                        center = at,
                    )
                }
            },
        )
    }
}

/**
 * 主体里的状态光，盖在玻璃 / 圆盘上面、小岱下面。自己占一层：亮着的时候每帧只重画这一小块，
 * 不牵连底栏那边的采样和模糊。
 */
@Composable
private fun OrbGlow(body: OrbBody, fade: () -> Float = { 1f }) {
    Box(
        Modifier
            .size(GLASS_BAR_HEIGHT)
            .graphicsLayer {
                alpha = fade()
                val k = body.scale()
                scaleX = k
                scaleY = k
                shape = CircleShape
                clip = true
            }
            .drawBehind { body.glow(this) },
    )
}

/**
 * 拿不到页面采样时的圆盘（悬浮胶囊旁、子页上）：和悬浮胶囊同一种底色，上亮下暗，一圈上亮下收的受光边，
 * 投影是中性的。不透明，所以不随页面变色。
 */
@Composable
private fun OrbDisc(body: OrbBody, fade: () -> Float = { 1f }, scale: () -> Float = { 1f }) {
    val base = MiuixTheme.colorScheme.surfaceContainerHigh
    val dark = base.luminance() < 0.5f
    Box(
        Modifier
            .size(GLASS_BAR_HEIGHT)
            // 透明度、缩放和投影放在同一层：阴影由父层画在这层外面、按这层的透明度一起淡。
            // 分成「外层设透明度 + 里层出投影」两层的话，半透明时外层整层离屏，投影被裁在圆盘的方框上（#992）
            .graphicsLayer {
                alpha = fade()
                val k = body.scale() * scale()
                scaleX = k
                scaleY = k
                shadowElevation = 10.dp.toPx()
                shape = CircleShape
                clip = true
                ambientShadowColor = Color.Black.copy(alpha = 0.5f)
                spotShadowColor = Color.Black.copy(alpha = 0.6f)
            }
            .drawBehind {
                drawRect(base)
                drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = if (dark) 0.1f else 0.6f), 0.55f to Color.Transparent))
                drawRect(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = if (dark) 0.24f else 0.07f)))
                val stroke = 1.dp.toPx()
                drawCircle(
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.3f else 0.95f), Color.White.copy(alpha = 0.04f))),
                    radius = size.minDimension / 2 - stroke / 2,
                    style = Stroke(stroke),
                )
            },
    )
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
            System.arraycopy(history, 1, history, 0, WAVE_BARS - 1)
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
                    Text("正在转成文字…", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurface)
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
                            val shape = 0.55f + 0.45f * kotlin.math.sin(Math.PI * (i + 0.5) / WAVE_BARS).toFloat()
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
 * 没有圆盘时（经典底栏、侧栏）小岱外面的声波纹：在听时三圈往外扩，音量越大扩得越远越亮，贴着还有一圈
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
