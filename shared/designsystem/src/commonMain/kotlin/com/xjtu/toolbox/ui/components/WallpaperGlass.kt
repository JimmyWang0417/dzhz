package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onGloballyPositioned
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.movedFrom
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.asComposeShader
import com.kyant.backdrop.isRuntimeShaderSupported
import com.kyant.backdrop.toLinearShader
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * 壁纸卡片的玻璃：背景快照 + 每张卡一趟着色器。
 *
 * 以前每张液态卡是一整条离屏流水线（采样层 → 折射 → 高光层 → 模糊投影），滚动时卡片的采样位置每帧都变，
 * 二十来张卡每帧整套重跑：真机一帧 200 多个渲染批次、每帧重新分配显存，GPU 一帧 20ms，滚动一路掉帧。
 *
 * 首页背景（底色 + 壁纸 + 遮罩）是静止的，所以只在它变的时候抓一次快照：一张清晰的、一张降采样后模糊的。
 * 每张卡直接画一个圆角矩形，着色器同时读这两张图——中间取模糊的、边缘带取清晰的并折射，高光也在同一趟里算。
 * 不开离屏层、不逐卡模糊、不分配显存；卡片一动只重画它自己那块背景（单独一层，不连带卡面文字重录）。
 */

/** 模糊副本的分辨率（背景像素 × 它）：糊过的图本来没有细节，降采样存，取样时双线性放大。 */
private const val FROST_SCALE = 0.25f

/** 背景画完后等这么久再抓：壁纸淡入、连续重画时只抓最后一次。 */
private const val CAPTURE_SETTLE_MS = 120L

/** 抓完后隔这么久补抓一次（壁纸淡入 180ms，留足余量）。 */
private const val CAPTURE_FOLLOW_UP_MS = 450L

/**
 * 壁纸背景的快照与它在页面里的位置。卡片取样的坐标都相对背景层算。
 * 只在 UI 线程读写。
 */
@Stable
class WallpaperGlass {
    /** 背景层的坐标（`onGloballyPositioned` 回填）。 */
    var coordinates: LayoutCoordinates? = null

    /** 模糊快照（按背景层像素对齐，分辨率为 [FROST_SCALE] 倍）。 */
    var frostImage: ImageBitmap? by mutableStateOf(null)
        private set

    /** 着色器里用的模糊图（双线性、边缘夹取）。 */
    var frostShader: Shader? = null
        private set

    val ready: Boolean get() = frostImage != null

    internal val dirty = Channel<Unit>(Channel.CONFLATED)

    /** 背景那一层的录制方式：照常画。单独一份对象，背景层只当采样源、不替内容上屏。 */
    val recordBackground: ContentDrawScope.() -> Unit = { drawContent() }

    /**
     * 背景在绘制阶段重画了：随后抓新快照。挂在采样层的 `onRecorded` 上，不放进 [recordBackground]——
     * 抓快照（`toImageBitmap`）本身会把录制块再执行一遍，放在里面就是抓一次、通知一次、再抓一次，停不下来。
     */
    fun markDirty() {
        dirty.trySend(Unit)
    }

    internal fun publish(frost: ImageBitmap) {
        WallpaperGlassShader.invalidate()
        frostShader = frost.toLinearShader()
        frostImage = frost
    }

    internal fun clear() {
        WallpaperGlassShader.invalidate()
        frostShader = null
        frostImage = null
    }

    /** 卡片本地坐标 → 背景像素的映射（左上角 + 每个本地像素对应几个背景像素），拿不到返回 null。 */
    internal fun mappingOf(card: LayoutCoordinates): GlassMapping? {
        val bg = coordinates?.takeIf { it.isAttached } ?: return null
        if (!card.isAttached) return null
        val w = card.size.width.toFloat()
        val h = card.size.height.toFloat()
        if (w <= 0f || h <= 0f) return null
        return runCatching {
            val p0 = bg.localPositionOf(card, Offset.Zero)
            val p1 = bg.localPositionOf(card, Offset(w, h))
            GlassMapping(p0, Offset((p1.x - p0.x) / w, (p1.y - p0.y) / h))
        }.getOrNull()
    }
}

