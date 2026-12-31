// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** CDN 失败自动直连，教学楼查询最多同时两路。[directClient] 给已登录教务的客户端，用到才调。 */
suspend fun queryRoomTimetable(
    campus: String, buildings: Set<String>, date: String, store: EmptyRoomStore? = null,
    preferDirect: Boolean = false, directClient: suspend () -> OkHttpClient,
): RoomTimetable = withContext(Dispatchers.IO) {
    if (!preferDirect) {
        try {
            val rooms = publicRoomSource(store).rooms(campus, buildings, date, direct = false, force = false) { _, _ -> }
            if (rooms.isNotEmpty()) return@withContext RoomTimetable(rooms, direct = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { }
    }
    val query = directRooms(directClient(), store)
    val known = query.buildings()
    val targets = buildings.filter { it in known }
    require(targets.isNotEmpty()) { "教务暂无这些楼栋：${buildings.joinToString("、")}" }
    val gate = Semaphore(2)
    val results = targets.map { building -> async {
        gate.withPermit {
            runCatching { query.day(campus, building, date) }.onFailure { if (it is CancellationException) throw it }
        }
    } }.awaitAll()
    if (results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
    val skipped = buildings.filter { it !in known } + targets.filterIndexed { i, _ -> results[i].isFailure }
    RoomTimetable(results.flatMap { it.getOrDefault(emptyList()) }.sortedBy { it.name }, direct = true, skipped)
}
