package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

// Registration and synchronous dispatch run on the controller's UI thread.
internal class PhoneBackDispatcher {
    private val handlers = mutableListOf<() -> Boolean>()

    fun register(handler: () -> Boolean): () -> Unit {
        handlers.add(handler)
        return { handlers.remove(handler) }
    }

    fun dispatch(): Boolean = handlers.asReversed().any { it() }
    fun clear() = handlers.clear()
}

internal val LocalPhoneBack = staticCompositionLocalOf<PhoneBackDispatcher> {
    error("Missing HarmonyOS back dispatcher")
}

@Composable
actual fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
    val dispatcher = LocalPhoneBack.current
    val active = rememberUpdatedState(enabled)
    val visible = rememberUpdatedState(com.xjtu.toolbox.ui.components.LocalPageVisible.current)
    val callback = rememberUpdatedState(onBack)
    // Keep registration order stable while callbacks or enabled flags change.
    DisposableEffect(dispatcher) {
        val unregister = dispatcher.register {
            if (!active.value || !visible.value.value) false else {
                callback.value()
                true
            }
        }
        onDispose { unregister() }
    }
}
