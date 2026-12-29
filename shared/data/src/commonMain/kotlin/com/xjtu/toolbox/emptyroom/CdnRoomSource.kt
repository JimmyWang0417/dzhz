// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 公开日课表。实时占用和教务直查由各自的已登录数据源提供。 */
internal class CdnRoomSource(
    store: EmptyRoomStore? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val get: suspend (String) -> RoomResponse,
) : EmptyRoomSource {
    private val cdn = RoomCdn(store)
    private val lock = Mutex()

    override val availableSources = listOf(RoomSource.CDN)
    override fun availableDates() = cdn.dates()

    override suspend fun rooms(
        campus: String, buildings: Set<String>, date: String, direct: Boolean, force: Boolean,
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<RoomInfo> {
        require(!direct)
        if (buildings.isEmpty()) return emptyList()
        return withContext(dispatcher) {
            lock.withLock {
                val data = cdn.day(date, force, requiredCampus = campus) { fetch(it) }
                cdn.select(data, campus, buildings)
            }
        }
    }

    override fun readStaleRooms(campus: String, buildings: Set<String>, date: String, direct: Boolean) =
        if (direct) null else cdn.stale(campus, buildings, date)

    private suspend fun fetch(url: String) = get(url).also { currentCoroutineContext().ensureActive() }

    override suspend fun seatCount(roomName: String) = withContext(dispatcher) {
        lock.withLock { cdn.seatCount(roomName) { fetch(it) } }
    }

    override fun readStaleLive(campus: String): LiveSnapshot? = null
    override suspend fun liveSnapshot(campus: String, force: Boolean): LiveSnapshot =
        error("实时状态暂不可用，可以换成课表数据")
}
