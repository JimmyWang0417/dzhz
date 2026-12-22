package com.xjtu.toolbox.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.ui.components.LocalPageSettling
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.PageSignal
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * 校园时间，精确到分钟：可见页面每到整分钟重算，回到前台 / 切回 tab 时立即校准；后台和隐藏 tab 不轮询。
 * 只到分钟：同一分钟里来回切页校准出的是同一个值，不会让调用方白白重组。
 */
@Composable
fun rememberCampusNow(): LocalDateTime {
    var now by remember { mutableStateOf(nowOnCampus().toMinute()) }
    VisiblePageEffect {
        while (true) {
            val exact = nowOnCampus()
            now = exact.toMinute()
            delay((60 - exact.second) * 1_000L)
        }
    }
    return now
}

internal fun LocalDateTime.toMinute(): LocalDateTime = LocalDateTime(date, LocalTime(hour, minute))

/** 页面可见且宿主至少 STARTED 时运行，恢复时从头校准。动画可额外避开转场。 */
@Composable
fun VisiblePageEffect(
    key: Any? = Unit,
    pauseWhileSettling: Boolean = false,
    block: suspend () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val visible = LocalPageVisible.current
    val settling = if (pauseWhileSettling) LocalPageSettling.current else null
    val latest by rememberUpdatedState(block)
    // 在副作用里订阅，避免整页为可见性变化重组。
    LaunchedEffect(lifecycle, visible, settling, key) {
        lifecycle.repeatWhilePageVisible(visible, settling) { latest() }
    }
}

internal suspend fun Lifecycle.repeatWhilePageVisible(
    visible: PageSignal,
    settling: PageSignal?,
    block: suspend () -> Unit,
) {
    snapshotFlow { visible.value && settling?.value != true }.collectLatest { shown ->
        if (shown) repeatOnLifecycle(Lifecycle.State.STARTED) { block() }
    }
}
