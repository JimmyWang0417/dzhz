// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.booleanValue
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.stringValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * 教务系统返回的原始空闲教室数据。
 */
data class DirectRoomRow(
    val name: String,
    val buildingName: String,
    val type: String?,
    val capacity: Int,
    val examCapacity: Int,
    val campusName: String,
)

/** 只读教务查询：只访问三个固定表单。学生身份和结果缓存见 [DirectRooms]，会话由宿主负责。 */
internal class DirectRoomQuery(
    private val codes: RoomCodes = RoomCodes(),
    private val send: suspend (CasRequest) -> String,
) {

    private suspend fun read(request: CasRequest): String {
        currentCoroutineContext().ensureActive()
        val body = send(request)
        currentCoroutineContext().ensureActive()
        return body
    }

    private suspend fun campuses() = codes.table(RoomCodes.CAMPUSES) { campusCodes(read(campusRequest())) }

    /** 教学楼名 → 代码。 */
    suspend fun buildings() = codes.table(RoomCodes.BUILDINGS) { buildingCodes(read(buildingRequest())) }

    /** 先取全楼教室（默认占用），再逐节查空闲的。 */
    suspend fun queryDay(
        campusName: String, buildingName: String, date: String, progress: (Int, Int) -> Unit,
    ): List<RoomInfo> {
        val campus = campuses()[campusName] ?: throw NoDataException("未知校区: $campusName")
        val building = buildings()[buildingName] ?: throw NoDataException("未知教学楼: $buildingName")
        suspend fun rooms(start: Int, end: Int) = parseRooms(read(roomRequest(campus, building, date, start, end)))

        val result = LinkedHashMap<String, RoomInfo>()
        rooms(0, 0).forEach { result[it.name] = RoomInfo(name = it.name, size = it.capacity, status = List(PERIODS) { 1 }) }
        for (period in 1..PERIODS) {
            progress(period, PERIODS)
            rooms(period, period).forEach { row ->
                result[row.name]?.let { info ->
                    result[row.name] = info.copy(status = info.status.toMutableList().also { it[period - 1] = 0 })
                }
            }
        }
        return result.values.sortedBy { it.name }
    }

    companion object {
        private const val PERIODS = 11

        val CAMPUS_CODE_API = JwxtEndpoint.ROOM_CAMPUS_CODES.url
        val BUILDING_CODE_API = JwxtEndpoint.ROOM_BUILDING_CODES.url
        val QUERY_API = JwxtEndpoint.ROOM_QUERY.url
        val REFERER = JwxtEndpoint.ROOM_INDEX.url
        val urls: Set<String> = setOf(CAMPUS_CODE_API, BUILDING_CODE_API, QUERY_API)

        /** 只判断是否需要选学生角色，不调用账号或切换接口。 */
        fun studentRoleToSelect(body: String): String? {
            val groups = body.safeParseJsonObject().obj("datas")?.arr("userGroups") ?: return null
            var currentRoleName: String? = null
            var studentRoleId: String? = null
            for (el in groups) {
                val role = el.jsonObject
                val name = role["roleName"]?.stringValue
                if (role["currentRole"]?.takeIf { !it.isNull }?.booleanValue == true) currentRoleName = name
                if (name == "学生") studentRoleId = role["roleId"]?.takeIf { !it.isNull }?.stringValue
            }
            return studentRoleId?.takeIf { currentRoleName != "学生" && it.isNotBlank() }
        }

        private val headers = mapOf(
            "Accept" to "application/json, text/javascript, */*; q=0.01",
            "Referer" to REFERER,
            CasRequest.AJAX_HEADER,
        )

        fun campusRequest() = CasRequest(CAMPUS_CODE_API, headers, form = emptyList())
        fun buildingRequest() = CasRequest(BUILDING_CODE_API, headers, form = emptyList())

        fun roomRequest(campus: String, building: String, date: String, start: Int, end: Int) =
            CasRequest(QUERY_API, headers, form = listOf(
                "XXXQDM" to campus,
                "JXLDM" to building,
                "KXRQ" to date,
                "KSJC" to start.toString(),
                "JSJC" to end.toString(),
                "pageSize" to "500",
                "pageNumber" to "1",
            ))

        fun campusCodes(body: String) = parseCodeMap(body).ifEmpty { throw RuntimeException("校区代码为空") }
        fun buildingCodes(body: String) = parseCodeMap(body).ifEmpty { throw RuntimeException("教学楼代码为空") }

        private fun parseCodeMap(body: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            try {
                val rows = body.safeParseJsonObject()
                    .obj("datas")
                    ?.obj("code")
                    ?.arr("rows") ?: return emptyMap()
                for (el in rows) {
                    val o = el.jsonObject
                    val name = firstString(o, "name", "NAME", "text", "label", "MC", "DM_DISPLAY") ?: continue
                    val id = firstString(o, "id", "ID", "value", "code", "DM") ?: continue
                    out[name] = id
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("EmptyRoomDirect", "parseCodeMap failed", e)
                return emptyMap()
            }
            return out
        }

        private fun firstString(obj: JsonObject, vararg keys: String): String? {
            for (key in keys) {
                val el = obj.get(key)
                if (el != null && !el.isNull) {
                    val value = el.stringValue
                    if (value.isNotBlank()) return value
                }
            }
            return null
        }

        fun parseRooms(body: String): List<DirectRoomRow> {
            // safeParseJsonObject 会自动检测 HTML 响应并抛出友好的错误信息
            val root = body.safeParseJsonObject()
            val datas = root.obj("datas")
                ?: throw RuntimeException("空闲教室查询响应缺少 datas")
            val rows = datas.obj("cxkxjs")
                ?.arr("rows")
                ?: throw RuntimeException("空闲教室查询响应缺少 rows")
            return rows.mapNotNull(::parseRoomRow)
        }

        private fun parseRoomRow(element: JsonElement): DirectRoomRow? {
            val o = element.jsonObject
            // 上游过滤：JASLXDM null（接口幻觉教室）/ JASMC 含「测试专用」
            if (o.get("JASLXDM")?.isNull == true) return null
            val name = o.get("JASMC")?.stringValue ?: return null
            if ("测试专用" in name) return null
            return DirectRoomRow(
                name = name,
                buildingName = o.get("JXLDM_DISPLAY")?.stringValue ?: "",
                type = o.get("JASLXDM_DISPLAY")?.stringValue,
                capacity = o.get("SKZWS")?.takeIf { !it.isNull }?.intValue ?: 0,
                examCapacity = o.get("KSZWS")?.takeIf { !it.isNull }?.intValue ?: 0,
                campusName = o.get("XXXQDM_DISPLAY")?.stringValue ?: "",
            )
        }
    }
}
