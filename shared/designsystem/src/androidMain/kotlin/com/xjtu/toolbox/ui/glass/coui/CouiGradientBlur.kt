package com.xjtu.toolbox.ui.glass.coui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.xjtu.toolbox.ui.glass.coui.CouiBackdrop
import com.xjtu.toolbox.ui.glass.coui.CouiBackdropEffectScope
import com.xjtu.toolbox.ui.glass.coui.DrawCouiBackdropNode
import kotlin.math.ceil

private const val BlurOffsetPx = 2f
private const val SigmaScale = 0.57735f

/** 仅模糊背景；长度为 px，各节点独立持有横纵图层，Shader 在首次绘制创建。 */
@Composable
fun Modifier.drawCouiGradientBackdrop(
    backdrop: CouiBackdrop,
    fadeHeightPx: Float,
    referenceBlurRadiusPx: Float,
): Modifier {
    // passes[1] 本身已是离屏结果，外层只需裁剪，不再多开一层冗余的 Offscreen FBO。
    return graphicsLayer {
        shape = RectangleShape
        clip = true
    }.then(GradientBackdropElement(backdrop, fadeHeightPx, referenceBlurRadiusPx))
}

private data class GradientBackdropElement(
    val backdrop: CouiBackdrop,
    val fadeHeightPx: Float,
    val referenceBlurRadiusPx: Float,
) : ModifierNodeElement<GradientBackdropNode>() {
    override fun create() = GradientBackdropNode(backdrop, fadeHeightPx, referenceBlurRadiusPx)
    override fun update(node: GradientBackdropNode) {
        node.updateBackdrop(backdrop)
        node.update(fadeHeightPx, referenceBlurRadiusPx)
    }
    override fun InspectorInfo.inspectableProperties() { name = "drawCouiGradientBackdrop" }
}

private class GradientBackdropNode(
    backdrop: CouiBackdrop,
    private var fadeHeightPx: Float,
    private var referenceBlurRadiusPx: Float,
) : DrawCouiBackdropNode(backdrop) {
    private var passes = emptyList<GraphicsLayer>()
    private var renderer: CouiGradientRenderer? = null
    private var rendererDensity: Density? = null

    override fun onAttach() {
        super.onAttach()
        passes = List(2) { requireGraphicsContext().createGraphicsLayer() }
    }

    override fun onDetach() {
        passes.forEach { requireGraphicsContext().releaseGraphicsLayer(it) }
        passes = emptyList()
        renderer = null
        rendererDensity = null
        super.onDetach()
    }

    fun update(fadeHeightPx: Float, referenceBlurRadiusPx: Float) {
        if (this.fadeHeightPx != fadeHeightPx || this.referenceBlurRadiusPx != referenceBlurRadiusPx) {
            this.fadeHeightPx = fadeHeightPx
            this.referenceBlurRadiusPx = referenceBlurRadiusPx
            renderer = null
        }
    }

    override fun configureEffects(scope: CouiBackdropEffectScope) {
        val density = scope.recordingDensity
        val current = renderer?.takeIf { rendererDensity == density }
            ?: CouiGradientRenderer(fadeHeightPx, referenceBlurRadiusPx, density, passes).also {
                renderer = it
                rendererDensity = density
            }
        scope.padding = current.padding
        current.height = scope.size.height
    }

    override fun drawSource(scope: DrawScope, source: DrawScope.() -> Unit) {
        checkNotNull(renderer).draw(scope, source)
    }
}

/**
 * 原厂渐进 Gaussian 先横后纵。AGSL 路径在半分辨率上算：采样点仍是原尺寸每 2px 一个，
 * 只是取自 2×2 平均后的像素，像素数降到四分之一；最后一遍在半径很小处渐隐，
 * 露出下面原尺寸的清晰页面（采样源总是画在这一层正下方），不让放大回去的半分辨率糊在清晰端。
 */
