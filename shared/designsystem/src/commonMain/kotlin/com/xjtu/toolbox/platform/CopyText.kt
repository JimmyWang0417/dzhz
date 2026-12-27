package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString

/** 复制文本到剪贴板，并提示「已复制：xxx」。 */
@Suppress("DEPRECATION")
@Composable
fun rememberCopyText(): (String) -> Unit {
    val clipboard = LocalClipboardManager.current
    return remember(clipboard) {
        { text ->
            clipboard.setText(AnnotatedString(text))
            showBriefMessage("已复制：$text")
        }
    }
}
