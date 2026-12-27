package com.xjtu.toolbox.shell

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 导航画成哪一种，只看屏形状。 */
enum class ShellForm {
    /** 胶囊底栏。 */
    GLASS_BAR,

    /** 停在一侧下角的竖向胶囊，宽屏用。 */
    SIDE_BAR,
}

/** 底栏胶囊的高度。 */
val GLASS_BAR_HEIGHT = 56.dp

fun shellForm(isWide: Boolean): ShellForm = if (isWide) ShellForm.SIDE_BAR else ShellForm.GLASS_BAR

/** 浮着的底栏一共占掉多少高度：各页滚动内容末尾要留出这么多，否则最后一行被压住。侧栏不在底下。 */
fun ShellForm.bottomReserve(bottomInset: Dp): Dp = when (this) {
    // 底栏的下空隙是 16dp + tappableElement（无导航条时 24dp），再叠导航条取上限，末尾内容一定滚得到胶囊之上
    ShellForm.GLASS_BAR -> GLASS_BAR_HEIGHT + 24.dp + bottomInset
    ShellForm.SIDE_BAR -> 0.dp
}
