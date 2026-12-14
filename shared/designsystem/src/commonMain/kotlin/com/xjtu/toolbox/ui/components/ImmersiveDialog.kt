package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable

/**
 * 全屏弹层：Android 上铺到状态栏、导航栏下面，不压暗，系统栏图标按 [lightSystemBars] 取深浅；
 * 内容自己用 statusBarsPadding / navigationBarsPadding 避让。
 */
@Composable
expect fun ImmersiveDialog(onDismissRequest: () -> Unit, lightSystemBars: Boolean, content: @Composable () -> Unit)
