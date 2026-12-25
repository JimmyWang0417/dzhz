package com.xjtu.toolbox.ui.input

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp

/** 滚轮一格滚多远。 */
internal val WheelStep = 64.dp

/** 剩下的距离每秒走完的快慢：约 0.15 秒走完九成。 */
private const val WheelSpeed = 15f

/**
 * 鼠标停在盖住正文的一条（顶栏）上滚滚轮，替它滚 [target]：这一条自己接了触摸，滚轮到不了下面的正文。
 * 里面的控件先用；没有可滚的正文就不接。
 */
@Composable
internal fun Modifier.forwardWheel(target: () -> ScrollableState?): Modifier {
    if (!LocalInputProfile.current.isPointer) return this
    val latest by rememberUpdatedState(target)
    return pointerInput(Unit) {
        coroutineScope {
            var owed = 0f
            var job: Job? = null
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    if (event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed) continue
                    val change = event.changes.first()
                    val state = latest() ?: continue
                    if (change.isConsumed || change.scrollDelta.y == 0f) continue
                    change.consume()
                    val running = job?.isActive == true
                    owed = (if (running) owed else 0f) + wheelNotches(change.scrollDelta.y) * WheelStep.toPx()
                    if (running) continue
                    job = launch {
                        state.scroll {
                            var last = withFrameNanos { it }
                            while (abs(owed) > 0.5f) {
                                val now = withFrameNanos { it }
                                val step = owed * (1f - exp(-WheelSpeed * (now - last) / 1_000_000_000f))
                                last = now
                                owed -= step
                                // 到头了，剩下的不攒着
                                if (scrollBy(step) == 0f && abs(step) >= 1f) break
                            }
                        }
                    }
                }
            }
        }
    }
}
