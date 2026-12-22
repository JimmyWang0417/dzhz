package com.xjtu.toolbox.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.flow.MutableStateFlow

/** A reviewed result may outlive its page. A resume starts a new permission observation window. */
@Composable
fun rememberForegroundSession(lifecycle: Lifecycle): () -> Any? {
    val session = remember(lifecycle) { MutableStateFlow<Any?>(null) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> session.value = Any()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> session.value = null
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            session.value = null
            lifecycle.removeObserver(observer)
        }
    }
    return remember(session) { { session.value } }
}
