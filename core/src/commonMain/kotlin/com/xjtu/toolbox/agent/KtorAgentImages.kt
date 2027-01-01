package com.xjtu.toolbox.agent

import androidx.compose.ui.graphics.ImageBitmap
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import io.ktor.http.URLProtocol
import io.ktor.http.parseUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Shared bounded in-memory [AgentImageLoader] backed by a host-supplied safe HTTPS byte fetcher. */
class KtorAgentImageLoader(
    private val fetchBytes: suspend (url: String, maxBytes: Long) -> ByteArray?,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val targetPx: Int = DEFAULT_TARGET_PX,
    private val maxCacheEntries: Int = DEFAULT_MAX_CACHE_ENTRIES,
    private val maxFailedEntries: Int = DEFAULT_MAX_FAILED_ENTRIES,
) : AgentImageLoader {
    init {
        require(maxBytes > 0 && targetPx > 0 && maxCacheEntries > 0 && maxFailedEntries > 0)
    }

    private val cache = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    private val failed = MutableStateFlow<Set<String>>(emptySet())

    override fun cached(url: String): ImageBitmap? = cache.value[url]

    override fun hasFailed(url: String): Boolean = url in failed.value && cached(url) == null

    override suspend fun load(url: String): ImageBitmap? {
        cache.value[url]?.let { return it }
        if (url in failed.value || !url.startsWith("https://", ignoreCase = true) || url.length > 4096 ||
            url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }
        ) return null
        // Redirect and public-network policy remain the responsibility of the host fetcher.
        val bytes = try {
            val parsed = parseUrl(url) ?: return null
            if (parsed.protocol != URLProtocol.HTTPS || parsed.host.isBlank() ||
                !parsed.user.isNullOrEmpty() || !parsed.password.isNullOrEmpty()
            ) return null
            fetchBytes(url, maxBytes) ?: return null
        } catch (failure: Throwable) {
            if (failure is CancellationException || failure is Error) throw failure
            return null // Transport failures must remain retryable.
        }
        val bitmap = if (bytes.isEmpty() || bytes.size > maxBytes) null else try {
            withContext(Dispatchers.Default) {
                val size = decodeImageSize(bytes) ?: return@withContext null
                decodeImage(bytes, size, targetPx)
            }
        } catch (failure: Throwable) {
            if (failure is CancellationException || failure is Error) throw failure
            null
        }
        if (bitmap != null) {
            cache.update { prev ->
                val base = if (prev.size >= maxCacheEntries) {
                    prev.entries.drop(prev.size - maxCacheEntries + 1).associate { it.key to it.value }
                } else prev
                base + (url to bitmap)
            }
        } else {
            failed.update { prev ->
                val base = if (prev.size >= maxFailedEntries) {
                    prev.drop(prev.size - maxFailedEntries + 1).toSet()
                } else prev
                base + url
            }
        }
        return bitmap
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 8L * 1024 * 1024
        const val DEFAULT_TARGET_PX = 1080
        const val DEFAULT_MAX_CACHE_ENTRIES = 24
        const val DEFAULT_MAX_FAILED_ENTRIES = 128
    }
}
