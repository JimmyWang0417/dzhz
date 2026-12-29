// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/** 仅限空教室页面使用，切勿将教务角色切换逻辑挂到首页或模型查询接口上。 */
internal class DirectSessionRooms(
    private val base: EmptyRoomSource,
    private val current: () -> Boolean,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val send: suspend (CasRequest) -> String,
) : EmptyRoomSource by base {
    override val availableSources = base.availableSources + RoomSource.DIRECT
    private data class Key(val campus: String, val building: String, val date: String)
    private class Entry(val rows: List<RoomInfo>, val time: Long)
    private val lock = Mutex()
    @Volatile private var cache = emptyMap<Key, Entry>()

    private suspend fun checkOwner() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw CancellationException("账号已切换")
    }

    private suspend fun checked(request: CasRequest): String {
        checkOwner()
        return send(request).also { checkOwner() }
    }

    override suspend fun rooms(
        campus: String, buildings: Set<String>, date: String, direct: Boolean, force: Boolean,
        onProgress: (Int, Int) -> Unit,
    ): List<RoomInfo> {
        if (!direct) return base.rooms(campus, buildings, date, false, force, onProgress)
        if (buildings.isEmpty()) return emptyList()
        return lock.withLock {
            checkOwner()
            val result = mutableListOf<RoomInfo>()
            val query = DirectRoomQuery(::checked)
            var checkedRole = false
            for (building in buildings) {
                val key = Key(campus, building, date)
                val cached = freshEntry(key, force)
                if (cached != null) {
                    result += cached.rows
                    continue
                }
                if (!checkedRole) {
                    ensureStudentRole()
                    checkedRole = true
                }
                val rows = query.queryDay(campus, building, date, onProgress)
                checkOwner()
                storeEntry(key, rows)
                result += rows
            }
            checkOwner()
            result.sortedBy { it.name }
        }
    }

    private fun freshEntry(key: Key, force: Boolean): Entry? {
        if (force) return null
        return cache[key]?.takeIf { now() - it.time in 0L until TTL }
    }

    private suspend fun ensureStudentRole() {
        val user = checked(CasRequest(JwxtEndpoint.CURRENT_USER.url))
        val role = DirectRoomQuery.studentRoleToSelect(user) ?: return
        checked(CasRequest(JwxtEndpoint.CHANGE_ROLE.url, form = listOf("appRole" to role)))
    }

    private fun storeEntry(key: Key, rows: List<RoomInfo>) {
        val retained = cache - key
        cache = if (rows.isEmpty()) retained
        else (if (retained.size >= 32) retained - retained.keys.first() else retained) + (key to Entry(rows, now()))
    }

    override fun readStaleRooms(
        campus: String,
        buildings: Set<String>,
        date: String,
        direct: Boolean,
    ): Pair<List<RoomInfo>, Long>? {
        if (!direct) return base.readStaleRooms(campus, buildings, date, false)
        if (!current() || buildings.isEmpty()) return null
        val snapshot = cache
        val entries = buildings.map { snapshot[Key(campus, it, date)] ?: return null }
        if (entries.any { it.time > now() } || !current()) return null
        return entries.flatMap { it.rows }.sortedBy { it.name } to entries.minOf { it.time }
    }

    private companion object {
        const val TTL = EmptyRoomStore.DIRECT_RESULT_TTL_DAYS * 86_400_000L
    }
}

/** 基于当前 [CampusSession] 派生带教务直查能力的空教室数据源。 */
internal fun CampusSession.directRoomSource(base: EmptyRoomSource, current: () -> Boolean): EmptyRoomSource =
    DirectSessionRooms(base, current) { request ->
        requestJwxt(request, interactive = true)
    }
