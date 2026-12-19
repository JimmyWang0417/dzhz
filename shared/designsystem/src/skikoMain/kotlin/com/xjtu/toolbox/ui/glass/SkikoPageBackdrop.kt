package com.xjtu.toolbox.ui.glass

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.xjtu.toolbox.ui.glass.coui.MobileBandBlurRadius
import com.xjtu.toolbox.ui.glass.coui.MobileGlassSources
import com.xjtu.toolbox.ui.glass.coui.mobileTopBarTint
import com.xjtu.toolbox.ui.glass.coui.LayerBarRenderer

internal class SkikoPageBackdrop(
    override val layer: LayerBackdrop,
    val source: Backdrop,
) : LayerPageSource {
    var sampleBase by mutableStateOf(Color.Transparent)
        private set

    override fun createBarBackdrop(): CouiGlassBarBackdrop = SkiaBarBackdrop(this)
    override fun setBase(color: Color) { sampleBase = color }
    override fun recordInto(modifier: Modifier) = modifier.layerBackdrop(layer)

    // Match the Android reference radius and max tint. Only the sampled strip
    // is downscaled and blurred. Text and buttons stay at native resolution.
    fun topBarBackground(modifier: Modifier, surface: Color) = modifier.drawBackdrop(
        backdrop = source,
        shape = { RectangleShape },
        effects = { blur(MobileBandBlurRadius.toPx() / 2f) },
        sampleDownscale = 2,
        shadow = null,
        highlight = null,
        onDrawBehind = { drawRect(surface) },
    ).mobileTopBarTint(surface)
}

@Composable
actual fun rememberCouiPageBackdrop(parent: CouiPageBackdrop?): CouiPageBackdrop? =
    if (couiGlassBarPlatformSupported()) rememberSkikoPageBackdrop(parent) else null

@Composable
internal fun rememberSkikoPageBackdrop(parent: CouiPageBackdrop?): SkikoPageBackdrop {
    val layer = rememberLayerBackdrop(cache = true)
    val source = if (parent is SkikoPageBackdrop) rememberCombinedBackdrop(parent.source, layer) else layer
    return remember(layer, source) { SkikoPageBackdrop(layer, source) }
}

private class SkiaBarBackdrop(private val shell: SkikoPageBackdrop) : LayerBarRenderer {
    private val sources = MobileGlassSources(shell)
    val bodies get() = sources.bodies
    override val layers get() = bodies.map { it.source }.ifEmpty { listOf(shell.source) }
    override val base get() = bodies.singleOrNull()?.sampleBase ?: shell.sampleBase

    override fun samplePage(page: CouiPageBackdrop) {
        if (page is SkikoPageBackdrop) sources.add(page)
    }
    override fun stopSamplingPage(page: CouiPageBackdrop) {
        if (page is SkikoPageBackdrop) sources.remove(page)
    }
    override fun setBase(color: Color) = shell.setBase(color)
    override fun recordInto(modifier: Modifier) =
        if (sources.needsShell) shell.recordInto(modifier) else modifier
    override fun asPageBackdrop(): SkikoPageBackdrop = bodies.singleOrNull() ?: shell
}
