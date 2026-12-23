package com.xjtu.toolbox.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.skin.LocalSkinTone
import com.xjtu.toolbox.ui.skin.drawSkinArt
import top.yukonga.miuix.kmp.basic.ProgressIndicatorColors
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator as MiuixLinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch

/*
 * 开关、进度条的统一入口：和 MIUIX 的同名、同参数，没选主题时就是它；选了主题才换上主题的零件。
 * 页面一律 import 这里的，不直接用 MIUIX 那两个，主题才换得到。
 */

/** 开关。主题只换滑块上的图案和轨道颜色，点击、读屏、大小都不变。 */
@Composable
fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val tone = LocalSkinTone.current
    val thumb = AppSkins.current?.switchThumb
    if (tone == null || thumb == null) return MiuixSwitch(checked = checked, onCheckedChange = onCheckedChange, modifier = modifier, enabled = enabled)
    val at by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.72f, stiffness = 700f), label = "switchThumb")
    val track by animateColorAsState(if (checked) tone.accent else lerp(tone.background, tone.ink, if (tone.dark) 0.24f else 0.20f), tween(180), label = "switchTrack")
    Spacer(
        modifier
            .size(49.dp, 28.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .then(
                if (onCheckedChange == null) Modifier
                else Modifier.toggleable(
                    value = checked,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                ),
            )
            .drawBehind {
                drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2f))
                val r = 11.dp.toPx()
                val x = size.height / 2f + (size.width - size.height) * at
                drawCircle(Color.White, r, Offset(x, size.height / 2f))
                val art = if (checked) thumb.on else thumb.off
                val w = r * 1.45f
                drawSkinArt(art, Offset(x - w / 2f, size.height / 2f - w / art.aspect / 2f), w)
            },
    )
}

/** 直条进度。[progress] 为 null 是不知道进度的那种，照旧来回跑；有进度时主题的小东西站在走到的地方。 */
@Composable
fun LinearProgressIndicator(
    modifier: Modifier = Modifier,
    progress: Float? = null,
    /** 页面自己指定了颜色（有含义的那种）就照它的，不换成主题的。 */
    colors: ProgressIndicatorColors? = null,
    height: Dp = ProgressIndicatorDefaults.DefaultLinearProgressIndicatorHeight,
) {
    val tone = LocalSkinTone.current
    val tip = AppSkins.current?.progressTip
    if (tone == null || progress == null || colors != null) {
        MiuixLinearProgressIndicator(progress = progress, modifier = modifier, colors = colors ?: ProgressIndicatorDefaults.progressIndicatorColors(), height = height)
        return
    }
    val track = lerp(tone.background, tone.accent, if (tone.dark) 0.18f else 0.26f)
    Spacer(
        modifier.fillMaxWidth().height(height).drawBehind {
            val radius = CornerRadius(size.height / 2f)
            val done = size.width * progress.coerceIn(0f, 1f)
            drawRoundRect(track, cornerRadius = radius)
            drawRoundRect(tone.accent, size = Size(done, size.height), cornerRadius = radius)
            // 太细的条（2dp 的加载线）上不站东西，会像污点
            if (tip != null && height >= 4.dp) {
                val w = 22.dp.toPx()
                drawSkinArt(tip, Offset((done - w / 2f).coerceIn(0f, (size.width - w).coerceAtLeast(0f)), size.height / 2f - w / tip.aspect * 0.56f), w)
            }
        },
    )
}
