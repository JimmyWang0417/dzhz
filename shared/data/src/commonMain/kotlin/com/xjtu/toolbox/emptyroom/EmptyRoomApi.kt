package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.util.requireArr
import com.xjtu.toolbox.util.requireObj
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.booleanValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.arr
import kotlinx.serialization.json.jsonObject
import com.xjtu.toolbox.util.redactBody
import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.safeParseJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.brotli.BrotliInterceptor
import com.xjtu.toolbox.util.CampusZoneId
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * 空闲教室查询 API — 从 Cloudflare CDN 获取预生成数据
 *
 * CDN 地址: https://gh-release.xjtutoolbox.com/?file=static/empty_room/{日期}.json
 * 数据由 XJTUToolBox GitHub Actions 每日自动更新
 * 无需登录，无需校园网
 */
/** 全进程一份，见 [HttpClients]。课程详情、Agent 工具每次都会 new 一个 EmptyRoomApi。 */
private val sharedClient: OkHttpClient by lazy {
    HttpClients.base.newBuilder()
        .addInterceptor(BrotliInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
}

internal fun getRoomResponse(url: String): RoomResponse {
    val request = Request.Builder().url(url).get().build()
    return sharedClient.newCall(request).execute().use { response ->
        RoomResponse(response.code, if (response.isSuccessful) response.body.string() else "")
    }
}

class EmptyRoomApi(store: EmptyRoomStore? = null) {
    private val cdn = RoomCdn(store)

    fun getEmptyRoomsMulti(
        campusName: String,
        buildingNames: Set<String>,
        date: String = LocalDate.now(CampusZoneId).format(DateTimeFormatter.ISO_LOCAL_DATE)
    ): List<RoomInfo> {
        if (buildingNames.isEmpty()) return emptyList()
        return cdn.select(cdn.day(date, get = ::getRoomResponse), campusName, buildingNames)
    }

    fun getEmptyRooms(
        campusName: String,
        buildingName: String,
        date: String = LocalDate.now(CampusZoneId).format(DateTimeFormatter.ISO_LOCAL_DATE)
    ) = cdn.select(cdn.day(date, get = ::getRoomResponse), campusName, setOf(buildingName), requireBuilding = true)

    fun getAvailableDates() = cdn.dates()

    fun getRoomSeatCount(location: String) = cdn.seatCount(location, ::getRoomResponse)
}


// =====================================================================================
// 直连查询：通过教务系统接口实时查询空闲教室。
// =====================================================================================


/**
 * 教务系统返回的原始空闲教室数据。
 */
data class DirectRoomRow(
    val name: String,
    val buildingName: String,
    val type: String?,
    val capacity: Int,
    val examCapacity: Int,
    val campusName: String
)

/**
 * 不依赖 CDN 的空闲教室直连查询。
 *
 * 使用教务系统 jwxt.xjtu.edu.cn 的真实接口。
 * 必须先将账户角色切换到「学生」（移动应用学生身份下接口不可用），构造时自动完成。
 *
 * @param httpClient 已通过 JWXT 认证的 OkHttpClient（共享自 sharedClient 或 vpnClient）
 */
class EmptyRoomDirectQuery(private val httpClient: OkHttpClient, private val cache: EmptyRoomStore? = null) {

    companion object {
        private const val TAG = "EmptyRoomDirect"
        private const val JWXT_BASE = "https://jwxt.xjtu.edu.cn"
        private const val REFERER = "$JWXT_BASE/jwapp/sys/kxjas/*default/index.do"
        private const val FORM_CT = "application/x-www-form-urlencoded; charset=UTF-8"
        // 上游 jwxt/empty_room.py 的 UUID（不可变）
        private const val CAMPUS_CODE_API = "$JWXT_BASE/jwapp/code/83a986fc-e677-400e-99a4-c7bb39c2ca35.do"
        private const val BUILDING_CODE_API = "$JWXT_BASE/jwapp/code/551fbcc3-cf07-4566-af1e-fc7ce272ddc1.do"
        private const val QUERY_API = "$JWXT_BASE/jwapp/sys/kxjas/modules/kxjscx/cxkxjs.do"
        // 角色相关
        private const val USER_INFO_API = "$JWXT_BASE/jwapp/sys/homeapp/api/home/currentUser.do"
        private const val CHANGE_ROLE_API = "$JWXT_BASE/jwapp/sys/homeapp/api/home/changeAppRole.do"

        /** 进程内缓存：校区/教学楼代码 7 天有效（命名编号几乎不变） */
        private const val CODE_CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000
        @Volatile private var cachedCampusCodes: Pair<Map<String, String>, Long>? = null
        @Volatile private var cachedBuildingCodes: Pair<Map<String, String>, Long>? = null
    }

    @Volatile private var roleEnsuredStudent: Boolean = false

    /**
     * 切换到「学生」身份（仅当前不是时）。仅在第一次调用查询接口前执行一次。
     */
    fun ensureRoleStudent() {
        if (roleEnsuredStudent) return
        try {
            val resp = httpClient.newCall(
                Request.Builder()
                    .url(USER_INFO_API)
                    .header("Accept", "application/json, text/javascript, */*; q=0.01")
                    .header("Referer", "$JWXT_BASE/jwapp/sys/homeapp/home/index.html?av=&contextPath=/jwapp")
                    .get()
                    .build()
            ).execute()
            val body = resp.body.string()
            val json = body.safeParseJsonObject()
            val datas = json.obj("datas") ?: return
            val groups = datas.arr("userGroups") ?: return
            var currentRoleName: String? = null
            var studentRoleId: String? = null
            groups.forEach { el ->
                val o = el.jsonObject
                val roleName = o.get("roleName")?.stringValue
                val roleId = o.get("roleId")?.stringValue
                val isCurrent = o.get("currentRole")?.takeIf { !it.isNull }?.booleanValue == true
                if (isCurrent) currentRoleName = roleName
                if (roleName == "学生") studentRoleId = roleId
            }
            if (currentRoleName != "学生" && studentRoleId != null) {
                Log.d(TAG, "switching role $currentRoleName → 学生 ($studentRoleId)")
                val form = okhttp3.FormBody.Builder().add("appRole", studentRoleId).build()
                httpClient.newCall(
                    Request.Builder().url(CHANGE_ROLE_API).post(form).build()
                ).execute().close()
            }
            roleEnsuredStudent = true
        } catch (e: Exception) {
            Log.w(TAG, "ensureRoleStudent failed (will continue anyway)", e)
        }
    }

    /** 获取校区名→code 映射（带 7 天缓存） */
    fun getCampusCodes(): Map<String, String> {
        cachedCampusCodes?.let { (data, ts) ->
            if (System.currentTimeMillis() - ts < CODE_CACHE_TTL_MS) return data
        }
        cache?.readCodeMap("direct_campus_codes", EmptyRoomStore.CODE_TTL_DAYS)?.let {
            cachedCampusCodes = it to System.currentTimeMillis()
            return it
        }
        ensureRoleStudent()
        val resp = httpClient.newCall(
            Request.Builder()
                .url(CAMPUS_CODE_API)
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .header("Content-Type", FORM_CT)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", REFERER)
                .post(okhttp3.FormBody.Builder().build())
                .build()
        ).execute()
        if (!resp.isSuccessful) throw RuntimeException("校区代码请求失败: HTTP ${resp.code}")
        val body = resp.body.string()
        val map = parseCodeMap(body)
        Log.d(TAG, "campus code count=${map.size}, bodyPrefix=${body.redactBody(160)}")
        if (map.isEmpty()) throw RuntimeException("校区代码为空")
        cache?.writeCodeMap("direct_campus_codes", map)
        cachedCampusCodes = map to System.currentTimeMillis()
        return map
    }

    /** 获取教学楼名→code 映射（带 7 天缓存） */
    fun getBuildingCodes(): Map<String, String> {
        cachedBuildingCodes?.let { (data, ts) ->
            if (System.currentTimeMillis() - ts < CODE_CACHE_TTL_MS) return data
        }
        cache?.readCodeMap("direct_building_codes", EmptyRoomStore.CODE_TTL_DAYS)?.let {
            cachedBuildingCodes = it to System.currentTimeMillis()
            return it
        }
        ensureRoleStudent()
        val resp = httpClient.newCall(
            Request.Builder()
                .url(BUILDING_CODE_API)
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .header("Content-Type", FORM_CT)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", REFERER)
                .post(okhttp3.FormBody.Builder().build())
                .build()
        ).execute()
        if (!resp.isSuccessful) throw RuntimeException("教学楼代码请求失败: HTTP ${resp.code}")
        val body = resp.body.string()
        val map = parseCodeMap(body)
        Log.d(TAG, "building code count=${map.size}, bodyPrefix=${body.redactBody(160)}")
        if (map.isEmpty()) throw RuntimeException("教学楼代码为空")
        cache?.writeCodeMap("direct_building_codes", map)
        cachedBuildingCodes = map to System.currentTimeMillis()
        return map
    }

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
        } catch (e: Exception) {
            Log.w(TAG, "parseCodeMap failed", e)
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
    /**
     * 单次查询：某校区某栋楼某天 [start,end] 节次的空闲教室。
     * - startTime/endTime 为 0 表示「无过滤」，返回全楼所有教室（用于得到完整教室列表）。
     */
    fun queryRooms(
        campusCode: String,
        buildingCode: String,
        date: String,
        startTime: Int,
        endTime: Int
    ): List<DirectRoomRow> {
        ensureRoleStudent()
        val form = okhttp3.FormBody.Builder()
            .add("XXXQDM", campusCode)
            .add("JXLDM", buildingCode)
            .add("KXRQ", date)
            .add("KSJC", startTime.toString())
            .add("JSJC", endTime.toString())
            .add("pageSize", "500")
            .add("pageNumber", "1")
            .build()
        val resp = httpClient.newCall(
            Request.Builder().url(QUERY_API)
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .header("Content-Type", FORM_CT)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", REFERER)
                .post(form)
                .build()
        ).execute()
        if (!resp.isSuccessful) throw RuntimeException("空闲教室查询失败: HTTP ${resp.code}")
        val body = resp.body.string()
        Log.d(TAG, "queryRooms date=$date start=$startTime end=$endTime http=${resp.code} bodyPrefix=${body.redactBody(120)}")
        // safeParseJsonObject 会自动检测 HTML 响应并抛出友好的错误信息
        val root = body.safeParseJsonObject()
        val datas = root.obj("datas")
            ?: throw RuntimeException("空闲教室查询响应缺少 datas")
        val rows = datas.obj("cxkxjs")
            ?.arr("rows")
            ?: throw RuntimeException("空闲教室查询响应缺少 rows")
        val out = ArrayList<DirectRoomRow>()
        for (el in rows) {
            val o = el.jsonObject
            // 上游过滤：JASLXDM null（接口幻觉教室）/ JASMC 含「测试专用」
            if (o.get("JASLXDM")?.isNull == true) continue
            val name = o.get("JASMC")?.stringValue ?: continue
            if ("测试专用" in name) continue
            out.add(
                DirectRoomRow(
                    name = name,
                    buildingName = o.get("JXLDM_DISPLAY")?.stringValue ?: "",
                    type = o.get("JASLXDM_DISPLAY")?.stringValue,
                    capacity = o.get("SKZWS")?.takeIf { !it.isNull }?.intValue ?: 0,
                    examCapacity = o.get("KSZWS")?.takeIf { !it.isNull }?.intValue ?: 0,
                    campusName = o.get("XXXQDM_DISPLAY")?.stringValue ?: ""
                )
            )
        }
        return out
    }

    /**
     * 全天查询：返回 [Map<roomName, RoomInfo>]，与现有 [RoomInfo] 数据结构兼容，
     * 便于直接喂给已有的 UI（11 节课的 status 数组：0=空闲，1=占用）。
     *
     * 流程：先用 startTime=0/endTime=0 拿全楼所有教室（默认占用），再对 1..11 节
     * 各查询一次，命中即把该节标记为空闲。
     */
    fun queryDay(
        campusName: String,
        buildingName: String,
        date: String,
        progress: ((Int, Int) -> Unit)? = null
    ): List<RoomInfo> {
        val cacheKey = "direct_day_${campusName}_${buildingName}_$date"
        cache?.readRoomList(cacheKey, EmptyRoomStore.DIRECT_RESULT_TTL_DAYS)?.let { return it }
        val campusCode = getCampusCodes()[campusName]
            ?: throw NoDataException("未知校区: $campusName")
        val buildingCode = getBuildingCodes()[buildingName]
            ?: throw NoDataException("未知教学楼: $buildingName")

        val all = queryRooms(campusCode, buildingCode, date, 0, 0)
        val result = LinkedHashMap<String, RoomInfo>()
        all.forEach { row ->
            result[row.name] = RoomInfo(
                name = row.name,
                size = row.capacity,
                status = MutableList(11) { 1 } // 默认全部占用
            )
        }
        for (period in 1..11) {
            progress?.invoke(period, 11)
            val freeNow = queryRooms(campusCode, buildingCode, date, period, period)
            freeNow.forEach { row ->
                result[row.name]?.let { info ->
                    val mut = info.status.toMutableList()
                    mut[period - 1] = 0
                    result[row.name] = info.copy(status = mut)
                }
            }
        }
        return result.values.sortedBy { it.name }.also {
            if (it.isNotEmpty()) cache?.writeRoomList(cacheKey, it)
        }
    }
}