private class CouiGradientRenderer(
    private val fadeHeightPx: Float,
    private val referenceBlurRadiusPx: Float,
    private val density: Density,
    private val passes: List<GraphicsLayer>,
) {
    // 将宿主的参考半径换算为 COUI 核: 原权重 sigma=radius/3, 采样间距为 2px。
    private val kernelRadius = ceil(
        (referenceBlurRadiusPx * SigmaScale + 0.5f) * 3f / BlurOffsetPx,
    ).toInt()
    // 两遍共用一份程序，每次建 effect 前重设全部 uniform（见 CouiShaderCache）
    private val shader by lazy { CouiShaderCache.get(gradientGaussianShader(kernelRadius)) }

    /** 中间图相对原尺寸的比例：低版本整块 BlurEffect 不降。 */
    private val resolution = if (couiEffectsSupported) 0.5f else 1f
    private var lastSize = IntSize.Zero
    private var lastHeight = Float.NaN
    private var recordedSize = IntSize.Zero
    private var recordedLayoutDirection: LayoutDirection? = null

    var height: Float = 0f

    // 覆盖最大采样偏移和线性插值的外沿, 不让边界 Clamp 进入可见区域。
    val padding: Float = kernelRadius * BlurOffsetPx + 1f

    init {
        passes.forEach {
            it.compositingStrategy = CompositingStrategy.Offscreen
            it.clip = true
        }
    }

    fun draw(scope: DrawScope, drawBackdrop: DrawScope.() -> Unit) {
        if (scope.size.width <= 0f || scope.size.height <= 0f) return
        val paddedSize = IntSize(
            ceil(scope.size.width * resolution).toInt(),
            ceil(scope.size.height * resolution).toInt(),
        )
        updateEffects(paddedSize)
        // 新 Canvas 不继承 CouiBackdrop 的 padding 平移; 独立 Density 避免 DrawScope 循环代理。
        androidx.compose.ui.util.trace("xjtu:draw:topBarBlur") {
            passes[0].record(density, scope.layoutDirection, paddedSize) {
                scale(resolution, resolution, Offset.Zero) {
                    translate(padding, padding) { drawBackdrop() }
                }
            }
        }
        // 独立图层落实两次栅格化, 不让第二遍在 Shader 内嵌套执行第一遍卷积。
        // 第二遍指令只引用第一遍; 子层更新仍会传播, 不需要因背景滚动而重录。
        if (recordedSize != paddedSize || recordedLayoutDirection != scope.layoutDirection) {
            val horizontal = passes[0]
            passes[1].record(density, scope.layoutDirection, paddedSize) { drawLayer(horizontal) }
            recordedSize = paddedSize
            recordedLayoutDirection = scope.layoutDirection
        }
        scope.translate(-padding, -padding) {
            scale(1f / resolution, 1f / resolution, Offset.Zero) { drawLayer(passes[1]) }
        }
    }

    private fun updateEffects(size: IntSize) {
        if (lastSize == size && lastHeight == height) return
        if (!couiEffectsSupported) {
            // 低版本：整块均匀模糊，没有渐隐。
            passes[0].renderEffect = BlurEffect(referenceBlurRadiusPx, referenceBlurRadiusPx, TileMode.Decal)
            passes[1].renderEffect = null
            lastSize = size
            lastHeight = height
            return
        }
        val gradientHeight = fadeHeightPx.coerceAtMost(height)
        // 中间图坐标 = 原尺寸 × resolution；采样间距仍对应原尺寸的 BlurOffsetPx
        val offset = BlurOffsetPx * resolution
        repeat(2) { index ->
            shader.setFloatUniform("in_blurOffset", if (index == 0) offset else 0f, if (index == 1) offset else 0f)
            shader.setFloatUniform("in_fadeOut", if (index == 1) 1f else 0f)
            shader.setFloatUniform("inputSize", size.width.toFloat(), size.height.toFloat())
            shader.setFloatUniform("gradientTop", (padding + height - gradientHeight) * resolution)
            shader.setFloatUniform("gradientHeight", gradientHeight * resolution)
            // RenderEffect 保存 uniform 快照; 仅几何改变时更新, 普通滚动复用。
            passes[index].renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "child")
                .asComposeRenderEffect()
        }
        lastSize = size
        lastHeight = height
    }
}

