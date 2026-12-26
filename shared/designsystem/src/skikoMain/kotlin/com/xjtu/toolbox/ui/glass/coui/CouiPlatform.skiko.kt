package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.platform.LocalSkikoWindow
import com.xjtu.toolbox.platform.defaultSkikoWindow
import com.xjtu.toolbox.ui.theme.AppFontFamily

internal actual val Canvas.couiRunsShaders: Boolean get() = true

/** 分不出来，只看合成取消的特征（见 isSyntheticRelease）。 */
internal actual fun PointerEvent.isFromPlatform(): Boolean = false

@Composable
internal actual fun displayRefreshRate(): Float =
    (LocalSkikoWindow.current ?: defaultSkikoWindow())?.refreshRateHz?.takeIf { it.isFinite() && it > 0f } ?: 60f

/** 窗口大小随便拖，投影不该跟着变：有物理短边时按实际值算，否则按一般手机的短边（412dp）。 */
@Composable
internal actual fun rememberDisplayShortSideDp(): Lazy<Float> {
    val dp = (LocalSkikoWindow.current ?: defaultSkikoWindow())?.displayShortSideDp?.takeIf { it > 0 }?.toFloat() ?: 412f
    return remember(dp) { lazyOf(dp) }
}

internal actual fun Modifier.Node.observePreDraw(onPreDraw: () -> Unit): () -> Unit = {}

@Composable
internal actual fun couiSystemFontWeight(weight: Int): Int = weight

internal actual fun couiPlatformTextStyle(includeFontPadding: Boolean): PlatformTextStyle? = null

/** 中文字体一行大约是字号的这么多倍；取不到字体度量，按它留行高。 */
private const val LineHeightRatio = 1.32f

internal actual fun couiTextStyle(
    family: String, weight: Int, pixels: Float, lineSpacing: Float, includeFontPadding: Boolean, density: Density,
): TextStyle = with(density) {
    TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight(weight),
        fontSize = pixels.toSp(),
        lineHeight = (pixels * LineHeightRatio * lineSpacing).toSp(),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
}
