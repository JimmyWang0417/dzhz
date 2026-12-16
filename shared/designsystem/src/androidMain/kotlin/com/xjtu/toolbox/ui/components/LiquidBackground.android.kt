package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.preferredFrameRate
import com.xjtu.toolbox.ui.glass.coui.couiEffectsSupported

@Composable
internal actual fun PlatformLiquidBackground(
    modifier: Modifier,
    colors: LiquidColors,
    seed: Float,
    speed: Float,
    crease: Float,
    animated: Boolean,
) {
    if (!couiEffectsSupported) return FallbackLiquidBackground(modifier = modifier, colors = colors)
    MobileLiquidBackground(
        modifier, colors, seed, speed, crease, animated,
        frameRate = Modifier.preferredFrameRate(FrameRateCategory.Normal),
    )
}
