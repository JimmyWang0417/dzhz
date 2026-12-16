package com.xjtu.toolbox.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.ui.components.LocalPageVisible
import kotlinx.coroutines.CancellationException

private var nextSensitiveOwner = 0L

// Window privacy is asynchronous. Mask the very first frame as well as any state
// where the OS could not enable protection. Overlapping fields hold separate leases.
actual fun Modifier.sensitive(): Modifier = composed {
    // ShellTabHost precomposes off-screen tabs. Hide their fields and let the old
    // owner leave composition before another page can use the window normally.
    val privacyReady = if (LocalPageVisible.current.value) {
        val owner = remember { (++nextSensitiveOwner).toString() }
        var ready by remember { mutableStateOf(false) }
        DisposableEffect(owner) {
            onDispose { Host.post("devicePrivacyOff", owner) }
        }
        LaunchedEffect(owner) {
            ready = try { Host.call("devicePrivacyOn", owner) == "ok" }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { false }
            if (!ready) Host.notify("未能开启防截屏保护，已隐藏敏感输入框。请退出页面后重试。")
        }
        ready
    } else false
    if (privacyReady) this
    else focusProperties { canFocus = false }
        .clearAndSetSemantics { contentDescription = "敏感内容已隐藏" }
        .drawWithContent { }
}
