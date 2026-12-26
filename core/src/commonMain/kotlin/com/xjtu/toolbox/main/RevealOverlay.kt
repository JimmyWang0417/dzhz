package com.xjtu.toolbox.main

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import com.xjtu.toolbox.nav.ButtonMorphCover
import com.xjtu.toolbox.nav.ButtonZoom
import com.xjtu.toolbox.nav.ZoomOrigin
import com.xjtu.toolbox.ui.overlay.CoverWhile
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 扫一扫覆盖层：是否显示、从哪颗圆钮长出来（null = 直接淡入）、展开进度（底下的页面跟着往后退）。 */
internal class QrReveal {
    var show by mutableStateOf(false)
    var source by mutableStateOf<ZoomOrigin?>(null)
    val progress = Animatable(0f)
}

/** 覆盖层长出 / 缩回的时长：和收纳圆钮打开子页同一个时钟。 */
private const val REVEAL_OPEN_MS = 460
private const val REVEAL_CLOSE_MS = 460

/**
 * 搜索、扫一扫这类整屏覆盖层的进出场：给了 [source] 就从那颗圆钮长成整页、收起时缩回去
 * （见 ButtonZoom）；没有起点就淡入淡出。
 *
 * 圆钮全程「挪进」覆盖层：覆盖层借走它的锚点（`CoverWhile`，和子页放大转场藏元素是同一个开关），
 * 面板里画的是它每帧的真实画面（[ZoomOrigin.content]，玻璃透出的底色、高光都在），收起落地那一帧再换回原位，前后像素一致。
 */
@Composable
internal fun RevealOverlay(
    visible: Boolean,
    source: ZoomOrigin?,
    progress: Animatable<Float, AnimationVector1D>,
    screenCornerPx: Float,
    content: @Composable () -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    if (visible) shown = true
    // 起点在打开那一下定死，收起时回到同一处
    val button = remember(shown) { source?.takeIf { shown } }
    val from = remember(button) { button?.boundsInWindow() }
    // 圆钮挪进覆盖层期间藏着、每帧把真实画面录进图层。覆盖层被直接移出组合时 CoverWhile 自动把圆钮还回去
    var lifting by remember { mutableStateOf(false) }
    if (button != null) button.anchor.CoverWhile {
        // 绘制阶段读一次进度：覆盖层每走一帧，圆钮就重录一次
        progress.value
        lifting
    }
    LaunchedEffect(visible) {
        if (visible) {
            if (from != null) lifting = true
            progress.animateTo(1f, tween(REVEAL_OPEN_MS, easing = ButtonZoom.Easing))
        } else if (shown) {
            progress.animateTo(0f, tween(REVEAL_CLOSE_MS, easing = ButtonZoom.Easing))
            // 同一帧：覆盖层撤走、圆钮回原位
            lifting = false
            shown = false
        }
    }
    if (!shown) return
    // 一层淡灰压住后面的内容（底栏也在覆盖层下面），和子页转场的变暗同一个意思
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = ButtonZoom.RECEDE_DIM * progress.value)) }) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = progress.value
                    if (from != null && size.width > 0f) {
                        ButtonZoom.apply(this, from, size, t, screenCornerPx)
                        alpha = ButtonZoom.contentAlpha(t)
                    } else {
                        alpha = t
                    }
                },
        ) { content() }
        if (from != null && button != null) {
            var full by remember { mutableStateOf(Size.Zero) }
            Box(Modifier.fillMaxSize().onSizeChanged { full = Size(it.width.toFloat(), it.height.toFloat()) }) {
                ButtonMorphCover(
                    from, { full }, { progress.value }, screenCornerPx, MiuixTheme.colorScheme.surface,
                    // 圆钮本身是玻璃、只有一圈白色微光：面板从透明长起，贴近按钮时不带深色投影
                    restFill = Color.Transparent,
                    restShadow = false,
                ) { button.content(Modifier.fillMaxSize()) }
            }
        }
    }
}
