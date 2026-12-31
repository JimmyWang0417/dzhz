// l10n-ignore-file
package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.OutputStream
import java.util.concurrent.TimeUnit

private const val TAG = "LmsFiles"

fun AppLmsSource(site: SiteSession, sink: LmsDownloadSink = LmsDownloadSink.Unsupported): AppLmsSource =
    lmsSource({ site }, sink)

/** 页面先显示缓存，第一次取数时才要会话。 */
fun lmsSource(
    siteProvider: suspend () -> SiteSession,
    sink: LmsDownloadSink,
    siteUrl: String = LmsLogin.BASE_URL,
): AppLmsSource = AppLmsSource(siteProvider, SessionLmsFiles(siteProvider, sink), siteUrl)

/** 安卓、桌面、网页服务端的学堂文件：OkHttp 边下边写，存到 [sink] 给的位置。 */
internal class SessionLmsFiles(
    private val site: suspend () -> SiteSession,
    private val sink: LmsDownloadSink,
) : LmsFiles {
    override val canSave: Boolean get() = true
    override fun publicPathLabel(): String = sink.publicPathLabel()
    override val supportsVideoQueue: Boolean get() = sink.supportsVideoQueue

    override suspend fun queueReplayVideos(
        courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>,
    ): Int = sink.queueReplayVideos(courseName, activityTitle, activityId, videos)

    override suspend fun replayDownloadStates(activityId: Int): Map<String, String> = sink.replayDownloadStates(activityId)

    /**
     * 校内的图走学堂会话取：校外要靠它改走 WebVPN，老课件里还有不少 `http://` 的图。
     * 外站图用一个干净的客户端取。
     */
    override suspend fun image(url: String): ByteArray? {
        val target = if (url.startsWith('/') && !url.startsWith("//")) LmsLogin.BASE_URL + url else url
        val host = runCatching { java.net.URI(target).host }.getOrNull()?.lowercase() ?: return null
        if (host == "xjtu.edu.cn" || host.endsWith(".xjtu.edu.cn")) return bytes(target)
        return runCatching {
            externalImages.newCall(Request.Builder().url(target).get().build()).execute().use { r ->
                if (r.isSuccessful) r.body.bytes() else null
            }
        }.getOrNull()
    }

    override suspend fun upload(upload: LmsUpload): ByteArray? =
        lmsUploadContentUrl(upload, allowPreview = true)?.let { bytes(it) }

    override suspend fun save(job: LmsDownloadJob): LmsDownloadResult {
        // 跨模块的公开属性不能智能转换，先取出来
        val upload = job.upload
        val url = if (upload != null) lmsUploadContentUrl(upload, allowPreview = false) else job.url
        return sink.save(job) { out -> if (url == null) LmsDownloadResult.Failed else copy(url, out) }
    }

    /**
     * 官方下载就是 GET /api/uploads/{id}/blob。
     * 活动未结束时 200 或 302 到 media.xjtu.edu.cn（带 timestamp/token）；
     * 已结束时学堂直接 403。不要再换别的 URL。
     */
    internal suspend fun copy(url: String, out: OutputStream): LmsDownloadResult = fetch(url, LmsDownloadResult.Failed) { r ->
        when {
            r.code == 403 -> LmsDownloadResult.Forbidden
            !r.isSuccessful -> LmsDownloadResult.Failed
            else -> {
                r.body.byteStream().use { it.copyTo(out) }
                LmsDownloadResult.Ok
            }
        }
    }

    internal suspend fun bytes(url: String): ByteArray? = fetch(url, null) { r -> if (r.isSuccessful) r.body.bytes() else null }

    private suspend fun <T> fetch(url: String, failed: T, read: (Response) -> T): T = try {
        val request = Request.Builder().url(url)
            .apply { LmsLogin.API_HEADERS.forEach { (name, value) -> header(name, value) } }.build()
        site().executeWithReAuth(request).use { r ->
            if (!r.isSuccessful) Log.w(TAG, "$url → HTTP ${r.code}")
            read(r)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "$url failed", e)
        failed
    }

    private companion object {
        val externalImages: OkHttpClient by lazy { OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build() }
    }
}