/** 卡片本地 (x, y) 对应背景像素 `origin + (x, y) × axis`；axis 吸收了卡片所在图层的缩放（按压、编辑态收一圈）。 */
internal data class GlassMapping(val origin: Offset, val axis: Offset) {
    fun movedFrom(other: GlassMapping?): Boolean =
        other == null ||
            abs(origin.x - other.origin.x) > 0.25f || abs(origin.y - other.origin.y) > 0.25f ||
            abs(axis.x - other.axis.x) > 0.0005f || abs(axis.y - other.axis.y) > 0.0005f
}

/** 柔光卡用：把模糊快照里属于这张卡的那一块画上来（调用方负责裁成圆角）。 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFrost(image: ImageBitmap, map: GlassMapping) {
    withTransform({
        // 背景像素 q → 本地 (q − origin) / axis
        scale(1f / map.axis.x, 1f / map.axis.y, pivot = Offset.Zero)
        translate(-map.origin.x, -map.origin.y)
    }) {
        drawImage(
            image,
            dstSize = IntSize((image.width / FROST_SCALE).roundToInt(), (image.height / FROST_SCALE).roundToInt()),
            filterQuality = FilterQuality.Low,
        )
    }
}

/** 有壁纸细节的页面提供的玻璃（背景上没有可透的细节时为 null）。 */
val LocalWallpaperGlass = staticCompositionLocalOf<WallpaperGlass?> { null }

/**
 * 玻璃的快照源：[backgroundLayer] 是背景那一层的录制（`layerBackdrop` 的 `onDraw` 用 [WallpaperGlass.recordBackground]）。
 * [enabled] 为 false（背景没有可透的细节）时不抓、清掉旧快照。
 */
@Composable
fun rememberWallpaperGlass(
    backgroundLayer: GraphicsLayer,
    enabled: Boolean,
    frostRadius: Dp,
): WallpaperGlass {
    val glass = remember { WallpaperGlass() }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val frostLayer = rememberGraphicsLayer()
    LaunchedEffect(glass, backgroundLayer, enabled, frostRadius, density, direction) {
        if (!enabled) {
            glass.clear()
            return@LaunchedEffect
        }
        // 上一次发布的画面的指纹：抓到的和它一样就不再发布
        var published = 0
        /** 抓一次；画面和上次发布的不一样才发布，返回有没有变。 */
        suspend fun capture(): Boolean {
            val clear = runCatching { backgroundLayer.toImageBitmap() }.getOrNull() ?: return false
            if (clear.width <= 0 || clear.height <= 0) return false
            val small = IntSize(
                max(1, (clear.width * FROST_SCALE).roundToInt()),
                max(1, (clear.height * FROST_SCALE).roundToInt()),
            )
            val radius = with(density) { frostRadius.toPx() } * FROST_SCALE
            frostLayer.renderEffect = if (radius > 0f) BlurEffect(radius, radius, TileMode.Clamp) else null
            frostLayer.record(density, direction, small) {
                drawImage(clear, dstSize = small, filterQuality = FilterQuality.Low)
            }
            val frost = runCatching { frostLayer.toImageBitmap() }.getOrNull() ?: return false
            // 缩小后的那张读回来算指纹（很小，读一次不贵）：背景层被重录不等于画面变了，
            // 一样的画面再发布一遍只会让所有读它的地方白重画，重画又可能再触发重录
            val pixels = runCatching { frost.toPixelMap() }.getOrNull()
            val print = pixels?.buffer?.contentHashCode() ?: 0
            if (pixels != null && glass.ready && print == published) return false
            published = print
            androidx.compose.ui.util.trace("xjtu:glass:publish") { glass.publish(frost) }
            return true
        }
        // 连着几轮都没变：背景在被反复重录但画面没动，等稳的时间逐轮加倍（最多 16 倍），不整屏空抓
        var idle = 0
        for (signal in glass.dirty) {
            delay(CAPTURE_SETTLE_MS shl idle.coerceAtMost(4))
            while (glass.dirty.tryReceive().isSuccess) Unit
            var changed = capture()
            // 壁纸有自己的图层：它解码后的淡入只重画那一层，外面这层不重录、不会再通知。
            // 隔一会儿再抓一次，接住这类只在子层里发生的变化
            delay(CAPTURE_FOLLOW_UP_MS)
            // 这期间背景又重画过：放回去，下一轮照常走「等稳 → 抓」；没有就补抓
            if (glass.dirty.tryReceive().isSuccess) glass.dirty.trySend(Unit) else changed = capture() || changed
            idle = if (changed) 0 else idle + 1
        }
    }
    return glass
}

