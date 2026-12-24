package com.xjtu.toolbox.ui.components

import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.asComposeShader
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.ui.glass.coui.couiEffectsSupported
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 首页头卡的「像素」背景：useplanes CTA 的 dither 着色器。
 * 黑 / 深蓝 / 浅蓝三色按 interleaved gradient noise 落在细像素格上，配色与算法照搬站点。
 */
@Composable
fun HeroPixelBackground(modifier: Modifier = Modifier, animated: Boolean = true) {
    val shader = if (couiEffectsSupported) rememberPixelShader() else null
    if (shader == null) return CpuHeroPixelBackground(modifier)
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    val running = animated && LocalPageVisible.current.value && !LocalPageSettling.current.value && !LocalReducedEffects.current &&
        lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && com.xjtu.toolbox.nav.SystemMotion.scale > 0f
    val seconds = remember { mutableFloatStateOf(0f) }
    if (running) {
        LaunchedEffect(Unit) {
            var last = TimeSource.Monotonic.markNow()
            while (true) {
                androidx.compose.ui.util.trace("xjtu:loop:heroPixel") {
                    // 按系统动画时长缩放推进（见 SystemMotion）
                    seconds.floatValue += last.elapsedNow().inWholeMicroseconds / 1_000_000f * com.xjtu.toolbox.nav.SystemMotion.loopRate
                    last = TimeSource.Monotonic.markNow()
                }
                delay(PIXEL_FRAME_MS)
            }
        }
    }
    RuntimePixel(shader, modifier) { seconds.floatValue }
}

/** 像素背景上承托白字的暗色罩。 */
val HeroPixelScrim: Brush = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.22f),
    0.5f to Color.Black.copy(alpha = 0.12f),
    1f to Color.Black.copy(alpha = 0.40f),
)

private const val PIXEL_FRAME_MS = 33L

/** 站点 dither shader 的 AGSL 版；坐标从 Compose 左上角起算，其余逐行照搬。 */
private const val PIXEL_AGSL = """
uniform float2 size;
uniform float time;
uniform float seed;
uniform float crease;
uniform float speed;
uniform float cell;
uniform float3 c0;
uniform float3 c1;
uniform float3 c2;

float2 hash2(float2 p) {
    p = float2(dot(p, float2(127.1, 311.7)), dot(p, float2(269.5, 183.3)));
    return fract(sin(p) * 43758.5453);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    float a = dot(hash2(i) - 0.5, f);
    float b = dot(hash2(i + float2(1.0, 0.0)) - 0.5, f - float2(1.0, 0.0));
    float c = dot(hash2(i + float2(0.0, 1.0)) - 0.5, f - float2(0.0, 1.0));
    float d = dot(hash2(i + float2(1.0, 1.0)) - 0.5, f - float2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y) * 2.0;
}

float fbm(float2 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 4; i++) {
        v += a * noise(p);
        p = p * 2.02 + 7.3;
        a *= 0.5;
    }
    return v;
}

float ign(float2 px) {
    return fract(52.9829189 * fract(0.06711056 * px.x + 0.00583715 * px.y));
}

half4 main(float2 fragCoord) {
    // 站点用左下角原点；翻一下 y，渐变和像素格方向才一致。
    float2 gl = float2(fragCoord.x, size.y - fragCoord.y);
    float2 ci = floor(gl / cell);
    float2 uv = ((ci + 0.5) * cell) / size;
    float2 p = (uv - 0.5) * float2(size.x / size.y, 1.0) * 1.6 + seed;
    float t = time * 0.12 * speed;
    float2 q = float2(fbm(p + t), fbm(p + float2(3.1, 1.7) - t));
    float f = fbm(p + 2.2 * q);
    float k = smoothstep(-0.45, 0.55, f + 0.3 * uv.y - 0.1) * (1.0 + 0.3 * crease) - 0.15 * crease;
    float s = clamp(k, 0.0, 1.0) * 2.0;
    float lvl = floor(s) + step(ign(ci), fract(s));
    float3 col = c0;
    if (lvl >= 0.5) col = c1;
    if (lvl >= 1.5) col = c2;
    return half4(half3(col), half(1.0));
}
"""

@Composable
internal fun rememberPixelShader(): RuntimeShader? = remember {
    runCatching { RuntimeShader(PIXEL_AGSL) }
        .onFailure { Log.w("HeroPixel", "像素头图着色器编译失败，退回静止画面", it) }
        .getOrNull()
}

