// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.JsLogin
import com.xjtu.toolbox.auth.SiteSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * 实时状态查询。只有"此刻"：接口虽然有 dayTime 参数，但网页从不赋值，给的永远是当前快照，
 * 所以今天/明天、指定节次仍走 CDN / 直查教务。
 */
class LiveRoomApi(private val site: SiteSession, private val cache: EmptyRoomStore? = null) {

    /**
     * 取一个校区的快照。[maxAgeMs] 内的缓存直接用：同一校区切楼、下拉之外的重组都不必再打平台。
     * 下拉刷新传 0。
     */
    suspend fun fetchCampus(campus: String, maxAgeMs: Long = FRESH_MS): LiveSnapshot {
        val serverCampus = LIVE_CAMPUSES[campus] ?: throw NoDataException("${campus}暂无实时数据")
        if (maxAgeMs > 0) readCached(campus, maxAgeMs)?.let { return it }

        val url = "${JsLogin.BASE_URL}/server/classroomStatus/classroomStatusList".toHttpUrl()
            .newBuilder()
            .addQueryParameter("campusName", serverCampus)
            .addQueryParameter("dayTime", "")
            .build()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "${JsLogin.BASE_URL}/roomStatus")
            .build()
        val body = site.executeWithReAuth(request).use { resp ->
            withContext(Dispatchers.IO) {
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw java.io.IOException("实时状态请求失败：HTTP ${resp.code}")
                text
            }
        }
        val now = System.currentTimeMillis()
        val snapshot = parseLiveSnapshot(campus, body, now)
        cache?.let { c ->
            // 存原始响应：解析全靠字符串键，R8 怎么改名都不影响读回来
            withContext(Dispatchers.IO) { c.writeJson(cacheKey(campus), body) }
        }
        return snapshot
    }

    /**
     * 联网失败时的兜底，调用方要把"几点的数据"标出来。
     * 只认 [STALE_MS] 以内的：实时状态过几个小时就是另一回事了，隔天的更是误导。
     */
    fun readStale(campus: String): LiveSnapshot? = readCached(campus, STALE_MS)

    private fun readCached(campus: String, maxAgeMs: Long): LiveSnapshot? {
        val c = cache ?: return null
        val key = cacheKey(campus)
        val savedAt = c.savedAt(key)
        if (savedAt <= 0L) return null
        val age = System.currentTimeMillis() - savedAt
        if (age < 0 || age > maxAgeMs) return null
        val raw = c.readJsonAnyAge(key) ?: return null
        return runCatching { parseLiveSnapshot(campus, raw, savedAt) }.getOrNull()
    }

    companion object {
        /** 平台的数据本身按分钟级刷新，一分钟内重复打没有意义。 */
        const val FRESH_MS = 60_000L

        /** 兜底能接受的最老快照：两小时，大约两节大课。 */
        const val STALE_MS = 2 * 60 * 60_000L

        private fun cacheKey(campus: String) = "live|$campus"
    }
}

