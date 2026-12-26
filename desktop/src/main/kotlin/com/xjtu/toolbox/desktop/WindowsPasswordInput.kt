package com.xjtu.toolbox.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.awaitCancellation

/**
 * Compose Desktop 的密码掩码只管显示，仍会把输入会话交给 AWT。
 * Windows 密码框只接收直接按键和粘贴。失焦时 Compose 自动取消会话，
 * 下一个普通输入框仍按原路径启用输入法，不切换系统输入法或修改窗口设置。
 */
@Composable
internal fun WindowsPasswordInput(
    isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
    content: @Composable () -> Unit,
) {
    if (isWindows) InterceptPlatformTextInput(passwordInterceptor, content) else content()
}

@OptIn(ExperimentalComposeUiApi::class)
private val passwordInterceptor = PlatformTextInputInterceptor { request, next ->
    when (request.imeOptions.keyboardType) {
        KeyboardType.Password, KeyboardType.NumberPassword -> awaitCancellation()
        else -> next.startInputMethod(request)
    }
}
