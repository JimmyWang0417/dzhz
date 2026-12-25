// 改写自 Mochi `effect/privacy/`（c3a44e2，Apache-2.0，Copyright 2026 mochi-compose contributors，见 THIRD_PARTY_NOTICES.md）。
// 颗粒的着色器、散开的波前和节奏照原版。
//
// 改动：
//   1. 只有颗粒一种，而且只遮文字：颗粒用文字的颜色，去掉了从原内容取色、毛玻璃和涂抹块。
//   2. 遮住时从头到尾不调用内容的绘制，连取色都没有，截图里没有任何和原数字有关的像素。
//   3. 开关、整页一起揭开、离开页面自动遮回去是我们自己加的。
package com.xjtu.toolbox.ui.effect

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.SharedRuntimeShaders
import com.kyant.backdrop.asComposeShader
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.components.excludeFromPageText
import com.xjtu.toolbox.ui.glass.coui.couiRunsShaders
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 遮的是哪一类，设置里各有一个开关，默认都关。 */
enum class PrivacyKind(internal val key: String) {
    /** 手机号、证件号、学号卡号。 */
    IDENTITY("identity"),

    /** 校园卡余额和成绩。 */
    AMOUNTS("amounts"),
}

object PrivacyVeilPrefs {
    private fun store() = keyValueStore("privacy_veil_prefs")
    private val state = mutableStateMapOf<PrivacyKind, Boolean>()

    fun hides(kind: PrivacyKind): Boolean = state[kind] ?: store().getBoolean(kind.key, false)

    fun setHides(kind: PrivacyKind, value: Boolean) {
        state[kind] = value
        store().putBoolean(kind.key, value)
    }
}

/** 一组一起揭开的敏感内容。 */
@Stable
class PrivacyReveal {
    var shown by mutableStateOf(false)
        internal set
}

private val LocalPrivacyReveal = compositionLocalOf<PrivacyReveal?> { null }

/** 里面的 [PrivateContent] 点一处全部揭开，适合成绩单这种一页很多个数字的。 */
@Composable
fun PrivacyGroup(content: @Composable () -> Unit) {
    val reveal = remember { PrivacyReveal() }
    CoverWhenAway(reveal)
    CompositionLocalProvider(LocalPrivacyReveal provides reveal, content = content)
}

/**
 * 余额、绩点、证件号这类内容：设置里打开 [kind] 对应的开关后先用飘动的颗粒盖住，点一下从手指处散开；离开这一页再遮回去。
 * 没打开时就是 [content] 本身。
 *
 * [label] 是读屏念的名字（「校园卡余额」），遮住时念「校园卡余额，已隐藏」。颗粒用 [color] 的颜色，传文字的颜色。
 */
@Composable
fun PrivateContent(
    kind: PrivacyKind,
    label: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    content: @Composable () -> Unit,
) {
    if (!PrivacyVeilPrefs.hides(kind)) {
        Box(modifier) { content() }
        return
    }
    val group = LocalPrivacyReveal.current
    val reveal = group ?: remember { PrivacyReveal() }.also { CoverWhenAway(it) }
    val hidden = !reveal.shown
    val scope = rememberCoroutineScope()
    val still = remember(scope) { { scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f } }
    val fraction = remember { Animatable(if (hidden) 0f else 1f) }
    var origin by remember { mutableStateOf<Offset?>(null) }
    var time by remember { mutableFloatStateOf(0f) }
    val shader = lightEffectsSupported && !LocalReducedEffects.current
    LaunchedEffect(hidden) {
        // 遮回去比揭开快；临界阻尼，不回弹
        val target = if (hidden) 0f else 1f
        val response = if (hidden) 0.28f else 0.42f
        fraction.animateTo(target, spring(1f, (2f * PI.toFloat() / response).pow(2), visibilityThreshold = 0.001f))
        if (hidden) origin = null
    }
    val covered = hidden || fraction.value < 0.999f
    if (covered && shader && LocalPageVisible.current.value) LaunchedEffect(Unit) {
        if (still()) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            time = (time + ((now - last) / 1e9f).coerceIn(0f, 0.1f)) % 3600f
            last = now
        }
    }
    val ink = color.takeOrElse { MiuixTheme.colorScheme.onSurface }
    val latest by rememberUpdatedState(content)
    // 遮住时不让选字；内容挪进挪出 DisableSelection 时状态不丢
    val body = remember { movableContentOf { latest() } }
    Box(
        modifier
            .excludeFromPageText(hidden)
            .then(
                if (!hidden) Modifier else Modifier
                    .clearAndSetSemantics {
                        contentDescription = "$label，已隐藏"
                        onClick(label = "显示") { reveal.shown = true; true }
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press) origin = event.changes.first().position
                            }
                        }
                    }
                    // 只认轻点，不吃掉按下：外层那一行的长按（成绩多选）照样收得到
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }?.let {
                                it.consume()
                                reveal.shown = true
                            }
                        }
                    }
                    .onKeyEvent {
                        val open = it.type == KeyEventType.KeyUp && (it.key == Key.Enter || it.key == Key.Spacebar)
                        if (open) reveal.shown = true
                        open
                    }
                    .focusable(),
            )
            .drawWithContent {
                val shown = fraction.value
                if (!covered) drawContent()
                else drawVeil(shown, origin ?: Offset(size.width / 2f, size.height / 2f), ink, time, shader)
            },
    ) {
        if (hidden) DisableSelection { body() } else body()
    }
}

