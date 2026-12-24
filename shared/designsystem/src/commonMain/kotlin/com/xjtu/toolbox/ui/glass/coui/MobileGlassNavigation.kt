// 移植自 COUI-Kit `navigation/NavigationBar.kt`（0.0.1-alpha10，MPL 2.0，见 THIRD_PARTY_NOTICES.md）：底栏容器与材质参数。
//
// 和原厂不同：胶囊宽度由 [menuMaxWidth] 定、居中，左右至少各留 20dp；原厂为 16dp 侧距 + 136dp 附件预留 + maximumMenuWidth 上限。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.CouiGlassBarBackdrop

internal val GlassMenuHeight = 56.dp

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
