package com.xjtu.toolbox.agent

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import com.xjtu.toolbox.agent.bot.cast.CastCharacter
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.time.TimeSource

/**
 * 底栏正中的小岱按钮。
 *
 * 它现在**也是**一个 tab（点击会把 `selectedTabOrdinal` 切到 `BottomTab.PIDAI`，
 * 有选中态），只是点击时还会顺带触发一句气泡（见 `ProactiveRules.pickOnTap`）。
 * 刻意不复用 NavigationBarItem 的灰度线性图标样式——满色形象 + 中心位 + 会动，
 * 三重差异叠加，用户一眼能认出这是"另一类东西"。
 *
 * 形象移植自 bloub 项目（x.ai 机器人头像的 SVG 复刻，MIT）：一个墨色形状按径向
 * 轮廓在状态间实时形变，两眼是身体上的洞。原 Lottie（Noto 🤖）按帧切段复用状态；
 * bloub 是纯程序动画，状态即状态，映射关系：
 *
 * | 底栏状态 | bloub 状态 | 表现                                       |
 * |---------|-----------|--------------------------------------------|
 * | REST    | 静止 idle | 静圆 + 专注表情，带眨眼与视线漂移               |
 * | IDLE    | wink      | 眨单眼、头微歪，一次性播完                    |
 * | THINKING| 轨道 orbit | 三角翻滚甩出彩色轨道环，整周期循环，生成结束为止     |
 * | ALERT   | notify    | 右上角弹出蓝色通知点并保持，循环直到提醒消失     |
 * | TAP     | poke      | 被按扁、眯眼，弹回来睁眼看你，0.7s            |
 * | COMET   | dizzy     | 连戳 3 下的彩蛋：被戳成陀螺转两圈，停下晕头转向  |
 *
 * 性能上最要紧的一条：底栏常驻，**待命态只有眨眼和视线漂移在动**（渲染器节流到
 * ~30fps），主动全速播动画的只有微动、提醒、被点击三种情况。
 */
