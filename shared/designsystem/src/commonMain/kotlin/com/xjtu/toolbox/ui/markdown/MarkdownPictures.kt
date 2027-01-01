package com.xjtu.toolbox.ui.markdown

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.xjtu.toolbox.platform.publicImageLoads
import io.github.dzhz.ui.platform.BitmapLruCache
import io.github.dzhz.ui.platform.decodeImageForWidth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 仅在应用内查看器支持该图片来源时为列表预留缩略图。 */
fun supportsMarkdownImage(url: String): Boolean = githubPictures.supports(url)

internal interface MarkdownPictures {
    /** 仅过滤永久性的来源限制；临时传输失败仍允许重试。 */
    fun supports(url: String): Boolean = true

    val inlineImages: ImageTransformer

    /** 列表里的缩略图已经在内存里时它的大小，能一上来就垫着；没有返回 null。 */
    @Composable
    fun previewSize(url: String): Size? = null

    /** [width] 为 null 时请求原图供缩放查看器使用。 */
    @Composable
    fun Render(
        url: String, description: String?, modifier: Modifier, width: Int?,
        onLoading: (Boolean) -> Unit = {}, onError: () -> Unit = {}, onReady: (Size) -> Unit = {},
    )
}

/** 在未接入 Coil 的平台上复用匿名缩略图取图逻辑；不缓存查看器请求的全尺寸原图。 */
internal class ByteMarkdownPictures(
    private val cache: BitmapLruCache,
    private val accepts: (String) -> Boolean = { true },
    private val load: suspend (String) -> ByteArray?,
) : MarkdownPictures, ImageTransformer {
    override fun supports(url: String) = accepts(url)
    override val inlineImages: ImageTransformer get() = this

    @Composable
    override fun previewSize(url: String) = remember(url) { cache[url]?.let { Size(it.width.toFloat(), it.height.toFloat()) } }

    internal suspend fun read(url: String, width: Int?): ImageBitmap? {
        if (!supports(url)) return null
        val key = width?.let { "$it:$url" }
        if (key != null) cache[key]?.let { return it }
        return try {
            val image = publicImageLoads.read(url, "$width:fit:default", load) {
                decodeImageForWidth(it, width ?: Int.MAX_VALUE)
            } ?: return null
            currentCoroutineContext().ensureActive()
            if (key != null) cache[key] = image
            image
        } catch (failure: Throwable) {
            if (failure is CancellationException || failure is Error) throw failure
            null
        }
    }

    @Composable
    override fun transform(link: String): ImageData? {
        val width = LocalWindowInfo.current.containerSize.width.coerceAtLeast(1)
        return key(link, width) {
            val bitmap by produceState<ImageBitmap?>(null, link, width) { value = read(link, width) }
            remember(bitmap) { bitmap?.let { ImageData(BitmapPainter(it)) } }
        }
    }

    @Composable
    override fun Render(
        url: String, description: String?, modifier: Modifier, width: Int?,
        onLoading: (Boolean) -> Unit, onError: () -> Unit, onReady: (Size) -> Unit,
    ) = key(url, width) {
        val preview = if (width == null) null else remember(url) { cache[url] }
        val loading by rememberUpdatedState(onLoading)
        val failed by rememberUpdatedState(onError)
        val ready by rememberUpdatedState(onReady)
        val bitmap by produceState(preview, url, width) {
            loading(preview != null)
            val result = read(url, width)
            currentCoroutineContext().ensureActive()
            value = result
            if (result == null) failed() else ready(Size(result.width.toFloat(), result.height.toFloat()))
        }
        bitmap?.let { Image(it, description, modifier, contentScale = ContentScale.Fit) }
        Unit
    }
}
