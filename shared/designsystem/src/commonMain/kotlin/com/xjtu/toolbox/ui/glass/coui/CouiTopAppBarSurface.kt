package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 顶栏表面录下的那层背景；顶栏里的搜索、分类胶囊和圆钮都采它。 */
val LocalCouiToolbarBackdrop = staticCompositionLocalOf<CouiBackdrop?> { null }
internal val LocalCouiToolbarOverlay = staticCompositionLocalOf<SharedTransitionScope?> { null }

/**
 * 背景从标题栏顶部开始并向下延伸，不改变布局或触摸高度：渐进模糊 + 顶部深灰（照小米相册）。
 * 模糊和压暗在最后 [fadeHeight] 内按同一条二次曲线收到零，下沿不留硬边。
 * [backgroundAlpha] 在绘制阶段读，正文没压到顶栏下面时为 0，整块背景不画。
 * topExtension 在测量时读取，背景向上延伸并平移，不改变内容占位或触摸范围。
 * [blockTouches] 为 true 时空白处也算点在顶栏上，按不到、也拖不动被它盖住的正文；
 * 首页展开时顶栏下面就是问候区，要把触摸让给正文，传 false。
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
    blockTouches: Boolean = true,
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
    // 顶栏总是贴着自己容器的顶边：整页时是屏幕顶，半屏面板里是面板顶，把手浮在上面
    // （容器顶上那一截由 LocalContainerTopInset 让出，#982）。所以底色从上沿就是最浓，不按位置猜
    val bandColor = MiuixTheme.colorScheme.background
    val tint = Modifier.mobileTopBarTint(bandColor, fadeHeight)
    SharedTransitionScope { overlayModifier ->
        Layout(
            modifier = modifier.then(overlayModifier)
                // 空白处也参与命中，挡住下层正文，栏内控件照常自己处理事件
                .then(if (blockTouches) Modifier.pointerInput(Unit) {} else Modifier),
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
