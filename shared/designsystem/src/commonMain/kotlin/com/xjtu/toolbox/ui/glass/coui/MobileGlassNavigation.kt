package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.unit.Density
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.xjtu.toolbox.ui.glass.CouiGlassBarBackdrop
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.GlassBarAccessory
import com.xjtu.toolbox.ui.glass.LocalGlassBarAccessory

internal val AccessoryGap = 12.dp
internal val AccessoryPull = 9.dp
internal val GlassMenuHeight = 56.dp

/** COUI NavigationBar 以像素指定模糊半径。采样镜像延伸，先混底色，再混亮度。 */
internal class NavigationMaterial(dark: Boolean) {
    val blurRadiusPx = 25f
    val firstColor = if (dark) Color(0x80666666) else Color(0xA3666666)
    val firstMode = if (dark) BlendMode.Overlay else BlendMode.ColorDodge
    val secondColor = if (dark) Color(0xB3262626) else Color(0x80F0F0F0)
    val secondMode = BlendMode.Luminosity
}

internal fun PointerEvent.isSyntheticRelease(): Boolean =
    changes.any { it.previousPressed } && changes.all {
        !it.pressed && (!it.previousPressed ||
            (it.isConsumed && it.uptimeMillis == it.previousUptimeMillis && it.position == it.previousPosition))
    }

internal fun Density.accessoryOffset(orb: GlassBarAccessory) = -orb.pull() * AccessoryPull.toPx()

internal class MobileBarSurface(
    val insets: WindowInsets,
    val row: Modifier = Modifier,
    val recordedOrb: Modifier = Modifier,
    val isCancelled: (PointerEvent) -> Boolean = { it.isSyntheticRelease() },
    val feedback: @Composable Modifier.(MutableInteractionSource) -> Modifier = { this },
    val menu: @Composable (Dp, @Composable () -> Unit) -> Unit,
)

internal interface MobileBarRenderer : CouiGlassBarBackdrop {
    @Composable
    fun Surface(orb: GlassBarAccessory, paired: Boolean, dark: Boolean, content: @Composable (MobileBarSurface) -> Unit)
}

/** Layer-backed renderers supply only the sampled layers and base color. */
internal interface LayerBarRenderer : MobileBarRenderer {
    val layers: List<Backdrop>
    val base: Color

    @Composable
    override fun Surface(orb: GlassBarAccessory, paired: Boolean, dark: Boolean, content: @Composable (MobileBarSurface) -> Unit) {
        val pages = layers
        val source = pages.singleOrNull() ?: rememberCombinedBackdrop(*pages.toTypedArray())
        val material = remember(dark) { NavigationMaterial(dark) }
        val glass = Modifier.drawBackdrop(
            backdrop = source,
            onDrawBehind = { drawRect(base) },
            shape = { CircleShape },
            effects = { blur(material.blurRadiusPx, TileMode.Mirror) },
            onDrawSurface = {
                drawRect(material.firstColor, blendMode = material.firstMode)
                drawRect(material.secondColor, blendMode = material.secondMode)
            },
        )
        content(MobileBarSurface(
            WindowInsets.navigationBars,
            recordedOrb = Modifier.graphicsLayer {
                translationX = accessoryOffset(orb)
                val scale = orb.scale()
                scaleX = scale
                scaleY = scale
                alpha = orb.alpha()
            }.then(glass),
        ) { width, items ->
            Box(Modifier.width(width).fillMaxHeight().then(glass)) { items() }
        })
    }
}

/** Both renderers decorate the same menu and accessory. Only the surface passes differ. */
@Composable
internal fun MobileGlassNavigation(
    modifier: Modifier,
    insets: WindowInsets,
    itemCount: Int,
    selectedIndex: Int,
    dark: Boolean,
    orb: GlassBarAccessory,
    accessory: (@Composable () -> Unit)?,
    itemContent: @Composable RowScope.(Int, Boolean) -> Unit,
    onSelection: (Int) -> Unit,
    rowSurface: Modifier = Modifier,
    recordedOrb: Modifier = Modifier,
    isCancelled: (PointerEvent) -> Boolean = { it.isSyntheticRelease() },
    feedback: @Composable Modifier.(MutableInteractionSource) -> Modifier = { this },
    menu: @Composable (width: Dp, content: @Composable () -> Unit) -> Unit,
) {
    require(itemCount > 0 && selectedIndex in -1 until itemCount)
    val bottomMargin = if (insets.getBottom(LocalDensity.current) > 0) 0.dp else 8.dp
    Box(
        modifier.fillMaxWidth()
            .windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp + bottomMargin),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = if (accessory == null) maxWidth else (maxWidth - GlassMenuHeight - AccessoryGap).coerceAtLeast(0.dp)
            Row(
                Modifier.fillMaxWidth().height(GlassMenuHeight).then(rowSurface),
                horizontalArrangement = Arrangement.spacedBy(AccessoryGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                menu(width) {
                    NavigationItems(itemCount, selectedIndex, dark, itemContent, onSelection, isCancelled, feedback)
                }
                if (accessory != null) Spacer(Modifier.size(GlassMenuHeight).then(recordedOrb))
            }
            if (accessory != null) {
                Box(
                    Modifier.align(Alignment.CenterEnd).size(GlassMenuHeight).graphicsLayer {
                        translationX = accessoryOffset(orb)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    CompositionLocalProvider(LocalGlassBarAccessory provides orb) { accessory() }
                }
            }
        }
    }
}
