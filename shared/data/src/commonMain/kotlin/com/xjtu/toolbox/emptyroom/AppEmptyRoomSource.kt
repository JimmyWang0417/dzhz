// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.requireSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** 没有本机存储的宿主共用一份代码表，免得每次查询都重取。 */
private val sharedCodes = RoomCodes()

/** 教务直查。 */
internal fun directRooms(site: SiteChannel, store: EmptyRoomStore? = null): DirectRooms =
    DirectRooms(store, if (store == null) sharedCodes else RoomCodes(store)) { site.read(it).requireSuccess().text }

/**
 * 空闲教室的三档：公开的当天课表、智慧教室平台的实时占用、直接查教务。后两档用到时才登录。
 *
 * @param openLive 登好智慧教室平台；不可用时抛出能给人看的原因。[openJwxt] 同理。
 * @param store 实时快照、直查结果存在哪里；null 不存。
 */
class AppEmptyRoomSource internal constructor(
    private val timetable: EmptyRoomSource,
    private val store: EmptyRoomStore?,
    private val openLive: suspend () -> SiteChannel,
    private val openJwxt: suspend () -> SiteChannel,
) : EmptyRoomSource {
    override val availableSources: List<RoomSource> = listOf(RoomSource.LIVE, RoomSource.CDN, RoomSource.DIRECT)

    override fun availableDates(): List<String> = timetable.availableDates()

    override suspend fun liveSnapshot(campus: String, force: Boolean): LiveSnapshot = withContext(Dispatchers.IO) {
        LiveRoomApi(openLive(), store).fetchCampus(campus, if (force) 0L else LiveRoomQuery.FRESH_MS)
    }

    override fun readStaleLive(campus: String): LiveSnapshot? = LiveRoomApi.readStale(store, campus)

    override suspend fun rooms(
        campus: String,
        buildings: Set<String>,
        date: String,
        direct: Boolean,
        force: Boolean,
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<RoomInfo> {
        if (buildings.isEmpty()) return emptyList()
        if (!direct) return withContext(Dispatchers.IO) {
            timetable.rooms(campus, buildings, date, direct = false, force = force, onProgress = onProgress)
        }
        return withContext(Dispatchers.IO) {
            val query = directRooms(openJwxt(), store)
            // 逐楼逐节查。[onProgress] 报的是当前这个楼的（已查节数，总节数），由调用方折算成全局进度
            buildings.flatMap { query.day(campus, it, date, force, onProgress) }.sortedBy { it.name }
        }
    }

    /** 断网时的兜底：把几个楼各自存的合并成一份，时间取最新的那个。 */
    override fun readStaleRooms(
        campus: String,
        buildings: Set<String>,
        date: String,
        direct: Boolean,
    ): Pair<List<RoomInfo>, Long>? {
        if (!direct) return timetable.readStaleRooms(campus, buildings, date, direct = false)
        val held = store ?: return null
        val merged = mutableListOf<RoomInfo>()
        var newest = 0L
        for (building in buildings) {
            val key = DirectRooms.resultKey(campus, building, date)
            held.readRoomListStale(key)?.let { stale ->
                merged.addAll(stale)
                newest = maxOf(newest, held.savedAt(key))
            }
        }
        if (merged.isEmpty()) return null
        return merged.sortedBy { it.name } to newest
    }

    override suspend fun seatCount(roomName: String): Int? = timetable.seatCount(roomName)
}
