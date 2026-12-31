package com.xjtu.toolbox.zyxf

import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

private const val TAG = "ZyxfApi"

private val client: OkHttpClient by lazy {
    HttpClients.base.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
}

private fun <T> ZyxfApi.Query<T>.fetch(): T {
    val request = Request.Builder().url(url).apply {
        this@fetch.headers.forEach { (key, value) -> header(key, value) }
    }.get().build()
    return client.newCall(request).execute().use { result(it.code, it.body?.string().orEmpty()) }
}

fun ZyxfApi.search(keyword: String) = searchQuery(keyword).fetch()

fun ZyxfApi.listFolder(
    folderId: Int = 0,
    sort: ZyxfApi.Sort = ZyxfApi.Sort.MANUAL,
    desc: Boolean = false,
) = folderQuery(folderId, sort, desc).fetch()

fun ZyxfApi.breadcrumb(folderId: Int): String =
    runCatching { breadcrumbQuery(folderId).fetch() }.getOrDefault("")

fun ZyxfApi.fileLink(fileId: Int, forDownload: Boolean = false) = fileQuery(fileId, forDownload).fetch()

/**
 * 下载一份资料，由 [saver] 落到这一端的下载目录并登记，返回落盘的文件名与引用；失败返回 null。
 *
 * 走 `download=1` 取链：服务端会给 OSS 加 `attachment` 头并记一次下载量，
 * 和网页端点下载按钮是同一条路径——不绕开站点的统计。
 *
 * 复用 [ZyxfDownloader]，所以文件会和成绩单、思源课件落在同一个目录、同一份下载记录里。
 * 签名链自带鉴权，不需要 UA 和 cookie。
 */
fun ZyxfApi.download(saver: ZyxfSaver, fileId: Int): ZyxfDownloader.Saved? {
    val link = runCatching { fileLink(fileId, forDownload = true) }.getOrNull() ?: return null
    if (link.url.isBlank()) return null
    return ZyxfDownloader.download(
        saver = saver,
        url = link.url,
        fallbackName = link.name,
        userAgent = null,
        cookie = null,
        referer = null,
        // 接口给的名字是干净的 UTF-8，比从 latin-1 的响应头里猜可靠。
        trustFallbackName = true,
    )
}

/** 整个文件的字节（屁岱读 PDF / Office 用），超过 [maxBytes] 返回 null。 */
fun ZyxfApi.readBytes(fileId: Int, maxBytes: Long = 40L * 1024 * 1024): Pair<String, ByteArray>? {
    val link = runCatching { fileLink(fileId) }.getOrNull() ?: return null
    if (link.sizeBytes > maxBytes) return null
    val req = Request.Builder().url(link.url).get().build()
    return runCatching {
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body ?: return null
            if (body.contentLength() > maxBytes) return null
            // 分块传输不报长度：多缓冲一个字节判超限，别整包 bytes()
            val source = body.source()
            if (source.request(maxBytes + 1)) return null
            link.name to source.readByteArray()
        }
    }.onFailure { Log.w(TAG, "readBytes failed: $fileId", it) }.getOrNull()
}

/** 安卓和桌面的学辅页：走 OkHttp，下载交给 [saverFor] 落盘。 */
abstract class JvmZyxfBrowseHost : ZyxfBrowseHost {
    abstract val saver: ZyxfSaver
    open fun saverFor(entry: ZyxfApi.Entry): ZyxfSaver = saver

    final override val io: CoroutineDispatcher = Dispatchers.IO
    final override suspend fun list(folderId: Int, sort: ZyxfApi.Sort, desc: Boolean): List<ZyxfApi.Entry> =
        ZyxfApi.listFolder(folderId, sort, desc)
    final override suspend fun search(keyword: String): ZyxfApi.SearchResult = ZyxfApi.search(keyword)
    final override suspend fun download(entry: ZyxfApi.Entry): String? = ZyxfApi.download(saverFor(entry), entry.id)?.ref
}
