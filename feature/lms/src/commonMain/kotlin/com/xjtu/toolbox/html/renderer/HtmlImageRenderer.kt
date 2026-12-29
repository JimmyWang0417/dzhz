package com.xjtu.toolbox.html.renderer

import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.media.PictureState
import io.github.dzhz.ui.media.PictureBox
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import io.github.dzhz.ui.overlay.rememberElementAnchor
import io.github.dzhz.ui.overlay.elementAnchor
import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.media.PictureViewer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.lms.l10n.LmsStrings
import io.github.dzhz.ui.platform.BitmapLruCache
import io.github.dzhz.ui.platform.decodeImageForWidth
import io.github.dzhz.ui.platform.imageMemoryCacheBudgetBytes
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import io.github.dzhz.ui.media.ZoomableBox

/** 取一张图的字节；取不到返回 null。带不带登录态由调用方决定（dev 上是 Coil 的 `callFactory`）。 */
typealias HtmlImageLoader = suspend (url: String) -> ByteArray?

/** 补全相对地址：`//host/x` 补协议，`/x` 补 [baseUrl] 的站点根；其余原样。 */
internal fun resolveHtmlUrl(url: String, baseUrl: String?): String {
    val u = url.trim()
    return when {
        u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true) -> u
        u.startsWith("//") -> "https:$u"
        u.startsWith("/") && baseUrl != null -> baseUrl.trimEnd('/') + u
        else -> u
    }
}

private sealed interface ImageState {
    data object Loading : ImageState
    data object Failed : ImageState
    data class Ready(val bitmap: ImageBitmap) : ImageState
}

/** 正文里解好的图：按「地址 @ 宽度」缓存，滑出去再滑回来不重新联网、不重新解码。只在主线程读写。 */
private val inlineImages = BitmapLruCache(imageMemoryCacheBudgetBytes() / 2L)

/**
 * 嵌入式图片渲染器。
 * 字节由 [imageLoader] 取（思源学堂的图要带站点登录态，见 `LmsSource.imageBytes`），
 * 在后台按容器宽度降采样解码（[decodeImageForWidth]）并缓存；加载中给一块占位，失败给一行说明文字。
 *
 * **不反色**：学堂富文本里作业截图、板书照片、转成图片的公式混在一起，按 `invert(100%)
 * hue-rotate(180deg)` 整层翻一遍会把照片变成负片，所以图片一律原样显示（见 `HtmlStyle` 类注释）。
 * 代价是白底黑字的公式图在深色页面上仍是一块白 —— 但看不清的东西可以点开看：点一下开全屏，
 * 双指缩放 / 双击放大，左上角关闭按钮或返回键退出（[HtmlImageViewer]）。
 */
@Composable
fun HtmlImage(
    url: String,
    alt: String? = null,
    imageLoader: HtmlImageLoader? = null,
    baseUrl: String? = null,
    cornerRadius: Dp = 8.dp,
    modifier: Modifier = Modifier,
) {
    if (url.isBlank()) return
    val resolved = resolveHtmlUrl(url, baseUrl)
    var viewing by remember(resolved) { mutableStateOf(false) }
    val anchor = rememberElementAnchor()

    BoxWithConstraints(modifier.fillMaxWidth()) {
        // 按容器宽度解，最宽 1600px：正文里的图不需要比屏幕更细
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }.coerceIn(1, 1600)
        val key = "$resolved@$widthPx"
        val state by produceState(inlineImages[key]?.let { ImageState.Ready(it) } ?: ImageState.Loading, key, imageLoader) {
            if (value is ImageState.Ready) return@produceState
            val bytes = imageLoader?.let { load -> runCatching { load(resolved) }.getOrNull() }
            value = bytes?.let { decodeImageForWidth(it, widthPx) }
                ?.also { inlineImages[key] = it }
                ?.let { ImageState.Ready(it) }
                ?: ImageState.Failed
        }

        (state as? ImageState.Ready)?.let {
            HtmlImageViewer(viewing, resolved, it.bitmap, alt, imageLoader, anchor, onDismiss = { viewing = false })
        }

        val strings = LmsStrings.current
        when (val s = state) {
            ImageState.Failed -> Text(
                text = "🖼 " + (alt ?: strings.imageLoadFailed),
                fontSize = TextSizes.Note,
                color = DzhzTheme.colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clip(ContinuousRoundedShape(cornerRadius))
                    .background(DzhzTheme.colors.ink.copy(alpha = 0.04f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
            else -> {
                val bitmap = (s as? ImageState.Ready)?.bitmap
                PictureBox(
                    if (bitmap != null) PictureState.Ready else PictureState.Loading,
                    // 点开时从这张图长到满屏，关掉缩回来
                    Modifier.fillMaxWidth().elementAnchor(anchor)
                        .then(if (bitmap != null) Modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height) else Modifier.height(120.dp)),
                    corner = cornerRadius,
                ) {
                    // 只有真拿到位图才让点：加载中点开是个空的全屏，等于许一个点了不会动的响应
                    if (bitmap != null) Image(
                        bitmap = bitmap,
                        contentDescription = alt ?: strings.imageAlt,
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxSize().clickable { viewing = true },
                    )
                }
            }
        }
    }
}

/**
 * 富文本图片的全屏查看：黑底、双指缩放 / 拖动、双击在 1 倍和 2.5 倍之间切换，
 * 没放大时单击关闭，左上角有关闭按钮。缩放层用 [ZoomableBox]（校历原图、社区帖子图共用同一套）。
 *
 * 先用正文里那张（按容器宽解的）[preview] 顶上，同时在后台按两倍屏宽重解一张更清楚的换上去；
 * 字节通常还在加载器的缓存里，不会真的再联网。
 */
@Composable
private fun HtmlImageViewer(
    open: Boolean, url: String, preview: ImageBitmap, alt: String?, imageLoader: HtmlImageLoader?,
    anchor: ElementAnchor, onDismiss: () -> Unit,
) {
    val strings = LmsStrings.current
    val detailWidth = (LocalWindowInfo.current.containerSize.width * 2).coerceIn(1, 3200)
    PictureViewer(
        open, onDismiss, description = alt ?: strings.imageAlt,
        anchor = { anchor },
        ratio = { preview.width.toFloat() / preview.height },
    ) { _, zoom ->
        // 看着的时候才去取清楚的那张，关掉就放掉
        val bitmap by produceState(preview, url) {
            val bytes = imageLoader?.let { load -> runCatching { load(url) }.getOrNull() } ?: return@produceState
            decodeImageForWidth(bytes, detailWidth)?.let { value = it }
        }
        Image(bitmap = bitmap, contentDescription = null, contentScale = ContentScale.Fit, modifier = zoom)
    }
}
