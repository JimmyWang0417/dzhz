package com.kyant.backdrop.internal

import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RenderEffect
import com.kyant.backdrop.RuntimeShader

/** [vendor] 先做自己、再做 [other]。这几个函数 COUI 的材质也用，所以从 internal 放开。 */
expect fun RenderEffect?.chain(other: RenderEffect): RenderEffect

expect fun RuntimeShaderEffect(
    runtimeShader: RuntimeShader,
    uniformShaderName: String
): RenderEffect

expect fun ColorFilterEffect(
    renderEffect: RenderEffect? = null,
    colorFilter: ColorFilter
): RenderEffect

/** [vendor] 把 [foreground] 的结果盖在 [background] 的结果上（SrcOver），两边的输入都是这一层的内容。 */
expect fun OverlayEffect(background: RenderEffect, foreground: RenderEffect): RenderEffect
