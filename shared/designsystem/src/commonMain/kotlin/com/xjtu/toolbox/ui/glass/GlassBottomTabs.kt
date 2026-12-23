// 玻璃底栏只有 Android 的 COUI 实现；其它平台由 `glassNavStyle` 判成经典，走 ClassicBottomBar。
package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/**
 * 底栏的一格。
 *
 * @param key 稳定标识，一般传 tab 的枚举值本身，方便调用方在 [GlassBottomTabs] 的 `onTabSelected` 里反查。
 * @param content 格子内容，横排。`selected` 含拖动时的预选。
 */
class GlassTab(
    val key: Any,
    val content: @Composable RowScope.(selected: Boolean) -> Unit,
)

/**
 * 悬浮玻璃底栏：整条交给 COUI 的 `NavigationBar` 移植（材质、投影、拖动形变、融球）。
 *
 * 只有 Android 有 COUI 材质；其它平台 [couiGlassBarSupported] 为 false，这里直接什么都不画
 * （那些平台的玻璃风格本来就没启用）。
 *
 * @param selectedIndex 选中那一格的序号。**-1 = 一格都不高亮**（当前页不属于任何一格时就是这样）。
 */
@Composable
fun GlassBottomTabs(
    tabs: List<GlassTab>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = Dp.Infinity,
    capsuleModifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) return
    val couiBackdrop = LocalCouiGlassBarBackdrop.current ?: return
    if (!couiGlassBarSupported) return
    CouiGlassBottomBar(couiBackdrop, tabs, selectedIndex, onTabSelected, modifier, maxWidth, capsuleModifier)
}
