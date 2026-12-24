package com.xjtu.toolbox.bulletin

import kotlinx.coroutines.*
import com.xjtu.toolbox.platform.Log

/**
 * announce 分支上的文件（公告 `bulletin.json`、大家在问 `feedback-qa.json`）的取数。
 *
 * 都从 GitHub 上的 announce 分支取；分支由 announce.yml 从讨论区「通知公告」生成。
 */
object BulletinApi {
    private const val TAG = "BulletinApi"

    data class FetchResult(
        val items: List<Bulletin>,
        val rawJson: String,
    )

    suspend fun fetch(uaVersion: String): FetchResult? = withContext(Dispatchers.IO) {
        val json = fetchUrlNow(BulletinFileRequest.PRIMARY_BULLETIN_URL, uaVersion)
            ?: fetchFileNow(BulletinFileRequest.BULLETIN_FILE, uaVersion)
        json?.let { raw -> BulletinRules.parseFeedOrNull(raw)?.let { FetchResult(it, raw) } }
    }

    /** announce 分支上的一个 JSON 文件；拿不到返回 null。 */
    suspend fun fetchFile(name: String, uaVersion: String): String? = withContext(Dispatchers.IO) {
        fetchFileNow(name, uaVersion)
    }

    private suspend fun fetchUrlNow(url: String, uaVersion: String): String? {
        val file = BulletinFileRequest.forUrl(url, uaVersion) { message, error -> Log.w(TAG, message, error) }
        return file.fetch { readBulletin(it) }?.json
    }

    private suspend fun fetchFileNow(name: String, uaVersion: String): String? {
        val file = BulletinFileRequest(name, uaVersion) { message, error -> Log.w(TAG, message, error) }
        return file.fetch { readBulletin(it) }?.json
    }
}