// libhwui.so: OplusGradientGaussianBlurEffect::make_blur_effect, 保留整数半径、权重和剩余中心权重。
// shortcut: 噪声种子固定, 不复刻原厂逐次随机的时间变化; 需要动态噪声时再接入渲染时钟。
private fun gradientGaussianShader(kernelRadius: Int): String = """
    const int in_blurRadius = $kernelRadius;
    uniform shader child;
    uniform float2 inputSize;
    uniform float gradientTop;
    uniform float gradientHeight;
    uniform half2 in_blurOffset;
    // 1 = 最后一遍：半径很小处渐隐，露出下面原尺寸的清晰页面
    uniform half in_fadeOut;

    float4 sampleChild(float2 coord) {
        return child.eval(clamp(coord, float2(0.5), inputSize - 0.5));
    }

    float interleavedGradientNoise(float2 coord) {
        const float3 magicNumbers = float3(0.06711056, 0.00583715, 52.9829189);
        return fract(magicNumbers.z * fract(dot(coord, magicNumbers.xy)));
    }

    half4 main(float2 coord) {
        float4 c = sampleChild(coord);
        float position = clamp((coord.y - gradientTop) / gradientHeight, 0.0, 1.0);
        // 半径按二次曲线收到零：末端斜率为零，越往下糊得越轻，没有「糊 → 清」的线。
        // 全程是真的变半径模糊；清晰页面只在半径不足两像素时才换上来——
        // 提前把清晰层和模糊层叠在一起，字会带着一圈晕。
        float ratio = 1.0 - position;
        float radiusF = float(in_blurRadius) * ratio * ratio;
        float keep = in_fadeOut > 0.5 ? smoothstep(0.4, 3.2, radiusF) : 1.0;
        if (radiusF <= 0.5) return half4(c * keep);
        // 卷积结果恢复中心 alpha 后恒为零; 保留清晰端直通, 不截断低但非零的覆盖率。
        if (c.a == 0.0) return half4(0.0);
        float2 offset = float2(0.0);
        // 颜色累加与覆盖率归一保持 float，避免 half 舍入形成横向色带。
        float4 finalColor = c;
        float sumWeight = 1.0;
        // 利用硬件双线性插值把相邻两项 (i, i+1) 合并为 1 次采样，纹理采样次数减半、视觉等价
        float sigma = radiusF / 3.0;
        float twoSigma2 = 2.0 * sigma * sigma;
        float w1 = exp(-1.0 / twoSigma2);
        float ratioStep = exp(-3.0 / twoSigma2);
        float ratioGrowth = exp(-2.0 / twoSigma2);
        for (int i = 1; i <= in_blurRadius; i += 2) {
            if (float(i) > radiusF + 1.0) break;
            float w2 = w1 * ratioStep;
            ratioStep *= ratioGrowth;
            if (i + 1 <= in_blurRadius && float(i + 1) <= radiusF + 1.0) {
                float wPair = w1 + w2;
                float tap = float(i) + w2 / max(wPair, 1e-6);
                offset = float2(in_blurOffset) * tap;
                finalColor += (sampleChild(coord - offset) + sampleChild(coord + offset)) * wPair;
                sumWeight += 2.0 * wPair;
                w1 = w2 * ratioStep;
                ratioStep *= ratioGrowth;
            } else {
                offset = float2(in_blurOffset) * float(i);
                finalColor += (sampleChild(coord - offset) + sampleChild(coord + offset)) * w1;
                sumWeight += 2.0 * w1;
                break;
            }
        }
        finalColor /= sumWeight;
        // 屏幕外没有页面采样; 恢复有效颜色但不扩张中心覆盖度, 避免顶边变暗或补成不透明。
        if (finalColor.a <= 0.0) return half4(0.0);
        finalColor = float4(finalColor.rgb * (c.a / finalColor.a), c.a);
        float noise = interleavedGradientNoise(coord + 0.5) - 0.5;
        finalColor.rgb = clamp(finalColor.rgb + noise * c.a / 200.0, float3(0.0), float3(c.a));
        return half4(finalColor * keep);
    }
""".trimIndent()
