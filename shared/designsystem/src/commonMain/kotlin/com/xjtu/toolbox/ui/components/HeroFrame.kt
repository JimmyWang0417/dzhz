package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.util.singletonState

/**
 * 首页头图此刻的样子：裁剪框和预览照它来，选好什么样，首页就是什么样。
 * 数值都是占头图宽、高的比例，[width] 除外。
 */
@Immutable
data class HeroFrame(
    /** 宽 / 高。 */
    val aspect: Float,
    /** 大卡的位置；空的 = 这会儿没有大卡。 */
    val card: Rect,
    /** 从这里开始往下淡进页面背景。 */
    val fadeStart: Float,
    /** 首页上实际多宽：预览按它缩小图案和主体。 */
    val width: Dp,
) {
    companion object {
        /** 首页还没量过时用的，按常见手机、一张大卡的头部估。 */
        val Phone = HeroFrame(aspect = 1f, card = Rect(0.04f, 0.34f, 0.96f, 0.57f), fadeStart = 0.72f, width = 392.dp)

        /** [size]、[card]、[fade]（底部渐隐多高）都是像素；还没量到时返回 null。 */
        fun of(size: Size, card: Rect, fade: Float, width: Dp): HeroFrame? {
            if (size.width <= 0f || size.height <= 0f) return null
            return HeroFrame(
                aspect = size.width / size.height,
                card = if (card.isEmpty) Rect.Zero
                else Rect(card.left / size.width, card.top / size.height, card.right / size.width, card.bottom / size.height),
                fadeStart = (1f - fade / size.height).coerceIn(0f, 1f),
                width = width,
            )
        }
    }
}

/** 首页量到的 [HeroFrame]；设置页里的弹窗拿不到首页，从这里读。 */
object HeroFrames {
    var current by singletonState { mutableStateOf(HeroFrame.Phone) }
}

/** 头图底部留下多少：先慢后快，淡到完全是页面背景。 */
private val HeroFadeStops = listOf(0f to 1f, 0.3f to 0.82f, 0.65f to 0.32f, 1f to 0f)

/** 擦淡头图底部用的蒙版（配 `BlendMode.DstIn`）。 */
fun heroFadeMask(startY: Float, endY: Float): Brush = Brush.verticalGradient(
    *HeroFadeStops.map { (at, keep) -> at to Color.Black.copy(alpha = keep) }.toTypedArray(),
    startY = startY, endY = endY,
)

/** 裁剪时盖在图上的示意：底部照首页的样子淡进 [page]，大卡的位置框出来。 */
internal fun DrawScope.drawHeroGuide(frame: HeroFrame, page: Color) {
    val start = size.height * frame.fadeStart
    drawRect(
        Brush.verticalGradient(
            *HeroFadeStops.map { (at, keep) -> at to page.copy(alpha = 1f - keep) }.toTypedArray(),
            startY = start, endY = size.height,
        ),
        topLeft = Offset(0f, start),
        size = Size(size.width, size.height - start),
    )
    drawHeroCard(frame, Color.White)
}

/** 大卡那一块：一层薄白加一圈细边，[ink] 是头图上的字色。 */
internal fun DrawScope.drawHeroCard(frame: HeroFrame, ink: Color) {
    if (frame.card.isEmpty) return
    val at = Offset(frame.card.left * size.width, frame.card.top * size.height)
    val card = Size(frame.card.width * size.width, frame.card.height * size.height)
    val radius = CornerRadius(minOf(16.dp.toPx(), card.height / 2f))
    // 深色字的头图上，大卡的玻璃本来就更白
    drawRoundRect(Color.White.copy(alpha = if (ink.luminance() > 0.5f) 0.2f else 0.5f), at, card, radius)
    drawRoundRect(ink.copy(alpha = 0.6f), at, card, radius, style = Stroke(1.dp.toPx()))
}
