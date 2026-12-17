package com.xjtu.toolbox.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.LocalPageVisible
import kotlinx.coroutines.CancellationException

/** Passwords, credentials and scannable payment codes request platform protection. */
expect fun Modifier.sensitive(): Modifier

/** Platforms with asynchronous window protection fail closed, including during the first frame. */
internal fun Modifier.protectedWhileVisible(
    allocate: () -> String,
    acquire: suspend (String) -> Boolean,
    release: (String) -> Unit,
): Modifier = composed {
    val protectedNow = if (LocalPageVisible.current.value) {
        val owner = remember { allocate() }
        var ready by remember { mutableStateOf(false) }
        DisposableEffect(owner) { onDispose { release(owner) } }
        LaunchedEffect(owner) {
            ready = try { acquire(owner) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { false }
            if (!ready) showBriefMessage("未能开启防截屏保护，已隐藏敏感内容。请退出页面后重试。")
        }
        ready
    } else false
    if (protectedNow) this
    else focusProperties { canFocus = false }
        .clearAndSetSemantics { contentDescription = "敏感内容已隐藏" }
        .drawWithContent { }
}