/** 这台设备能不能跑玻璃着色器（Android 13 起）。 */
val wallpaperGlassSupported: Boolean by lazy { isRuntimeShaderSupported() }

/** 全进程一份：每次画之前设好参数再取快照，录下来的是当时那份，几张卡共用不会串。 */
private object WallpaperGlassShader {
    private var shader: GlassProgram? = null
    private var failed = false

    // 背景图层重建、快照失效时，下次绘制重新写入所有参数。
    fun invalidate() { shader?.invalidate() }

    fun obtain(): GlassProgram? {
        if (failed || !wallpaperGlassSupported) return null
        shader?.let { return it }
        return runCatching { GlassProgram(RuntimeShader(WallpaperGlassShaderString)) }
            .onFailure { failed = true }
            .getOrNull()
            ?.also { shader = it }
    }
}

/** 参数属于着色器实例，不能按卡片记：相邻两次绘制很可能是不同的卡。 */
internal class GlassProgram(val shader: RuntimeShader) {
    private var valid = false
    private var lastSize = Size.Zero
    private var lastRadius = 0f
    private var lastOrigin = Offset.Zero
    private var lastAxis = Offset.Zero
    private var lastHeight = 0f
    private var lastAmount = 0f
    private var lastTint = Color.Unspecified
    private var lastRimAlpha = 0f
    private var lastRimWidth = 0f

    fun invalidate() { valid = false }

    fun bind(
        frost: Shader, size: Size, radius: Float, map: GlassMapping, tint: Color, rimAlpha: Float, density: Density,
    ) = with(density) {
        val reset = !valid
        valid = false // 写到一半出错也不能复用
        shader.setInputShader("frost", frost)
        if (reset) {
            shader.setFloatUniform("frostScale", FROST_SCALE)
            shader.setFloatUniform("saturation", GLASS_SATURATION)
            shader.setFloatUniform("dispersion", GLASS_DISPERSION)
        }
        val height = REFRACTION_HEIGHT.toPx().coerceAtMost(radius.coerceAtLeast(1f))
        val amount = -REFRACTION_AMOUNT.toPx()
        val rimWidth = RIM_WIDTH.toPx()
        // Size、Offset、Color 自身按打包后的位比较，标量也只跳过逐位相等的值。
        if (reset || lastSize != size) shader.setFloatUniform("size", size.width, size.height)
        if (reset || lastRadius.toRawBits() != radius.toRawBits()) shader.setFloatUniform("cornerRadius", radius)
        if (reset || lastOrigin != map.origin) shader.setFloatUniform("origin", map.origin.x, map.origin.y)
        if (reset || lastAxis != map.axis) shader.setFloatUniform("axis", map.axis.x, map.axis.y)
        if (reset || lastHeight.toRawBits() != height.toRawBits()) shader.setFloatUniform("refractionHeight", height)
        if (reset || lastAmount.toRawBits() != amount.toRawBits()) shader.setFloatUniform("refractionAmount", amount)
        if (reset || lastTint != tint) {
            val a = tint.alpha
            shader.setFloatUniform("tint", tint.red * a, tint.green * a, tint.blue * a, a)
        }
        if (reset || lastRimAlpha.toRawBits() != rimAlpha.toRawBits()) shader.setFloatUniform("rimAlpha", rimAlpha)
        if (reset || lastRimWidth.toRawBits() != rimWidth.toRawBits()) shader.setFloatUniform("rimWidth", rimWidth)
        lastSize = size
        lastRadius = radius
        lastOrigin = map.origin
        lastAxis = map.axis
        lastHeight = height
        lastAmount = amount
        lastTint = tint
        lastRimAlpha = rimAlpha
        lastRimWidth = rimWidth
        valid = true
    }
}

