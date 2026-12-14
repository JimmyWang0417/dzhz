package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 顶栏表面录下的那层背景；顶栏里的搜索、分类胶囊和圆钮都采它。 */
val LocalCouiToolbarBackdrop = staticCompositionLocalOf<CouiBackdrop?> { null }
internal val LocalCouiToolbarOverlay = staticCompositionLocalOf<SharedTransitionScope?> { null }

/**
 * 叠在渐进模糊上的连续渐变底色（参考 MIUIX `TopAppBarBandBrush` 的五次 smootherstep 曲线）：
 * 颜色跟随当前主题页面背景色，浅色通透不发灰、深色沉稳；在底部 [fadeHeight] 区间用
 * C2 连续的 `6t⁵ - 15t⁴ + 10t³` 平滑归零，一阶与二阶导数在两端均为 0，下沿无硬边与接缝。
 */
private const val BandMaxAlpha = 0.46f
private const val BandEdgeRatio = 0.42f
private const val TintStops = 14
private val TintLead = 40.dp

/** Ken Perlin 五次 smootherstep：两端一阶、二阶导数皆为 0，视觉过渡最柔和。 */
private fun smootherStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * x * (x * (x * 6f - 15f) + 10f)
}

/**
 * 背景从标题栏顶部开始并向下延伸，不改变布局或触摸高度：渐进模糊 + 顶部深灰（照小米相册）。
 * 模糊和压暗在最后 [fadeHeight] 内按同一条二次曲线收到零，下沿不留硬边。
 * [backgroundAlpha] 在绘制阶段读，正文没压到顶栏下面时为 0，整块背景不画。
 * topExtension 在测量时读取，背景向上延伸并平移，不改变内容占位或触摸范围。
 */
@Composable
fun CouiTopAppBarSurface(
    modifier: Modifier = Modifier,
    backdrop: CouiBackdrop = checkNotNull(LocalCouiBackdrop.current) {
        "顶栏需要显式 backdrop 或 ProvideCouiBackdrop 作用域"
    },
    fadeHeight: Dp = CouiTopAppBarDefaults.fadeHeight,
    referenceBlurRadius: Dp = CouiTopAppBarDefaults.referenceBlurRadius,
    bottomExtension: Dp = CouiTopAppBarDefaults.bottomExtension,
    backgroundAlpha: () -> Float = { 1f },
    topExtension: () -> Dp = { 0.dp },
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current.density
    val destination = rememberCouiBackdrop(parent = backdrop)
    // 顶栏仅占屏幕顶部约 12%，单次 1.0x 离屏栅格化供顶栏内所有圆钮/分段条/搜索框复用，
    // 避免每个按钮各自重跑一遍两趟 AGSL 渐进模糊；无按钮消费时 CouiBackdrop 自动跳过录制。
    remember(destination) { destination.setIsolated(true) }
    val blur = Modifier.drawCouiGradientBackdrop(
        backdrop = backdrop,
        fadeHeightPx = fadeHeight.value * density,
        referenceBlurRadiusPx = referenceBlurRadius.value * density,
    )
    // 顶栏不顶着屏幕上沿（抽屉、弹层里）：底色从上沿淡入，否则和上面的把手条之间是一条硬线
    val bandColor = MiuixTheme.colorScheme.background
    var inset by remember { mutableStateOf(false) }
    val tint = Modifier.onGloballyPositioned { inset = it.positionInWindow().y > 1f }.drawWithCache {
        val fade = (fadeHeight.toPx()).coerceAtMost(size.height)
        val edge = ((size.height - fade) / size.height).coerceIn(0f, 1f)
        val lead = if (inset) (TintLead.toPx() / size.height).coerceAtMost(edge) else 0f
        val stops = ArrayList<Pair<Float, Color>>(TintStops * 2 + 1)
        for (i in 0 until TintStops) {
            val t = i / TintStops.toFloat()
            val s = smootherStep(t)
            val enter = if (lead > 0f) smootherStep(t * edge / lead) else 1f
            val alpha = BandMaxAlpha * (1f - (1f - BandEdgeRatio) * s) * enter
            stops += t * edge to bandColor.copy(alpha = alpha)
        }
        for (i in 0..TintStops) {
            val t = i / TintStops.toFloat()
            val fadeOut = 1f - smootherStep(t)
            stops += edge + (1f - edge) * t to bandColor.copy(alpha = BandMaxAlpha * BandEdgeRatio * fadeOut)
        }
        val brush = Brush.verticalGradient(colorStops = stops.toTypedArray(), startY = 0f, endY = size.height)
        onDrawBehind { drawRect(brush) }
    }
    SharedTransitionScope { overlayModifier ->
        Layout(
            modifier = modifier.then(overlayModifier),
            content = {
                Box(Modifier.couiBackdrop(destination)) {
                    // 透明度为 0 时连子层都不画：否则页面一动，看不见的那两遍模糊照样重录重算
                    Box(
                        Modifier.matchParentSize()
                            .drawWithContent { if (backgroundAlpha() > 0f) drawContent() }
                            .graphicsLayer { alpha = backgroundAlpha().coerceIn(0f, 1f) },
                    ) {
                        Spacer(Modifier.matchParentSize().then(blur))
                        Spacer(Modifier.matchParentSize().then(tint))
                    }
                }
                Box {
                    CompositionLocalProvider(
                        LocalCouiToolbarBackdrop provides destination,
                        LocalCouiToolbarOverlay provides this@SharedTransitionScope,
                        content = content,
                    )
                }
            },
        ) { measurables, constraints ->
            val topBar = measurables[1].measure(constraints.copy(minHeight = 0))
            val topExtensionPx = topExtension().roundToPx()
            val background = measurables[0].measure(
                Constraints.fixed(
                    width = topBar.width,
                    height = topBar.height + topExtensionPx + bottomExtension.roundToPx(),
                )
            )
            // 折叠时固定高度的背景随顶栏上移，渐进曲线不随当前栏高重新拉伸。
            layout(topBar.width, topBar.height) {
                background.placeRelative(0, -topExtensionPx)
                topBar.placeRelative(0, 0)
            }
        }
    }
}
