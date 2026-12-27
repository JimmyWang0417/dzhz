package com.xjtu.toolbox.agent

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.DzhzTheme

@Composable
fun MobilePidaiAppearancePanel(
    modifier: Modifier = Modifier,
    supportsPersona: Boolean = true,
    pushPreferences: (@Composable () -> Unit)? = null,
) {
    PidaiAppearancePanel(modifier, persona = supportsPersona, registeredOnly = true) {
        if (!supportsPersona) Text("当前对话仅使用可见消息，形象设置不改变模型口吻。", style = DzhzTheme.type.small)
        pushPreferences?.invoke()
    }
}
