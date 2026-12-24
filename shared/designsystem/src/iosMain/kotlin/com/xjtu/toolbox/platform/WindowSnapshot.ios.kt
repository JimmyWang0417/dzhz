package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable

/** iOS：不截窗口，菜单面板保持不透明（TODO：以后可用 UIView.drawHierarchy 做毛玻璃底）。 */
@Composable
actual fun rememberWindowSnapshot(capture: Boolean): WindowSnapshot? = null
