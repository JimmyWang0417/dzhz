package com.xjtu.toolbox.shell

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.isWideLayout

data class MobileShellWindowInsets(val content: WindowInsets, val bottomBar: Dp)

@Composable
fun mobileShellWindowInsets(): MobileShellWindowInsets {
    val systemBars = WindowInsets.systemBars
    val cutout = WindowInsets.displayCutout
    val content = if (isWideLayout()) {
        // 起始侧的挖孔留白由侧栏处理。
        systemBars.union(cutout.exclude(cutout.only(WindowInsetsSides.Start)))
    } else {
        // 手机正文铺到屏幕底边，底栏和各标签页按导航栏高度预留空间。
        systemBars.union(cutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    }
    return MobileShellWindowInsets(
        content = content,
        bottomBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
    )
}

/** 自带顶栏的功能被用户固定到底栏后，正文末尾额外留出滚动余量。 */
fun mobileRouteTabPadding(bottomBarReserve: Dp): Dp =
    if (bottomBarReserve > 0.dp) bottomBarReserve + 12.dp else 0.dp

val ShellBarAccessoryForm.mobileOrbDiameter: Dp
    get() = if (this == ShellBarAccessoryForm.CLASSIC) 38.dp else 40.dp
