package com.xjtu.toolbox.ui.markdown

import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.xjtu.toolbox.platform.BitmapLruCache
import com.xjtu.toolbox.platform.decodeImageForWidth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only reserve list thumbnails for sources the post viewer can load in-app. */
fun supportsMarkdownImage(url: String): Boolean = githubPictures.supports(url)

internal interface MarkdownPictures {
    /** Permanent source restrictions only. Transient transport failures remain retryable. */
    fun supports(url: String): Boolean = true

    val inlineImages: ImageTransformer

    /** null width requests the original for the zoom viewer. */
    @Composable
    fun Render(
        url: String, description: String?, modifier: Modifier, width: Int?,
        onLoading: (Boolean) -> Unit = {}, onError: () -> Unit = {}, onReady: (Size) -> Unit = {},
    )
}

/** Reuse the anonymous thumbnail source on targets without Coil. Never cache full-size viewer images. */
internal class ByteMarkdownPictures(
    private val cache: BitmapLruCache,
    private val accepts: (String) -> Boolean = { true },
    private val load: suspend (String) -> ByteArray?,
) : MarkdownPictures, ImageTransformer {
    override fun supports(url: String) = accepts(url)
    override val inlineImages: ImageTransformer get() = this

    internal suspend fun read(url: String, width: Int?): ImageBitmap? {
        if (!supports(url)) return null
        val key = width?.let { "$it:$url" }
        if (key != null) cache[key]?.let { return it }
        return try {
            val bytes = load(url) ?: return null
            val image = decodeImageForWidth(bytes, width ?: Int.MAX_VALUE) ?: return null
            currentCoroutineContext().ensureActive()
            if (key != null) cache[key] = image
            image
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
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
