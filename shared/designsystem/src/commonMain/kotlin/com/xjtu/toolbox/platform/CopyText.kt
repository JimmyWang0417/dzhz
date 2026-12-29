package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.xjtu.toolbox.ui.l10n.CommonStrings

/** 复制文本到剪贴板，并提示「已复制：xxx」。 */
@Suppress("DEPRECATION")
@Composable
fun rememberCopyText(): (String) -> Unit {
    val clipboard = LocalClipboardManager.current
    val strings = CommonStrings.current
    return remember(clipboard, strings) {
        { text ->
            clipboard.setText(AnnotatedString(text))
            showBriefMessage(strings.copiedText(text))
        }
    }
}