/** 离开这一页、切到别的应用就遮回去。 */
@Composable
private fun CoverWhenAway(reveal: PrivacyReveal) {
    val here = LocalPageVisible.current.value && LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(here) { if (!here) reveal.shown = false }
}

private val Feather = 32.dp

private fun ContentDrawScope.drawVeil(shown: Float, origin: Offset, ink: Color, time: Float, shader: Boolean) {
    if (size.minDimension < 1f) return
    val feather = Feather.toPx()
    val runs = shader && drawContext.canvas.couiRunsShaders
    if (!runs) {
        // 跑不动着色器：静止的点，整块淡过去
        if (shown > 0.001f) faded(shown) { drawContent() }
        drawStillGrains(ink, 1f - shown)
        return
    }
    val center = Offset(origin.x.coerceIn(0f, size.width), origin.y.coerceIn(0f, size.height))
    val far = max(
        max(hypot(center.x, center.y), hypot(size.width - center.x, center.y)),
        max(hypot(size.width - center.x, size.height - center.y), hypot(center.x, size.height - center.y)),
    )
    // 完全遮住时半径给负数：整块都是颗粒，内容一个像素都不画
    val radius = if (shown <= 0.001f) -1f else (far + feather * 1.15f) * shown - feather * 0.25f
    val outer = radius + feather * 0.22f
    if (radius > -1f && outer > 0.5f) drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(Offset.Zero, size), Paint())
        drawContent()
        val inner = ((radius - feather * 0.65f) / outer).coerceIn(0f, 0.99f)
        drawRect(
            Brush.radialGradient(0f to Color.Black, inner to Color.Black, 1f to Color.Transparent, center = center, radius = outer),
            blendMode = BlendMode.DstIn,
        )
        canvas.restore()
    }
    val program = SharedRuntimeShaders.obtainRuntimeShader("PrivacyGrains", PrivacyGrainShader)
    val dp = density.coerceAtLeast(1f)
    val area = size.width / dp * (size.height / dp)
    program.setFloatUniform("uWave", center.x, center.y, radius, feather)
    program.setFloatUniform("uParams", time, dp, (area / 2600f).coerceAtLeast(1f).pow(0.11f).coerceAtMost(2.8f))
    program.setFloatUniform("uInk", ink.red, ink.green, ink.blue, ink.alpha)
    drawRect(ShaderBrush(program.asComposeShader()))
}

private inline fun DrawScope.faded(alpha: Float, draw: () -> Unit) = drawIntoCanvas { canvas ->
    canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { this.alpha = alpha })
    draw()
    canvas.restore()
}

/** 位置只由格子算出来，和被遮的内容无关。 */
private fun DrawScope.drawStillGrains(ink: Color, alpha: Float) {
    if (alpha <= 0.002f) return
    val cell = 4.7.dp.toPx()
    val points = ArrayList<Offset>()
    for (row in 0..(size.height / cell).toInt()) for (column in 0..(size.width / cell).toInt()) {
        val seed = row * 73856093 xor column * 19349663
        if ((seed ushr 5) % 100 > 65) continue
        val x = (column + ((seed ushr 9) and 63) / 63f) * cell
        val y = (row + ((seed ushr 17) and 63) / 63f) * cell
        if (x < size.width && y < size.height) points += Offset(x, y)
    }
    drawPoints(points, PointMode.Points, ink, 1.3.dp.toPx(), StrokeCap.Round, alpha = 0.6f * alpha)
}

