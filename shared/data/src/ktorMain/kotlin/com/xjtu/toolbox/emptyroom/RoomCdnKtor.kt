// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.publicText
import io.ktor.client.HttpClient
import com.xjtu.toolbox.account.KtorAccounts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock

internal fun publicRoomSource(client: HttpClient): EmptyRoomSource = CdnRoomSource { url ->
    try {
        RoomResponse(200, client.publicText(url, null))
    } catch (e: CampusHttpError) {
        RoomResponse(e.status, "")
    }
}

/** Account-scoped, in-memory only. Both consumers use the same snapshot and freshness rules. */
internal class SessionRooms(
    private val current: () -> Boolean,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val fetch: suspend (String, Boolean) -> LiveSnapshot,
) {
    private val lock = Mutex()
    @Volatile private var snapshots = emptyMap<String, LiveSnapshot>()

    private fun cached(campus: String, limit: Long) =
        snapshots[campus]?.takeIf { current() && clock() - it.fetchedAt in 0L..limit }

    fun source(base: EmptyRoomSource, interactive: Boolean) = object : EmptyRoomSource by base {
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

internal fun KtorAccounts.sessionRooms(epoch: Long, owner: String) =
    SessionRooms({ ownsSession(epoch, owner) }) { campus, interactive ->
        withAccount(epoch) { it.liveRooms(campus, interactive) }
    }