@Composable
internal fun RuntimePixel(shader: RuntimeShader, modifier: Modifier, seconds: () -> Float) {
    val cell = with(LocalDensity.current) { 1.dp.toPx() }
    Box(
        modifier
            .fillMaxSize()
            .then(liquidShaderFrameRate ?: Modifier)
            // 离屏缓存成一块位图：首页滚动时直接平移这块图，不必每帧把逐像素着色器整块重跑（LiquidBackground 同理）
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithCache {
                shader.setFloatUniform("size", size.width, size.height)
                shader.setFloatUniform("seed", 3.7f)
                shader.setFloatUniform("crease", 1f)
                shader.setFloatUniform("speed", 1f)
                shader.setFloatUniform("cell", cell)
                shader.setFloatUniform("c0", 0f, 0f, 0f)
                shader.setFloatUniform("c1", 0.1137f, 0.3059f, 0.8471f)
                shader.setFloatUniform("c2", 0.5765f, 0.7725f, 0.9922f)
                onDrawBehind {
                    shader.setFloatUniform("time", seconds())
                    // Skiko 在 makeShader 时快照 uniform，必须先更新时间
                    drawRect(ShaderBrush(shader.asComposeShader()))
                }
            },
    )
}

/** 没有显卡加速时用同一套算法逐格渲染成一张静止的位图。 */
@Composable
internal fun CpuHeroPixelBackground(modifier: Modifier) {
    val cell = with(LocalDensity.current) { 1.dp.toPx() }
    Box(
        modifier.fillMaxSize().drawWithCache {
            val cols = ceil(size.width / cell).toInt().coerceAtLeast(1)
            val rows = ceil(size.height / cell).toInt().coerceAtLeast(1)
            val bitmap = ImageBitmap(cols, rows)
            val bitmapCanvas = Canvas(bitmap)
            val paint = Paint()
            for (y in 0 until rows) {
                // 站点着色器用的是左下角原点，这里按同样的方向取格子，渐变方向才对。
                val ciY = rows - 1 - y
                val uvY = (ciY + 0.5f) / rows
                for (x in 0 until cols) {
                    val uvX = (x + 0.5f) / cols
                    paint.color = pixelColor(pixelLevel(uvX, uvY, cols, rows, x, ciY))
                    bitmapCanvas.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, paint)
                }
            }
            onDrawBehind {
                drawImage(
                    image = bitmap,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    filterQuality = FilterQuality.None,
                )
            }
        },
    )
}

private const val SEED = 3.7f
private const val CREASE = 1f
private const val PIXEL_TIME = 0f
private val PIXEL_DARK = Color(0xFF000000)
private val PIXEL_MID = Color(0xFF1D4ED8)
private val PIXEL_LIGHT = Color(0xFF93C5FD)

private fun pixelColor(level: Float): Color = when {
    level < 0.5f -> PIXEL_DARK
    level < 1.5f -> PIXEL_MID
    else -> PIXEL_LIGHT
}

private fun pixelLevel(uvX: Float, uvY: Float, cols: Int, rows: Int, ciX: Int, ciY: Int): Float {
    val aspect = cols.toFloat() / rows
    val px = (uvX - 0.5f) * aspect * 1.6f + SEED
    val py = (uvY - 0.5f) * 1.6f + SEED
    val t = PIXEL_TIME * 0.12f
    val qx = fbm(px + t, py + t)
    val qy = fbm(px + 3.1f - t, py + 1.7f - t)
    val f = fbm(px + 2.2f * qx, py + 2.2f * qy)
    val k = smoothstep(-0.45f, 0.55f, f + 0.3f * uvY - 0.1f) * (1f + 0.3f * CREASE) - 0.15f * CREASE
    val s = k.coerceIn(0f, 1f) * 2f
    return floor(s) + if (ign(ciX, ciY) < (s - floor(s))) 1f else 0f
}

private fun hashX(x: Int, y: Int): Float =
    fract(sin(x * 127.1f + y * 311.7f) * 43758.5453f)

private fun hashY(x: Int, y: Int): Float =
    fract(sin(x * 269.5f + y * 183.3f) * 43758.5453f)

private fun noise(x: Float, y: Float): Float {
    val ix = floor(x).toInt()
    val iy = floor(y).toInt()
    val fx = x - ix
    val fy = y - iy
    val ux = fx * fx * (3f - 2f * fx)
    val uy = fy * fy * (3f - 2f * fy)
    val a = (hashX(ix, iy) - 0.5f) * fx + (hashY(ix, iy) - 0.5f) * fy
    val b = (hashX(ix + 1, iy) - 0.5f) * (fx - 1f) + (hashY(ix + 1, iy) - 0.5f) * fy
    val c = (hashX(ix, iy + 1) - 0.5f) * fx + (hashY(ix, iy + 1) - 0.5f) * (fy - 1f)
    val d = (hashX(ix + 1, iy + 1) - 0.5f) * (fx - 1f) + (hashY(ix + 1, iy + 1) - 0.5f) * (fy - 1f)
    return mix(mix(a, b, ux), mix(c, d, ux), uy) * 2f
}

private fun fbm(x: Float, y: Float): Float {
    var value = 0f
    var amplitude = 0.5f
    var px = x
    var py = y
    repeat(4) {
        value += amplitude * noise(px, py)
        px = px * 2.02f + 7.3f
        py = py * 2.02f + 7.3f
        amplitude *= 0.5f
    }
    return value
}

private fun ign(x: Int, y: Int): Float =
    fract(52.9829189f * fract(0.06711056f * x + 0.00583715f * y))

private fun fract(value: Float): Float = value - floor(value)

private fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
