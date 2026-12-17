package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.ui.components.LocalPageVisible

/** 跨端「返回」处理。 */
@Suppress("OPT_IN_USAGE")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val visible = LocalPageVisible.current
    androidx.compose.ui.backhandler.BackHandler(enabled = enabled && visible.value) {
        if (visible.value) onBack()
    }
}
