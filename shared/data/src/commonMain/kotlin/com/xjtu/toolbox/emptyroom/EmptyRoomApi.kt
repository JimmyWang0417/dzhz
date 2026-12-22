package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.auth.JwxtSite
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.toOkHttpRequest
import com.xjtu.toolbox.util.redactBody
import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.platform.Log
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
 * 不依赖 CDN 的空闲教室直连查询。
 *
 * 使用教务系统 jwxt.xjtu.edu.cn 的真实接口。
 * 必须先将账户角色切换到「学生」（移动应用学生身份下接口不可用），首次查询时检查。
 *
 * @param httpClient 已通过 JWXT 认证的 OkHttpClient（共享自 sharedClient 或 vpnClient）
 */
class EmptyRoomDirectQuery(private val httpClient: OkHttpClient, private val cache: EmptyRoomStore? = null) {

    companion object {
        private const val TAG = "EmptyRoomDirect"
        private const val JWXT_BASE = JwxtSite.ORIGIN
        private const val FORM_CT = "application/x-www-form-urlencoded; charset=UTF-8"
        // 角色相关
        private val USER_INFO_API = JwxtEndpoint.CURRENT_USER.url
        private val CHANGE_ROLE_API = JwxtEndpoint.CHANGE_ROLE.url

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
                    .header("Referer", "$JWXT_BASE${JwxtSite.HOME_PATH}?av=&contextPath=/jwapp")
                    .get()
                    .build()
            ).execute()
            val body = resp.body.string()
            val studentRoleId = DirectRoomQuery.studentRoleToSelect(body) { return }
            if (studentRoleId != null) {
                Log.d(TAG, "switching role → 学生")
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
        val body = send(DirectRoomQuery.campusRequest(), "校区代码请求失败")
        val map = DirectRoomQuery.campusCodes(body)
        Log.d(TAG, "campus code count=${map.size}, bodyPrefix=${body.redactBody(160)}")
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
        val body = send(DirectRoomQuery.buildingRequest(), "教学楼代码请求失败")
        val map = DirectRoomQuery.buildingCodes(body)
        Log.d(TAG, "building code count=${map.size}, bodyPrefix=${body.redactBody(160)}")
        cache?.writeCodeMap("direct_building_codes", map)
        cachedBuildingCodes = map to System.currentTimeMillis()
        return map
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
        val query = DirectRoomQuery.roomRequest(campusCode, buildingCode, date, startTime, endTime)
        val body = send(query, "空闲教室查询失败")
        Log.d(TAG, "queryRooms date=$date start=$startTime end=$endTime bodyPrefix=${body.redactBody(120)}")
        return DirectRoomQuery.parseRooms(body)
    }

    private fun send(query: CasRequest, error: String): String {
        val request = query.toOkHttpRequest().newBuilder().header("Content-Type", FORM_CT).build()
        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw RuntimeException("$error: HTTP ${response.code}")
            response.body.string()
        }
    }

    /**
     * 全天查询：返回按教室名排序的列表，与现有 [RoomInfo] 数据结构兼容，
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
        return DirectRoomQuery.collectDay(
            campusName, buildingName, date, progress, ::getCampusCodes, ::getBuildingCodes, ::queryRooms,
        ).also {
            if (it.isNotEmpty()) cache?.writeRoomList(cacheKey, it)
        }
    }
}
