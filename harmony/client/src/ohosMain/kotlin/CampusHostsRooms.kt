package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.emptyroom.*
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlin.time.Clock

private class MissingTimetable(date: String) : Exception("${date} 的公开课表暂未发布。"),
    com.xjtu.toolbox.error.UserFacingFailure

/** The shared screen only offers sources declared here. Public timetables don't
 * represent live occupancy. Keep at most two daily snapshots in memory. */
internal class PhoneRooms : EmptyRoomSource {
    override val availableSources = listOf(RoomSource.CDN)
    private data class Snapshot(val rooms: List<RoomInfo>, val fetched: Long)
    private var days = emptyMap<String, Snapshot>()
    private val lock = Mutex()

    override fun availableDates(): List<String> {
        val day = todayOnCampus()
        return listOf(day.toString(), day.plus(1, DateTimeUnit.DAY).toString())
    }

    private suspend fun load(date: String, force: Boolean) = lock.withLock {
        val valid = availableDates()
        require(date in valid)
        if (!force) days[date]?.let { return@withLock it }
        val raw = try {
            com.xjtu.toolbox.harmony.publicRequest("$ROOMS$date.json")
        } catch (e: kotlinx.io.IOException) {
            if (e.message == "服务返回 HTTP 404") throw MissingTimetable(date)
            throw e
        }
        val list = withContext(Dispatchers.Default) { parseRooms(raw) }
        Snapshot(list, Clock.System.now().toEpochMilliseconds()).also { fresh ->
            days = days.filterKeys { it in valid } + (date to fresh)
        }
    }

    private fun Snapshot.select(campus: String, buildings: Set<String>) = rooms.mapNotNull { room ->
        val parts = room.name.split(" · ", limit = 3)
        if (parts.size == 3 && parts[0] == campus && parts[1] in buildings) room.copy(name = parts[2]) else null
    }.sortedBy { it.name }

    override suspend fun rooms(
        campus: String, buildings: Set<String>, date: String, direct: Boolean, force: Boolean,
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<RoomInfo> {
        check(!direct)
        if (buildings.isEmpty()) return emptyList()
        return load(date, force).select(campus, buildings)
    }

    override fun readStaleRooms(campus: String, buildings: Set<String>, date: String, direct: Boolean) =
        if (direct) null else days[date]?.let { it.select(campus, buildings) to it.fetched }

    override suspend fun seatCount(roomName: String) = load(availableDates().first(), false).rooms
        .firstOrNull { it.name.substringAfterLast(" · ") == roomName }?.size?.takeIf { it > 0 }

    override fun readStaleLive(campus: String): LiveSnapshot? = null
    override suspend fun liveSnapshot(campus: String, force: Boolean): LiveSnapshot =
        error("公开课表不含实时占用状态")
}
