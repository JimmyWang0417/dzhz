package com.xjtu.toolbox.demo

import com.xjtu.toolbox.emptyroom.*
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.time.Clock

class DemoEmptyRoomSource(private val clock: Clock) : EmptyRoomSource {
    private data class Room(val campus: String, val building: String, val name: String, val seats: Int)

    private val fixtures = listOf(
        Room("兴庆校区", "主楼A", "主楼A-101", 48),
        Room("兴庆校区", "主楼A", "主楼A-203", 96),
        Room("兴庆校区", "主楼C", "主楼C-105", 120),
        Room("兴庆校区", "仲英楼", "仲英楼-202", 60),
        Room("创新港校区", "1号巨构", "1-2050", 72),
    )

    override val isDemo = true
    override val availableSources = listOf(RoomSource.LIVE, RoomSource.CDN)
    override fun availableDates() = List(2) { todayOnCampus(clock).plus(it, DateTimeUnit.DAY).toString() }

    override suspend fun liveSnapshot(campus: String, force: Boolean): LiveSnapshot {
        val rooms = fixtures.withIndex().filter { it.value.campus == campus && it.value.building != "仲英楼" }
            .map { (index, room) ->
                when (index % 3) {
                    0 -> LiveRoom(room.name, room.building, LiveRoomStatus.FREE, seats = room.seats)
                    1 -> LiveRoom(room.name, room.building, LiveRoomStatus.IN_CLASS, 40, room.seats, "示例课程")
                    else -> LiveRoom(room.name, room.building, LiveRoomStatus.IN_USE, 8, room.seats)
                }
            }
        return LiveSnapshot(campus, rooms.map { it.building }.distinct(), rooms, clock.now().toEpochMilliseconds())
    }

    override suspend fun rooms(
        campus: String, buildings: Set<String>, date: String, direct: Boolean, force: Boolean,
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<RoomInfo> {
        if (date !in availableDates()) return emptyList()
        val weekday = LocalDate.parse(date).dayOfWeek.ordinal
        return fixtures.withIndex().filter { it.value.campus == campus && it.value.building in buildings }
            .map { (index, room) ->
                RoomInfo(room.name, room.seats, List(11) { slot ->
                    if (index == 1 || (slot / 2 + weekday + index) % 4 == 0) 1 else 0
                })
            }.also { onProgress(buildings.size, buildings.size) }
    }

    override fun readStaleLive(campus: String): LiveSnapshot? = null
    override fun readStaleRooms(campus: String, buildings: Set<String>, date: String, direct: Boolean): Pair<List<RoomInfo>, Long>? = null
    override suspend fun seatCount(roomName: String): Int? = fixtures.firstOrNull { it.name == roomName }?.seats
}
