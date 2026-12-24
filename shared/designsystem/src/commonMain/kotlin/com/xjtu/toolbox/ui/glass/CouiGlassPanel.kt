package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.coui.CouiFabDefaults
import com.xjtu.toolbox.ui.glass.coui.CouiFloatingRenderer
import com.xjtu.toolbox.ui.glass.coui.CouiFloatingShadow
import com.xjtu.toolbox.ui.glass.coui.CouiFloatingSurface
import com.xjtu.toolbox.ui.glass.coui.CouiShape
import com.xjtu.toolbox.ui.glass.coui.LocalCouiContourGlowEnabled
import com.xjtu.toolbox.ui.glass.coui.LocalCouiDarkTheme
import com.xjtu.toolbox.ui.glass.coui.couiFloatingSurface
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme

/**
 * 通用 COUI 玻璃面板：圆角矩形 + 原厂浮层材质（AGSL 材质、边缘光、内光晕）。
 *
 * 给小岱输入框、屁岱主动气泡这类「内容层上面的浮层」用。采样源用 [pageBackdrop]
 * （由调用方决定采哪一层：输入框采聊天列表那层、气泡采页面内容那层），
 * **不能**直接把浮层自己录进去的那层传进来——那会形成 RenderNode 环。
 *
 * 材质复用 [CouiFabDefaults.material]（原厂有色浮层），形状是 [CouiShape] 平滑圆角；投影给全透明，
 * 外圈光影由调用方自己决定（气泡那圈主色柔影）。
 *
 * 拿不到采样源（经典风格 / 没有显卡加速）时退回 [CouiGlassPanelFallback]：
 * 纯白或纯黑实底，不带任何半透明玻璃感——和「界面质感：经典」是同一种观感。
 */
@Composable
fun CouiGlassPanel(
    pageBackdrop: CouiPageBackdrop?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    /** 面板染色（含 alpha）；[Color.Unspecified] 用主题表面色。 */
    tint: Color = Color.Unspecified,
    /** 兜底实底颜色；[Color.Unspecified] = 纯白（浅色）/ 纯黑（深色）。承白字的表面要传自己的主色。 */
    fallbackColor: Color = Color.Unspecified,
    /** 背后内容的模糊半径（像素）；默认与有色浮层一致。 */
    blurRadius: Float = 10f,
    content: @Composable BoxScope.() -> Unit,
) {
    val backdrop = pageBackdrop.couiSource()
    if (backdrop == null) {
        CouiGlassPanelFallback(modifier, cornerRadius, fallbackColor, content)
        return
    }
    val dark = LocalIsDarkTheme.current
    val density = LocalDensity.current.density
    val contour = LocalCouiContourGlowEnabled.current
    val resolvedTint = if (tint.isSpecified) tint
    else if (dark) Color.Black.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.55f)
    val shape = remember(cornerRadius) { CouiShape(cornerRadius, cornerWeight = 2f) }
    val cornerRadiusPx = cornerRadius.value * density
    val material = remember(resolvedTint, dark, blurRadius) { CouiFabDefaults.material(resolvedTint, dark).copy(blurRadius = blurRadius) }
    val renderer = remember { CouiFloatingRenderer.standalone() }
    val contentLayer = rememberGraphicsLayer()
    var boundsSize by remember { mutableStateOf(IntSize.Zero) }
    CompositionLocalProvider(LocalCouiDarkTheme provides dark) {
        // 尺寸由内容决定：材质层用 matchParentSize（不参与定尺寸），内容层也不再 fillMaxSize。
        // 之前两层都 fillMaxSize，放进 Column 后会被撑满剩余高度，整块玻璃糊满屏幕。
        Box(modifier.onSizeChanged { boundsSize = it }) {
            Box(
                Modifier
                    .matchParentSize()
                    .couiFloatingSurface(
                        backdrop = backdrop,
                        renderer = renderer,
                        material = material,
                        shadow = CouiPanelNoShadow,
                        shape = shape,
                        contentLayer = contentLayer,
                        contourGlowEnabled = contour,
                        foregroundComposition = true,
                    ) {
                        CouiFloatingSurface(
                            bounds = Rect(
                                Offset.Zero,
                                Size(boundsSize.width.toFloat(), boundsSize.height.toFloat()),
                            ),
                            scaleX = 1f,
                            scaleY = 1f,
                            cornerWeight = 2f,
                            // 显式给半径：不传会按 min(宽,高)/2 画成胶囊，长条输入框就圆过头了。
                            cornerRadius = cornerRadiusPx,
                        )
                    },
            )
            Box(
                Modifier
                    .drawWithContent { contentLayer.record { this@drawWithContent.drawContent() } }
                    .clip(shape),
            ) {
                content()
            }
        }
    }
}

/** 面板不要 COUI 那层投影：气泡 / 输入框的外圈光影由调用方给。 */
private val CouiPanelNoShadow = CouiFloatingShadow(
    elevation = 0f,
    color = Color.Transparent,
    lightY = 0f,
    lightZ = 0f,
    lightRadius = 0f,
    causticColor = Color.Transparent,
    layout = Rect.Zero,
    sdf = 1f,
)

/**
 * 没有 COUI 材质时的兜底面板：纯白（浅色）/ 纯黑（深色）实底。
 *
 * 用户定的规矩：兜底一律纯白或纯黑，不要再摆半透明玻璃（那会让人以为是玻璃没生效）。
 */
@Composable
internal fun CouiGlassPanelFallback(
    modifier: Modifier,
    cornerRadius: Dp,
    fallbackColor: Color = Color.Unspecified,
    content: @Composable BoxScope.() -> Unit,
) {
    val dark = LocalIsDarkTheme.current
    val fill = if (fallbackColor == Color.Unspecified) {
        if (dark) Color.Black else Color.White
    } else {
        fallbackColor
    }
    Box(
        modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(fill),
    ) {
        content()
    }
}
