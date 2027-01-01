package com.xjtu.toolbox.community

import com.xjtu.toolbox.platform.publicImageLoads
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.media.PictureBox
import io.github.dzhz.ui.media.PictureState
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

private data class CommunityLoadResult(val state: PictureState, val bitmap: ImageBitmap? = null)

/** Shared image decoder for targets without a Coil binary. Only public image bytes are supplied. */
internal class CommunityByteImages(
    private val pictures: BitmapLruCache,
    private val load: suspend (String) -> ByteArray?,
) : CommunityImageSource {

    @Composable
    override fun Render(url: String, description: String?, modifier: Modifier, thumbnail: Boolean) = key(url) {
        val initial = remember(url) {
            pictures[url]?.let { CommunityLoadResult(PictureState.Ready, it) } ?: CommunityLoadResult(PictureState.Loading)
        }
        val result by produceState(initial, url) {
            if (value.state == PictureState.Ready) return@produceState
            try {
                val decoded = pictures[url] ?: publicImageLoads.read(url, "720:crop:default", load) {
                    decodeImageForWidth(it, 720)
                }?.also { pictures[url] = it }
                value = if (decoded != null) CommunityLoadResult(PictureState.Ready, decoded)
                else CommunityLoadResult(PictureState.Failed)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                value = CommunityLoadResult(PictureState.Failed)
            }
        }
        if (thumbnail) {
            PictureBox(result.state, modifier, corner = 10.dp) {
                result.bitmap?.let { Image(it, description, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
        } else {
            Crossfade(result.bitmap, modifier, label = "communityImage") { image ->
                if (image != null) Image(image, description, modifier, contentScale = ContentScale.Crop)
            }
        }
    }
}
