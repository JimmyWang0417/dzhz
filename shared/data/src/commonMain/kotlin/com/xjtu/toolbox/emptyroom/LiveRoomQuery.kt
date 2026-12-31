// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JsLogin
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.encodeUrlComponent
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.isArray
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.safeIntOrNull
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.stringValue
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** 实时状态只允许固定校区的当前快照。空 dayTime 与平台页面保持一致。 */
internal object LiveRoomQuery {
    /** 平台的数据本身按分钟级刷新，一分钟内重复打没有意义。 */
    const val FRESH_MS = 60_000L

    /** 兜底能接受的最老快照：两小时，大约两节大课。 */
    const val STALE_MS = 2 * 60 * 60_000L

    private val byCampus = LIVE_CAMPUSES.mapValues { (_, name) ->
        "${JsLogin.BASE_URL}/server/classroomStatus/classroomStatusList?campusName=${encodeUrlComponent(name)}&dayTime="
    }
    val urls: Set<String> = byCampus.values.toSet()

    fun request(campus: String): CasRequest = CasRequest(
        url = byCampus[campus] ?: throw NoDataException("${campus}暂无实时数据"),
        headers = mapOf(
            "Accept" to "application/json, text/plain, */*",
            "Referer" to "${JsLogin.BASE_URL}/roomStatus",
        ),
    )
}

/** 解析 classroomStatusList 的响应。code != 0 时抛出，交给调用方报错。 */
internal fun parseLiveSnapshot(campus: String, body: String, fetchedAt: Long): LiveSnapshot {
    val root = body.safeParseJsonObject()
    val code = root["code"]?.takeIf { !it.isNull }?.runCatching { intValue }?.getOrNull()
    if (code != 0) {
        val msg = root["message"]?.takeIf { !it.isNull }?.stringValue
        throw IOException("实时状态查询失败：${msg ?: "code=$code"}")
    }
    val data = root["data"]?.takeIf { it.isObject }?.jsonObject
        ?: throw NoDataException("实时状态为空")
    val order = data.arr("buildingData")
        ?.mapNotNull { it.takeIf { e -> !e.isNull }?.stringValue }
        .orEmpty()
    val byBuilding = data["classroomStatusData"]?.takeIf { it.isObject }?.jsonObject
        ?: throw NoDataException("实时状态为空")

    // 按平台给的楼顺序走，不在 buildingData 里的楼（理论上不会有）排在后面
    val keys = order + byBuilding.keys.filter { it !in order }
    val rooms = keys.flatMap { rawBuilding ->
        val building = liveBuildingName(campus, rawBuilding)
        byBuilding[rawBuilding]?.takeIf { it.isArray }?.jsonArray
            ?.mapNotNull { parseLiveRoom(it, building) }
            .orEmpty()
    }
    if (rooms.isEmpty()) throw NoDataException("${campus}暂无实时数据")
    val buildings = keys.map { liveBuildingName(campus, it) }.distinct()
        .filter { b -> rooms.any { it.building == b } }
    return LiveSnapshot(campus, buildings, rooms, fetchedAt)
}

private fun parseLiveRoom(element: JsonElement, building: String): LiveRoom? {
    val o = element.takeIf { it.isObject }?.jsonObject ?: return null
    val name = o["classroomName"].safeStringOrNull()?.trim() ?: return null
    // 数字字段有时是数字有时是字符串（seatNum 就是字符串），统一按字符串取再转。
    return LiveRoom(
        name = name,
        building = building,
        status = o["status"].safeIntOrNull() ?: LiveRoomStatus.UNKNOWN,
        people = o["studentNum"].safeIntOrNull() ?: 0,
        seats = o["seatNum"].safeIntOrNull() ?: 0,
        course = o["course"].safeStringOrNull()?.trim()?.takeIf { it.isNotBlank() },
        teacher = o["teacherName"].safeStringOrNull()?.trim()?.takeIf { it.isNotBlank() },
    )
}
