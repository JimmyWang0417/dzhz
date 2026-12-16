package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.xjtu.toolbox.ui.glass.coui.NavigationItems
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme

actual fun couiGlassBarPlatformSupported(): Boolean = true

private class SkiaBarBackdrop(val layer: LayerBackdrop) : CouiGlassBarBackdrop {
    override fun recordInto(modifier: Modifier) = modifier.layerBackdrop(layer)
    override fun asPageBackdrop(): CouiPageBackdrop? = null
}

@Composable
actual fun rememberCouiGlassBarBackdrop(): CouiGlassBarBackdrop? {
    val layer = rememberLayerBackdrop(cache = true)
    return remember(layer) { SkiaBarBackdrop(layer) }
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
    val glass = Modifier.drawBackdrop(
        backdrop = (backdrop as SkiaBarBackdrop).layer,
        shape = { CircleShape },
        effects = {
            blur(13.dp.toPx())
            lens(6.dp.toPx(), 9.dp.toPx(), saturation = 1.3f)
        },
        onDrawSurface = {
            drawRect(
                if (dark) Color(0x80666666) else Color(0xA3666666),
                blendMode = if (dark) BlendMode.Overlay else BlendMode.ColorDodge,
            )
            drawRect(if (dark) Color(0xB3262626) else Color(0x80F0F0F0))
        },
    )
    Row(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).height(56.dp).then(glass)) {
            NavigationItems(
                tabs.size, selectedIndex, dark,
                itemContent = { index, selected -> tabs[index].content(this, selected) },
                onSelection = onTabSelected,
                isCancelled = { event ->
                    event.changes.any { it.previousPressed } && event.changes.all {
                        !it.pressed && (!it.previousPressed ||
                            (it.isConsumed && it.uptimeMillis == it.previousUptimeMillis && it.position == it.previousPosition))
                    }
                },
            )
        }
        if (accessory != null) Box(Modifier.size(56.dp).then(glass), contentAlignment = Alignment.Center) { accessory() }
    }
}
