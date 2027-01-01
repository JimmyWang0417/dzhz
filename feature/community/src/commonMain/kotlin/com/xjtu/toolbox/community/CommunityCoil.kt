package com.xjtu.toolbox.community

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.xjtu.toolbox.ui.markdown.markdownThumbCacheKey
import io.github.dzhz.ui.media.PictureBox
import io.github.dzhz.ui.media.PictureState

internal val communityImages = CommunityImageSource { url, description, modifier, thumbnail ->
    val context = LocalPlatformContext.current
    val request = remember(context, url, thumbnail) {
        ImageRequest.Builder(context).data(url).apply {
            if (thumbnail) memoryCacheKey(markdownThumbCacheKey(url)) else crossfade(true)
        }.build()
    }
    if (thumbnail) key(context, url) {
        var state by remember {
            val cache = SingletonImageLoader.get(context).memoryCache
            val cached = cache?.get(MemoryCache.Key(markdownThumbCacheKey(url))) != null
            mutableStateOf(if (cached) PictureState.Ready else PictureState.Loading)
        }
        PictureBox(state, modifier) {
            AsyncImage(
                model = request,
                contentDescription = description,
                onState = {
                    if (it is AsyncImagePainter.State.Success) state = PictureState.Ready
                    if (it is AsyncImagePainter.State.Error) state = PictureState.Failed
                },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else {
        AsyncImage(request, description, modifier, contentScale = ContentScale.Crop)
    }
}