@Composable
fun PidaiNavButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** 戳在身上哪儿（-1..1，右、下为正）；站在栏上、扒在边上的那种才报，底栏格子为空。 */
    onPokeAt: ((Offset) -> Unit)? = null,
    /** 连戳三下放彩蛋的那一刻。 */
    onCombo: () -> Unit = {},
    /** 每加一次就当被戳了一下（没有真的点它）：从别处接手过来时把反应接着演完。 */
    nudge: Int = 0,
    diameter: Dp = 40.dp,
    excited: Boolean = false,
    selected: Boolean = false,
    /** Agent 正在思考/生成（AgentThinkingHost.isThinking）：播三点脉冲，直到生成结束。 */
    thinking: Boolean = false,
    /**
     * 整体上移量。经典底栏里邻居的图标压在 64dp 项高的上半部（顶部内边距 8dp + 26dp 图标），
     * 文字在下半部；小岱没有文字，纯居中会显得**整个沉下去**，和一排图标不在一条视觉线上。
     * 上移一点让它的重心回到图标那条线附近，同时仍比邻居大一圈、略微探进文字区。
     */
    liftUp: Dp = 0.dp,
    /**
     * 挖空之后眼洞露出的是真实背景，不再需要靠这个参数告诉 [BloubBotIcon] 底栏是什么颜色；
     * 保留只是为了不改调用方签名（经典栏、浮动栏、玻璃底栏都还在传），内部已不使用。
     */
    paper: Color = MiuixTheme.colorScheme.surface,
    /**
     * 身体墨色。"跟随主题"时应当传底栏前景色（`onSurface`），深色底栏才看得见；
     * 用户选了具体颜色则由调用方换成该色。
     */
    ink: Color = MiuixTheme.colorScheme.onSurface,
    /** 用户选的角色；null = 经典小岱。 */
    cast: CastCharacter? = null,
    /** 经典小岱的形状轮廓；null = 云朵。 */
    shape: DoubleArray? = null,
    /** 眼神：一直盯着的方向与一次性的瞟眼，见 [BloubBotIcon]。 */
    gaze: () -> Offset? = { null },
    glance: PidaiGlance? = null,
    /** 身体给的姿势（见 [PidaiMotion.stance]）：被拎起时压过点击和思考，踱步、探头只在闲着时摆。 */
    stance: PidaiBeat? = null,
    /** 姿势自己看的方向，见 [PidaiMotion.aim]。 */
    aim: () -> Offset? = { null },
    /** 踱步走了几步，见 [PidaiMotion.gait]。 */
    gait: (() -> Float)? = null,
    /** 经典小岱的描边色，见 [BloubBotIcon]；null = 不描边。 */
    outline: Color? = null,
    /** 语音输入此刻在哪一步：录音中画倾听、转写中画转写，压过其余一切节拍。 */
    voicePhase: VoicePhase = VoicePhase.IDLE,
    voiceLevel: () -> Float = { 0f },
    /**
     * 非空 = 支持按住说话（小岱球）：按住超过长按时长开始录，松手结束；按住时往上滑过一段距离
     * 就进入「松手取消」，[onHoldMove] 每次变化报一次。为空（这一端没有语音）时只有点击。
     */
    onHoldStart: (() -> Unit)? = null,
    onHoldMove: (cancelArmed: Boolean) -> Unit = {},
    onHoldEnd: (cancel: Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val bounce = remember { Animatable(1f) }
    val interactionSource = remember { MutableInteractionSource() }
    // 和底栏其余几格同一套按压手感：按住变淡，松手后再接原来的弹一下
    val pressed by interactionSource.collectIsPressedAsState()
    val press by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 1f else 0f,
        tween(if (pressed) 200 else 380, easing = FastOutSlowInEasing),
        label = "pidaiPress",
    )

    // 状态互斥，优先级：点击 > 思考 > 提醒 > 偶发微动 > 待命。
    // 用一个 state 表达而不是多个 boolean，避免出现"既在彩蛋又在思考"的叠加态。
    var beat by remember { mutableStateOf(PidaiBeat.REST) }
    val pokes = remember { PidaiPokes() }
    val currentThinking by rememberUpdatedState(thinking)
    val currentExcited by rememberUpdatedState(excited)
    val poked = beat == PidaiBeat.TAP || beat == PidaiBeat.COMET

    // 思考态跟着生成走：一开始就顶掉提醒和微动；结束回到当时的语境。
    LaunchedEffect(thinking) {
        if (thinking) {
            if (!poked) beat = PidaiBeat.THINKING
        } else if (beat == PidaiBeat.THINKING) {
            beat = if (excited) PidaiBeat.ALERT else PidaiBeat.REST
        }
    }
    // 提醒态跟着 excited 走，但**不允许打断进行中的点击反馈和思考**：点进小岱页的
    // 瞬间气泡常会重新弹出，excited 翻转若直接改写 beat，戳的反应刚开始就被腰斩。
    LaunchedEffect(excited) {
        if (excited) {
            if (!poked && beat != PidaiBeat.THINKING) beat = PidaiBeat.ALERT
        } else if (beat == PidaiBeat.ALERT) beat = PidaiBeat.REST
    }
    // 一次性段落播完自己落回静止。
    //
    // 这里用「按时长 delay」而不是「盯着渲染进度」：进度每帧都变，
    // 拿它当 LaunchedEffect 的 key 会导致协程每帧重启一次，白烧。
    // 段落时长是常量，直接算出来等就行。带上戳的序号：连戳时从最后一下重新计时。
    LaunchedEffect(beat, pokes.serial) {
        val holdMs = beat.holdMs(cast) ?: return@LaunchedEffect
        delay(holdMs)
        beat = when {
            currentThinking -> PidaiBeat.THINKING
            currentExcited -> PidaiBeat.ALERT
            else -> PidaiBeat.REST
        }
    }
    // 偶发微动：只在真正闲着的时候插播，别打断提醒、思考和点击。
    LaunchedEffect(Unit) {
        while (true) {
            delay((25_000L..45_000L).random())
            if (beat == PidaiBeat.REST) beat = PidaiBeat.IDLE
        }
    }

    // 脚下的主色柔光身兼两职：**选中态**给一层淡的（它没有文字标签，不然看不出这个
    // tab 正开着），**有提醒**时给一层浓的。用 drawBehind 画径向渐变而不是加实心圆底：
    // 实心底会把满色的机器人圈死成一颗"按钮"，柔光则是它自己在发亮。
    val glowAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = when {
            excited -> 1f
            selected -> 0.45f
            else -> 0f
        },
        animationSpec = tween(400),
        label = "pidaiGlow",
    )
    val accent = MiuixTheme.colorScheme.primary

    LaunchedEffect(nudge) { if (nudge > 0) beat = pokes.poke(beat) }
    val currentPokeAt by rememberUpdatedState(onPokeAt)
    val tap: () -> Unit = {
        val wild = beat == PidaiBeat.COMET
        beat = pokes.poke(beat)
        if (beat == PidaiBeat.COMET && !wild) onCombo()
        scope.launch {
            // 身体自己会被按扁，外层只轻轻一缩，免得两层缩放叠成一大下
            bounce.snapTo(0.9f)
            bounce.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
        }
        onClick()
    }
    val holdStart by rememberUpdatedState(onHoldStart)
    val holdMove by rememberUpdatedState(onHoldMove)
    val holdEnd by rememberUpdatedState(onHoldEnd)
    val currentTap by rememberUpdatedState(tap)
    // 语音压过一切：录音中画倾听、转写中画转写；其次是被拎着；别的姿势只在闲着时摆
    val shownBeat = when {
        voicePhase == VoicePhase.RECORDING -> PidaiBeat.LISTEN
        voicePhase == VoicePhase.TRANSCRIBING -> PidaiBeat.TRANSCRIBE
        stance == PidaiBeat.STRUGGLE || stance == PidaiBeat.DANGLE -> stance
        stance != null && (beat == PidaiBeat.REST || beat == PidaiBeat.IDLE) -> stance
        else -> beat
    }
    // 开始录时整只「凑过来」一下：放大再落回，告诉你它在听了
    LaunchedEffect(voicePhase) {
        if (voicePhase == VoicePhase.RECORDING) {
            bounce.animateTo(1.12f, tween(160, easing = FastOutSlowInEasing))
            bounce.animateTo(1.05f, tween(260, easing = FastOutSlowInEasing))
        } else if (bounce.value != 1f) {
            bounce.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
        }
    }

    Box(
        modifier = modifier
            .semantics { contentDescription = if (onHoldStart != null) "小岱助手，长按说话" else "小岱助手" }
            .then(
                if (onHoldStart == null && onPokeAt == null) {
                    Modifier.selectable(
                        selected = false,
                        onClick = tap,
                        role = Role.Button,
                        interactionSource = interactionSource,
                        indication = null,
                    )
                } else {
                    // 没有语音的端有键盘和读屏软件要照顾：能聚焦，回车、空格当作点
                    val keys = if (onHoldStart != null) Modifier else Modifier
                        .semantics {
                            role = Role.Button
                            onClick { currentTap(); true }
                        }
                        .onKeyEvent {
                            val hit = it.type == KeyEventType.KeyUp && (it.key == Key.Enter || it.key == Key.Spacebar)
                            if (hit) currentTap()
                            hit
                        }
                        .focusable()
                    keys.pointerInput(Unit) {
                        val cancelPx = 64.dp.toPx()
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val press = androidx.compose.foundation.interaction.PressInteraction.Press(down.position)
                            scope.launch { interactionSource.emit(press) }
                            var finished = false
                            var up: androidx.compose.ui.input.pointer.PointerInputChange? = null
                            // 不支持按住说话时一直等到松手，按多久都是点
                            withTimeoutOrNull(if (holdStart == null) Long.MAX_VALUE / 2 else viewConfiguration.longPressTimeoutMillis) {
                                up = waitForUpOrCancellation()
                                finished = true
                            }
                            if (finished) {
                                scope.launch { interactionSource.emit(androidx.compose.foundation.interaction.PressInteraction.Release(press)) }
                                up?.let {
                                    it.consume()
                                    currentPokeAt?.invoke(Offset(2f * down.position.x / size.width - 1f, 2f * down.position.y / size.height - 1f))
                                    currentTap()
                                }
                                return@awaitEachGesture
                            }
                            // 长按：开始听。按下变淡只管点击，听的时候要看得清，先收掉
                            scope.launch { interactionSource.emit(androidx.compose.foundation.interaction.PressInteraction.Release(press)) }
                            // 之后一直跟着这根手指，松手结束；往上滑过 64dp 进入「松手取消」
                            holdStart?.invoke()
                            var armed = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                val nowArmed = down.position.y - change.position.y > cancelPx
                                if (nowArmed != armed) {
                                    armed = nowArmed
                                    holdMove(armed)
                                }
                                change.consume()
                            }
                            holdEnd(armed)
                        }
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                // 画布可以比能点的范围大
                .requiredSize(diameter)
                .graphicsLayer {
                    scaleX = bounce.value
                    scaleY = bounce.value
                    alpha = 1f - 0.5f * press
                    translationY = -liftUp.toPx()
                }
                .drawBehind {
                    if (glowAlpha <= 0f) return@drawBehind
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accent.copy(alpha = 0.34f * glowAlpha),
                                Color.Transparent,
                            ),
                            center = Offset(size.width / 2f, size.height / 2f),
                            radius = size.minDimension * 0.62f,
                        ),
                        radius = size.minDimension * 0.62f,
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            if (PidaiAppearanceHost.plain) {
                // 朴素图标：不播动画、没有装饰，颜色选择仍然决定圆的底色。
                PlainPidaiIcon(
                    ink = ink,
                    paper = paper,
                    thinking = thinking,
                    diameter = diameter,
                    modifier = Modifier.size(diameter),
                )
            } else {
                // 画布就是 diameter 这么大，四周的余量（通知点、彩带）由引擎自己留
                BloubBotIcon(
                    beat = shownBeat,
                    ink = ink,
                    paper = paper,
                    cast = cast,
                    shape = shape,
                    gaze = gaze,
                    glance = glance,
                    pokeSerial = pokes.serial,
                    kickSerial = pokes.kicks,
                    voiceLevel = voiceLevel,
                    aim = aim,
                    gait = gait,
                    outline = outline,
                    modifier = Modifier.size(diameter),
                )
            }
        }
    }
}

