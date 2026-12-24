package com.xjtu.toolbox.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.UIKit.UIImpactFeedbackGenerator
import platform.UIKit.UIImpactFeedbackStyle
import platform.UIKit.UINotificationFeedbackGenerator
import platform.UIKit.UINotificationFeedbackType

/** iOS：Taptic Engine 的 Impact / Notification 两类反馈。 */
@Composable
actual fun rememberHaptics(): HapticsController = remember { IosHapticsController() }

private class IosHapticsController : HapticsController {
    private fun impact(style: UIImpactFeedbackStyle) = UIImpactFeedbackGenerator(style = style).impactOccurred()

    private fun notify(type: UINotificationFeedbackType) =
        UINotificationFeedbackGenerator().notificationOccurred(type)

    override fun tick() = impact(UIImpactFeedbackStyle.UIImpactFeedbackStyleMedium)
    override fun lowTick() = impact(UIImpactFeedbackStyle.UIImpactFeedbackStyleLight)
    override fun success() = notify(UINotificationFeedbackType.UINotificationFeedbackTypeSuccess)
    override fun error() = notify(UINotificationFeedbackType.UINotificationFeedbackTypeError)
}
