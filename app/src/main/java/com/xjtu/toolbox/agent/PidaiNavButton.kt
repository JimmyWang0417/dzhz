@file:JvmName("AndroidPidaiNavButtonKt")

package com.xjtu.toolbox.agent

import androidx.compose.runtime.Composable
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.bot.cast.CastCharacter
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Android 的设备外观偏好和呼吸动画帧率，手势与动画由手机端共享。 */
@Composable
internal fun PidaiNavButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    diameter: Dp = 40.dp,
    excited: Boolean = false,
    selected: Boolean = false,
    thinking: Boolean = false,
    liftUp: Dp = 0.dp,
    paper: Color = MiuixTheme.colorScheme.surface,
    ink: Color = MiuixTheme.colorScheme.onSurface,
    cast: CastCharacter? = null,
    shape: DoubleArray? = null,
    gaze: () -> Offset? = { null },
    glance: PidaiGlance? = null,
    voicePhase: VoicePhase = VoicePhase.IDLE,
    voiceLevel: () -> Float = { 0f },
    onHoldStart: (() -> Unit)? = null,
    onHoldMove: (cancelArmed: Boolean) -> Unit = {},
    onHoldEnd: (cancel: Boolean) -> Unit = {},
) {
    val plain = PidaiAppearanceHost.plain
    MobilePidaiNavButton(
        onClick = onClick,
        modifier = modifier,
        diameter = diameter,
        excited = excited,
        selected = selected,
        thinking = thinking,
        liftUp = liftUp,
        paper = paper,
        ink = ink,
        cast = cast,
        shape = shape,
        gaze = gaze,
        glance = glance,
        voicePhase = voicePhase,
        voiceLevel = voiceLevel,
        onHoldStart = onHoldStart,
        onHoldMove = onHoldMove,
        onHoldEnd = onHoldEnd,
        plain = plain,
        plainBreathModifier = if (plain && thinking) Modifier.preferredFrameRate(FrameRateCategory.Normal) else Modifier,
    )
}