/**
 * 朴素图标：#65 里协作者觉得装饰有点怪，这个开关不砍功能、只是把满色形象换成
 * 一个静态圆 + 静态图标。除了「思考」时的呼吸透明度，不做任何其它动画——
 * 尤其不画三点脉冲（thinking）和 excited 的效果，这些都是"装饰"。
 */
@Composable
private fun PlainPidaiIcon(
    ink: Color,
    paper: Color,
    thinking: Boolean,
    diameter: Dp,
    modifier: Modifier = Modifier,
) {
    // 只在思考态才挂呼吸动画，别让静息态也白跑一个永不停的 InfiniteTransition。
    // 拿 State 本身，只在 graphicsLayer 里读：呼吸期间只改图层透明度，不每帧重组
    val breathAlpha: androidx.compose.runtime.State<Float>? = if (thinking) {
        val infiniteTransition = rememberInfiniteTransition(label = "pidaiPlainBreath")
        infiniteTransition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(700, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pidaiPlainBreathAlpha",
        )
    } else {
        null
    }
    Box(
        modifier = modifier
            .then(if (breathAlpha != null) Modifier.preferredFrameRate(FrameRateCategory.Normal) else Modifier)
            .graphicsLayer { alpha = breathAlpha?.value ?: 1f }
            .background(ink, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Outlined.SmartToy,
            contentDescription = null,
            tint = paper,
            modifier = Modifier.size(diameter * 0.5f),
        )
    }
}


