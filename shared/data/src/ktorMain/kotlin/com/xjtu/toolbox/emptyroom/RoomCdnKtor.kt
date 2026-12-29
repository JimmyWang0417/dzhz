// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.publicText
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/** 使用无会话 Cookie 存储的匿名 Ktor 客户端读取公共空教室日课表 CDN。 */
internal fun publicRoomSource(client: HttpClient): EmptyRoomSource = CdnRoomSource { url ->
    try {
        RoomResponse(200, client.publicText(url, null))
    } catch (e: CampusHttpError) {
        RoomResponse(e.status, "")
    }
}

/** 仅保存在内存中的账号级实时教室快照，供页面与模型共用同一份新鲜度策略。 */
internal class SessionRooms(
    private val current: () -> Boolean,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val fetch: suspend (String, Boolean) -> LiveSnapshot,
) {
    private val lock = Mutex()
    @Volatile private var snapshots = emptyMap<String, LiveSnapshot>()

    private fun cached(campus: String, limit: Long) =
        snapshots[campus]?.takeIf { current() && clock() - it.fetchedAt in 0L..limit }

    fun source(base: EmptyRoomSource, interactive: Boolean): EmptyRoomSource = object : EmptyRoomSource by base {
        override val availableSources = listOf(RoomSource.LIVE) + base.availableSources
        override fun readStaleLive(campus: String) = cached(campus, LiveRoomQuery.STALE_MS)

        override suspend fun liveSnapshot(campus: String, force: Boolean): LiveSnapshot = lock.withLock {
            if (!current()) throw CancellationException("账号已切换")
            if (!force) cached(campus, LiveRoomQuery.FRESH_MS)?.let { return@withLock it }
            val result = fetch(campus, interactive)
            currentCoroutineContext().ensureActive()
            if (!current()) throw CancellationException("账号已切换")
            check(result.campus == campus)
            snapshots = snapshots + (campus to result)
            result
        }
    }
}

/** 基于当前 [CampusSession] 派生实时教室快照缓存源。 */
internal fun CampusSession.sessionRooms(current: () -> Boolean): SessionRooms =
    SessionRooms(current) { campus, interactive ->
        liveRooms(campus, interactive)
    }
