package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.coui.CouiSwitch
import com.xjtu.toolbox.ui.glass.coui.CouiSwitchArt
import com.xjtu.toolbox.ui.glass.coui.CouiSwitchDefaults
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.skin.LocalSkinTone
import com.xjtu.toolbox.ui.skin.drawSkinArt
import top.yukonga.miuix.kmp.basic.ProgressIndicatorColors
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator as MiuixLinearProgressIndicator

/*
 * 开关、进度条的统一入口：开关是 COUI 的，进度条没选主题时就是 MIUIX 的；选了主题换上主题的零件。
 * 页面一律 import 这里的，不直接用 MIUIX 那两个，主题才换得到。
 */

/**
 * 开关。点一下或按住拖都能切；主题只换滑块上的图案和轨道颜色，手势、读屏、大小都不变。
 *
 * 要联网才生效的开关，等结果时传 [loading]：滑块换成转圈，这段时间点不动。
 */
@Composable
fun Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val dark = LocalIsDarkTheme.current
    val tone = LocalSkinTone.current
    val thumb = AppSkins.current?.switchThumb
    val primary = tone?.accent ?: MiuixTheme.colorScheme.primary
    val colors = remember(tone, primary, dark) {
        val base = CouiSwitchDefaults.colors(primary, dark)
        if (tone == null) base else base.copy(uncheckedTrack = lerp(tone.background, tone.ink, if (tone.dark) 0.24f else 0.20f))
    }
    val art: CouiSwitchArt? = remember(thumb) {
        thumb?.let {
            { bounds, on ->
                val picture = if (on) it.on else it.off
                val w = bounds.height * 0.725f
                drawSkinArt(picture, Offset(bounds.center.x - w / 2f, bounds.center.y - w / picture.aspect / 2f), w)
            }
        }
    }
    CouiSwitch(checked, onCheckedChange, modifier, enabled, loading, dark, colors, art)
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
