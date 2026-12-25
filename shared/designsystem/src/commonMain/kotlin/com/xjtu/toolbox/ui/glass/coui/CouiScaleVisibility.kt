// 移植自 COUI-Kit `motion/CouiScaleVisibility.kt`（17.0.2，MPL 2.0，见 THIRD_PARTY_NOTICES.md）。
// 模糊半径原厂写的是 30 像素，这里按 3 倍屏折成 10dp，低密度的桌面、网页上不会糊得过头。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.effect.lightEffectsSupported
import kotlinx.coroutines.CoroutineScope

/**
 * 控件出现时弹出来、由糊变清，消失时反过来。普通控件挂 [Modifier.couiScaleVisibility] 就行；
 * 玻璃件不能在外面套图层（见 docs/ui-guidelines.md），把 [CouiScaleVisibilityState] 的三个量交给渲染器。
 *
 * 退场动画期间内容要留着：按 [CouiScaleVisibilityState.isPresent] 决定画不画。能不能点由宿主按 [visible] 管。
 */
@Composable
fun rememberCouiScaleVisibility(visible: Boolean): CouiScaleVisibilityState {
    val scope = rememberCoroutineScope()
    val blur = lightEffectsSupported && !LocalReducedEffects.current
    val radius = with(LocalDensity.current) { HiddenBlurRadius.toPx() }
    val state = remember(scope, radius) { CouiScaleVisibilityState(scope, visible, blur, radius) }
    DisposableEffect(state) { onDispose { state.dispose() } }
    SideEffect { state.updateTarget(visible, blur) }
    return state
}

/** 居中缩放、透明度和模糊一起加在这个控件上。 */
fun Modifier.couiScaleVisibility(state: CouiScaleVisibilityState): Modifier = graphicsLayer {
    val scale = state.scale.value
    scaleX = scale
    scaleY = scale
    alpha = state.alpha.value.coerceIn(0f, 1f)
    renderEffect = state.blurEffect
}

private val HiddenBlurRadius = 10.dp

@Stable
class CouiScaleVisibilityState internal constructor(
    scope: CoroutineScope,
    initialVisible: Boolean,
    initialBlur: Boolean,
    private val hiddenRadius: Float,
) {
    private val scaleSpring = CouiSpring(scope, if (initialVisible) 1f else HiddenScale, MinimumChange)
    private val alphaSpring = CouiSpring(scope, if (initialVisible) 1f else 0f, MinimumChange)
    private val blurSpring = CouiSpring(scope, if (!initialVisible && initialBlur) hiddenRadius else 0f, MinimumChange)
    private var targetVisible = initialVisible
    private var blurEnabled = initialBlur

    val scale: State<Float> get() = scaleSpring.state
    val alpha: State<Float> get() = alphaSpring.state

    /** 加在图标、文字这层的模糊，清晰时为 null。 */
    val blurEffect: RenderEffect? by derivedStateOf {
        blurSpring.value.takeIf { it > 0f }?.let { BlurEffect(it, it, TileMode.Clamp) }
    }

    /** 从开始出现到退场动画全部结束。 */
    var isPresent by mutableStateOf(initialVisible)
        private set

    internal fun updateTarget(visible: Boolean, blur: Boolean) {
        if (visible == targetVisible && blur == blurEnabled) return
        if (visible != targetVisible) {
            targetVisible = visible
            isPresent = true
            alphaSpring.animateTo(if (visible) 1f else 0f, response = .2f, onEnd = ::finishIfHidden)
            scaleSpring.animateTo(if (visible) 1f else HiddenScale, response = .35f, bounce = .35f, onEnd = ::finishIfHidden)
        }
        blurEnabled = blur
        val target = if (blur && !visible) hiddenRadius else 0f
        if (blur && isPresent && (blurSpring.isRunning || blurSpring.value != target)) {
            blurSpring.animateTo(target, response = .3f, onEnd = ::finishIfHidden)
        } else {
            blurSpring.snapTo(target)
            finishIfHidden()
        }
    }

    internal fun dispose() {
        scaleSpring.cancel()
        alphaSpring.cancel()
        blurSpring.cancel()
    }

    private fun finishIfHidden() {
        if (!targetVisible && !alphaSpring.isRunning && !scaleSpring.isRunning && !blurSpring.isRunning) isPresent = false
    }

    private companion object {
        const val HiddenScale = .8f
        const val MinimumChange = 1f / 10000f
    }
}
