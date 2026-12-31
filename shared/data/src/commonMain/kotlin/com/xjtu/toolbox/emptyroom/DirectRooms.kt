// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.auth.MfaCancelledException
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.platform.Log
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 教务的校区、教学楼代码表。编号几乎不变，取到后留 7 天；给了 [store] 就一并存到本机。取不到、解析不出的不留。 */
internal class RoomCodes(
    private val store: EmptyRoomStore? = null,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private class Table(val codes: Map<String, String>, val at: Long)

    private val lock = Mutex()
    private val tables = mutableMapOf<String, Table>()

    suspend fun table(key: String, load: suspend () -> Map<String, String>): Map<String, String> = lock.withLock {
        tables[key]?.takeIf { now() - it.at in 0L until TTL_MS }?.let { return@withLock it.codes }
        val codes = store?.readCodeMap(key, EmptyRoomStore.CODE_TTL_DAYS)?.takeIf { it.isNotEmpty() }
            ?: load().also { store?.writeCodeMap(key, it) }
        tables[key] = Table(codes, now())
        codes
    }

    companion object {
        const val CAMPUSES = "direct_campus_codes"
        const val BUILDINGS = "direct_building_codes"
        private const val TTL_MS = EmptyRoomStore.CODE_TTL_DAYS * 86_400_000L
    }
}

/**
 * 教务直查：查之前切到「学生」身份，结果给了 [store] 就留 7 天。各端只管 [send] 怎么发请求，失败时抛出。
 *
 * 一次查询（可以有好几栋楼）建一个，身份只确认一次；[codes] 由宿主长期留着。
 */
internal class DirectRooms(
    private val store: EmptyRoomStore? = null,
    codes: RoomCodes = RoomCodes(store),
    private val send: suspend (CasRequest) -> String,
) {
    private val query = DirectRoomQuery(codes, send)
    private val roleLock = Mutex()
    private var roleChecked = false

    /** 教学楼名 → 代码。 */
    suspend fun buildings(): Map<String, String> {
        ensureStudentRole()
        return query.buildings()
    }

    /** 一栋楼一天 11 节的占用。[force] 为 true 时不读存下的，查到的照样写回。 */
    suspend fun day(
        campus: String, building: String, date: String, force: Boolean = false, progress: (Int, Int) -> Unit = { _, _ -> },
    ): List<RoomInfo> {
        val key = resultKey(campus, building, date)
        if (!force) store?.readRoomList(key, EmptyRoomStore.DIRECT_RESULT_TTL_DAYS)?.let { return it }
        ensureStudentRole()
        return query.queryDay(campus, building, date, progress).also { if (it.isNotEmpty()) store?.writeRoomList(key, it) }
    }

    /** 移动应用学生身份下查不了空教室。身份接口自己出错时照常往下查（多半本来就是学生）；登录类的失败要让用户知道，取消验证也要停下，否则接着查会再弹一次。 */
    private suspend fun ensureStudentRole() = roleLock.withLock {
        if (roleChecked) return@withLock
        try {
            val role = DirectRoomQuery.studentRoleToSelect(send(CasRequest(JwxtEndpoint.CURRENT_USER.url, USER_HEADERS)))
            if (role != null) send(CasRequest(JwxtEndpoint.CHANGE_ROLE.url, form = listOf("appRole" to role)))
            roleChecked = true
        } catch (e: Exception) {
            if (e is CancellationException || e is SessionExpiredFailure || e is AccountSwitchedFailure ||
                e is CampusAuthenticationBlocked || e is SiteAuthenticationDeferred || e is MfaCancelledException) throw e
            Log.w("DirectRooms", "没能确认学生身份，继续查询", e)
        }
    }

    companion object {
        private val USER_HEADERS = mapOf(
            "Accept" to "application/json, text/javascript, */*; q=0.01",
            "Referer" to "https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/home/index.html?av=&contextPath=/jwapp",
        )

        /** 一栋楼一天的结果存在哪个键下；断网兜底也按它读。 */
        fun resultKey(campus: String, building: String, date: String) = "direct_day_${campus}_${building}_$date"
    }
}
