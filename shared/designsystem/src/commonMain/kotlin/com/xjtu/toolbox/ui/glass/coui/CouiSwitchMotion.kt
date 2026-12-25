// 移植自 COUI-Kit `switch/CouiSwitchMotion.kt`（17.0.2，MPL 2.0，见 THIRD_PARTY_NOTICES.md）。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope

/** 受控值同步与切换外观；拖动、吸附由 [CouiSwitchDrag] 持有。长度均为像素。 */
internal class CouiSwitchMotion(scope: CoroutineScope, initial: Boolean, private val travel: Float, density: Float, private val rtl: Boolean) {
    private var observed = initial
    private var completedAttachment: Boolean? = null
    private val toggle = CouiSpring(scope, endpoint(initial), minimumChange = .1f)
    private val drag = CouiSwitchDrag(scope, travel, density,
        onPositionChanged = { updatePosition(it, toggling = false) },
        onAttached = ::finishAttachment)

    /** 滑块左边离左锚点多远。 */
    var translation by mutableFloatStateOf(endpoint(initial))
        private set

    /** 滑块横向拉长的倍数，切换到一半时最长。 */
    var stretch by mutableFloatStateOf(1f)
        private set

    /** 开到几成，轨道颜色按它插值。 */
    var fraction by mutableFloatStateOf(if (initial) 1f else 0f)
        private set

    /** 每停稳一次加一，宿主据此核对有没有接受改动。 */
    var settled by mutableIntStateOf(0)
        private set
    var onCommit: (Boolean) -> Unit = {}

    private fun endpoint(checked: Boolean) = if (checked != rtl) travel else 0f

    fun update(checked: Boolean, interactive: Boolean) {
        if (checked != observed) {
            observed = checked
            if (completedAttachment == checked) {
                // 拖动吸附已经到位，不再播一遍切换
                completedAttachment = null
                snap(checked)
            } else animateToggle(checked)
        } else if (!interactive && drag.isActive) {
            // 禁用输入只终止手势，不取消正在播的切换
            cancel()
        }
    }

    fun begin(x: Float): Boolean {
        if (toggle.isRunning || drag.isActive) return false
        completedAttachment = null
        drag.begin(translation, x)
        stretch = 1f
        return true
    }

    fun drag(x: Float) = drag.dragTo(x)

    fun attach(velocity: Float) = drag.attach(velocity)

    /** 宿主没有接受改动时滑回去。 */
    fun reconcile(checked: Boolean) {
        if (completedAttachment == checked) { completedAttachment = null; return }
        completedAttachment = null
        if (!toggle.isRunning && !drag.isActive && abs(translation - endpoint(checked)) >= .1f) animateToggle(checked)
    }

    fun cancel() {
        completedAttachment = null
        snap(observed)
    }

    fun dispose() {
        toggle.cancelComplete()
        drag.cancel()
    }

    private fun finishAttachment() {
        stretch = 1f
        val checked = (translation >= travel / 2f) != rtl
        completedAttachment = checked
        onCommit(checked)
        settled++
    }

    private fun animateToggle(checked: Boolean) {
        drag.cancel()
        if (!toggle.isRunning) toggle.snapTo(translation)
        toggle.animateTo(endpoint(checked), CouiSwitchDefaults.toggleResponse, CouiSwitchDefaults.toggleBounce,
            onFrame = { updatePosition(it, toggling = true) },
            onEnd = { stretch = 1f; settled++ })
    }

    private fun updatePosition(value: Float, toggling: Boolean) {
        translation = value
        val p = value / travel
        val logical = if (rtl) 1f - p else p
        fraction = logical.coerceIn(0f, 1f)
        stretch = if (toggling) stretchAt(logical) else 1f
    }

    private fun snap(checked: Boolean) {
        dispose()
        toggle.snapTo(endpoint(checked))
        translation = endpoint(checked)
        fraction = if (checked) 1f else 0f
        stretch = 1f
    }

    private companion object {
        const val Peak = .34725848f
        const val MaxStretch = .3f

        fun stretchAt(p: Float): Float =
            if (p < Peak) 1f + p / Peak * MaxStretch else 1f + MaxStretch - (p - Peak) / (1f - Peak) * MaxStretch
    }
}
