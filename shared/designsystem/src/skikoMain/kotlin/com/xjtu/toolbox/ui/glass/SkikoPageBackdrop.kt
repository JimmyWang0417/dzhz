package com.xjtu.toolbox.ui.glass

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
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
    /**
     * 面板拿到的采样源，和底栏采的是同一批：画的时候才看此刻登记了哪几页（切页时会同时有两页）。
     * 不能直接给外壳：有正文登记时外壳停录，采到的是空的。
     */
    private val live = SkikoPageBackdrop(shell.layer, LiveBackdrop({ layers }, { base }))
    override fun asPageBackdrop(): SkikoPageBackdrop = live
}

/** 依次画 [layers] 此刻的每一层，底下先铺 [base]。 */
private class LiveBackdrop(private val layers: () -> List<Backdrop>, private val base: () -> Color) : Backdrop {
    override val isCoordinatesDependent = true

    override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?) {
        drawRect(base())
        layers().forEach { with(it) { drawBackdrop(density, coordinates, layerBlock) } }
    }

    override fun sampleOffset(coordinates: LayoutCoordinates): Offset =
        layers().fold(Offset.Zero) { sum, layer -> sum + layer.sampleOffset(coordinates) }
}
