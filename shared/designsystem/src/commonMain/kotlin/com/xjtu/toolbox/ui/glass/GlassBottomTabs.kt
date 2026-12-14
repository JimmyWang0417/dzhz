// 玻璃底栏只有 Android 的 COUI 实现；其它平台由 `glassNavStyle` 判成经典，走 ClassicBottomBar。
package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * 底栏的一格。
 *
 * @param key 稳定标识，一般传 tab 的枚举值本身，方便调用方在 [GlassBottomTabs] 的 `onTabSelected` 里反查。
 * @param content 格子内容，横排：图标在前，选中时文字在后。`selected` 含拖动时的预选。
 */
class GlassTab(
    val key: Any,
    val content: @Composable RowScope.(selected: Boolean) -> Unit,
)

/**
 * 胶囊右边那颗圆形附件（小岱球）的玻璃主体。它和胶囊画在同一个节点里，靠近了两块玻璃会融成一体。
 * 底栏把它放进 [LocalGlassBarAccessory]，由附件内容自己填；几个量都只在绘制阶段读。
 */
class GlassBarAccessory {
    /** 0..1：朝胶囊靠过去，过半就和胶囊之间拉出液桥。 */
    var pull: () -> Float by mutableStateOf({ 0f })

    /** 主体缩放，1 = 原大。 */
    var scale: () -> Float by mutableStateOf({ 1f })

    /** 主体不透明度。 */
    var alpha: () -> Float by mutableStateOf({ 1f })
}

/** 非空 = 这颗附件的玻璃主体由底栏画，附件自己不用再画圆盘。 */
val LocalGlassBarAccessory = staticCompositionLocalOf<GlassBarAccessory?> { null }

/**
 * 悬浮玻璃底栏：整条交给 COUI 的 `NavigationBar` 移植（材质、投影、拖动形变、融球）。
 *
 * 只有 Android 有 COUI 材质；其它平台 [couiGlassBarSupported] 为 false，这里直接什么都不画
 * （那些平台的玻璃风格本来就没启用）。
 *
 * @param selectedIndex 选中那一格的序号。**-1 = 一格都不高亮**（当前页不属于任何一格时就是这样）。
 * @param accessory 胶囊右边的圆形附件；玻璃主体见 [GlassBarAccessory]。
 */
@Composable
fun GlassBottomTabs(
    tabs: List<GlassTab>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accessory: (@Composable () -> Unit)? = null,
) {
    if (tabs.isEmpty()) return
    val couiBackdrop = LocalCouiGlassBarBackdrop.current ?: return
    if (!couiGlassBarMaterialEnabled || !couiGlassBarSupported) return
    CouiGlassBottomBar(couiBackdrop, tabs, selectedIndex, onTabSelected, modifier, accessory)
}
