package com.xjtu.toolbox.ios

import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import com.xjtu.toolbox.campus.IosCommunity
import kotlinx.coroutines.CancellationException
import okio.Buffer

/** 社区的头像和配图用 Coil 画，它自己不带网络，取图这一步换成我们的匿名连接。第一次画图之前调用。 */
internal fun installIosImages() {
    SingletonImageLoader.setSafe { context ->
        ImageLoader.Builder(context).components { add(IosImageFetcher.Factory) }.build()
    }
}

/** 先看磁盘缓存，没有再下载。这些图都是公开的，存在系统的临时目录里。 */
private class IosImageFetcher(
    private val url: String,
    private val options: Options,
    private val cache: DiskCache?,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val saved = readCache()
        val bytes = saved ?: IosCommunity.image(url)?.also(::writeCache) ?: return null
        return SourceFetchResult(
            source = ImageSource(Buffer().apply { write(bytes) }, options.fileSystem),
            mimeType = null,
            dataSource = if (saved != null) DataSource.DISK else DataSource.NETWORK,
        )
    }

    // 缓存坏了、磁盘满了都不影响看图，当没有缓存
    private fun readCache(): ByteArray? = ignoringFailure {
        if (!options.diskCachePolicy.readEnabled) return@ignoringFailure null
        cache?.openSnapshot(url)?.use { snapshot -> cache.fileSystem.read(snapshot.data) { readByteArray() } }
    }

    private fun writeCache(bytes: ByteArray) {
        if (cache == null || !options.diskCachePolicy.writeEnabled) return
        val editor = ignoringFailure { cache.openEditor(url) } ?: return
        val written = ignoringFailure { cache.fileSystem.write(editor.data) { write(bytes) } } != null
        ignoringFailure { if (written) editor.commit() else editor.abort() }
    }

    private inline fun <T> ignoringFailure(block: () -> T): T? = try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    object Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            if (data.scheme.equals("https", ignoreCase = true)) IosImageFetcher(data.toString(), options, imageLoader.diskCache) else null
    }
}
