package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.HostError
import kotlinx.coroutines.launch

@Composable
actual fun rememberShareLink(): (title: String, url: String) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { title, url ->
            scope.launch {
                try {
                    Host.call("share", if (title.isBlank()) url else "$title\n$url")
                } catch (e: HostError) {
                    if (!e.message.orEmpty().startsWith("已取消")) showBriefMessage("无法打开系统分享面板")
                }
            }
        }
    }
}
