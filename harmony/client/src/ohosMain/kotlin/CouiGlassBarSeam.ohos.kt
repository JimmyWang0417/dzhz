package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.xjtu.toolbox.ui.glass.coui.AccessoryPull
import com.xjtu.toolbox.ui.glass.coui.MobileBandBlurRadius
import com.xjtu.toolbox.ui.glass.coui.MobileGlassSources
import com.xjtu.toolbox.ui.glass.coui.mobileTopBarTint
import com.xjtu.toolbox.ui.glass.coui.MobileGlassNavigation
import com.xjtu.toolbox.ui.glass.coui.NavigationMaterial
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme

actual fun couiGlassBarPlatformSupported(): Boolean = true

private class SkiaPageBackdrop(
    private val layer: LayerBackdrop,
    val source: Backdrop,
) : SkikoPageBackdrop {
    var sampleBase by mutableStateOf(Color.Transparent)
        private set

    override fun setBase(color: Color) { sampleBase = color }
    override fun recordInto(modifier: Modifier) = modifier.layerBackdrop(layer)

    // Match the Android reference radius and max tint. Only the sampled strip
    // is downscaled and blurred. Text and buttons stay at native resolution.
    override fun topBarBackground(modifier: Modifier, surface: Color) = modifier.drawBackdrop(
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
private fun rememberSkiaPage(parent: CouiPageBackdrop? = null): SkiaPageBackdrop {
    val layer = rememberLayerBackdrop(cache = true)
    val source = if (parent is SkiaPageBackdrop) rememberCombinedBackdrop(parent.source, layer) else layer
    return remember(layer, source) { SkiaPageBackdrop(layer, source) }
}

@Composable
actual fun rememberCouiPageBackdrop(parent: CouiPageBackdrop?): CouiPageBackdrop? = rememberSkiaPage(parent)

private class SkiaBarBackdrop(private val shell: SkiaPageBackdrop) : CouiGlassBarBackdrop {
    private val sources = MobileGlassSources(shell)
    val bodies get() = sources.bodies
    val base get() = bodies.singleOrNull()?.sampleBase ?: shell.sampleBase

    override fun samplePage(page: CouiPageBackdrop) {
        if (page is SkiaPageBackdrop) sources.add(page)
    }
    override fun stopSamplingPage(page: CouiPageBackdrop) {
        if (page is SkiaPageBackdrop) sources.remove(page)
    }
    override fun setBase(color: Color) = shell.setBase(color)
    override fun recordInto(modifier: Modifier) =
        if (sources.needsShell) shell.recordInto(modifier) else modifier
    override fun asPageBackdrop(): SkiaPageBackdrop = bodies.singleOrNull() ?: shell
}

@Composable
actual fun rememberCouiGlassBarBackdrop(): CouiGlassBarBackdrop? {
    if (!LocalGlassStyle.current) return null
    val shell = rememberSkiaPage()
    return remember(shell) { SkiaBarBackdrop(shell) }
}

@Composable
actual fun CouiGlassBottomBar(
    backdrop: CouiGlassBarBackdrop,
    tabs: List<GlassTab>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier,
    accessory: (@Composable () -> Unit)?,
) {
    val dark = LocalIsDarkTheme.current
    // Same two material tints as the Android COUI renderer. Skiko samples
    // the actual scrolling page via the vendored multiplatform Backdrop.
    val bar = backdrop as SkiaBarBackdrop
    val bodies = bar.bodies
    val source = when (bodies.size) {
        0, 1 -> bar.asPageBackdrop().source
        else -> rememberCombinedBackdrop(*bodies.map { it.source }.toTypedArray())
    }
    val material = remember(dark) { NavigationMaterial(dark) }
    val glass = Modifier.drawBackdrop(
        backdrop = source,
        onDrawBehind = { drawRect(bar.base) },
        shape = { CircleShape },
        effects = { blur(material.blurRadiusPx, TileMode.Mirror) },
        onDrawSurface = {
            drawRect(material.firstColor, blendMode = material.firstMode)
            drawRect(material.secondColor, blendMode = material.secondMode)
        },
    )
    val orb = remember { GlassBarAccessory() }
    MobileGlassNavigation(
        modifier, WindowInsets.navigationBars, tabs.size, selectedIndex, dark, orb, accessory,
        itemContent = { index, selected -> tabs[index].content(this, selected) },
        onSelection = onTabSelected,
        recordedOrb = Modifier.graphicsLayer {
            translationX = -orb.pull() * AccessoryPull.toPx()
            val scale = orb.scale()
            scaleX = scale
            scaleY = scale
            alpha = orb.alpha()
        }.then(glass),
    ) { width, content ->
        Box(Modifier.width(width).fillMaxHeight().then(glass)) { content() }
    }
}
