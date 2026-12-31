// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.*
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.*
import kotlin.time.Clock

internal data class RoomResponse(val status: Int, val body: String)

/** 公开日课表的请求、缓存、兜底和座位查询，各端共用。不在锁中执行网络调用。 */
internal class RoomCdn(
    private val cache: EmptyRoomStore? = null,
    private val today: () -> LocalDate = { todayOnCampus() },
) {
    private data class Snapshot(val data: JsonObject, val savedAt: Long, val day: String)
    private val lock = Any()
    private val days = mutableMapOf<String, Snapshot>()
    private val seats = mutableMapOf<String, Int?>()

    fun dates(): List<String> {
        val day = today()
        return listOf(day.toString(), day.plus(1, DateTimeUnit.DAY).toString())
    }

    private fun snapshot(date: String, day: String): JsonObject? {
        synchronizedBlock(lock) { days[date]?.takeIf { it.day == day } }?.let { return it.data }
        val key = "cdn_day_$date"
        val body = cache?.readJson(key, EmptyRoomStore.CDN_RESULT_TTL_DAYS) ?: return null
        val data = body.safeParseJsonObject()
        remember(date, day, data, cache.savedAt(key))
        return data
    }

    private fun remember(date: String, day: String, data: JsonObject, savedAt: Long) {
        synchronizedBlock(lock) {
            days.remove(date)
            if (days.size >= 2) days.remove(days.keys.first())
            days[date] = Snapshot(data, savedAt, day)
        }
    }

    /** 手上有没有这一天的表，不管多旧。 */
    private fun holds(date: String) =
        synchronizedBlock(lock) { date in days } || cache?.readJsonAnyAge("cdn_day_$date") != null

    /**
     * 某天全校的课表。[campus] 是正要查的校区：新表里没有它，多半是上游没生成完整。
     * 手上已有这一天的表就报没有数据、不覆盖；手上没有时照样收下，别的校区还能用。
     */
    inline fun day(date: String, campus: String? = null, force: Boolean = false, get: (String) -> RoomResponse): JsonObject {
        val day = today().toString()
        if (!force) snapshot(date, day)?.let { return it }
        require(LocalDate.parse(date).toString() == date)
        val response = get("https://gh-release.xjtutoolbox.com/?file=static/empty_room/$date.json")
        if (response.status == 404) throw NoDataException(
            if (date > day) "明天的数据一般中午过后才生成，可以晚点再看"
            else "CDN 课表源今天没有更新（上游每天生成，这次没成功）"
        )
        if (response.status !in 200..299) throw RuntimeException("请求失败: HTTP " + response.status)
        val data = response.body.safeParseJsonObject()
        check(data.values.any { it is JsonObject }) { "空教室课表为空" }
        if (campus != null && data.obj(campus) == null && holds(date)) throw NoDataException("暂无 $campus 的数据")
        cache?.writeJson("cdn_day_$date", response.body)
        remember(date, day, data, Clock.System.now().toEpochMilliseconds())
        return data
    }

    /** 联网失败时的兜底：这个实例取过的那份，没有就用存下的那份，不管多旧。第二项是取到的时刻。 */
    fun stale(campus: String, buildings: Set<String>, date: String): Pair<List<RoomInfo>, Long>? {
        val snapshot = synchronizedBlock(lock) { days[date] } ?: stored(date) ?: return null
        if (snapshot.savedAt <= 0 || snapshot.data.obj(campus) == null) return null
        return select(snapshot.data, campus, buildings).takeIf { it.isNotEmpty() }?.let { it to snapshot.savedAt }
    }

    private fun stored(date: String): Snapshot? {
        val key = "cdn_day_$date"
        val data = cache?.readJsonAnyAge(key)?.let { runCatching { it.safeParseJsonObject() }.getOrNull() } ?: return null
        return Snapshot(data, cache.savedAt(key), date)
    }

    fun select(data: JsonObject, campus: String, buildings: Set<String>, requireBuilding: Boolean = false): List<RoomInfo> {
        val campusData = data.obj(campus) ?: throw NoDataException("暂无 $campus 的数据")
        return buildings.flatMap { building ->
            val buildingData = campusData.obj(building)
            if (buildingData == null && requireBuilding) throw NoDataException("暂无 $campus - $building 的数据")
            buildingData.orEmpty().mapNotNull { (name, json) -> parseRoomEntry(name, json) }
        }.sortedBy { it.name }
    }

    private fun parseRoomEntry(name: String, json: JsonElement): RoomInfo? {
        if (name == "null" || name.isBlank() || json !is JsonObject) return null
        return try {
            // 一节损坏时舍弃整行，不能把后续时段向前挪。
            val status = json.requireArr("status").map { it.intValue }
            if (status.isEmpty()) return null
            RoomInfo(name, json["size"]?.takeUnless { it.isNull }?.intValue ?: 0, status)
        } catch (_: Exception) {
            null
        }
    }

    inline fun seatCount(location: String, get: (String) -> RoomResponse): Int? {
        if (location.isBlank()) return null
        val hit = synchronizedBlock(lock) { seats.containsKey(location) to seats[location] }
        if (hit.first) return hit.second
        cache?.readJson(EmptyRoomStore.SEAT_CACHE_KEY, EmptyRoomStore.SEAT_TTL_DAYS)?.let { raw ->
            runCatching {
                val saved = raw.safeParseJsonObject().mapValues { (_, v) -> if (v.isNull) null else v.intValue }
                synchronizedBlock(lock) { seats.putAll(saved) }
                if (location in saved) return saved[location]
            }
        }
        val data = try {
            day(today().toString(), get = get)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return rememberSeat(location, findSeat(data, location))
    }

    private fun findSeat(data: JsonObject, location: String): Int? {
        for (campus in data.values.filterIsInstance<JsonObject>()) {
            for ((building, rooms) in campus) {
                if (rooms !is JsonObject) continue
                if (location.startsWith(building)) {
                    val number = location.removePrefix(building).trimStart('-', ' ', '/')
                    if (number.isNotBlank()) rooms.capacity(number)?.let { return it }
                }
                rooms.capacity(location)?.let { return it }
            }
        }
        return null
    }

    private fun JsonObject.capacity(room: String) = obj(room)?.get("size")?.safeInt()?.takeIf { it > 0 }

    private fun rememberSeat(location: String, size: Int?): Int? {
        synchronizedBlock(lock) {
            seats[location] = size
            cache?.let {
                runCatching {
                    val obj = JsonObject(seats.mapValues { (_, value) -> JsonPrimitive(value) })
                    it.writeJson(EmptyRoomStore.SEAT_CACHE_KEY, obj.toString())
                }
            }
        }
        return size
    }
}
