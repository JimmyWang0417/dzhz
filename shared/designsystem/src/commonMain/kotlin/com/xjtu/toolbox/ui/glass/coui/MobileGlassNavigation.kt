// 移植自 COUI-Kit `navigation/NavigationBar.kt`（0.0.1-alpha10，MPL 2.0，见 THIRD_PARTY_NOTICES.md）：底栏容器与材质参数。
//
// 和原厂不同：胶囊宽度由 [menuMaxWidth] 定、居中，左右至少各留 20dp；原厂为 16dp 侧距 + 136dp 附件预留 + maximumMenuWidth 上限。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.xjtu.toolbox.ui.glass.CouiGlassBarBackdrop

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

internal class MobileBarSurface(
    val insets: WindowInsets,
    val row: Modifier = Modifier,
    val isCancelled: (PointerEvent) -> Boolean = { it.isSyntheticRelease() },
    val feedback: @Composable Modifier.(MutableInteractionSource) -> Modifier = { this },
    val menu: @Composable (Dp, @Composable () -> Unit) -> Unit,
)

internal interface MobileBarRenderer : CouiGlassBarBackdrop {
    @Composable
    fun Surface(dark: Boolean, content: @Composable (MobileBarSurface) -> Unit)
}

/** Layer-backed renderers supply only the sampled layers and base color. */
internal interface LayerBarRenderer : MobileBarRenderer {
    val layers: List<Backdrop>
    val base: Color

    @Composable
    override fun Surface(dark: Boolean, content: @Composable (MobileBarSurface) -> Unit) {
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
        content(MobileBarSurface(WindowInsets.navigationBars) { width, items ->
            Box(Modifier.width(width).fillMaxHeight().then(glass)) { items() }
        })
    }
}

/** 各端共用同一套底栏容器与交互层，仅表面绘制材质由平台渲染器提供。 */
@Composable
internal fun MobileGlassNavigation(
    modifier: Modifier,
    insets: WindowInsets,
    itemCount: Int,
    selectedIndex: Int,
    dark: Boolean,
    itemContent: @Composable RowScope.(Int, Boolean) -> Unit,
    onSelection: (Int) -> Unit,
    menuMaxWidth: Dp = Dp.Infinity,
    capsuleModifier: Modifier = Modifier,
    rowSurface: Modifier = Modifier,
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
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val width = minOf(maxWidth, menuMaxWidth)
            Row(
                capsuleModifier.width(width).height(GlassMenuHeight).then(rowSurface),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                menu(width) {
                    NavigationItems(itemCount, selectedIndex, dark, itemContent, onSelection, isCancelled, feedback)
                }
            }
        }
    }
}
