package com.xjtu.toolbox.community

import com.xjtu.toolbox.platform.publicImageLoads
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import io.github.dzhz.ui.platform.BitmapLruCache
import io.github.dzhz.ui.platform.decodeImageForWidth
import kotlinx.coroutines.CancellationException

internal fun interface CommunityImageSource {
    @Composable
    fun Render(url: String, description: String?, modifier: Modifier, thumbnail: Boolean)
}

@Composable
internal fun CommunityImage(url: String, description: String?, modifier: Modifier, thumbnail: Boolean = false) {
    communityImages.Render(url, description, modifier, thumbnail)
}

/** Shared image decoder for targets without a Coil binary. Only public image bytes are supplied. */
internal class CommunityByteImages(
    private val pictures: BitmapLruCache,
    private val load: suspend (String) -> ByteArray?,
) : CommunityImageSource {

    @Composable
    override fun Render(url: String, description: String?, modifier: Modifier, thumbnail: Boolean) = key(url) {
        val picture by produceState<ImageBitmap?>(pictures[url], url) {
            if (value == null) {
                try {
                    value = pictures[url] ?: publicImageLoads.read(url, "720:crop:default", load) {
                        decodeImageForWidth(it, 720)
                    }?.also { pictures[url] = it }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // Keep the original initials or thumbnail background.
                }
            }
        }
        Crossfade(picture, modifier, label = "communityImage") { image ->
            if (image != null) Image(image, description, modifier, contentScale = ContentScale.Crop)
        }
    }
}
