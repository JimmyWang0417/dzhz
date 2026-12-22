package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.platform.synchronizedBlock
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.takeFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal data class TextbookImage(
    val status: Int,
    val requestUrl: String,
    val bytes: ByteArray?,
    val location: String? = null,
)

internal fun interface TextbookImages {
    suspend fun fetch(url: String, headers: Map<String, String>, cover: Boolean): TextbookImage
}

/** Shared online reader: use the original cover rules, reader priming and five-page prefetch window. */
internal class Jiaocai1PageLoaderCore(
    private val images: TextbookImages,
    private val disk: Jiaocai1PageDisk,
    private val unwrapVpn: (String) -> String?,
) : Jiaocai1PageBytes {
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefetchJobs = mutableMapOf<String, Job>()
    private var prefetchBook: String? = null
    private val gate = Semaphore(3)
    private val primeLock = Mutex()
    private val primed = mutableMapOf<String, String>()
    // 预取、屏幕页和高清页可同时请求同一文件。按页分锁，先到者落盘后复用，不串行化整本书。
    private val pageLocks = Array(32) { Mutex() }

    override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? =
        withContext(Dispatchers.IO) {
            val stripe = (handle.ssno.hashCode() * 31 + page.fileName.hashCode()).and(pageLocks.lastIndex)
            pageLocks[stripe].withLock {
                cachedImage(handle.ssno, page.fileName)
                    ?.also { if (page.index == 0) disk.markFirstPage(handle.ssno, page.fileName) }
                    ?: gate.withPermit { download(handle, page) }
            }
        }

    override suspend fun coverBytes(url: String): ByteArray? {
        val target = url.takeIf { isReaderOrigin(it, unwrapVpn) } ?: return null
        return withContext(Dispatchers.IO) { gate.withPermit { fetchCover(target) } }
    }

    // 缓存也要通过下载时的图片头检查，截断文件或错误页不能令单页重试永久命中坏数据。
    private suspend fun cachedImage(ssno: String, name: String) =
        disk.read(ssno, name)?.takeIf { it.looksLikeImage() }

    override suspend fun cachedFirstPageBytes(ssno: String): ByteArray? = withContext(Dispatchers.IO) {
        disk.firstPageName(ssno)?.let { name -> cachedImage(ssno, name)?.let { return@withContext it } }
        (0 until Jiaocai1Paging.TYPE_COUNT - 1).firstNotNullOfOrNull { type ->
            cachedImage(ssno, Jiaocai1Paging.fileName(1, type))
        }
    }

    private fun cancelWindow() {
        prefetchJobs.values.forEach { it.cancel() }
        prefetchJobs.clear()
        prefetchBook = null
    }

    override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) = synchronizedBlock(prefetchJobs) {
        if (prefetchBook != handle.ssno) cancelWindow()
        prefetchBook = handle.ssno
        val pages = handle.pages
        val keep = (center - 2..center + 2).mapNotNull { pages.getOrNull(it) }
        val first = pages.firstOrNull()?.fileName
        prefetchJobs.entries.removeAll { (name, job) ->
            if (keep.any { it.fileName == name } || name == first && job.isActive) false else {
                job.cancel()
                true
            }
        }
        for (page in keep) {
            if (prefetchJobs[page.fileName]?.isActive == true) continue
            prefetchJobs[page.fileName] = prefetchScope.launch { pageBytesOrNull(handle, page) }
        }
    }

    override suspend fun evictBook(ssno: String) = withContext(Dispatchers.IO) {
        // 清除前先取消旧窗口，避免过期令牌的预取结果重新写回。
        synchronizedBlock(prefetchJobs) { if (prefetchBook == ssno) cancelWindow() }
        primeLock.withLock { primed.remove(ssno) }
        disk.remove(ssno)
    }

    override fun closePages() {
        synchronizedBlock(prefetchJobs) { cancelWindow() }
        prefetchScope.cancel()
    }

    private suspend fun download(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? {
        prime(handle)
        val response = fetch(Jiaocai1ApiCore.pageUrl(handle, page), IMAGE_HEADERS, cover = false)
        val bytes = response?.imageBytes() ?: return null
        currentCoroutineContext().ensureActive()
        disk.write(handle.ssno, page.fileName, bytes, first = page.index == 0)
        return bytes
    }

    private suspend fun prime(handle: Jiaocai1BookHandle) = primeLock.withLock {
        val first = handle.pages.firstOrNull() ?: return@withLock
        if (primed[handle.ssno] == handle.jpgPath) return@withLock
        val url = Jiaocai1ApiCore.pageUrl(handle, first).replace("?zoom=0", "?pi=2&zoom=0")
        val response = fetch(url, mapOf("Referer" to IMAGE_REFERER), cover = false)
        if (response != null && response.status in 200..299) primed[handle.ssno] = handle.jpgPath
    }

    private suspend fun fetchCover(url: String): ByteArray? {
        var current = url
        repeat(MAX_COVER_HOPS + 1) { hop ->
            val response = fetch(current, COVER_HEADERS, cover = true) ?: return null
            if (response.status !in REDIRECT_CODES) return response.imageBytes()
            if (hop == MAX_COVER_HOPS) return null
            val location = response.location ?: return null
            current = resolveTextbookCoverRedirect(response.requestUrl, location, unwrapVpn) ?: return null
        }
        return null
    }

    private suspend fun fetch(url: String, headers: Map<String, String>, cover: Boolean): TextbookImage? =
        try {
            images.fetch(url, headers, cover)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private fun TextbookImage.imageBytes(): ByteArray? =
        bytes?.takeIf { status in 200..299 && it.looksLikeImage() }

    private companion object {
        const val MAX_COVER_HOPS = 2
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        const val IMAGE_REFERER = "${Jiaocai1ApiCore.BASE}/jpath/reader/reader.shtml"
        const val ACCEPT = "image/avif,image/webp,image/png,image/*;q=0.8,*/*;q=0.5"
        val IMAGE_HEADERS = mapOf("Accept" to ACCEPT, "Referer" to IMAGE_REFERER)
        val COVER_HEADERS = mapOf("Accept" to ACCEPT, "Referer" to "${Jiaocai1ApiCore.BASE}/front/")

        private fun ByteArray.looksLikeImage(): Boolean {
            if (size < 8) return false
            val jpeg = this[0] == 0xFF.toByte() && this[1] == 0xD8.toByte()
            val png = this[0] == 0x89.toByte() && this[1] == 0x50.toByte() &&
                this[2] == 0x4E.toByte() && this[3] == 0x47.toByte()
            val gif = this[0] == 0x47.toByte() && this[1] == 0x49.toByte() && this[2] == 0x46.toByte()
            val webp = this[0] == 0x52.toByte() && this[1] == 0x49.toByte() &&
                this[2] == 0x46.toByte() && this[3] == 0x46.toByte()
            val bmp = this[0] == 0x42.toByte() && this[1] == 0x4D.toByte()
            return jpeg || png || gif || webp || bmp
        }

    }
}

internal fun resolveTextbookCoverRedirect(base: String, location: String, unwrapVpn: (String) -> String?): String? {
    if (!safeUrlText(location)) return null
    val next = runCatching {
        URLBuilder(Url(base)).apply {
            parameters.clear()
            fragment = ""
        }.takeFrom(location).build().toString()
    }.getOrNull() ?: return null
    return next.takeIf { isReaderOrigin(it, unwrapVpn) }
}

private fun isReaderOrigin(raw: String, unwrapVpn: (String) -> String?): Boolean {
    if (!safeUrlText(raw) || !raw.startsWith("http", ignoreCase = true)) return false
    val wire = runCatching { Url(raw) }.getOrNull() ?: return false
    if (wire.user != null || wire.password != null || wire.protocol !in setOf(URLProtocol.HTTP, URLProtocol.HTTPS)) return false
    val target = unwrapVpn(raw)?.let { runCatching { Url(it) }.getOrNull() } ?: wire
    return target.user == null && target.password == null &&
        target.host.equals(Jiaocai1ApiCore.HOST, ignoreCase = true) &&
        target.protocol in setOf(URLProtocol.HTTP, URLProtocol.HTTPS) && target.port == target.protocol.defaultPort
}

private fun safeUrlText(raw: String) = raw.none { it == '\\' || it.isISOControl() }
