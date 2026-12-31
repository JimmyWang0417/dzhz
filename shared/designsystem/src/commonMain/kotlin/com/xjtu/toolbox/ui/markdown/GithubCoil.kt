package com.xjtu.toolbox.ui.markdown

import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Dimension
import coil3.size.Size as CoilSize
import com.mikepenz.markdown.coil3.Coil3ImageTransformerImpl

/** 基于 Coil3 的默认 Markdown 图片渲染实现。 */
internal val githubPictures: MarkdownPictures = object : MarkdownPictures {
    override val inlineImages = Coil3ImageTransformerImpl

    @Composable
    override fun previewSize(url: String): Size? {
        val context = LocalPlatformContext.current
        return remember(url) {
            SingletonImageLoader.get(context).memoryCache?.get(MemoryCache.Key(markdownThumbCacheKey(url)))?.image
                ?.takeIf { it.width > 0 && it.height > 0 }
                ?.let { Size(it.width.toFloat(), it.height.toFloat()) }
        }
    }

    @Composable
    override fun Render(
        url: String, description: String?, modifier: Modifier, width: Int?,
        onLoading: (Boolean) -> Unit, onError: () -> Unit, onReady: (Size) -> Unit,
    ) {
        val request = ImageRequest.Builder(LocalPlatformContext.current).data(url)
        if (width == null) request.size(CoilSize.ORIGINAL)
        else request.crossfade(true).placeholderMemoryCacheKey(markdownThumbCacheKey(url))
            .size(CoilSize(Dimension(width), Dimension.Undefined))
        AsyncImage(
            model = request.build(), contentDescription = description, modifier = modifier,
            contentScale = ContentScale.Fit,
            onLoading = { onLoading(it.painter != null) },
            onError = { onError() },
            onSuccess = { onReady(it.painter.intrinsicSize) },
        )
    }
}