/** 稀疏点云：每颗慢慢游走、淡入淡出、换位重生；揭开时被波前推散。 */
internal const val PrivacyGrainShader = """
uniform float4 uWave;
uniform float3 uParams;
uniform float4 uInk;

float4 privacyHash42(float2 p) {
    float4 p4 = fract(float4(p.xyxy) * float4(0.1031, 0.1030, 0.0973, 0.1099));
    p4 += dot(p4, p4.wzxy + 33.33);
    return fract((p4.xxyz + p4.yzzw) * p4.zywx);
}

float2 privacyRot(float2 v, float c, float s) {
    return float2(v.x * c - v.y * s, v.x * s + v.y * c);
}

float grainCell(float2 qRot, float2 id, float cell, float dp, float minRadius, float maxRadius,
                float occupancy, float timeSec, float layerSeed, float2 waveRot) {
    float4 hBase = privacyHash42(id + float2(layerSeed, layerSeed * 1.37));
    if (hBase.w > occupancy) return 0.0;
    float lifeDur = 1.60 + hBase.z * 1.20;
    float lifeClock = (timeSec + hBase.x * lifeDur * 3.1 + hBase.y * 1.9) / lifeDur;
    float cycle = floor(lifeClock);
    float lifeFrac = lifeClock - cycle;
    float envelope = smoothstep(0.0, 0.26, lifeFrac) * (1.0 - smoothstep(0.66, 1.0, lifeFrac));
    if (envelope <= 0.004) return 0.0;

    float4 hCycle = privacyHash42(id * 1.73 + float2(cycle * 13.1 + layerSeed, cycle * 7.9));
    float2 spawnOffset = (hCycle.xy - float2(0.5)) * 0.68;
    float angle = hCycle.z * 6.2831853;
    float driftDist = (0.12 + 0.14 * hCycle.w) * (lifeFrac - 0.35);
    float2 position = (id + float2(0.5) + spawnOffset + float2(cos(angle), sin(angle)) * driftDist) * cell;

    float waveMask = 1.0;
    if (uWave.z > -1.0) {
        float2 rel = position - waveRot;
        float dist = length(rel);
        float feather = max(uWave.w, 1.0);
        waveMask = smoothstep(uWave.z - feather * 0.28, uWave.z + feather * 0.88, dist);
        if (waveMask <= 0.003) return 0.0;
        float push = 1.0 - waveMask;
        float2 radialDir = rel / max(dist, 0.5);
        float2 scatter = radialDir + float2(-radialDir.y, radialDir.x) * ((hCycle.w - 0.5) * 0.48);
        position += scatter * (push * push * min(feather * 0.26, cell * 0.22));
    }

    float baseRadius = mix(minRadius, maxRadius, fract(hBase.x * 3.17 + hCycle.w * 1.91));
    float radius = baseRadius * (0.84 + 0.16 * envelope) * (0.52 + 0.48 * waveMask);
    float aa = max(0.42 * dp, 0.50);
    float coverage = 1.0 - smoothstep(max(radius - aa, 0.0), radius + aa, length(qRot - position));
    float tier = fract(hBase.y * 5.71 + hCycle.x * 2.31);
    float tierAlpha = mix(mix(0.30, 0.60, step(0.36, tier)), 0.94, step(0.74, tier));
    return coverage * tierAlpha * envelope * waveMask;
}

float grainLayer(float2 q, float cell, float dp, float minRadius, float maxRadius,
                 float occupancy, float timeSec, float layerSeed, float c, float s) {
    float2 qRot = privacyRot(q, c, s);
    float2 waveRot = privacyRot(uWave.xy, c, s);
    float2 base = floor(qRot / cell - float2(0.5));
    float a = grainCell(qRot, base, cell, dp, minRadius, maxRadius, occupancy, timeSec, layerSeed, waveRot);
    float b = grainCell(qRot, base + float2(1.0, 0.0), cell, dp, minRadius, maxRadius, occupancy, timeSec, layerSeed, waveRot);
    float d = grainCell(qRot, base + float2(0.0, 1.0), cell, dp, minRadius, maxRadius, occupancy, timeSec, layerSeed, waveRot);
    float e = grainCell(qRot, base + float2(1.0, 1.0), cell, dp, minRadius, maxRadius, occupancy, timeSec, layerSeed, waveRot);
    return 1.0 - (1.0 - a) * (1.0 - b) * (1.0 - d) * (1.0 - e);
}

half4 main(float2 fragCoord) {
    float timeSec = uParams.x;
    float dp = max(uParams.y, 1.0);
    float cellScale = max(uParams.z, 1.0);
    float2 q = fragCoord;
    if (uWave.z > -1.0) {
        float2 rel = fragCoord - uWave.xy;
        float dist = length(rel);
        float feather = max(uWave.w, 1.0);
        if (dist < uWave.z - feather * 0.72) return half4(0.0);
        float ahead = 1.0 - smoothstep(uWave.z - feather * 0.36, uWave.z + feather * 0.94, dist);
        q = fragCoord - (rel / max(dist, 1.0)) * (ahead * ahead * feather * 0.40);
    }
    float a = grainLayer(q, 4.7 * dp * cellScale, dp, 0.46 * dp, 0.65 * dp, 0.65, timeSec, 3.7, 1.0, 0.0);
    float b = grainLayer(q, 6.9 * dp * cellScale, dp, 0.54 * dp, 0.74 * dp, 0.55, timeSec + 11.3, 19.3, 0.8290376, 0.5591929);
    float alpha = (1.0 - (1.0 - a) * (1.0 - b)) * uInk.a;
    return half4(half3(uInk.rgb * alpha), half(alpha));
}
"""
