package com.xjtu.toolbox.bulletin

import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * announce 分支上的文件（公告 `bulletin.json`、大家在问 `feedback-qa.json`）的取数。
 *
 * 都从 GitHub 上的 announce 分支取；分支由 announce.yml 从讨论区「通知公告」生成。
 */
object BulletinApi {
    private const val TAG = "BulletinApi"

    private val client = HttpClients.base.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    data class FetchResult(
        val items: List<Bulletin>,
        val rawJson: String,
    )

    suspend fun fetch(uaVersion: String): FetchResult? = withContext(Dispatchers.IO) {
        val json = fetchFileNow(BulletinFileRequest.BULLETIN_FILE, uaVersion)
        json?.let { FetchResult(BulletinRules.parsePayload(it), it) }
    }

    /** announce 分支上的一个 JSON 文件；拿不到返回 null。 */
    suspend fun fetchFile(name: String, uaVersion: String): String? = withContext(Dispatchers.IO) {
        fetchFileNow(name, uaVersion)
    }

    private fun fetchFileNow(name: String, uaVersion: String): String? {
        val file = BulletinFileRequest(name, uaVersion) { message, error -> Log.w(TAG, message, error) }
        return file.fetch { request ->
            val builder = Request.Builder().url(request.url)
            request.headers.forEach { (header, value) -> builder.header(header, value) }
            client.newCall(builder.build()).execute().use { response ->
                request.readResponse(response.code) { response.body?.string().orEmpty() }
            }
        }?.json
    }
}