/**
 * 液态卡的玻璃面：画在卡片背后单独的一层里（由调用方单独放在卡片内容后面），位置一变只重画这一层。
 * [tint] 是卡面铺的那层白（预乘后在着色器里叠），[rimAlpha] 是轮廓高光的强度。
 */
fun Modifier.liquidGlass(glass: WallpaperGlass, radius: Dp, tint: Color, rimAlpha: Float): Modifier =
    this then LiquidGlassElement(glass, radius, tint, rimAlpha)

private data class LiquidGlassElement(
    val glass: WallpaperGlass,
    val radius: Dp,
    val tint: Color,
    val rimAlpha: Float,
) : ModifierNodeElement<LiquidGlassNode>() {
    override fun create() = LiquidGlassNode(glass, radius, tint, rimAlpha)

    override fun update(node: LiquidGlassNode) {
        node.glass = glass
        node.radius = radius
        node.tint = tint
        node.rimAlpha = rimAlpha
        node.invalidateDraw()
    }
}

private class LiquidGlassNode(
    var glass: WallpaperGlass,
    var radius: Dp,
    var tint: Color,
    var rimAlpha: Float,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {

    var mapping: GlassMapping? = null

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val next = glass.mappingOf(coordinates) ?: return
        if (next.movedFrom(mapping)) {
            mapping = next
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        // 读快照（状态）：抓到新快照时这一层自动重画（只用模糊快照，不绑定未使用的 clear 着色器）
        val frost = glass.frostImage?.let { glass.frostShader }
        val r = radius.toPx().coerceAtMost(size.minDimension / 2f)
        // 第一次画时位置回调可能还没来（或背景层的坐标晚一步）：现算一次
        val map = mapping ?: glass.mappingOf(requireLayoutCoordinates())?.also { mapping = it }
        val program = WallpaperGlassShader.obtain()
        if (frost == null || map == null || program == null) {
            // 快照还没到的那几帧：先铺一层更浓的白，别透出没糊的壁纸
            drawRoundRect(tint.copy(alpha = (tint.alpha * 1.8f).coerceAtMost(0.9f)), cornerRadius = CornerRadius(r))
            drawContent()
            return
        }
        androidx.compose.ui.util.trace("xjtu:draw:liquidGlass") {
            program.bind(frost, size, r, map, tint, rimAlpha, this)
            drawRoundRect(ShaderBrush(program.shader.asComposeShader()), cornerRadius = CornerRadius(r))
        }
        drawContent()
    }
}

/** 折射带宽度与最大位移：backdrop 库卡片示例是 lens(16dp, 32dp)；带宽不超过圆角。 */
private val REFRACTION_HEIGHT = 16.dp
private val REFRACTION_AMOUNT = 32.dp

/** 透出来的背景提多少饱和度（与 backdrop 的 `vibrancy()` 相同）。 */
private const val GLASS_SATURATION = 1.5f

/** 边缘色散：红、蓝两路相对折射位移各偏出的比例。 */
private const val GLASS_DISPERSION = 0.04f

/** 轮廓高光的宽度（库默认 0.5dp 线宽 + 0.25dp 柔边）。 */
private val RIM_WIDTH = 0.75.dp

/** 液态卡的背景模糊：库里卡片示例只糊 0–4dp，背景透得出来折射才看得见。 */
val LiquidGlassBlur = 4.dp

/** 液态卡铺的白：库示例几乎不铺（控制中心 5% 黑、按钮 30% 白），这里只留薄薄一层保字可读。 */
fun liquidGlassFill(dark: Boolean): Color = Color.White.copy(alpha = if (dark) 0.04f else 0.14f)

/**
 * 玻璃着色器。本地坐标 c 对应背景像素 `origin + c × axis`。
 * - 折射带以外：模糊快照；
 * - 折射带里：按圆角矩形法线混入指向中心的方向往里取（边缘把背景扭弯），带轻微色散；
 * - 提饱和度、叠卡面那层白，最后加一道细高光（左上、右下两角最亮）。
 * 参数对照 backdrop 库示例（Kyant0/AndroidLiquidGlass）：轻糊、强折射、细高光、几乎不铺白。
 */
internal const val WallpaperGlassShaderString = """
uniform shader frost;
uniform float2 size;
uniform float cornerRadius;
uniform float2 origin;
uniform float2 axis;
uniform float frostScale;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float saturation;
uniform float dispersion;
uniform float4 tint;
uniform float rimAlpha;
uniform float rimWidth;

float sdRoundedRect(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - (halfSize - float2(radius));
    return length(max(q, 0.0)) - radius + min(max(q.x, q.y), 0.0);
}

// 与 backdrop 库（Kyant0/AndroidLiquidGlass）同一写法：圆角区里法线沿圆角连续转向，直边上才是轴向
float2 gradRoundedRect(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - (halfSize - float2(radius));
    if (q.x >= 0.0 || q.y >= 0.0) {
        return sign(p) * normalize(max(q, 0.0));
    }
    float gx = step(q.y, q.x);
    return sign(p) * float2(gx, 1.0 - gx);
}

float circleMap(float x) {
    return 1.0 - sqrt(1.0 - x * x);
}

float2 bg(float2 c) {
    return origin + c * axis;
}

half4 frostAt(float2 c) {
    return frost.eval(bg(c) * frostScale);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 p = coord - halfSize;
    float radius = min(cornerRadius, min(halfSize.x, halfSize.y));
    float sd = sdRoundedRect(p, halfSize, radius);
    float inside = max(-sd, 0.0);

    half4 color;
    if (inside >= refractionHeight) {
        color = frostAt(coord);
    } else {
        // backdrop 库 lens(depthEffect = true) 的同一套：法线混入指向中心的方向，边缘往里收得更圆润
        float edge = 1.0 - inside / refractionHeight;
        float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
        float2 n = normalize(gradRoundedRect(p, halfSize, gradRadius) + normalize(p + float2(0.0001)));
        float2 shift = circleMap(edge) * refractionAmount * n;
        float2 rc = coord + shift;
        color = frostAt(rc);
        if (dispersion > 0.0) {
            float2 k = shift * dispersion;
            color = half4(frostAt(rc + k).r, color.g, frostAt(rc - k).b, color.a);
        }
    }

    half luma = dot(color.rgb, half3(0.213, 0.715, 0.072));
    color = half4(clamp(mix(half3(luma), color.rgb, half(saturation)), half3(0.0), half3(color.a)), color.a);
    color = color * half(1.0 - tint.a) + half4(tint);

    // backdrop 库 HighlightStyle.Default(angle = 45°, falloff = 2)：仅在边缘 rimWidth 带内计算高光，
    // 跳过 95%+ 卡片内部像素的法线与点积运算
    if (inside < rimWidth && rimAlpha > 0.0) {
        float2 rn = gradRoundedRect(p, halfSize, min(radius * 1.5, min(halfSize.x, halfSize.y)));
        float facing = dot(rn, float2(0.7071, 0.7071));
        float rim = (1.0 - smoothstep(0.0, rimWidth, inside)) * facing * facing * rimAlpha;
        color.rgb = min(color.rgb + half3(rim) * color.a, half3(color.a));
    }
    return color;
}"""

/**
 * 柔光玻璃的直接画法（不开离屏层）：圆角裁切里贴 [frost]（已糊好的背景，按这张卡此刻的位置取那一块），
 * 再铺 [fill] 与 [softLight]，最后一圈从左上亮到右下淡的细描边。
 *
 * 卡片一动（滚动、拖拽补位）背景那一块就得跟着换：位置变化时只让这一张卡**重画**（不重组、不重排），
 * 画的只是一次贴图加几笔，比 drawBackdrop 那一整套便宜得多。
 */
@Composable
fun Modifier.softGlass(
    frost: Backdrop?,
    radius: Dp,
    fill: Color,
    softLight: Brush,
    dark: Boolean,
    reducedEffects: Boolean = false,
): Modifier {
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val moved = remember { mutableIntStateOf(0) }
    val lastOffset = remember { arrayOfNulls<Offset>(1) }
    // 有背景快照时贴快照（一次贴图）；还没有时贴糊好的背景层（那一层带模糊效果，每次画都要现糊）
    val glass = LocalWallpaperGlass.current
    val mapping = remember { arrayOfNulls<GlassMapping>(1) }
    val finish = if (reducedEffects) Modifier else Modifier.frostedCardFinish(radius, fill, softLight, dark)
    return this
        .then(
            if (frost != null) {
                Modifier.onGloballyPositioned {
                    coords[0] = it
                    // 只有相对背景真的动了才重画：整页缩放时这里每帧回调，但取的那块背景没变
                    val map = glass?.mappingOf(it)
                    if (map != null) {
                        if (map.movedFrom(mapping[0])) {
                            mapping[0] = map
                            moved.intValue++
                        }
                        return@onGloballyPositioned
                    }
                    val offset = frost.sampleOffset(it)
                    val previous = lastOffset[0]
                    if (previous == null || offset.movedFrom(previous)) {
                        lastOffset[0] = offset
                        moved.intValue++
                    }
                }
            } else {
                Modifier
            },
        )
        .drawWithCache {
            val r = radius.toPx().coerceAtMost(size.minDimension / 2f)
            val outline = RoundRect(0f, 0f, size.width, size.height, CornerRadius(r))
            val clip = if (frost != null) Path().apply { addRoundRect(outline) } else null
            onDrawBehind {
                // 性能探针：柔光卡面重画
                androidx.compose.ui.util.trace("xjtu:draw:tileSoftGlass") {
                    if (frost != null) {
                        moved.intValue // 位置变了就重画这一块
                        val image = glass?.frostImage
                        val map = mapping[0] ?: coords[0]?.let { glass?.mappingOf(it) }?.also { mapping[0] = it }
                        clipPath(requireNotNull(clip)) {
                            if (image != null && map != null) drawFrost(image, map)
                            else with(frost) { drawBackdrop(this@onDrawBehind, coords[0]) }
                        }
                    }
                    if (reducedEffects && fill.alpha > 0f) {
                        drawRoundRect(fill, cornerRadius = CornerRadius(r))
                    }
                }
            }
        }
        .then(finish)
}

val WallpaperGlassBlur = 10.dp

/*
 * 卡片玻璃的两条规则，首页和其余页（PageWallpaperHost）共用：首页就是 0 层。
 */

/**
 * 背景实际糊到 [blur]dp（用户设的模糊加上层级加的，见 depthBlur）时，卡片上还看不看得出模糊与折射。
 * 看不出（≥ [com.xjtu.toolbox.settings.SettingsStore.HOME_WALLPAPER_BLUR_HIDES_GLASS]）就不采样，卡片退成薄色底。
 */
fun wallpaperGlassHasDetail(blur: Int): Boolean =
    blur < com.xjtu.toolbox.settings.SettingsStore.HOME_WALLPAPER_BLUR_HIDES_GLASS

/** 卡片玻璃快照糊多少：开了液态折射用薄的 [LiquidGlassBlur]（透得出背景折射才看得见），否则 [WallpaperGlassBlur]。 */
fun cardFrostRadius(refraction: Boolean): Dp = if (refraction) LiquidGlassBlur else WallpaperGlassBlur

fun wallpaperGlassFill(dark: Boolean): Color =
    Color.White.copy(alpha = if (dark) 0.07f else 0.34f)

fun wallpaperGlassRimAlpha(dark: Boolean): Float = if (dark) 0.45f else 0.70f

@Composable
fun rememberWallpaperGlassLight(dark: Boolean): Brush = remember(dark) {
    Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (dark) 0.10f else 0.26f),
        0.55f to Color.Transparent,
    )
}
