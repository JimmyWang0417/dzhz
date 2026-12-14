package com.xjtu.toolbox.html.renderer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.platform.BitmapLruCache
import com.xjtu.toolbox.platform.decodeImageForWidth
import com.xjtu.toolbox.platform.imageMemoryCacheBudgetBytes
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.xjtu.toolbox.ui.components.ZoomableBox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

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

    // 占位底色始终跟随主题（图还没到时别闪一块纯白）
    val placeholderColor = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.04f)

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

        if (viewing && state is ImageState.Ready) {
            HtmlImageViewer(resolved, (state as ImageState.Ready).bitmap, alt, imageLoader, onDismiss = { viewing = false })
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(cornerRadius))
                .background(placeholderColor)
                // 只有真拿到位图才让点：加载中和失败状态点开是个空的全屏，等于许一个点了不会动的响应
                .then(if (state is ImageState.Ready) Modifier.clickable { viewing = true } else Modifier)
        ) {
            when (val s = state) {
                is ImageState.Ready -> Image(
                    bitmap = s.bitmap,
                    contentDescription = alt ?: "图片",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth(),
                )
                ImageState.Loading -> Box(Modifier.fillMaxWidth().height(120.dp))
                ImageState.Failed -> Text(
                    text = "🖼 " + (alt ?: "图片加载失败"),
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 10.dp, vertical = 8.dp),
                )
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
private fun HtmlImageViewer(url: String, preview: ImageBitmap, alt: String?, imageLoader: HtmlImageLoader?, onDismiss: () -> Unit) {
    val detailWidth = (LocalWindowInfo.current.containerSize.width * 2).coerceIn(1, 3200)
    val bitmap by produceState(preview, url) {
        val bytes = imageLoader?.let { load -> runCatching { load(url) }.getOrNull() } ?: return@produceState
        decodeImageForWidth(bytes, detailWidth)?.let { value = it }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            // 换上清楚的那张时不重置缩放：按地址认
            ZoomableBox(Modifier.fillMaxSize(), key = url, onTap = onDismiss) { zoom ->
                Image(
                    bitmap = bitmap,
                    contentDescription = alt ?: "图片",
                    contentScale = ContentScale.Fit,
                    modifier = zoom,
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.statusBarsPadding().padding(8.dp)) {
                Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White)
            }
        }
    }
}