/** 连戳计数：[COMBO_TAPS] 下落在 [COMBO_WINDOW_MS] 内就放彩蛋。 */
class PidaiPokes {
    private val clock = TimeSource.Monotonic.markNow()
    private val at = LongArray(COMBO_TAPS)
    private var count = 0

    /** 每戳一下加一，交给 [BloubBotIcon] 的 pokeSerial 让同一节拍也重播。 */
    var serial by mutableIntStateOf(0)
        private set

    /** 彩蛋播放中又戳的次数，交给 [BloubBotIcon] 的 kickSerial 在彩蛋上叠一次反应。 */
    var kicks by mutableIntStateOf(0)
        private set

    /** 记一次戳，返回这下该播的节拍。彩蛋正在播（[playing] 是 COMET）时不打断、也不重播，只记一下加戳。 */
    fun poke(playing: PidaiBeat? = null): PidaiBeat {
        if (playing == PidaiBeat.COMET) {
            kicks++
            return PidaiBeat.COMET
        }
        val now = clock.elapsedNow().inWholeMilliseconds
        at[count % COMBO_TAPS] = now
        count++
        serial++
        // 写完后 at[count % N] 是最近 N 下里最早的那下
        val combo = count >= COMBO_TAPS && now - at[count % COMBO_TAPS] <= COMBO_WINDOW_MS
        if (!combo) return PidaiBeat.TAP
        count = 0
        return PidaiBeat.COMET
    }
}

private const val COMBO_TAPS = 3
private const val COMBO_WINDOW_MS = 1_200L

/** Mobile shell compatibility wrapper around [PidaiNavButton]. */
@Composable
fun MobilePidaiNavButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    diameter: Dp = 40.dp,
    selected: Boolean = false,
    plain: Boolean = PidaiAppearanceHost.plain,
    cast: CastCharacter? = null,
    shape: DoubleArray? = null,
    ink: Color = MiuixTheme.colorScheme.onSurface,
    gaze: () -> Offset? = { null },
    thinking: Boolean = false,
    voicePhase: VoicePhase = VoicePhase.IDLE,
    voiceLevel: () -> Float = { 0f },
    onHoldStart: (() -> Unit)? = null,
    onHoldMove: (cancelArmed: Boolean) -> Unit = {},
    onHoldEnd: (cancel: Boolean) -> Unit = {},
) {
    @Suppress("UNUSED_VARIABLE")
    val ignoredPlain = plain
    PidaiNavButton(
        onClick = onClick,
        modifier = modifier,
        diameter = diameter,
        selected = selected,
        thinking = thinking,
        ink = ink,
        cast = cast,
        shape = shape,
        gaze = gaze,
        voicePhase = voicePhase,
        voiceLevel = voiceLevel,
        onHoldStart = onHoldStart,
        onHoldMove = onHoldMove,
        onHoldEnd = onHoldEnd,
    )
}
