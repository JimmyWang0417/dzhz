package com.xjtu.toolbox.ui.heroart

import io.github.dzhz.ui.motion.rememberAmbientSeconds
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import io.github.dzhz.ui.glass.base.RuntimeShader
import io.github.dzhz.ui.glass.base.asComposeShader
import com.xjtu.toolbox.platform.Log

/** 各端使用同一段着色器、时间轴与可见性规则。 */
@Composable
internal fun MobileLiquidBackground(
    modifier: Modifier,
    colors: LiquidColors,
    seed: Float,
    speed: Float,
    crease: Float,
    animated: Boolean,
    frameRate: Modifier = Modifier,
) {
    val shader = remember {
        runCatching { RuntimeShader(LIQUID_AGSL) }
            .onFailure { Log.w("LiquidBackground", "Liquid shader failed to compile; falling back to gradient", it) }
            .getOrNull()
    }
        ?: return FallbackLiquidBackground(modifier = modifier, colors = colors)
    val seconds = rememberAmbientSeconds(animated)
    RuntimeLiquid(shader, modifier, frameRate, colors, seed, speed, crease) { seconds.floatValue }
}


/**
 * 站点 shader 的 AGSL 版：fbm 噪声做 domain warping，三色平滑混合，最后压一道暗折痕。
 * 唯一改动是去掉 mask（站点用它把液体裁成 tab 面板的形状），坐标改从 Compose 的左上角起算。
 */
private const val LIQUID_AGSL = """
uniform float2 size;
uniform float time;
uniform float seed;
uniform float2 mouse;
uniform float crease;
uniform float2 zoom;
uniform float speed;
uniform float3 c0;
uniform float3 c1;
uniform float3 c2;

$AGSL_GRADIENT_NOISE_FBM

half4 main(float2 fragCoord) {
    // Web uses gl_FragCoord (bottom-left origin); flip y to preserve flow direction.
    float2 uv = float2(fragCoord.x / size.x, 1.0 - fragCoord.y / size.y);
    float2 p = (uv - 0.5) * float2(size.x / size.y, 1.0) * 1.6 * zoom + seed;
    float2 d = uv - mouse;
    p += 0.35 * d * exp(-4.0 * dot(d, d));
    float t = time * 0.12 * speed;
    float2 q = float2(fbm(p + t), fbm(p + float2(3.1, 1.7) - t));
    float2 r = float2(
        fbm(p + 2.4 * q + float2(1.7, 9.2) + 0.3 * t),
        fbm(p + 2.4 * q + float2(8.3, 2.8) - 0.2 * t)
    );
    float f = fbm(p + 2.2 * r);
    float k = smoothstep(-0.35, 0.55, f + 0.35 * uv.y - 0.15);
    float3 col = mix(c0, c1, smoothstep(0.0, 0.55, k));
    col = mix(col, c2, smoothstep(0.55, 1.0, k));
    col *= 1.0 - 0.55 * crease * smoothstep(0.04, 0.0, abs(f + 0.1));
    return half4(half3(col), half(1.0));
}
"""

@Composable
private fun RuntimeLiquid(
    shader: RuntimeShader,
    modifier: Modifier,
    frameRate: Modifier,
    colors: LiquidColors,
    seed: Float,
    speed: Float,
    crease: Float,
    seconds: () -> Float,
) {
    Box(
        modifier
            .fillMaxSize()
            .then(frameRate)
            // 画进硬件缓存层：滚动时卡片只是平移，直接复用缓存好的像素，着色器只在自己 30 帧/秒的
            // 节拍上重算。不加的话这道逐像素 fbm 会跟着 120Hz 的滚动每帧整卡重算一遍（首页滑动掉帧的大头）
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithCache {
                shader.setFloatUniform("size", size.width, size.height)
                shader.setFloatUniform("seed", seed)
                // 手机上不跟指针：稳态的鼠标放在中心，只留一点边缘扰动。
                shader.setFloatUniform("mouse", 0.5f, 0.5f)
                shader.setFloatUniform("crease", crease)
                shader.setFloatUniform("zoom", 1f, 1f)
                shader.setFloatUniform("speed", speed)
                shader.setFloatUniform("c0", colors.dark.red, colors.dark.green, colors.dark.blue)
                shader.setFloatUniform("c1", colors.mid.red, colors.mid.green, colors.mid.blue)
                shader.setFloatUniform("c2", colors.light.red, colors.light.green, colors.light.blue)
                onDrawBehind {
                    shader.setFloatUniform("time", seconds())
                    // Skiko 在 makeShader 时快照 uniform，必须先更新时间。
                    drawRect(ShaderBrush(shader.asComposeShader()))
                }
            },
    )
}
