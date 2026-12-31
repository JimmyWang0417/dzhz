// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import kotlinx.coroutines.IO
import kotlin.time.Clock
import kotlinx.io.IOException
import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 实时状态查询。只有"此刻"：接口虽然有 dayTime 参数，但网页从不赋值，给的永远是当前快照，
 * 所以今天/明天、指定节次仍走 CDN / 直查教务。
 */
class LiveRoomApi(private val site: SiteChannel, private val cache: EmptyRoomStore? = null) {

    /**
     * 取一个校区的快照。[maxAgeMs] 内的缓存直接用：同一校区切楼、下拉之外的重组都不必再打平台。
     * 下拉刷新传 0。
     */
    suspend fun fetchCampus(campus: String, maxAgeMs: Long = LiveRoomQuery.FRESH_MS): LiveSnapshot {
        val request = LiveRoomQuery.request(campus)
        if (maxAgeMs > 0) readCached(cache, campus, maxAgeMs)?.let { return it }

        val reply = site.read(request)
        if (!reply.isSuccessful) throw IOException("实时状态请求失败：HTTP ${reply.code}")
        val body = reply.text
        val now = nowMillis()
        val snapshot = parseLiveSnapshot(campus, body, now)
        cache?.let { c ->
            // 存原始响应：解析全靠字符串键，R8 怎么改名都不影响读回来
            withContext(Dispatchers.IO) { c.writeJson(cacheKey(campus), body) }
        }
        return snapshot
    }


    companion object {
        private fun cacheKey(campus: String) = "live|$campus"

        private fun nowMillis() = Clock.System.now().toEpochMilliseconds()

        /**
         * 联网失败时的兜底，调用方要把"几点的数据"标出来。
         * 只认 [LiveRoomQuery.STALE_MS] 以内的：实时状态过几个小时就是另一回事了，隔天的更是误导。
         */
        fun readStale(cache: EmptyRoomStore?, campus: String): LiveSnapshot? =
            readCached(cache, campus, LiveRoomQuery.STALE_MS)

        private fun readCached(cache: EmptyRoomStore?, campus: String, maxAgeMs: Long): LiveSnapshot? {
            val c = cache ?: return null
            val key = cacheKey(campus)
            val savedAt = c.savedAt(key)
            if (savedAt <= 0L) return null
            val age = nowMillis() - savedAt
            if (age < 0 || age > maxAgeMs) return null
            val raw = c.readJsonAnyAge(key) ?: return null
            return runCatching { parseLiveSnapshot(campus, raw, savedAt) }.getOrNull()
        }
    }
}

