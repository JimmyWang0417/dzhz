package com.xjtu.toolbox.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * 全 App 手指最近按在哪（根坐标），屁岱拿来看。不是 State：只在它自己的帧循环里读，
 * 手指动不引起重组。松手后再看 [LINGER_MS] 才回正。
 */
object PidaiTouch {
    private const val LINGER_MS = 900L
    private var x = 0f
    private var y = 0f
    private var down = false
    private var upAt: TimeMark? = null
    private var downY = 0f

    /**
     * 手指正按着页面上下拖（多半在滚列表）。是状态：悬浮球据此先贴边让开，免得一路压着正在看的内容。
     * 拖的是球自己时不算（[orbHeld]）。
     */
    var scrolling by androidx.compose.runtime.mutableStateOf(false)
        private set
    var orbHeld = false

    fun point(): Offset? =
        if (down || upAt?.let { it.elapsedNow().inWholeMilliseconds < LINGER_MS } == true) Offset(x, y) else null

    fun record(p: Offset, pressed: Boolean, slopPx: Float) {
        x = p.x
        y = p.y
        if (pressed) {
            if (!down) downY = p.y
            down = true
            if (!scrolling && !orbHeld && kotlin.math.abs(p.y - downY) > slopPx) scrolling = true
        } else if (down) {
            down = false
            upAt = TimeSource.Monotonic.markNow()
            scrolling = false
        }
    }

    /** 鼠标没按，只是移到了 [p]。 */
    internal fun hover(p: Offset) {
        x = p.x
        y = p.y
        upAt = TimeSource.Monotonic.markNow()
    }
}

/** 挂在 App 最外层，只看不拦：Initial 阶段读位置，不消费事件。 */
fun Modifier.feedPidaiTouch(
    /** 鼠标不按也算：眼睛跟着光标转。 */
    followMouse: Boolean = false,
): Modifier = pointerInput(followMouse) {
    val slop = 24.dp.toPx()
    awaitPointerEventScope {
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull() ?: continue
            PidaiTouch.record(change.position, change.pressed, slop)
            if (followMouse && !change.pressed && change.type == PointerType.Mouse && change.positionChanged()) PidaiTouch.hover(change.position)
        }
    }
}

/** 屁岱的视线：[look] 给 BloubBotIcon 的 gaze，[track] 挂在屁岱自己身上记下它的中心。 */
class PidaiGaze(val look: () -> Offset?, val track: Modifier)

/** 看手指：近处按比例偏，远处只取方向。 */
@Composable
fun rememberPidaiGaze(): PidaiGaze {
    val reach = with(LocalDensity.current) { 160.dp.toPx() }
    return remember(reach) {
        val center = floatArrayOf(Float.NaN, 0f)
        PidaiGaze(
            look = look@{
                val p = PidaiTouch.point() ?: return@look null
                if (center[0].isNaN()) return@look null
                val dx = p.x - center[0]
                val dy = p.y - center[1]
                val k = 1f / maxOf(kotlin.math.hypot(dx, dy), reach)
                Offset(dx * k, dy * k)
            },
            track = Modifier.onGloballyPositioned {
                val c = it.boundsInRoot().center
                center[0] = c.x
                center[1] = c.y
            },
        )
    }
}
