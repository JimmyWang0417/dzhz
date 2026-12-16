package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.home.HomeSeal
import top.yukonga.miuix.kmp.basic.Icon

// The project mascot is licensed separately from its source code.
@Composable
actual fun JiaoxiaoxiAvatar(modifier: Modifier) {
    Icon(HomeSeal.Square, contentDescription = null, modifier = modifier, tint = Color.Unspecified)
}
