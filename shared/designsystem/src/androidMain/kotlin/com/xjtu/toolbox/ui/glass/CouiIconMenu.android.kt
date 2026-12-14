package com.xjtu.toolbox.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarButtonDefaults
import com.xjtu.toolbox.ui.glass.coui.LocalCouiDarkTheme
import com.xjtu.toolbox.ui.glass.coui.LocalCouiToolbarBackdrop
import com.xjtu.toolbox.ui.glass.coui.ProvideCouiContent
import com.xjtu.toolbox.ui.glass.coui.menu.CouiMenuPlacement
import com.xjtu.toolbox.ui.glass.coui.menu.CouiMenuItem
import com.xjtu.toolbox.ui.glass.coui.menu.Menu
import com.xjtu.toolbox.ui.glass.coui.menu.couiMenuAnchor
import com.xjtu.toolbox.ui.glass.coui.menu.rememberCouiMenuAnchor
import com.xjtu.toolbox.ui.overlay.LocalElementAnchor
import com.xjtu.toolbox.ui.overlay.elementAnchor
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme

/**
 * Android：触发按钮复用自己的顶栏圆钮（[CouiToolbarActionButton]），菜单是 COUI 原厂组件
 * （材质、两级子菜单都在那边）。菜单的窗口采样源由 App 根部的
 * `ProvideCouiMenuBackdrop` 提供，没有采样源时菜单退回不透明的实色面板。
 *
 * 按钮本身变成菜单（[CouiMenuPlacement.FromElement]）：面板画在和按钮同一个窗口的根部覆盖层里
 * （App 根部的 OverlayHost），从圆钮长出来、图标由面板带着走。圆钮在 [LocalElementAnchor] 下把自己的
 * 玻璃外观（采样源、材质、投影、形状、图标、按压形变）交给锚点，变形落在按钮上的那一端由覆盖层照它画；
 * 变形期间真按钮藏起来（[elementAnchor]），打开、收起落定各硬切一次，同一窗口同一帧，不交叉淡化。
 */
@Composable
actual fun CouiIconMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier,
    icon: @Composable () -> Unit,
    content: CouiMenuScope.() -> Unit,
) {
    // 锚点把按钮的位置交给菜单：滚动后也跟着按钮走
    val anchor = rememberCouiMenuAnchor()
    val items = rememberCouiMenuEntries(content).toCouiMenuItems()

    // 圆钮把自己的外观交给锚点（CouiTopAppBarButton 读 LocalElementAnchor）；被菜单接手时整颗藏起来
    CompositionLocalProvider(LocalElementAnchor provides anchor.element) {
        CouiToolbarActionButton(
            onClick = { anchor.open { onExpandedChange(true) } },
            modifier = modifier.couiMenuAnchor(anchor).elementAnchor(anchor.element),
        ) { icon() }
    }

    // 菜单跟 App 的深浅色模式走（含用户强制的深/浅色），不跟系统：和顶栏按钮同一套口径。
    CompositionLocalProvider(LocalCouiDarkTheme provides LocalIsDarkTheme.current) {
        Menu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            items = items,
            onItemClick = { item ->
                // 先收起再执行：菜单项自己的 onclick 里不用再写关闭；多选项留着菜单
                if (item.checked == null) onExpandedChange(false)
                item.value.invoke()
            },
            anchor = anchor,
            placement = CouiMenuPlacement.FromElement,
            // 圆钮的触控区是 48dp、可见圆 40dp：内缩 4dp，面板从看得见的那颗圆长出来。
            // 圆钮报告了自己的可见表面时以它为准，这里只是兜底按钮（没交外观）的估计。
            anchorInset = DpOffset(4.dp, 4.dp),
            // 圆钮交出了外观时图标用它的内容拷贝；这里是兜底按钮的图标
            trigger = { ToolbarButtonContent(icon) },
        )
    }
}

/** 变形时面板带着走的图标：用和圆钮里一样的内容色，和真按钮看起来是同一颗。 */
@Composable
private fun ToolbarButtonContent(icon: @Composable () -> Unit) {
    if (LocalCouiToolbarBackdrop.current == null) return icon()
    val style = CouiTopAppBarButtonDefaults.style()
    ProvideCouiContent(color = style.contentColor, textStyle = style.textStyle, content = icon)
}

/** DSL 条目 → COUI 菜单项。value 就是点击时要执行的动作。 */
private fun List<CouiMenuEntry>.toCouiMenuItems(): List<CouiMenuItem<() -> Unit>> {
    val items = mutableListOf<CouiMenuItem<() -> Unit>>()
    // 分隔线记给下一项；COUI 的 Divider 是「下一项的 dividerBefore」
    var dividerBefore = false
    forEach { entry ->
        when (entry) {
            is CouiMenuEntry.Option -> {
                items += CouiMenuItem(
                    value = entry.onClick,
                    text = entry.text,
                    icon = entry.icon,
                    selected = entry.selected,
                    enabled = entry.enabled,
                    checked = entry.checked,
                    dividerBefore = dividerBefore,
                )
                dividerBefore = false
            }

            is CouiMenuEntry.Submenu -> {
                items += CouiMenuItem(
                    value = {},
                    text = entry.label,
                    icon = entry.icon,
                    dividerBefore = dividerBefore,
                    children = entry.children.toCouiChildItems(),
                )
                dividerBefore = false
            }

            CouiMenuEntry.Divider -> dividerBefore = true
        }
    }
    return items
}

/**
 * 二级条目 → COUI 子菜单项。
 *
 * COUI 只允许两级：子菜单里再套子菜单会抛 require，所以深层 Submenu 退化成不可点的叶子项
 * （文案保留，避免整棵菜单崩掉）。现有调用点都没有三级。
 */
private fun List<CouiMenuEntry>.toCouiChildItems(): List<CouiMenuItem<() -> Unit>> {
    val items = mutableListOf<CouiMenuItem<() -> Unit>>()
    var dividerBefore = false
    forEach { entry ->
        when (entry) {
            is CouiMenuEntry.Option -> {
                items += CouiMenuItem(
                    value = entry.onClick,
                    text = entry.text,
                    icon = entry.icon,
                    selected = entry.selected,
                    enabled = entry.enabled,
                    dividerBefore = dividerBefore,
                )
                dividerBefore = false
            }

            is CouiMenuEntry.Submenu -> {
                items += CouiMenuItem(
                    value = {},
                    text = entry.label,
                    icon = entry.icon,
                    enabled = false,
                    dividerBefore = dividerBefore,
                )
                dividerBefore = false
            }

            CouiMenuEntry.Divider -> dividerBefore = true
        }
    }
    return items
}
